package httpapi

// Members + locations: the sharing core. Ported 1:1 from members.js,
// locationCreateGroup.js, locationCreatePersonal.js, locationDelete.js.

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"strings"

	"app/store"
)

func str(m map[string]any, key string) string {
	v, _ := m[key].(string)
	return v
}

func num(m map[string]any, key string) float64 {
	v, _ := m[key].(float64)
	return v
}

// POST /members/create (MEMBER_CREATE)
func (s *Server) handleMemberCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	groupID := str(body, "groupId")
	if groupID == "" || str(body, "memberVerification") == "" || str(body, "memberSignedPublicKey") == "" ||
		str(body, "memberIdentityKey") == "" || str(body, "memberData") == "" || str(body, "serverIntegrity") == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing fields")
		return
	}
	userToAdd := str(body, "userToAddId")
	if userToAdd == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing userToAddId")
		return
	}

	// caller must own the group
	groups, err := s.Docs.List("groups", []store.Query{
		{Method: "equal", Attribute: "$id", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "limit", Values: []any{2}},
	})
	if err != nil || len(groups) == 0 {
		Fail(w, http.StatusForbidden, "forbidden", "Only the group owner can add members")
		return
	}
	if respondLimit(w, s.activePlan().MembersLimit,
		s.countRows("group_members", store.Query{Method: "equal", Attribute: "groupId", Values: []any{str(groups[0], "$id")}}),
		"members") {
		return
	}

	groupKeyVersion := num(body, "groupKeyVersion")
	if groupKeyVersion == 0 {
		groupKeyVersion = 1
	}
	memberKeyVersion := num(body, "userKeyVersion")

	// 1. member doc
	member := map[string]any{
		"ownerUserId":      userToAdd,
		"groupId":          groupID,
		"groupKeyVersion":  groupKeyVersion,
		"memberKeyVersion": memberKeyVersion,
		"verification":     body["memberVerification"],
		"resourceData":     body["memberData"],
		"paralinoId":       body["paralinoId"],
		"locationIds":      []any{},
		"imagePath":        nil,
	}
	if encoded, _ := body["memberImageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "groups", groupID, user.ID, encoded)
		if !ok {
			return
		}
		member["imagePath"] = path
	}
	var memberDoc map[string]any
	txErr := s.Docs.Transaction(func(tx *store.Tx) error {
		doc, err := tx.Create("group_members", store.NewID(), member)
		if err != nil {
			return err
		}
		memberDoc = doc
		// 2. group key re-encrypted for the invitee
		if keys, ok := body["groupKeys"].([]any); ok {
			for _, k := range keys {
				kk, ok := k.(map[string]any)
				if !ok || str(kk, "encryptedGroupKey") == "" {
					continue
				}
				kv := map[string]any{
					"groupId":           groupID,
					"memberUserId":      userToAdd,
					"ownerUserId":       user.ID,
					"groupKeyVersion":   kk["version"],
					"memberKeyVersion":  memberKeyVersion,
					"encryptedGroupKey": kk["encryptedGroupKey"],
				}
				keyVersion := int(num(kk, "version"))
				if _, err := tx.Create("group_keys", store.ToDocID("k"+trunc(groupID, 10)+trunc(userToAdd, 10)+"v"+itoa(keyVersion)), kv); err != nil && err != store.ErrDuplicate {
					return err
				}
			}
		}
		// 3. invitee's public key material
		mk := map[string]any{
			"groupId":                   groupID,
			"ownerUserId":               userToAdd,
			"memberKeyVersion":          memberKeyVersion,
			"signedMembershipPublicKey": body["memberSignedPublicKey"],
			"signedMemberKxPublicKey":   body["memberSignedPublicKey"],
			"ownerIdentityKey":          body["memberIdentityKey"],
		}
		if _, err := tx.Create("group_member_keys", store.ToDocID("mk"+trunc(groupID, 10)+trunc(userToAdd, 10)+"v"+itoa(int(memberKeyVersion))), mk); err != nil && err != store.ErrDuplicate {
			return err
		}
		// 4. settings doc — id == member doc id
		settings := map[string]any{
			"ownerUserId":                   userToAdd,
			"groupId":                       groupID,
			"memberIntegrity":               body["groupOwnerIntegrity"],
			"groupIntegrity":                body["groupOwnerIntegrity"],
			"memberIntegrityUserKeyVersion": memberKeyVersion,
			"groupIntegrityUserKeyVersion":  memberKeyVersion,
			"batteryAlertSettings":          nil,
		}
		if _, err := tx.Create("group_settings", doc["$id"].(string), settings); err != nil {
			return err
		}
		return nil
	})
	if txErr != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create member doc")
		return
	}

	OK(w, memberDoc)
}

