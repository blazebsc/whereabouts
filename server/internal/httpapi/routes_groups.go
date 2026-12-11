package httpapi

// Group lifecycle: update, delete (full cascade), block. Ported from
// groupLifecycle.js + userDevices.js + account.js.

import (
	"encoding/json"
	"net/http"
	"strings"

	"github.com/blazebsc/whereabouts/server/internal/store"
)

// PATCH /group (groupUpdate)
func (s *Server) handleGroupUpdate(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	groupID := str(body, "groupId")
	if groupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
		return
	}
	// the client addresses the group by its doc id (JS groupUpdate)
	doc, err := s.Docs.Update("groups", groupID, map[string]any{
		"resourceData": body["groupData"],
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update group")
		return
	}
	OK(w, doc)
}

// DELETE /group (groupDelete) — full cascade wipe
func (s *Server) handleGroupDelete(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	groupID := str(body, "groupId")
	if groupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
		return
	}
	_, docErr := s.Docs.Get("groups", store.ToDocID("g"+groupID))
	if docErr != nil {
		_, docErr = s.Docs.Get("groups", groupID)
	}
	if docErr != nil {
		Fail(w, http.StatusNotFound, "not_found", "Group not found")
		return
	}
	deleted := 0
	for _, col := range []string{
		"group_members", "group_settings", "group_keys", "group_member_keys",
		"group_device_keys", "group_history", "group_history_keys",
		"locations", "places", "places_settings", "privacy_zones",
	} {
		docs, err := s.Docs.List(col, []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		})
		if err != nil {
			continue
		}
		for _, d := range docs {
			_ = s.Docs.Delete(col, d["$id"].(string))
			deleted++
		}
	}
	_ = s.Docs.Delete("groups", store.ToDocID("g"+groupID))
	OK(w, map[string]any{"deleted": deleted})
}

// POST /group/block (groupBlock) — archive the group into the blocklist
func (s *Server) handleGroupBlock(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	groupID := str(body, "groupId")
	groupData := str(body, "groupData")
	if groupID == "" || groupData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or groupData")
		return
	}
	userKeyVersion, _ := body["userKeyVersion"].(float64)
	_, _ = s.Docs.Create("blocked", store.NewID(), map[string]any{
		"ownerUserId":    user.ID,
		"resourceId":     groupID,
		"resourceType":   "group",
		"data":           groupData,
		"userKeyVersion": userKeyVersion,
	})
	OK(w, map[string]any{})
}

// PATCH /user/email (accountChangeEmail)
func (s *Server) handleAccountChangeEmail(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	var body struct {
		Email string `json:"email"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || !strings.Contains(body.Email, "@") {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing or invalid email")
		return
	}
	if _, err := s.DB.Exec(`UPDATE "users" SET "email" = ? WHERE "$id" = ?`, body.Email, userID); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update email")
		return
	}
	var name, prefs string
	_ = s.DB.QueryRow(`SELECT "name", "prefs" FROM "users" WHERE "$id" = ?`, userID).Scan(&name, &prefs)
	OK(w, userJSON(userID, body.Email, name, prefs))
}

// PUT /v2/user/devices (updateUserDevice)
func (s *Server) handleUserDeviceUpdate(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	deviceID := str(body, "deviceId")
	name := str(body, "name")
	if deviceID == "" || name == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId or name")
		return
	}
	_, err := s.Docs.Update("devices", store.ToDocID(deviceID), map[string]any{"name": name})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update device")
		return
	}
	OK(w, map[string]any{})
}

// POST /user/reset (accountReset.js) — persists next-version keys, removes old
func (s *Server) handleAccountReset(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)

	existing, _ := s.Docs.List("user_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "orderDesc", Attribute: "userKeyVersion"},
		{Method: "limit", Values: []any{100}},
	})
	nextVersion := 0.0
	if len(existing) > 0 {
		if v, ok := existing[0]["userKeyVersion"].(float64); ok {
			nextVersion = v + 1
		}
	}

	if enc, ok := body["encryptedSymmetricKey"].(string); ok && enc != "" {
		data := map[string]any{
			"ownerUserId":           user.ID,
			"encryptedSymmetricKey": enc,
			"encryptedPrivateKey":   body["encryptedPrivateKey"],
			"encryptedPublicKey":    body["encryptedPublicKey"],
			"publicKey":             body["publicKey"],
			"oldMasterKeys":         nil,
			"loginSalt":             firstNonEmpty(str(body, "loginSalt"), ""),
			"dataSalt":              body["dataSalt"],
			"loginAlg":              body["loginAlg"],
			"dataAlg":               str(body, "dataAlg"),
			"schemeVersion":         firstNonEmpty(str(body, "schemeVersion"), "2.0"),
			"userKeyVersion":        nextVersion,
		}
		if la, ok := body["loginAlg"].(map[string]any); ok {
			if b, err := json.Marshal(la); err == nil {
				data["loginAlg"] = string(b)
			}
		}
		docID := store.ToDocID("k" + user.ID + itoa(int(nextVersion)))
		if _, err := s.Docs.Create("user_keys", docID, data); err != nil && err != store.ErrDuplicate {
			OK(w, map[string]any{}) // non-fatal: recovery continues client-side
			return
		}
	}
	for _, doc := range existing {
		_ = s.Docs.Delete("user_keys", doc["$id"].(string))
	}
	OK(w, map[string]any{})
}

// DELETE /user (account.js accountDelete) — cascade wipe + account removal
func (s *Server) handleAccountDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	owned := [][2]string{
		{"group_members", "ownerUserId"}, {"group_settings", "ownerUserId"},
		{"group_keys", "memberUserId"}, {"group_member_keys", "ownerUserId"},
		{"personal_group_keys", "ownerUserId"}, {"personal_locations", "ownerUserId"},
		{"personal_history", "ownerUserId"}, {"personal_history_keys", "ownerUserId"},
		{"personal_ids", "ownerUserId"}, {"personal_id_keys", "ownerUserId"},
		{"blocked", "ownerUserId"}, {"places", "ownerUserId"},
		{"places_settings", "ownerUserId"}, {"privacy_zones", "ownerUserId"},
		{"devices", "ownerUserId"}, {"user_keys", "ownerUserId"},
	}
	wiped := int64(0)
	for _, spec := range owned {
		docs, err := s.Docs.List(spec[0], []store.Query{
			{Method: "equal", Attribute: spec[1], Values: []any{user.ID}},
		})
		if err != nil {
			continue
		}
		for _, d := range docs {
			_ = s.Docs.Delete(spec[0], d["$id"].(string))
			wiped++
		}
	}
	for _, col := range []string{"locations", "group_history"} {
		docs, err := s.Docs.List(col, []store.Query{
			{Method: "equal", Attribute: "memberUserId", Values: []any{user.ID}},
		})
		if err != nil {
			continue
		}
		for _, d := range docs {
			_ = s.Docs.Delete(col, d["$id"].(string))
			wiped++
		}
	}
	_, _ = s.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, user.ID)
	_, _ = s.DB.Exec(`DELETE FROM users WHERE "$id" = ?`, user.ID)
	OK(w, map[string]any{})
}

// DELETE /user/devices (account.js userDeviceDelete)
func (s *Server) handleUserDeviceDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		DeviceID string `json:"deviceId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.DeviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId")
		return
	}
	docs, _ := s.Docs.List("devices", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "equal", Attribute: "deviceId", Values: []any{body.DeviceID}},
		{Method: "limit", Values: []any{2}},
	})
	for _, d := range docs {
		_ = s.Docs.Delete("devices", d["$id"].(string))
	}
	OK(w, map[string]any{})
}
