package httpapi

// Group lifecycle: update, delete (full cascade), block. Ported from
// groupLifecycle.js + userDevices.js + account.js.

import (
	"encoding/json"
	"net/http"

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
	doc, err := s.Docs.Update("groups", store.ToDocID("g"+groupID), map[string]any{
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
	if _, err := s.Docs.Get("groups", store.ToDocID("g"+groupID)); err != nil {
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
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Email == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing email")
		return
	}
	if _, err := s.DB.Exec(`UPDATE "users" SET "email" = ? WHERE "$id" = ?`, body.Email, userID); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update email")
		return
	}
	OK(w, map[string]any{})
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

// POST /user/reset (accountReset) — wipe account data, keep the account
func (s *Server) handleAccountReset(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	// wipe user-key material so the next login generates fresh keys
	_, _ = s.DB.Exec(`DELETE FROM "user_keys" WHERE "ownerUserId" = ?`, userID)
	OK(w, map[string]any{})
}