// POST /groups/block (groupBlock) + memberBlock
func (s *Server) handleMemberUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	// only the member themselves or the group owner may update a member row
	canUpdate := func(memberID string) bool {
		doc, err := s.Docs.Get("group_members", memberID)
		if err != nil {
			return false
		}
		return str(doc, "ownerUserId") == user.ID || s.isGroupOwner(str(doc, "groupId"), user.ID)
	}
	// Batch form (MEMBER_UPDATE function): {data: [{memberId, groupKeyVersion, memberData}]}
	if rawList, isList := body["data"].([]any); isList {
		updated := 0
		for _, item := range rawList {
			entry, _ := item.(map[string]any)
			mid := str(entry, "memberId")
			if mid == "" || !canUpdate(mid) {
				continue
			}
			memberDoc, docErr := s.Docs.Get("group_members", mid)
			if docErr != nil {
				continue
			}
			oldImagePath := str(memberDoc, "imagePath")
			updates := map[string]any{}
			if v, ok := entry["memberData"].(string); ok {
				updates["resourceData"] = v
			}
			if v, ok := entry["groupKeyVersion"].(float64); ok {
				updates["groupKeyVersion"] = v
			}
			if encoded, _ := entry["memberImageData"].(string); strings.TrimSpace(encoded) != "" {
				path, ok := s.saveImageData(w, "groups", str(memberDoc, "groupId"), user.ID, encoded)
				if !ok {
					return
				}
				updates["imagePath"] = path
			} else if v, exists := entry["imagePath"]; exists {
				if imagePath, _ := v.(string); imagePath != "" {
					updates["imagePath"] = imagePath
				} else {
					updates["imagePath"] = nil
				}
			} else if _, exists := entry["memberImageData"]; exists {
				updates["imagePath"] = nil
			}
			if len(updates) == 0 {
				continue
			}
			if _, err := s.Docs.Update("group_members", mid, updates); err == nil {
				if newImagePath := imagePathFromUpdate(updates); oldImagePath != "" && oldImagePath != newImagePath {
					s.deleteStoragePath(oldImagePath, user.ID)
				}
				updated++
			}
		}
		OK(w, map[string]any{"updated": updated})
		return
	}
	memberID := str(body, "memberId")
	if memberID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing memberId")
		return
	}
	doc, err := s.Docs.Get("group_members", memberID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Member not found")
		return
	}
	if !canUpdate(memberID) {
		Fail(w, http.StatusForbidden, "forbidden", "Only the member or the group owner can update this member")
		return
	}
	oldImagePath := str(doc, "imagePath")
	updates := map[string]any{}
	if v, ok := body["resourceData"]; ok {
		updates["resourceData"] = v
	}
	if v, ok := body["verification"]; ok {
		updates["verification"] = v
	}
	if encoded, _ := body["imageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "groups", str(doc, "groupId"), user.ID, encoded)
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
	}
	doc, err = s.Docs.Update("group_members", memberID, updates)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update member")
		return
	}
	if newImagePath := imagePathFromUpdate(updates); oldImagePath != "" && oldImagePath != newImagePath {
		s.deleteStoragePath(oldImagePath, user.ID)
	}
	OK(w, doc)
}

