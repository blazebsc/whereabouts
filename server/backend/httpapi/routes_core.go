package httpapi

// Core contract routes: the signup→group-creation→location-sharing loop.
// Ported 1:1 from backend/functions/api/src/routes/{userKeys,groupCreate,
// members,userConfig,userDevices}.js. The JS routes perform ownership
// checks and multi-doc writes; here the same logic runs
// against the SQLite doc layer with identical response envelopes.

import (
	"encoding/json"
	"log/slog"
	"net/http"
	"strconv"
	"strings"

	"app/store"
)

type User struct {
	ID    string
	Email string
	Name  string
}

// requireUser resolves the session (cookie or bearer, via resolveSession) and
// returns the user.
func (s *Server) requireUser(w http.ResponseWriter, r *http.Request) (User, bool) {
	if userID, ok := s.requireSession(w, r); ok {
		var email string
		err := s.DB.QueryRow(`SELECT "email" FROM "users" WHERE "$id" = ?`, userID).Scan(&email)
		if err != nil {
			// session for a user that no longer exists — dead credential
			Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
			return User{}, false
		}
		return User{ID: userID, Email: email}, true
	}
	return User{}, false
}

// ---- POST /keys/user (userKeys.js updateUserKeys) ----

func (s *Server) handleKeysUpdateUser(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	required := []string{"encryptedPublicKey", "encryptedSymmetricKey", "encryptedPrivateKey", "publicKey", "loginSalt", "loginAlg", "dataAlg"}
	for _, k := range required {
		if v, _ := body[k].(string); v == "" {
			Fail(w, http.StatusBadRequest, "validation_error", "Missing fields: "+k)
			return
		}
	}
	version, _ := body["matchingKeyVersion"].(float64)
	if version < 0 {
		Fail(w, http.StatusBadRequest, "validation_error", "matchingKeyVersion must be a non-negative integer")
		return
	}

	existing, err := s.Docs.List("user_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "orderDesc", Attribute: "userKeyVersion"},
		{Method: "limit", Values: []any{100}},
	})
	if err != nil {
		slog.Error("keys list failed", "err", err)
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to read existing keys")
		return
	}
	var latestVersion int64 = -1
	if len(existing) > 0 {
		if v, ok := existing[0]["userKeyVersion"].(float64); ok {
			latestVersion = int64(v)
		}
	}
	want := int64(version)
	if latestVersion != -1 && want != latestVersion && want != latestVersion+1 {
		Fail(w, http.StatusConflict, "key_version_conflict", "Key version mismatch — refresh keys and retry")
		return
	}

	data := map[string]any{
		"ownerUserId":           user.ID,
		"encryptedSymmetricKey": body["encryptedSymmetricKey"],
		"encryptedPrivateKey":   body["encryptedPrivateKey"],
		"encryptedPublicKey":    body["encryptedPublicKey"],
		"publicKey":             body["publicKey"],
		"oldMasterKeys":         body["oldMasterKeys"],
		"loginSalt":             body["loginSalt"],
		"dataSalt":              body["dataSalt"],
		"loginAlg":              body["loginAlg"],
		"dataAlg":               body["dataAlg"],
		"schemeVersion":         body["schemeVersion"],
		"encryptedContactEmail": body["encryptedContactEmail"],
		"userKeyVersion":        want,
	}

	docID := store.ToDocID("k" + user.ID + itoa(int(want)))
	var doc map[string]any
	if len(existing) == 0 || latestVersion == want-1 {
		doc, err = s.Docs.Create("user_keys", docID, data)
		if err == store.ErrDuplicate {
			// parallel double-upload race — same version, same content:
			// return the row the winner wrote
			doc, err = s.Docs.Get("user_keys", docID)
		}
	} else {
		// idempotent re-upload of the current version
		doc, err = s.Docs.Update("user_keys", existing[0]["$id"].(string), data)
	}
	if err != nil {
		slog.Error("keys create failed", "err", err, "userID", user.ID)
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to store user keys")
		return
	}
	if body["removeOldKeys"] == true {
		for _, d := range existing {
			if id, _ := d["$id"].(string); id != "" && id != doc["$id"].(string) {
				_ = s.Docs.Delete("user_keys", id)
			}
		}
	}
	s.audit("api.keys.user", user.ID, "")
	OK(w, doc)
}

// ---- POST /v2/user/config (userConfig.js) ----

func (s *Server) handleUserConfig(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	styleToken := s.MapTilerToken
	if s.Admin != nil && s.Admin.Config != nil {
		if t := s.Admin.Config.Get().MapTilerToken; t != "" {
			styleToken = t
		}
	}
	OK(w, map[string]any{
		"billingCustomerId":      nil,
		"mapTilerStyleToken":     styleToken,
		"mapTilerSatelliteToken": styleToken,
	})
}

// ---- POST /groups (groupCreate.js) ----

