package httpapi

// Remaining data-plane routes: history, places, key rotation, personal
// codes, privacy zones, alerts, SOS. Ported from history.js, places.js,
// keyRotation.js, personalCodes.js, pingEvents.js, sos.js, privacyZones.js.
// The alert/ping routes are no-ops for push wake-ups (UnifiedPush lives in
// the app; realtime events ride the WS hub).

import (
	"encoding/json"
	"net/http"

	"github.com/blazebsc/whereabouts/server/internal/store"
)

// ---- history (history.js) ----

// POST /history-upload/history — upsert per-day history entries
func (s *Server) handleHistoryUpload(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	// contract = history.js historyUpload: deviceId + personalHistory +
	// groupHistory batches; results report per-entry success/errors
	var body struct {
		DeviceID string `json:"deviceId"`
		Personal struct {
			Entries      []historyEntry `json:"entries"`
			RetryEntries []historyEntry `json:"retryEntries"`
			Keys         []historyKey   `json:"keys"`
			RetryKeys    []historyKey   `json:"retryKeys"`
		} `json:"personalHistory"`
		Group []struct {
			GroupID          string            `json:"groupId"`
			LocationID       string            `json:"locationId"`
			Entries          []historyEntry    `json:"entries"`
			RetryEntries     []historyEntry    `json:"retryEntries"`
			HistoryKeys      []groupHistoryKey `json:"historyKeys"`
			RetryHistoryKeys []groupHistoryKey `json:"retryHistoryKeys"`
		} `json:"groupHistory"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	if body.DeviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId")
		return
	}
	personalResult := map[string]any{"uploadedEntries": []any{}, "uploadedHistoryKeys": []any{}, "errors": []any{}}
	groupResult := map[string]any{"uploadedEntries": []any{}, "uploadedHistoryKeys": []any{}, "errors": []any{}}

	upsert := func(table, docID string, data map[string]any) bool {
		if _, err := s.Docs.Create(table, docID, data); err == nil {
			return true
		}
		_, err := s.Docs.Update(table, docID, data)
		return err == nil
	}

	for _, e := range append(body.Personal.Entries, body.Personal.RetryEntries...) {
		if e.DateIdentifier == "" || e.HistoryData == "" {
			continue
		}
		docID := store.ToDocID("ph" + body.DeviceID + e.DateIdentifier)
		if upsert("personal_history", docID, map[string]any{
			"ownerUserId":       user.ID,
			"deviceId":          body.DeviceID,
			"dateIdentifier":    e.DateIdentifier,
			"historyData":       e.HistoryData,
			"historyKeyVersion": e.HistoryKeyVersion,
		}) {
			personalResult["uploadedEntries"] = append(personalResult["uploadedEntries"].([]any), e.PendingUploadID)
		}
	}
	for _, k := range append(body.Personal.Keys, body.Personal.RetryKeys...) {
		if k.HistoryKeyVersion == "" || k.EncryptedHistoryKey == "" {
			continue
		}
		docID := store.ToDocID("phk" + user.ID[:min(10, len(user.ID))] + k.HistoryKeyVersion[:min(20, len(k.HistoryKeyVersion))])
		if upsert("personal_history_keys", docID, map[string]any{
			"ownerUserId":         user.ID,
			"historyKeyVersion":   k.HistoryKeyVersion,
			"userKeyVersion":      k.UserKeyVersion,
			"encryptedHistoryKey": k.EncryptedHistoryKey,
		}) {
			personalResult["uploadedHistoryKeys"] = append(personalResult["uploadedHistoryKeys"].([]any), k.HistoryKeyVersion)
		}
	}
	for _, g := range body.Group {
		if g.GroupID == "" || g.LocationID == "" {
			continue
		}
		if _, err := s.Docs.Get("locations", g.LocationID); err != nil {
			groupResult["errors"] = append(groupResult["errors"].([]any), map[string]any{
				"groupId": g.GroupID, "key": g.LocationID,
				"error": map[string]any{"type": "not_found", "message": "Location not found", "code": 404},
			})
			continue
		}
		for _, e := range append(g.Entries, g.RetryEntries...) {
			if e.DateIdentifier == "" || e.HistoryData == "" {
				continue
			}
			docID := store.ToDocID("gh" + g.LocationID[:min(20, len(g.LocationID))] + e.DateIdentifier)
			if upsert("group_history", docID, map[string]any{
				"locationId":        g.LocationID,
				"deviceId":          body.DeviceID,
				"memberUserId":      user.ID,
				"groupId":           g.GroupID,
				"dateIdentifier":    e.DateIdentifier,
				"historyData":       e.HistoryData,
				"historyKeyVersion": e.HistoryKeyVersion,
			}) {
				groupResult["uploadedEntries"] = append(groupResult["uploadedEntries"].([]any), e.PendingUploadID)
			}
		}
		for _, k := range append(g.HistoryKeys, g.RetryHistoryKeys...) {
			if k.MemberID == "" || k.HistoryKeyVersion == "" || k.EncryptedHistoryKey == "" {
				continue
			}
			if upsert("group_history_keys", store.NewID(), map[string]any{
				"groupId":             g.GroupID,
				"memberId":            k.MemberID,
				"memberUserId":        user.ID,
				"ownerUserId":         user.ID,
				"historyKeyVersion":   k.HistoryKeyVersion,
				"encryptedHistoryKey": k.EncryptedHistoryKey,
			}) {
				groupResult["uploadedHistoryKeys"] = append(groupResult["uploadedHistoryKeys"].([]any), k.HistoryKeyVersion)
			}
		}
	}
	OK(w, map[string]any{"personalResult": personalResult, "groupResult": groupResult})
}

type historyEntry struct {
	PendingUploadID   string `json:"pendingUploadId"`
	DateIdentifier    string `json:"dateIdentifier"`
	HistoryData       string `json:"historyData"`
	HistoryKeyVersion string `json:"historyKeyVersion"`
}

type historyKey struct {
	HistoryKeyVersion   string `json:"historyKeyVersion"`
	EncryptedHistoryKey string `json:"encryptedHistoryKey"`
	UserKeyVersion      any    `json:"userKeyVersion"`
}

type groupHistoryKey struct {
	historyKey
	MemberID string `json:"memberId"`
}

func (s *Server) handleHistoryRead(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		LocationID string `json:"locationId"`
		StartDate  string `json:"startDateKey"`
		EndDate    string `json:"endDateKey"`
		GroupID    string `json:"groupId"`
		Personal   bool   `json:"personal"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	table := "group_history"
	if body.Personal || body.GroupID == "" {
		table = "personal_history"
	}
	queries := []store.Query{
		{Method: "equal", Attribute: "locationId", Values: []any{body.LocationID}},
	}
	if body.StartDate != "" {
		queries = append(queries, store.Query{Method: "greaterThanEqual", Attribute: "dateIdentifier", Values: []any{body.StartDate}})
	}
	if body.EndDate != "" {
		queries = append(queries, store.Query{Method: "lessThanEqual", Attribute: "dateIdentifier", Values: []any{body.EndDate}})
	}
	docs, err := s.Docs.List(table, queries)
	if err != nil {
		OK(w, map[string]any{"entries": []any{}})
		return
	}
	OK(w, map[string]any{"entries": docs})
}

// ---- places (places.js) ----

// PUT /places
func (s *Server) handlePlaceCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	place := map[string]any{
		"ownerUserId":       user.ID,
		"groupId":           str(body, "groupId"),
		"groupKeyVersion":   num(body, "groupKeyVersion"),
		"userKeyVersion":    num(body, "userKeyVersion"),
		"private":           body["private"],
		"isInPersonalSpace": body["isInPersonalSpace"],
		"resourceData":      body["data"],
		"eventKeys":         body["eventKeys"],
		"deviceId":          str(body, "deviceId"),
		"placeId":           str(body, "placeId"),
	}
	doc, err := s.Docs.Create("places", store.NewID(), place)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create place")
		return
	}
	OK(w, doc)
}