// DELETE /members/delete (memberDelete)
func (s *Server) handleMemberDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	memberID := str(body, "memberId")
	groupID := str(body, "groupId")
	targetUserID := str(body, "userId")
	if memberID == "" && (groupID == "" || targetUserID == "") {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or userId")
		return
	}
	if memberID == "" {
		// Original memberDelete shape: {groupId, userId} — resolve the member doc.
		members, _ := s.Docs.List("group_members", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{targetUserID}},
			{Method: "limit", Values: []any{1}},
		})
		if len(members) == 0 {
			Fail(w, http.StatusNotFound, "not_found", "Member not found")
			return
		}
		memberID, _ = members[0]["$id"].(string)
	}
	doc, err := s.Docs.Get("group_members", memberID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Member not found")
		return
	}
	// the member themselves or the group owner
	if doc["ownerUserId"] != user.ID {
		groupID, _ := doc["groupId"].(string)
		groups, _ := s.Docs.List("groups", []store.Query{
			{Method: "equal", Attribute: "$id", Values: []any{groupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
			{Method: "limit", Values: []any{1}},
		})
		if len(groups) == 0 {
			Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
			return
		}
	}
	// cascade: everything the member owns or was granted in this group
	err = s.Docs.Transaction(func(tx *store.Tx) error {
		return removeGroupMemberRows(tx, str(doc, "groupId"), str(doc, "ownerUserId"), memberID)
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to remove member")
		return
	}
	s.audit("api.member.remove", memberID, str(doc, "groupId"))
	OK(w, map[string]any{})
}

// POST /location/group (locationCreateGroup)
func (s *Server) handleLocationCreateGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	groupID := str(body, "groupId")
	deviceID := str(body, "deviceId")
	groupKeyVersion := num(body, "groupKeyVersion")
	status := body["status"]
	if groupID == "" || deviceID == "" || groupKeyVersion == 0 {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing fields")
		return
	}

	// caller must be a member
	members, err := s.Docs.List("group_members", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "limit", Values: []any{2}},
	})
	if err != nil || len(members) == 0 {
		Fail(w, http.StatusNotFound, "not_found", "Caller is not a member of this group")
		return
	}

	// per-member device key version: latest + 1
	existing, _ := s.Docs.List("group_device_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "memberUserId", Values: []any{user.ID}},
		{Method: "limit", Values: []any{100}},
	})
	latest := 0.0
	for _, d := range existing {
		if v, ok := d["deviceKeyVersion"].(float64); ok && v > latest {
			latest = v
		}
	}
	deviceKeyVersion := latest + 1

	loc := map[string]any{
		"deviceId":         deviceID,
		"ownerUserId":      user.ID,
		"groupId":          groupID,
		"groupKeyVersion":  groupKeyVersion,
		"deviceKeyVersion": deviceKeyVersion,
		"deviceData":       body["deviceData"],
		"locationData":     body["locationData"],
		"locationHistory":  nil,
		"status":           status,
	}
	// Deterministic per (device, group, version). NOT the JS
	// toDocId("loc"+deviceId+version): ToDocID truncates at 36 chars, so
	// a 33-char deviceId loses both the version suffix and any group
	// distinction — the same device sharing to a second group collided
	// with its first group's location doc and silently never registered
	// in the new group. Hash keeps the ID collision-free at fixed length.
	sum := sha256.Sum256([]byte(deviceID + "|" + groupID + "|" + itoa(int(deviceKeyVersion))))
	docID := "loc" + hex.EncodeToString(sum[:])[:29]
	doc, err := s.Docs.Create("locations", docID, loc)
	if err != nil && err != store.ErrDuplicate {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create location doc")
		return
	}
	if err == store.ErrDuplicate {
		doc, _ = s.Docs.Get("locations", docID)
	}
	locationID, _ := doc["$id"].(string)

	// register on the member doc
	memberUpdates := map[string]any{}
	if len(members) > 0 {
		if ids, ok := members[0]["locationIds"].([]any); ok {
			memberUpdates["locationIds"] = append(ids, locationID)
		}
	}
	if len(members) > 0 {
		s.Docs.Update("group_members", members[0]["$id"].(string), memberUpdates)
	}

	// device keys: one per member sender key the client sends (body.keys) —
	// matches locationCreateGroup.js; the app reads these back to encrypt
	// location payloads
	keys, _ := body["keys"].([]any)
	if len(keys) == 0 {
		// fall back to a self key so the creator can always upload
		keys = []any{map[string]any{
			"userId":             user.ID,
			"memberKeyVersion":   num(body, "groupKeyVersion"),
			"encryptedSenderKey": body["encryptedSenderKey"],
		}}
	}
	for _, k := range keys {
		kk, ok := k.(map[string]any)
		if !ok {
			continue
		}
		kUserID := str(kk, "userId")
		encSender, _ := kk["encryptedSenderKey"].(string)
		if kUserID == "" || encSender == "" {
			continue
		}
		// dk ID must include the owner (same scheme as keys/location):
		// without it, two members distributing v1 keys to the same
		// recipient collide and the second copy is silently dropped.
		dkID := store.ToDocID("dk" + trunc(groupID, 8) + trunc(user.ID, 8) + trunc(kUserID, 8) + itoa(int(deviceKeyVersion)))
		_, _ = s.Docs.Create("group_device_keys", dkID, map[string]any{
			"groupId":            groupID,
			"memberUserId":       kUserID,
			"ownerUserId":        user.ID,
			"locationId":         locationID,
			"memberKeyVersion":   num(kk, "memberKeyVersion"),
			"deviceKeyVersion":   deviceKeyVersion,
			"encryptedSenderKey": encSender,
		})
		_ = pruneSupersededDeviceKeys(s.Docs, groupID, user.ID, kUserID, locationID, deviceKeyVersion, dkID)
	}

	OK(w, map[string]any{"locationId": locationID, "deviceKeyVersion": deviceKeyVersion})
}