func (s *Server) handleGroupCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	required := []string{"encryptedGroupKey", "signedPublicKey", "ownerIdentityKey", "groupMemberIntegrity", "serverIntegrity", "encryptedUserKeys", "keyId", "memberVerification", "groupData", "memberData"}
	for _, k := range required {
		if v, _ := body[k].(string); v == "" {
			Fail(w, http.StatusBadRequest, "validation_error", "Missing fields: "+k)
			return
		}
	}
	userKeyVersion, _ := body["userKeyVersion"].(float64)
	if userKeyVersion < 0 {
		Fail(w, http.StatusBadRequest, "validation_error", "userKeyVersion must be a non-negative integer")
		return
	}
	if respondLimit(w, s.activePlan().GroupsLimit,
		s.countRows("groups", store.Query{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}}),
		"groups") {
		return
	}
	groupID := store.NewID()
	const groupKeyVersion = 1
	// the contract stores the groups DOC id ("g"+raw) as the groupId value
	// in every related row — the client queries by it
	groupDocID := store.ToDocID("g" + groupID)
	memberID := store.ToDocID("m" + groupID + trunc(user.ID, 12))

	// 1. the group
	group := map[string]any{
		"ownerUserId":      user.ID,
		"groupKeyVersion":  groupKeyVersion,
		"resourceData":     body["groupData"],
		"serverIntegrity":  body["serverIntegrity"],
		"schemeVersion":    "1.0",
		"planType":         "free",
		"fallbackPlanType": "free",
		"provider":         nil,
		"planExpiresAt":    nil,
		"groupPlans":       []any{},
	}
	if encoded, _ := body["groupImageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "groups", groupDocID, user.ID, encoded)
		if !ok {
			return
		}
		group["imagePath"] = path
	} else {
		group["imagePath"] = nil
	}
	// 2. the creator as first member (settings doc id MUST equal member id)
	member := map[string]any{
		"ownerUserId":      user.ID,
		"groupId":          groupDocID,
		"groupKeyVersion":  groupKeyVersion,
		"memberKeyVersion": userKeyVersion,
		"verification":     body["memberVerification"],
		"resourceData":     body["memberData"],
		"paralinoId":       body["paralinoId"],
		"locationIds":      []any{},
		"imagePath":        nil,
	}
	if encoded, _ := body["memberImageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "groups", groupDocID, user.ID, encoded)
		if !ok {
			return
		}
		member["imagePath"] = path
	}
	// 3. per-member settings
	settings := map[string]any{
		"ownerUserId":                   user.ID,
		"groupId":                       groupDocID,
		"memberIntegrity":               body["groupMemberIntegrity"],
		"groupIntegrity":                body["groupMemberIntegrity"],
		"memberIntegrityUserKeyVersion": userKeyVersion,
		"groupIntegrityUserKeyVersion":  userKeyVersion,
		"batteryAlertSettings":          nil,
	}
	// 4. the group key encrypted for the creator
	groupKey := map[string]any{
		"groupId":           groupDocID,
		"memberUserId":      user.ID,
		"ownerUserId":       user.ID,
		"groupKeyVersion":   groupKeyVersion,
		"memberKeyVersion":  userKeyVersion,
		"encryptedGroupKey": body["encryptedGroupKey"],
	}
	// 5. the creator's signed public key material
	memberKey := map[string]any{
		"groupId":                   groupDocID,
		"ownerUserId":               user.ID,
		"memberKeyVersion":          userKeyVersion,
		"signedMembershipPublicKey": body["signedPublicKey"],
		"signedMemberKxPublicKey":   body["signedPublicKey"],
		"ownerIdentityKey":          body["ownerIdentityKey"],
	}
	// Canonical member-key docID (matches keys/member handler): the
	// old "mk"+groupID+trunc(user,12) scheme truncated at 36 chars
	// into a SECOND row for the same (group, owner, version), and
	// clients picking between the duplicates could get a stale
	// pubkey after rotations.
	mkDocID := store.ToDocID("mk" + trunc(groupID, 10) + trunc(user.ID, 10) + "v" + itoa(int(userKeyVersion)))
	// 6. the creator's encrypted keypair — two lookup slots
	enc := body["encryptedUserKeys"]
	txErr := s.Docs.Transaction(func(tx *store.Tx) error {
		if _, err := tx.Create("groups", groupDocID, group); err != nil {
			return err
		}
		if _, err := tx.Create("group_members", memberID, member); err != nil {
			return err
		}
		if _, err := tx.Create("group_settings", memberID, settings); err != nil {
			return err
		}
		if _, err := tx.Create("group_keys", store.ToDocID("k"+groupID+trunc(user.ID, 12)), groupKey); err != nil {
			return err
		}
		if _, err := tx.Create("group_member_keys", mkDocID, memberKey); err != nil {
			return err
		}
		if err := pruneDuplicateMemberKeys(tx, groupDocID, user.ID, userKeyVersion, mkDocID); err != nil {
			return err
		}
		for _, pkv := range unique([]int{0, int(userKeyVersion)}) {
			pk := map[string]any{
				"ownerUserId":             user.ID,
				"encryptedUserKeys":       enc,
				"groupId":                 groupDocID,
				"personalGroupKeyVersion": pkv,
				"userKeyVersion":          userKeyVersion,
				"isArchived":              false,
			}
			if _, err := tx.Create("personal_group_keys", store.ToDocID("pk"+groupID+"v"+itoa(pkv)+trunc(user.ID, 10)), pk); err != nil {
				return err
			}
		}
		return nil
	})
	if txErr != nil {
		slog.Error("group create failed", "err", txErr)
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create group")
		return
	}

	// the contract returns the DOCUMENT id (toDocId("g"+uuid)) — the client
	// re-fetches the group row with it directly
	OK(w, map[string]any{"groupId": store.ToDocID("g" + groupID)})
}

func trunc(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}

func unique(in []int) []int {
	seen := map[int]bool{}
	var out []int
	for _, v := range in {
		if !seen[v] {
			seen[v] = true
			out = append(out, v)
		}
	}
	return out
}

func itoa(v int) string { return strconv.Itoa(v) }
