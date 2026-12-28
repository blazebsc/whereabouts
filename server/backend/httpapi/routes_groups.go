package httpapi

// Group lifecycle: update, delete (full cascade), block. Ported from
// groupLifecycle.js + userDevices.js + account.js.

import (
	"encoding/json"
	"net/http"
	"strings"

	"app/store"
)

// PATCH /group (groupUpdate)
func (s *Server) handleGroupUpdate(w http.ResponseWriter, r *http.Request) {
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
	existing, found := s.groupDoc(groupID)
	if !found {
		Fail(w, http.StatusNotFound, "not_found", "Group not found")
		return
	}
	if str(existing, "ownerUserId") != user.ID {
		Fail(w, http.StatusForbidden, "forbidden", "Only the group owner can update the group")
		return
	}
	oldImagePath := str(existing, "imagePath")
	updates := map[string]any{
		"resourceData": body["groupData"],
	}
	if encoded, _ := body["groupImageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "groups", str(existing, "$id"), user.ID, encoded)
		if !ok {
			return
		}
		updates["imagePath"] = path
	} else if v, exists := body["imagePath"]; exists {
		if imagePath, _ := v.(string); imagePath != "" {
			updates["imagePath"] = imagePath
		} else {
			updates["imagePath"] = nil
		}
	} else if _, exists := body["groupImageData"]; exists {
		updates["imagePath"] = nil
	}
	doc, err := s.Docs.Update("groups", str(existing, "$id"), updates)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update group")
		return
	}
	if newImagePath := imagePathFromUpdate(updates); oldImagePath != "" && oldImagePath != newImagePath {
		s.deleteStoragePath(oldImagePath, user.ID)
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
	s.audit("api.group.delete", str(doc, "$id"), "")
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
// The client sends the old login key (oldPassword; legacy field password)
// plus the re-derived login key for the new identity (newPassword). Both are
// verified/applied here; other sessions are revoked unless keepSessions.
func (s *Server) handleAccountChangeEmail(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	var body struct {
		Email        string  `json:"email"`
		OldPassword  *string `json:"oldPassword"`
		Password     *string `json:"password"`
		NewPassword  *string `json:"newPassword"`
		KeepSessions bool    `json:"keepSessions"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || !strings.Contains(body.Email, "@") {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing or invalid email")
		return
	}
	oldPw := ""
	if body.OldPassword != nil {
		oldPw = *body.OldPassword
	} else if body.Password != nil {
		oldPw = *body.Password
	}
	var currentHash string
	if err := s.DB.QueryRow(`SELECT "passwordHash" FROM "users" WHERE "$id" = ?`, userID).Scan(&currentHash); err != nil {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return
	}
	// changing the login identity requires proving the current credential
	if oldPw == "" || !VerifyLoginKey(currentHash, oldPw) {
		Fail(w, http.StatusUnauthorized, "invalid_credentials", "Invalid current password")
		return
	}
	var otherID string
	if err := s.DB.QueryRow(`SELECT "$id" FROM "users" WHERE "email" = ? AND "$id" != ?`, body.Email, userID).Scan(&otherID); err == nil {
		Fail(w, http.StatusConflict, "user_already_exists", "Account already exists")
		return
	}
	if body.NewPassword != nil && *body.NewPassword != "" {
		newHash := HashLoginKey(*body.NewPassword)
		if _, err := s.DB.Exec(`UPDATE "users" SET "email" = ?, "passwordHash" = ?, "passwordUpdate" = ? WHERE "$id" = ?`,
			body.Email, newHash, nowUTC(), userID); err != nil {
			Fail(w, http.StatusInternalServerError, "general_error", "Failed to update email")
			return
		}
	} else {
		if _, err := s.DB.Exec(`UPDATE "users" SET "email" = ? WHERE "$id" = ?`, body.Email, userID); err != nil {
			Fail(w, http.StatusInternalServerError, "general_error", "Failed to update email")
			return
		}
	}
	_, _ = s.DB.Exec(`UPDATE "sessions" SET "email" = ? WHERE "userId" = ?`, body.Email, userID)
	if !body.KeepSessions {
		current, _ := s.resolveSession(r)
		s.Sessions.RevokeOthers(userID, current)
	}
	s.audit("api.account.email", userID, body.Email)
	var name, prefs string
	_ = s.DB.QueryRow(`SELECT "name", "prefs" FROM "users" WHERE "$id" = ?`, userID).Scan(&name, &prefs)
	OK(w, s.userJSON(userID, body.Email, name, prefs))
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
	// new keys invalidate every other logged-in device's session
	if current, ok := s.resolveSession(r); ok {
		s.Sessions.RevokeOthers(user.ID, current)
	} else {
		s.Sessions.RevokeAll(user.ID)
	}
	s.audit("api.account.reset", user.ID, "")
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
	s.audit("api.account.delete", user.ID, "")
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
	s.audit("api.device.delete", body.DeviceID, "")
	OK(w, map[string]any{})
}