// POST /location/personal (locationCreatePersonal)
func (s *Server) handleLocationCreatePersonal(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	deviceID := str(body, "deviceId")
	if deviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId")
		return
	}
	docID := store.ToDocID("ploc" + deviceID)
	// re-announcing an existing device is an update, not a new device
	if existing, err := s.Docs.Get("personal_locations", docID); err != nil || str(existing, "ownerUserId") != user.ID {
		if respondLimit(w, s.activePlan().PersonalDevicesLimit,
			s.countRows("personal_locations", store.Query{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}}),
			"personal devices") {
			return
		}
	}
	loc := map[string]any{
		"deviceId":         deviceID,
		"ownerUserId":      user.ID,
		"groupId":          "",
		"groupKeyVersion":  0,
		"deviceKeyVersion": 1,
		"deviceData":       body["deviceData"],
		"locationData":     body["locationData"],
		"locationHistory":  nil,
		"status":           body["status"],
	}
	doc, err := s.Docs.Create("personal_locations", docID, loc)
	if err != nil && err != store.ErrDuplicate {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create personal location")
		return
	}
	if err == store.ErrDuplicate {
		doc, _ = s.Docs.Get("personal_locations", docID)
	}
	OK(w, map[string]any{"locationId": doc["$id"]})
}

// DELETE /location/personal (locationDeletePersonal)
func (s *Server) handleLocationDeletePersonal(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	deviceID := str(body, "deviceId")
	if deviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId")
		return
	}
	docID := store.ToDocID("ploc" + deviceID)
	// only the row's owner may delete it; a mismatch is a silent no-op
	// (the handler has always succeeded idempotently)
	if doc, err := s.Docs.Get("personal_locations", docID); err == nil {
		if owner := str(doc, "ownerUserId"); owner != "" && owner != user.ID {
			OK(w, map[string]any{})
			return
		}
	}
	_ = s.Docs.Delete("personal_locations", docID)
	OK(w, map[string]any{})
}