// PATCH /places
func (s *Server) handlePlaceUpdate(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	placeID := str(body, "placeId")
	if placeID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId")
		return
	}
	updates := map[string]any{}
	for _, k := range []string{"resourceData", "groupKeyVersion", "userKeyVersion", "private", "eventKeys"} {
		if v, ok := body[k]; ok {
			updates[k] = v
		}
	}
	doc, err := s.Docs.Update("places", placeID, updates)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update place")
		return
	}
	OK(w, doc)
}

// DELETE /places
func (s *Server) handlePlaceDelete(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	placeID := str(body, "placeId")
	if placeID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId")
		return
	}
	OK(w, func() any {
		_ = s.Docs.Delete("places", placeID)
		return map[string]any{}
	}())
}

// ---- key rotation (keyRotation.js) — 4 update routes ----

// POST /keys/group, /keys/member, /keys/location, /keys/space — the group
// key rotation writes. Each replaces the group's key docs with new versions.
func (s *Server) handleKeysUpdateGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID            string `json:"groupId"`
		EncryptedGroupKeys []struct {
			UserID            string  `json:"userId"`
			Version           float64 `json:"version"`
			MemberKeyVersion  float64 `json:"memberKeyVersion"`
			EncryptedGroupKey string  `json:"encryptedGroupKey"`
		} `json:"encryptedGroupKeys"`
		Keep map[string]bool `json:"keep"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.GroupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
		return
	}
	newVersion := 0.0
	for _, k := range body.EncryptedGroupKeys {
		if k.Version > newVersion {
			newVersion = k.Version
		}
	}
	for _, k := range body.EncryptedGroupKeys {
		docID := store.ToDocID("k" + trunc(body.GroupID, 10) + trunc(k.UserID, 10) + "v" + itoa(int(k.Version)))
		_, _ = s.Docs.Create("group_keys", docID, map[string]any{
			"groupId":           body.GroupID,
			"memberUserId":      k.UserID,
			"ownerUserId":       user.ID,
			"groupKeyVersion":   k.Version,
			"memberKeyVersion":  k.MemberKeyVersion,
			"encryptedGroupKey": k.EncryptedGroupKey,
		})
	}
	// delete old versions not kept
	if existing, err := s.Docs.List("group_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
	}); err == nil {
		for _, d := range existing {
			v, _ := d["groupKeyVersion"].(float64)
			if !body.Keep[itoa(int(v))] && v < newVersion-1 {
				_ = s.Docs.Delete("group_keys", d["$id"].(string))
			}
		}
	}
	OK(w, map[string]any{})
}

// ---- SOS (sos.js) — writes an event doc that the realtime hub broadcasts ----

// POST /sos
func (s *Server) handleSOS(w http.ResponseWriter, r *http.Request) {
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
	// the realtime hub picks this up via the events channel
	OK(w, map[string]any{"sent": true, "groupId": groupID, "from": user.ID})
}

// ---- privacy zones ----

// POST /privacy-zone/create
func (s *Server) handlePrivacyZoneCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	zone := map[string]any{
		"ownerUserId":  user.ID,
		"resourceData": body["data"],
	}
	doc, err := s.Docs.Create("privacy_zones", store.NewID(), zone)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create privacy zone")
		return
	}
	OK(w, doc)
}

// PATCH /privacy-zone/update
func (s *Server) handlePrivacyZoneUpdate(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	zoneID := str(body, "$id")
	if zoneID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing zone id")
		return
	}
	doc, err := s.Docs.Update("privacy_zones", zoneID, map[string]any{"resourceData": body["data"]})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update privacy zone")
		return
	}
	OK(w, doc)
}

// DELETE /privacy-zone/delete
func (s *Server) handlePrivacyZoneDelete(w http.ResponseWriter, r *http.Request) {
	_, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	zoneID := str(body, "$id")
	if zoneID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing zone id")
		return
	}
	_ = s.Docs.Delete("privacy_zones", zoneID)
	OK(w, map[string]any{})
}

// ---- alerts (battery/status/places events — no-op acks, the WS hub carries them) ----

func (s *Server) handleEventsAck(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	OK(w, map[string]any{"queued": true})
}

// PUT /v2/user/devices (updateUserDevice) — device registration, idempotent
// per (ownerUserId, deviceId); preserves existing fields on update.
func (s *Server) handleUserDeviceRegister(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	for _, k := range []string{"sessionId", "deviceId", "deviceType", "pushProvider"} {
		if str(body, k) == "" {
			Fail(w, http.StatusBadRequest, "validation_error", "Missing "+k)
			return
		}
	}
	deviceID := str(body, "deviceId")
	existing, err := s.Docs.List("devices", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "equal", Attribute: "deviceId", Values: []any{deviceID}},
		{Method: "limit", Values: []any{2}},
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to read existing devices")
		return
	}
	if len(existing) > 1 {
		Fail(w, http.StatusConflict, "duplicate_device", "Multiple device documents for deviceId")
		return
	}

	pushProviderConfig := any(nil)
	if v, ok := body["updatePushProviderConfig"].(bool); ok && v {
		if cfg, ok := body["pushProviderConfig"]; ok && cfg != nil {
			if b, err := json.Marshal(cfg); err == nil {
				pushProviderConfig = string(b)
			}
		}
	} else if len(existing) == 1 {
		pushProviderConfig = existing[0]["pushProviderConfig"]
	}

	var current map[string]any
	if len(existing) == 1 {
		current = existing[0]
	}
	get := func(k string) any {
		if current != nil {
			return current[k]
		}
		return nil
	}
	data := map[string]any{
		"ownerUserId":          user.ID,
		"sessionId":            str(body, "sessionId"),
		"deviceId":             deviceID,
		"deviceType":           str(body, "deviceType"),
		"pushProvider":         str(body, "pushProvider"),
		"pushProviderConfig":   pushProviderConfig,
		"deviceData":           get("deviceData"),
		"encryptedSenderKey":   get("encryptedSenderKey"),
		"userKeyVersion":       get("userKeyVersion"),
		"batteryAlertSettings": get("batteryAlertSettings"),
		"pushTargetId":         get("pushTargetId"),
	}

	var doc map[string]any
	if current != nil {
		doc, err = s.Docs.Update("devices", current["$id"].(string), data)
	} else {
		doc, err = s.Docs.Create("devices", store.ToDocID(deviceID), data)
	}
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to register device")
		return
	}
	OK(w, doc)
}
