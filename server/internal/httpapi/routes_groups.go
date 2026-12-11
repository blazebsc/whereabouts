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

// DELETE /group (groupDelete) — full cascade wipe (owner only)
func (s *Server) handleGroupDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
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
	doc, docErr := s.Docs.Get("groups", store.ToDocID("g"+groupID))
	if docErr != nil {
		doc, docErr = s.Docs.Get("groups", groupID)
	}
	if docErr != nil {
		Fail(w, http.StatusNotFound, "not_found", "Group not found")
		return
	}
	if str(doc, "ownerUserId") != user.ID {
		Fail(w, http.StatusForbidden, "forbidden", "Only the group owner can delete the group")
		return
	}
	deleted, err := store.DeleteGroupCascade(s.DB, str(doc, "$id"))
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to delete group")
		return
	}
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
	if _, err := store.DeleteUserCascade(s.DB, user.ID); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to delete account")
		return
	}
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