// DELETE /location/group (locationDeleteGroup)
func (s *Server) handleLocationDeleteGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	memberID := str(body, "memberId")
	locationID := str(body, "locationId")
	if memberID == "" || locationID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing memberId or locationId")
		return
	}
	doc, err := s.Docs.Get("group_members", memberID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Member not found")
		return
	}
	if doc["ownerUserId"] != user.ID {
		groupID, _ := doc["groupId"].(string)
		groups, _ := s.Docs.List("groups", []store.Query{
			{Method: "equal", Attribute: "$id", Values: []any{groupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
			{Method: "limit", Values: []any{1}},
		})
		if len(groups) == 0 {
			Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
			return
		}
	}
	// the location must belong to the member's group — authorizing the
	// member doc alone would let a group owner delete any location row
	// in any group by pairing it with a member id they control
	locDoc, err := s.Docs.Get("locations", locationID)
	if err != nil {
		OK(w, map[string]any{})
		return
	}
	if str(locDoc, "groupId") != str(doc, "groupId") || str(locDoc, "groupId") == "" {
		OK(w, map[string]any{})
		return
	}
	_ = s.Docs.Delete("locations", locationID)
	// drop device keys tied to that location
	if keys, err := s.Docs.List("group_device_keys", []store.Query{
		{Method: "equal", Attribute: "locationId", Values: []any{locationID}},
	}); err == nil {
		for _, k := range keys {
			_ = s.Docs.Delete("group_device_keys", k["$id"].(string))
		}
	}
	OK(w, map[string]any{})
}

// POST /location-upload/locations (locationPatch — batch ingest)
func (s *Server) handleLocationPatch(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	// contract = locationUpload.js: batches of {locationId, locationData,
	// status, locationHistory, deviceKeyVersion} for both spaces
	var body struct {
		PersonalLocations []map[string]any `json:"personalLocations"`
		GroupLocations    []map[string]any `json:"groupLocations"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	patch := func(table string, entries []map[string]any) (updated []string, errors []map[string]any) {
		updated = []string{}
		errors = []map[string]any{}
		for _, entry := range entries {
			locationID := str(entry, "locationId")
			if locationID == "" {
				continue
			}
			data := map[string]any{}
			for _, k := range []string{"locationData", "status", "locationHistory"} {
				if v, ok := entry[k].(string); ok && v != "" {
					data[k] = v
				}
			}
			if v, ok := entry["deviceKeyVersion"].(float64); ok && v == float64(int(v)) {
				data["deviceKeyVersion"] = v
			}
			// only the location's owner device may patch it; anything else
			// reports the same per-entry failure shape as a failed update
			// (the client then falls back to the TablesDB path, which
			// enforces the same ownership rule)
			existing, getErr := s.Docs.Get(table, locationID)
			if getErr != nil || !s.ownsLocationRow(table, user.ID, existing) {
				errors = append(errors, map[string]any{
					"locationId": locationID, "key": "update_failed",
					"fallbackToTable": true,
				})
				continue
			}
			if _, err := s.Docs.Update(table, locationID, data); err != nil {
				errors = append(errors, map[string]any{
					"locationId": locationID, "key": "update_failed",
					"fallbackToTable": true,
				})
				continue
			}
			updated = append(updated, locationID)
		}
		return updated, errors
	}
	pu, perr := patch("personal_locations", body.PersonalLocations)
	gu, gerr := patch("locations", body.GroupLocations)
	OK(w, map[string]any{
		"personalResult": map[string]any{"updatedIds": pu, "errors": perr},
		"groupResult":    map[string]any{"updatedIds": gu, "errors": gerr},
		"refreshConfig":  false,
	})
}

var _ = strings.TrimSpace
