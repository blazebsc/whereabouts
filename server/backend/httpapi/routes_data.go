package httpapi

// Data-plane routes ported to the exact JS contract (history.js, alerts,
// keyRotation.js, privacyZones.js, groupLifecycle.js memberBlock).

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"

	"app/store"
)

// ---------- history (history.js) ----------

type historyEntry struct {
	PendingUploadID   string `json:"pendingUploadId"`
	DateIdentifier    string `json:"dateIdentifier"`
	HistoryData       string `json:"historyData"`
	HistoryKeyVersion string `json:"historyKeyVersion"`
}

type historyKeyIn struct {
	HistoryKeyVersion   string `json:"historyKeyVersion"`
	EncryptedHistoryKey string `json:"encryptedHistoryKey"`
	UserKeyVersion      any    `json:"userKeyVersion"`
	MemberKeyVersion    any    `json:"memberKeyVersion"`
	MemberID            string `json:"memberId"`
}

// POST /history-upload/history
func (s *Server) handleHistoryUpload(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		DeviceID string `json:"deviceId"`
		Personal struct {
			Entries      []historyEntry `json:"entries"`
			RetryEntries []historyEntry `json:"retryEntries"`
			Keys         []historyKeyIn `json:"keys"`
			RetryKeys    []historyKeyIn `json:"retryKeys"`
		} `json:"personalHistory"`
		Group []struct {
			GroupID          string         `json:"groupId"`
			LocationID       string         `json:"locationId"`
			Entries          []historyEntry `json:"entries"`
			RetryEntries     []historyEntry `json:"retryEntries"`
			HistoryKeys      []historyKeyIn `json:"historyKeys"`
			RetryHistoryKeys []historyKeyIn `json:"retryHistoryKeys"`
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
	plan := s.activePlan()
	// plan retention: entries older than the plan's history window are dropped
	historyCutoff := func(days int64) string {
		if days < 0 {
			return ""
		}
		return time.Now().UTC().AddDate(0, 0, -int(days)).Format("2006-01-02")
	}
	personalCutoff := historyCutoff(plan.PersonalHistoryDaysLimit)
	groupCutoff := historyCutoff(plan.HistoryDaysLimit)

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
		if personalCutoff != "" && e.DateIdentifier < personalCutoff {
			continue
		}
		// hash scoped to owner+device+date: ToDocID caps at 36 chars, so the
		// old "ph"+deviceId+date dropped the date entirely (a 43-char
		// deviceId left no room) and every day overwrote the same row
		sum := sha256.Sum256([]byte(user.ID + "|" + body.DeviceID + "|" + e.DateIdentifier))
		docID := "ph" + hex.EncodeToString(sum[:])[:30]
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
		if !s.isGroupMember(g.GroupID, user.ID) {
			groupResult["errors"] = append(groupResult["errors"].([]any), map[string]any{
				"groupId": g.GroupID, "key": g.LocationID,
				"error": map[string]any{"type": "forbidden", "message": "Caller is not a member of this group", "code": 403},
			})
			continue
		}
		loc, locErr := s.Docs.Get("locations", g.LocationID)
		if locErr != nil || str(loc, "groupId") != g.GroupID {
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
			if groupCutoff != "" && e.DateIdentifier < groupCutoff {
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
			// deterministic id: retries re-upload the same key instead of
			// appending duplicate rows on every attempt
			sum := sha256.Sum256([]byte(g.GroupID + "|" + k.MemberID + "|" + k.HistoryKeyVersion))
			keyDocID := "ghk" + hex.EncodeToString(sum[:])[:30]
			if upsert("group_history_keys", keyDocID, map[string]any{
				"groupId":             g.GroupID,
				"memberId":            k.MemberID,
				"memberUserId":        user.ID,
				"ownerUserId":         user.ID,
				"historyKeyVersion":   k.HistoryKeyVersion,
				"memberKeyVersion":    k.MemberKeyVersion,
				"encryptedHistoryKey": k.EncryptedHistoryKey,
			}) {
				groupResult["uploadedHistoryKeys"] = append(groupResult["uploadedHistoryKeys"].([]any),
					map[string]any{"groupId": g.GroupID, "memberId": k.MemberID, "historyKeyVersion": k.HistoryKeyVersion})
			}
		}
	}
	OK(w, map[string]any{"personalHistoryResult": personalResult, "groupHistoryResult": groupResult})
}

// POST /history/group/read
func (s *Server) handleHistoryReadGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID  string   `json:"groupId"`
		DateKeys []string `json:"dateKeys"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.GroupID == "" || body.DateKeys == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or dateKeys")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	vals := make([]any, len(body.DateKeys))
	for i, d := range body.DateKeys {
		vals[i] = d
	}
	entries, err := s.Docs.List("group_history", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
		{Method: "equal", Attribute: "dateIdentifier", Values: vals},
	})
	if err != nil || entries == nil {
		entries = []map[string]any{}
	}
	keys, _ := s.Docs.List("group_history_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
	})
	if keys == nil {
		keys = []map[string]any{}
	}
	OK(w, map[string]any{
		"entries": entries,
		"keys":    keys,
	})
}

// POST /history/personal/read
func (s *Server) handleHistoryReadPersonal(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		DateKeys []string `json:"dateKeys"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.DateKeys == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing dateKeys")
		return
	}
	vals := make([]any, len(body.DateKeys))
	for i, d := range body.DateKeys {
		vals[i] = d
	}
	entries, err := s.Docs.List("personal_history", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "equal", Attribute: "dateIdentifier", Values: vals},
	})
	if err != nil || entries == nil {
		entries = []map[string]any{}
	}
	keys, _ := s.Docs.List("personal_history_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
	})
	if keys == nil {
		keys = []map[string]any{}
	}
	OK(w, map[string]any{
		"entries": entries,
		"keys":    keys,
	})
}

// PATCH /history/group
func (s *Server) handleHistoryUpdateGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Entries []struct {
			ID                string `json:"id"`
			HistoryData       string `json:"historyData"`
			HistoryKeyVersion string `json:"historyKeyVersion"`
		} `json:"entries"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	updated := 0
	for _, e := range body.Entries {
		if e.ID == "" || e.HistoryData == "" {
			continue
		}
		// only the member whose history this is, or the group owner
		existing, err := s.Docs.Get("group_history", e.ID)
		if err != nil {
			continue
		}
		if str(existing, "memberUserId") != user.ID && !s.isGroupOwner(str(existing, "groupId"), user.ID) {
			continue
		}
		if _, err := s.Docs.Update("group_history", e.ID, map[string]any{
			"historyData":       e.HistoryData,
			"historyKeyVersion": e.HistoryKeyVersion,
		}); err == nil {
			updated++
		}
	}
	OK(w, map[string]any{"updated": updated})
}

// PATCH /history/personal
func (s *Server) handleHistoryUpdatePersonal(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Entries []struct {
			ID                string `json:"id"`
			HistoryData       string `json:"historyData"`
			HistoryKeyVersion string `json:"historyKeyVersion"`
		} `json:"entries"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	updated := 0
	for _, e := range body.Entries {
		if e.ID == "" || e.HistoryData == "" {
			continue
		}
		existing, err := s.Docs.Get("personal_history", e.ID)
		if err != nil || str(existing, "ownerUserId") != user.ID {
			continue
		}
		if _, err := s.Docs.Update("personal_history", e.ID, map[string]any{
			"historyData":       e.HistoryData,
			"historyKeyVersion": e.HistoryKeyVersion,
		}); err == nil {
			updated++
		}
	}
	OK(w, map[string]any{"updated": updated})
}

// DELETE /history/group
func (s *Server) handleHistoryDeleteGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Entries []struct {
			ID string `json:"id"`
		} `json:"entries"`
		GroupID      string   `json:"groupId"`
		StartDateKey *string  `json:"startDateKey"`
		EndDateKey   *string  `json:"endDateKey"`
		LocationIDs  []string `json:"locationIds"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	deleted := 0
	for _, e := range body.Entries {
		if e.ID == "" {
			continue
		}
		existing, err := s.Docs.Get("group_history", e.ID)
		if err != nil {
			continue
		}
		if str(existing, "memberUserId") != user.ID && !s.isGroupOwner(str(existing, "groupId"), user.ID) {
			continue
		}
		_ = s.Docs.Delete("group_history", e.ID)
		deleted++
	}
	if body.StartDateKey != nil || body.LocationIDs != nil {
		if !s.isGroupMember(body.GroupID, user.ID) {
			OK(w, map[string]any{"deleted": deleted})
			return
		}
		isOwner := s.isGroupOwner(body.GroupID, user.ID)
		docs, err := s.Docs.List("group_history", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
		})
		if err == nil {
			for _, d := range docs {
				// non-owners may only clear their own member history
				if !isOwner && str(d, "memberUserId") != user.ID {
					continue
				}
				if len(body.LocationIDs) > 0 && !contains(body.LocationIDs, str(d, "locationId")) {
					continue
				}
				date := str(d, "dateIdentifier")
				if body.StartDateKey != nil && *body.StartDateKey != "" && date < *body.StartDateKey {
					continue
				}
				if body.EndDateKey != nil && *body.EndDateKey != "" && date > *body.EndDateKey {
					continue
				}
				_ = s.Docs.Delete("group_history", d["$id"].(string))
				deleted++
			}
		}
	}
	OK(w, map[string]any{"deleted": deleted})
}

// DELETE /history/personal
func (s *Server) handleHistoryDeletePersonal(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Entries []struct {
			ID string `json:"id"`
		} `json:"entries"`
		StartDateKey *string  `json:"startDateKey"`
		EndDateKey   *string  `json:"endDateKey"`
		LocationIDs  []string `json:"locationIds"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	deleted := 0
	for _, e := range body.Entries {
		if e.ID == "" {
			continue
		}
		existing, err := s.Docs.Get("personal_history", e.ID)
		if err != nil || str(existing, "ownerUserId") != user.ID {
			continue
		}
		_ = s.Docs.Delete("personal_history", e.ID)
		deleted++
	}
	if body.StartDateKey != nil || body.LocationIDs != nil {
		// the client sends personal_locations doc ids (ToDocID("ploc"+deviceId));
		// history rows carry the deviceId, so match on the derived doc id
		// (also accept raw deviceIds for compatibility)
		locIDs := map[string]bool{}
		for _, id := range body.LocationIDs {
			locIDs[id] = true
		}
		docs, err := s.Docs.List("personal_history", []store.Query{
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		})
		if err == nil {
			for _, d := range docs {
				devID := str(d, "deviceId")
				if len(body.LocationIDs) > 0 && !locIDs[devID] && !locIDs[store.ToDocID("ploc"+devID)] {
					continue
				}
				date := str(d, "dateIdentifier")
				if body.StartDateKey != nil && *body.StartDateKey != "" && date < *body.StartDateKey {
					continue
				}
				if body.EndDateKey != nil && *body.EndDateKey != "" && date > *body.EndDateKey {
					continue
				}
				_ = s.Docs.Delete("personal_history", d["$id"].(string))
				deleted++
			}
		}
	}
	OK(w, map[string]any{"deleted": deleted})
}

func contains(list []string, v string) bool {
	for _, s := range list {
		if s == v {
			return true
		}
	}
	return false
}

// ---------- alerts (batteryAlerts.js, places.js) ----------

// PATCH /alerts/battery/group
func (s *Server) handleAlertsBatteryGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID   string `json:"groupId"`
		MemberID  string `json:"memberId"`
		AlertData string `json:"alertData"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.MemberID == "" || body.AlertData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId, memberId or alertData")
		return
	}
	// the client sends its member *document* id here, but these are the
	// caller's own notification preferences — scope the write to the
	// caller's settings row instead of trusting the supplied id
	docs, _ := s.Docs.List("group_settings", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
	})
	if len(docs) > 0 {
		// return the updated settings doc — the client parses it to apply
		// the local toggle, and an empty {} response fails that parse
		doc, err := s.Docs.Update("group_settings", docs[0]["$id"].(string), map[string]any{"batteryAlertSettings": body.AlertData})
		if err == nil {
			OK(w, doc)
			return
		}
	}
	OK(w, map[string]any{})
}

// PATCH /alerts/battery/space
func (s *Server) handleAlertsBatterySpace(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		DeviceID  string `json:"deviceId"`
		AlertData string `json:"alertData"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.DeviceID == "" || body.AlertData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId or alertData")
		return
	}
	docs, _ := s.Docs.List("devices", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "equal", Attribute: "deviceId", Values: []any{body.DeviceID}},
		{Method: "limit", Values: []any{2}},
	})
	if len(docs) > 0 {
		_, _ = s.Docs.Update("devices", docs[0]["$id"].(string), map[string]any{"batteryAlertSettings": body.AlertData})
	}
	OK(w, map[string]any{})
}

// PATCH /alerts/place
func (s *Server) handleAlertsPlace(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PlaceID   string `json:"placeId"`
		AlertData string `json:"alertData"`
		DeviceID  string `json:"deviceId"`
		GroupID   string `json:"groupId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.PlaceID == "" || body.AlertData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId or alertData")
		return
	}
	filters := []store.Query{
		{Method: "equal", Attribute: "placeId", Values: []any{body.PlaceID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
	}
	if body.DeviceID != "" {
		filters = append(filters, store.Query{Method: "equal", Attribute: "deviceId", Values: []any{body.DeviceID}})
	}
	existing, _ := s.Docs.List("places_settings", filters)
	if len(existing) > 0 {
		doc, err := s.Docs.Update("places_settings", existing[0]["$id"].(string), map[string]any{"alertData": body.AlertData})
		if err != nil {
			Fail(w, http.StatusInternalServerError, "general_error", "Failed to update place settings")
			return
		}
		OK(w, doc)
		return
	}
	doc, err := s.Docs.Create("places_settings", store.NewID(), map[string]any{
		"groupId":     firstNonEmpty(body.GroupID, user.ID),
		"placeId":     body.PlaceID,
		"ownerUserId": user.ID,
		"deviceId":    nilIfEmpty(body.DeviceID),
		"alertData":   body.AlertData,
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create place settings")
		return
	}
	OK(w, doc)
}

func firstNonEmpty(a, b string) string {
	if a != "" {
		return a
	}
	return b
}

func nilIfEmpty(s string) any {
	if s == "" {
		return nil
	}
	return s
}

// ---------- privacy zones (privacyZones.js) ----------

// PUT /privacy-zones
func (s *Server) handlePrivacyZoneCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		UserKeyVersion any    `json:"userKeyVersion"`
		Data           string `json:"data"`
		GroupID        string `json:"groupId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.Data == "" || body.UserKeyVersion == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing userKeyVersion or data")
		return
	}
	groupID := firstNonEmpty(body.GroupID, user.ID)
	if groupID != user.ID && !s.isGroupMember(groupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	if respondLimit(w, s.activePlan().PrivacyZonesLimit, s.countRows("privacy_zones", store.Query{
		Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID},
	}), "privacy zones") {
		return
	}
	doc, err := s.Docs.Create("privacy_zones", store.NewID(), map[string]any{
		"ownerUserId":    user.ID,
		"groupId":        groupID,
		"userKeyVersion": body.UserKeyVersion,
		"resourceData":   body.Data,
	})
	if err != nil {
		slog.Error("privacy zone create failed", "err", err)
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create privacy zone")
		return
	}
	OK(w, doc)
}

// PATCH /privacy-zones
func (s *Server) handlePrivacyZoneUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PrivacyZoneID  string `json:"privacyZoneId"`
		ZoneData       string `json:"zoneData"`
		Data           string `json:"data"`
		UserKeyVersion any    `json:"userKeyVersion"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	zoneData := body.ZoneData
	if zoneData == "" {
		zoneData = body.Data
	}
	if body.PrivacyZoneID == "" || zoneData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing privacyZoneId or zoneData")
		return
	}
	existing, err := s.Docs.Get("privacy_zones", body.PrivacyZoneID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Privacy zone not found")
		return
	}
	if !s.canManageGroupResource(user.ID, existing) {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
		return
	}
	data := map[string]any{"resourceData": zoneData}
	if n, ok := body.UserKeyVersion.(float64); ok && n == float64(int(n)) {
		data["userKeyVersion"] = n
	}
	doc, err := s.Docs.Update("privacy_zones", body.PrivacyZoneID, data)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Failed to update privacy zone")
		return
	}
	OK(w, doc)
}

// DELETE /privacy-zones
func (s *Server) handlePrivacyZoneDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PrivacyZoneID string `json:"privacyZoneId"`
		ID            string `json:"id"`
		Raw           string `json:"$raw"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	zoneID := firstNonEmpty(body.PrivacyZoneID, body.ID)
	if zoneID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing privacyZoneId")
		return
	}
	existing, err := s.Docs.Get("privacy_zones", zoneID)
	if err != nil {
		OK(w, map[string]any{})
		return
	}
	if !s.canManageGroupResource(user.ID, existing) {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
		return
	}
	_ = s.Docs.Delete("privacy_zones", zoneID)
	s.audit("api.privacy_zone.delete", zoneID, "")
	OK(w, map[string]any{})
}

// ---------- key rotation (keyRotation.js) ----------

// pruneDuplicateMemberKeys deletes group_member_keys rows for the
// same (group, owner, version) other than keepID — legacy rows from
// the pre-unification docID scheme shadow the current pubkey.
func pruneDuplicateMemberKeys(ex docOps, groupID, ownerUserID string, version float64, keepID string) error {
	rows, err := ex.List("group_member_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{ownerUserID}},
	})
	if err != nil {
		return err
	}
	for _, row := range rows {
		id, _ := row["$id"].(string)
		if id != "" && id != keepID && num(row, "memberKeyVersion") == version {
			if err := ex.Delete("group_member_keys", id); err != nil {
				return err
			}
		}
	}
	return nil
}

// POST /keys/member
func (s *Server) handleKeysUpdateMember(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID                     string `json:"groupId"`
		SignedPublicKey             string `json:"signedPublicKey"`
		EncryptedMemberPersonalKeys string `json:"encryptedMemberPersonalKeys"`
		UserKeyVersion              any    `json:"userKeyVersion"`
		MemberData                  string `json:"memberData"`
		Integrity                   string `json:"integrity"`
		GroupKeyVersion             any    `json:"groupKeyVersion"`
		MemberKeyVersionsToKeep     []any  `json:"memberKeyVersionsToKeep"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.SignedPublicKey == "" || body.EncryptedMemberPersonalKeys == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing fields")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	memberKeyVersion := num(map[string]any{"v": body.UserKeyVersion}, "v")

	keep := map[float64]bool{}
	for _, v := range body.MemberKeyVersionsToKeep {
		if f, ok := v.(float64); ok {
			keep[f] = true
		}
	}
	err := s.Docs.Transaction(func(tx *store.Tx) error {
		existing, _ := tx.List("group_member_keys", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		})
		oldIdentity := user.ID
		if len(existing) > 0 {
			if v, ok := existing[0]["ownerIdentityKey"].(string); ok && v != "" {
				oldIdentity = v
			}
		}
		docID := store.ToDocID("mk" + body.GroupID[:min(10, len(body.GroupID))] + user.ID[:min(10, len(user.ID))] + "v" + itoa(int(memberKeyVersion)))
		if err := pruneDuplicateMemberKeys(tx, body.GroupID, user.ID, memberKeyVersion, docID); err != nil {
			return err
		}
		if _, err := tx.Create("group_member_keys", docID, map[string]any{
			"groupId":                   body.GroupID,
			"ownerUserId":               user.ID,
			"memberKeyVersion":          memberKeyVersion,
			"signedMembershipPublicKey": body.SignedPublicKey,
			"signedMemberKxPublicKey":   body.SignedPublicKey,
			"ownerIdentityKey":          oldIdentity,
		}); err != nil && err != store.ErrDuplicate {
			return err
		}
		for _, doc := range existing {
			v, _ := doc["memberKeyVersion"].(float64)
			if !keep[v] {
				if err := tx.Delete("group_member_keys", doc["$id"].(string)); err != nil {
					return err
				}
			}
		}
		if body.MemberData != "" {
			members, _ := tx.List("group_members", []store.Query{
				{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
				{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
				{Method: "limit", Values: []any{2}},
			})
			if len(members) > 0 {
				updates := map[string]any{
					"resourceData": body.MemberData, "memberKeyVersion": memberKeyVersion,
				}
				// the member re-encrypted their row with this group key version —
				// the row must reference it or its exact-version key lookup
				// decrypts their freshly written data with a stale key
				if gv, ok := body.GroupKeyVersion.(float64); ok && gv > 0 {
					updates["groupKeyVersion"] = gv
				}
				if _, err := tx.Update("group_members", members[0]["$id"].(string), updates); err != nil {
					return err
				}
			}
		}
		settings, _ := tx.List("group_settings", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		})
		if len(settings) > 0 && body.Integrity != "" {
			if _, err := tx.Update("group_settings", settings[0]["$id"].(string), map[string]any{
				"memberIntegrity": body.Integrity, "memberIntegrityUserKeyVersion": memberKeyVersion,
			}); err != nil {
				return err
			}
		}
		// the member's group exchange keypair, encrypted with their own user key —
		// slot 0 is the membership keypair every group-key encrypt/decrypt against
		// this member uses (groupCreate seeds it for creators; added members only
		// get it here). Without it the member can never decrypt their group key.
		if body.EncryptedMemberPersonalKeys != "" {
			if err := s.upsertPersonalGroupKey(tx, user.ID, body.GroupID, body.EncryptedMemberPersonalKeys, num(map[string]any{"v": body.UserKeyVersion}, "v")); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to rotate member keys")
		return
	}
	OK(w, map[string]any{})
}

// upsertPersonalGroupKey stores (or replaces at slot 0) the caller's
// encrypted group exchange keypair for one of their groups. Looked up by
// (groupId, owner, version) — a guessed docID collides with the 36-char cap
// (groupCreate's creator slot truncates to the same prefix, and the member's
// row would silently never be written).
func (s *Server) upsertPersonalGroupKey(ex docOps, userID, groupID, encryptedUserKeys string, userKeyVersion float64) error {
	members, _ := ex.List("group_members", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "limit", Values: []any{2}},
	})
	if len(members) == 0 {
		return nil // only for groups the caller belongs to
	}
	data := map[string]any{
		"encryptedUserKeys": encryptedUserKeys,
		"userKeyVersion":    userKeyVersion,
		"isArchived":        false,
	}
	existing, _ := ex.List("personal_group_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "equal", Attribute: "personalGroupKeyVersion", Values: []any{0}},
		{Method: "limit", Values: []any{2}},
	})
	if len(existing) > 0 {
		_, err := ex.Update("personal_group_keys", existing[0]["$id"].(string), data)
		return err
	}
	_, err := ex.Create("personal_group_keys", store.NewID(), map[string]any{
		"ownerUserId":             userID,
		"encryptedUserKeys":       encryptedUserKeys,
		"groupId":                 groupID,
		"personalGroupKeyVersion": 0,
		"userKeyVersion":          userKeyVersion,
		"isArchived":              false,
	})
	return err
}

// POST /keys/personal_group_key — a member registering (or re-registering,
// e.g. after joining via a consumed personal code) their group exchange
// keypair for one of their groups.
func (s *Server) handleKeysUpdatePersonalGroupKey(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	groupID := str(body, "groupId")
	enc := str(body, "encryptedUserKeys")
	if groupID == "" || enc == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing fields")
		return
	}
	if err := s.upsertPersonalGroupKey(s.Docs, user.ID, groupID, enc, num(body, "userKeyVersion")); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to store group key")
		return
	}
	OK(w, map[string]any{})
}

// POST /keys/location
func (s *Server) handleKeysUpdateLocation(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID string `json:"groupId"`
		Loc     struct {
			LocationID          string `json:"locationId"`
			DeviceID            string `json:"deviceId"`
			DeviceData          any    `json:"deviceData"`
			LocationData        any    `json:"locationData"`
			Status              any    `json:"status"`
			LocationHistory     any    `json:"locationHistory"`
			EncryptedSenderKeys []struct {
				UserID             string `json:"userId"`
				MemberKeyVersion   any    `json:"memberKeyVersion"`
				EncryptedSenderKey string `json:"encryptedSenderKey"`
			} `json:"encryptedSenderKeys"`
		} `json:"locationData"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.Loc.LocationID == "" || body.Loc.DeviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing locationData.locationId or deviceId")
		return
	}
	locDoc, err := s.Docs.Get("locations", body.Loc.LocationID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Location doc not found")
		return
	}
	groupID := firstNonEmpty(body.GroupID, str(locDoc, "groupId"))
	if str(locDoc, "groupId") != groupID || !s.isGroupMember(groupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	if !s.ownsLocationRow("locations", user.ID, locDoc) {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed to update this location")
		return
	}
	txErr := s.Docs.Transaction(func(tx *store.Tx) error {
		existing, _ := tx.List("group_device_keys", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		})
		deviceKeyVersion := 1.0
		for _, d := range existing {
			if v, ok := d["deviceKeyVersion"].(float64); ok && v > deviceKeyVersion {
				deviceKeyVersion = v
			}
		}
		deviceKeyVersion++
		if _, err := tx.Update("locations", body.Loc.LocationID, map[string]any{
			"deviceKeyVersion": deviceKeyVersion,
			"deviceData":       body.Loc.DeviceData,
			"locationData":     body.Loc.LocationData,
			"status":           body.Loc.Status,
			"locationHistory":  body.Loc.LocationHistory,
		}); err != nil {
			return err
		}
		slog.Info("keys/location", "group", body.GroupID, "version", deviceKeyVersion, "keys", len(body.Loc.EncryptedSenderKeys))
		for _, k := range body.Loc.EncryptedSenderKeys {
			if k.UserID == "" || k.EncryptedSenderKey == "" {
				continue
			}
			// Include owner in the doc id: recipient+version alone collides
			// across owners (A's self-copy vs B's copy for A), silently
			// dropping distribution rows.
			docID := store.ToDocID("dk" + body.GroupID[:min(8, len(body.GroupID))] + user.ID[:min(8, len(user.ID))] + k.UserID[:min(8, len(k.UserID))] + itoa(int(deviceKeyVersion)))
			if _, err := tx.Create("group_device_keys", docID, map[string]any{
				"groupId":            body.GroupID,
				"memberUserId":       k.UserID,
				"ownerUserId":        user.ID,
				"locationId":         body.Loc.LocationID,
				"memberKeyVersion":   k.MemberKeyVersion,
				"deviceKeyVersion":   deviceKeyVersion,
				"encryptedSenderKey": k.EncryptedSenderKey,
			}); err != nil {
				if _, uerr := tx.Update("group_device_keys", docID, map[string]any{
					"encryptedSenderKey": k.EncryptedSenderKey,
					"memberKeyVersion":   k.MemberKeyVersion,
				}); uerr != nil {
					return err
				}
			}
			if err := pruneSupersededDeviceKeys(tx, body.GroupID, user.ID, k.UserID, body.Loc.LocationID, deviceKeyVersion, docID); err != nil {
				return err
			}
		}
		return nil
	})
	if txErr != nil {
		slog.Error("keys/location failed", "group", body.GroupID, "err", txErr)
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update location keys")
		return
	}
	OK(w, map[string]any{})
}

// pruneSupersededDeviceKeys deletes older dk versions for the same
// (group, owner, recipient, location): location payloads only ever
// use the latest version, and unbounded accumulation pushes the
// newest copies past clients' 50-row fetch limit.
func pruneSupersededDeviceKeys(ex docOps, groupID, ownerID, recipientID, locationID string, keepVersion float64, keepID string) error {
	rows, err := ex.List("group_device_keys", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{ownerID}},
		{Method: "equal", Attribute: "memberUserId", Values: []any{recipientID}},
		{Method: "equal", Attribute: "locationId", Values: []any{locationID}},
	})
	if err != nil {
		return err
	}
	for _, row := range rows {
		id, _ := row["$id"].(string)
		if id != "" && id != keepID && num(row, "deviceKeyVersion") < keepVersion {
			if err := ex.Delete("group_device_keys", id); err != nil {
				return err
			}
		}
	}
	return nil
}

// POST /keys/space
func (s *Server) handleKeysUpdateSpace(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		DeviceID           string `json:"deviceId"`
		LocationData       any    `json:"locationData"`
		Status             any    `json:"status"`
		LocationHistory    any    `json:"locationHistory"`
		EncryptedSenderKey any    `json:"encryptedSenderKey"`
		UserKeyVersion     any    `json:"userKeyVersion"`
		DeviceData         any    `json:"deviceData"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.DeviceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing deviceId")
		return
	}
	// rows are keyed by a deterministic "ploc"+deviceId doc id (capped at 36
	// chars) — the old lookup passed the bare deviceId and silently missed
	locID := store.ToDocID("ploc" + body.DeviceID)
	if loc, err := s.Docs.Get("personal_locations", locID); err == nil && str(loc, "ownerUserId") == user.ID {
		_, _ = s.Docs.Update("personal_locations", locID, map[string]any{
			"locationData":    body.LocationData,
			"status":          body.Status,
			"locationHistory": body.LocationHistory,
		})
	}
	docs, _ := s.Docs.List("devices", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "equal", Attribute: "deviceId", Values: []any{body.DeviceID}},
		{Method: "limit", Values: []any{2}},
	})
	data := map[string]any{
		"encryptedSenderKey": body.EncryptedSenderKey,
		"userKeyVersion":     body.UserKeyVersion,
		"deviceData":         body.DeviceData,
	}
	if len(docs) > 0 {
		_, _ = s.Docs.Update("devices", docs[0]["$id"].(string), data)
	} else {
		_, _ = s.Docs.Create("devices", store.ToDocID(body.DeviceID), map[string]any{
			"ownerUserId":        user.ID,
			"deviceId":           body.DeviceID,
			"deviceType":         "phone",
			"pushProvider":       "unknown",
			"encryptedSenderKey": body.EncryptedSenderKey,
			"userKeyVersion":     body.UserKeyVersion,
			"deviceData":         body.DeviceData,
		})
	}
	OK(w, map[string]any{})
}

// PUT /members/block (groupLifecycle.js memberBlock)
func (s *Server) handleMemberBlock(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID        string `json:"groupId"`
		UserID         string `json:"userId"`
		UserData       any    `json:"userData"`
		UserKeyVersion any    `json:"userKeyVersion"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.UserID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or userId")
		return
	}
	// removing a member from a group is the group owner's call
	if !s.isGroupOwner(body.GroupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Only the group owner can block members")
		return
	}
	blockErr := s.Docs.Transaction(func(tx *store.Tx) error {
		if _, err := tx.Create("blocked", store.NewID(), map[string]any{
			"ownerUserId":    user.ID,
			"resourceId":     body.UserID,
			"resourceType":   "member",
			"data":           body.UserData,
			"userKeyVersion": num(map[string]any{"v": body.UserKeyVersion}, "v"),
		}); err != nil {
			return err
		}
		members, err := tx.List("group_members", []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{body.UserID}},
		})
		if err != nil {
			return err
		}
		for _, m := range members {
			memberID, _ := m["$id"].(string)
			if err := removeGroupMemberRows(tx, str(m, "groupId"), str(m, "ownerUserId"), memberID); err != nil {
				return err
			}
		}
		return nil
	})
	if blockErr != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to block member")
		return
	}
	s.audit("api.member.block", body.UserID, body.GroupID)
	OK(w, map[string]any{})
}

// POST /keys/group (keyRotation.js keysUpdateGroup) — owner-only group rotation
func (s *Server) handleKeysUpdateGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID            string `json:"groupId"`
		Integrity          string `json:"integrity"`
		UserKeyVersion     any    `json:"userKeyVersion"`
		EncryptedGroupKeys []struct {
			UserID            string `json:"userId"`
			Version           any    `json:"version"`
			MemberKeyVersion  any    `json:"memberKeyVersion"`
			EncryptedGroupKey string `json:"encryptedGroupKey"`
		} `json:"encryptedGroupKeys"`
		KeyVersionsToKeep []any  `json:"keyVersionsToKeep"`
		GroupData         string `json:"groupData"`
		Places            []struct {
			PlaceID   string `json:"placeId"`
			PlaceData string `json:"placeData"`
		} `json:"places"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.GroupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or encryptedGroupKeys")
		return
	}
	groups, _ := s.Docs.List("groups", []store.Query{
		{Method: "equal", Attribute: "$id", Values: []any{store.ToDocID("g" + body.GroupID)}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "limit", Values: []any{2}},
	})
	// the client may address the group by doc id or raw id
	if len(groups) == 0 {
		groups, _ = s.Docs.List("groups", []store.Query{
			{Method: "equal", Attribute: "$id", Values: []any{body.GroupID}},
			{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
			{Method: "limit", Values: []any{2}},
		})
	}
	if len(groups) == 0 {
		Fail(w, http.StatusForbidden, "forbidden", "Only the group owner can rotate group keys")
		return
	}

	// old key versions are never pruned here: member docs, locations and
	// history reference the version their data was encrypted with, and the
	// client-reported keep set lags rotations (the app re-encrypts its own
	// member row lazily). Stale rows are harmless ciphertext.
	// the app's rotation payload carries no per-key version — bump the
	// group's current one so rotated keys land on a fresh version (old
	// versions stay alive via keyVersionsToKeep, which member docs keep
	// referencing). A client that does send versions still wins via the max.
	// groupKeyVersion comes back from the doc store as int64, float64 or a
	// string depending on the write path — accept all three.
	current := 1.0
	if len(groups) > 0 {
		switch v := groups[0]["groupKeyVersion"].(type) {
		case int64:
			if float64(v) > current {
				current = float64(v)
			}
		case float64:
			if v > current {
				current = v
			}
		case string:
			if f, err := strconv.ParseFloat(v, 64); err == nil && f > current {
				current = f
			}
		}
	}
	newVersion := current + 1
	for _, k := range body.EncryptedGroupKeys {
		if f, ok := k.Version.(float64); ok && f > newVersion {
			newVersion = f
		}
	}
	groupData := map[string]any{"groupKeyVersion": newVersion}
	if body.GroupData != "" {
		groupData["resourceData"] = body.GroupData
	}
	txErr := s.Docs.Transaction(func(tx *store.Tx) error {
		for _, k := range body.EncryptedGroupKeys {
			if k.UserID == "" || k.EncryptedGroupKey == "" {
				continue
			}
			v, _ := k.Version.(float64)
			if v == 0 {
				v = newVersion
			}
			docID := store.ToDocID("k" + body.GroupID[:min(10, len(body.GroupID))] + k.UserID[:min(10, len(k.UserID))] + "v" + itoa(int(v)))
			keyRow := map[string]any{
				"groupId":           body.GroupID,
				"memberUserId":      k.UserID,
				"ownerUserId":       user.ID,
				"groupKeyVersion":   v,
				"memberKeyVersion":  k.MemberKeyVersion,
				"encryptedGroupKey": k.EncryptedGroupKey,
			}
			// upsert: when the version doesn't advance (client sent none and the
			// group doc's version was reused) the row already exists — replacing
			// its ciphertext is what hands the new key to the member; ignoring
			// the duplicate would re-encrypt the group's data with a key nobody
			// received
			if _, err := tx.Create("group_keys", docID, keyRow); err == store.ErrDuplicate {
				if _, err := tx.Update("group_keys", docID, map[string]any{
					"encryptedGroupKey": k.EncryptedGroupKey,
					"memberKeyVersion":  k.MemberKeyVersion,
				}); err != nil {
					return err
				}
			} else if err != nil {
				return err
			}
		}
		if _, err := tx.Update("groups", groups[0]["$id"].(string), groupData); err != nil {
			return err
		}
		// persist the post-rotation group integrity blob — without this the
		// owner's next integrity check compares the current member set against
		// the pre-rotation blob, sees VALID_CHANGED, and re-keys on every
		// refresh (each re-key invalidates the members' cached data again)
		if body.Integrity != "" {
			if settings, err := tx.List("group_settings", []store.Query{
				{Method: "equal", Attribute: "groupId", Values: []any{body.GroupID}},
				{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
				{Method: "limit", Values: []any{2}},
			}); err == nil && len(settings) > 0 {
				if _, err := tx.Update("group_settings", settings[0]["$id"].(string), map[string]any{
					"groupIntegrity":               body.Integrity,
					"groupIntegrityUserKeyVersion": num(map[string]any{"v": body.UserKeyVersion}, "v"),
				}); err != nil {
					return err
				}
			}
		}
		// member docs are intentionally NOT bumped: their data stays encrypted
		// with the key version their row references, and old versions are kept
		// above — each member's own rotation re-encrypts their row when it runs
		for _, p := range body.Places {
			if p.PlaceID == "" || p.PlaceData == "" {
				continue
			}
			place, err := tx.Get("places", p.PlaceID)
			if err != nil {
				continue
			}
			// only places that belong to the group being rotated
			placeGroup := str(place, "groupId")
			if placeGroup != str(groups[0], "$id") && placeGroup != body.GroupID {
				continue
			}
			if _, err := tx.Update("places", p.PlaceID, map[string]any{"resourceData": p.PlaceData}); err != nil {
				return err
			}
		}
		return nil
	})
	if txErr != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to rotate group keys")
		return
	}
	s.audit("api.keys.group.rotate", body.GroupID, "")
	OK(w, map[string]any{})
}

// POST /sos (sos.js) — panic button / crash escalation: fan high-importance
// "sos" push docs out to every other member of the caller's groups (or just
// groupId when given). Android sends no body.
func (s *Server) handleSOS(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	_ = json.NewDecoder(r.Body).Decode(&body)
	wanted := str(body, "groupId")
	reason := firstNonEmpty(str(body, "reason"), "sos")
	severity := str(body, "severity")

	memberships, _ := s.Docs.List("group_members", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}},
		{Method: "limit", Values: []any{100}},
	})
	groupIDs := []string{}
	seenGroup := map[string]bool{}
	for _, m := range memberships {
		gid := str(m, "groupId")
		if gid == "" || seenGroup[gid] || (wanted != "" && gid != wanted) {
			continue
		}
		seenGroup[gid] = true
		groupIDs = append(groupIDs, gid)
	}
	if len(groupIDs) == 0 {
		Fail(w, http.StatusBadRequest, "validation_error", "No groups to alert")
		return
	}

	// one doc per target; content carries the first shared group — the
	// client's SosNotificationProcessor needs groupId to render/refresh
	targetGroup := map[string]string{}
	for _, gid := range groupIDs {
		for _, uid := range s.groupMembersExcept(gid, user.ID) {
			if _, ok := targetGroup[uid]; !ok {
				targetGroup[uid] = gid
			}
		}
	}

	now := store.NowUTCString()
	expiresAt := time.Now().UTC().Add(2 * time.Hour).Format(time.RFC3339)
	alertByGroup := map[string]string{}
	for _, gid := range targetGroup {
		if _, ok := alertByGroup[gid]; ok || gid == "" {
			continue
		}
		id := store.NewID()
		if _, err := s.DB.Exec(
			`INSERT INTO "sos_alerts" ("$id", "ownerUserId", "groupId", "reason", "severity", "createdAt", "expiresAt") VALUES (?, ?, ?, ?, ?, ?, ?)`,
			id, user.ID, gid, reason, severity, now, expiresAt,
		); err == nil {
			alertByGroup[gid] = id
		}
	}

	for uid, gid := range targetGroup {
		content, _ := json.Marshal(map[string]any{
			"memberUserId": user.ID,
			"groupId":      gid,
			"triggerAt":    now,
			"alertId":      alertByGroup[gid],
			"reason":       reason,
			"severity":     severity,
		})
		_, _ = s.Docs.Create("push_notifications", store.NewID(), map[string]any{
			"type": "sos", "importance": "high", "content": string(content),
			"deviceId": nil, "eventId": nil, "expiresAt": nil,
			"readUserId": uid,
		})
	}
	s.audit("api.sos.trigger", user.ID, fmt.Sprintf("alerted=%d", len(targetGroup)))
	OK(w, map[string]any{"alerted": len(targetGroup)})
}

// ---------- places (places.js) ----------

// PUT /places
func (s *Server) handlePlaceCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		KeyVersion        any    `json:"keyVersion"`
		Data              string `json:"data"`
		EventKeys         []any  `json:"eventKeys"`
		IsInPersonalSpace bool   `json:"isInPersonalSpace"`
		GroupID           string `json:"groupId"`
		Private           bool   `json:"private"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	if body.Data == "" || body.KeyVersion == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing keyVersion or data")
		return
	}
	personal := body.IsInPersonalSpace
	groupID := user.ID
	if !personal {
		groupID = body.GroupID
		if groupID == "" {
			Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
			return
		}
		if !s.isGroupMember(groupID, user.ID) {
			Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
			return
		}
	}
	plan := s.activePlan()
	if personal {
		if respondLimit(w, plan.PersonalPlacesLimit, s.countRows("places", store.Query{
			Method: "equal", Attribute: "groupId", Values: []any{user.ID},
		}), "personal places") {
			return
		}
	} else if respondLimit(w, plan.PlacesLimit, s.countRows("places", store.Query{
		Method: "equal", Attribute: "groupId", Values: []any{groupID},
	}), "places") {
		return
	}
	kv, _ := body.KeyVersion.(float64)
	place := map[string]any{
		"ownerUserId":       user.ID,
		"groupId":           groupID,
		"groupKeyVersion":   0,
		"userKeyVersion":    nil,
		"private":           body.Private,
		"isInPersonalSpace": personal,
		"resourceData":      body.Data,
		"eventKeys":         body.EventKeys,
	}
	if personal {
		place["userKeyVersion"] = kv
	} else {
		place["groupKeyVersion"] = kv
		place["userKeyVersion"] = nil
	}
	doc, err := s.Docs.Create("places", store.NewID(), place)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create place")
		return
	}
	OK(w, map[string]any{"placeId": doc["$id"]})
}

// PATCH /places
func (s *Server) handlePlaceUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PlaceID   string `json:"placeId"`
		PlaceData string `json:"placeData"`
		EventKeys []any  `json:"eventKeys"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.PlaceID == "" || body.PlaceData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId or placeData")
		return
	}
	existing, err := s.Docs.Get("places", body.PlaceID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Place not found")
		return
	}
	if !s.canManageGroupResource(user.ID, existing) {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
		return
	}
	data := map[string]any{"resourceData": body.PlaceData}
	if body.EventKeys != nil {
		data["eventKeys"] = body.EventKeys
	}
	doc, err := s.Docs.Update("places", body.PlaceID, data)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Failed to update place")
		return
	}
	OK(w, doc)
}

// DELETE /places
func (s *Server) handlePlaceDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PlaceID string `json:"placeId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.PlaceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId")
		return
	}
	existing, err := s.Docs.Get("places", body.PlaceID)
	if err != nil {
		OK(w, map[string]any{})
		return
	}
	if !s.canManageGroupResource(user.ID, existing) {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
		return
	}
	settings, _ := s.Docs.List("places_settings", []store.Query{
		{Method: "equal", Attribute: "placeId", Values: []any{body.PlaceID}},
	})
	for _, d := range settings {
		_ = s.Docs.Delete("places_settings", d["$id"].(string))
	}
	_ = s.Docs.Delete("places", body.PlaceID)
	s.audit("api.place.delete", body.PlaceID, "")
	OK(w, map[string]any{})
}

// ---------- ping (ping.js) — focus/refresh ----------
//
// Focus pings keep the target device's location performance boosted: the
// server records a location_focus row (ownerUserId = target member) that
// the target's periodic push scan picks up and turns into a boost.
// Refresh requests fan out a location_request push doc directly.
// Group/space focus answers wasHighPriorityRequest=true while an
// unprocessed location_request for the caller in that group/space is
// pending, so the caller's map refreshes its data immediately.

const personalDevicesGroupID = "personal_devices"

func (s *Server) upsertLocationFocus(groupID, targetUserID string) {
	sum := sha256.Sum256([]byte("focus|" + groupID + "|" + targetUserID))
	docID := "focus" + hex.EncodeToString(sum[:])[:29]
	data := map[string]any{"ownerUserId": targetUserID, "groupId": groupID}
	if _, err := s.Docs.Create("location_focus", docID, data); err != nil && err == store.ErrDuplicate {
		_, _ = s.Docs.Update("location_focus", docID, data)
	}
}

func (s *Server) hasPendingLocationRequest(userID, groupID string) bool {
	docs, err := s.Docs.List("push_notifications", []store.Query{
		{Method: "equal", Attribute: "readUserId", Values: []any{userID}},
		{Method: "equal", Attribute: "type", Values: []any{"location_request"}},
		{Method: "limit", Values: []any{100}},
	})
	if err != nil {
		return false
	}
	for _, d := range docs {
		if strings.Contains(str(d, "content"), groupID) {
			return true
		}
	}
	return false
}

func (s *Server) handlePingFocusMember(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID    string `json:"groupId"`
		UserID     string `json:"userId"`
		LocationID string `json:"locationId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.UserID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or userId")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusNotFound, "not_found", "Caller is not a member of this group")
		return
	}
	s.upsertLocationFocus(body.GroupID, body.UserID)
	OK(w, map[string]any{"wasHighPriorityRequest": false})
}

func (s *Server) handlePingFocusGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID    string  `json:"groupId"`
		UserID     *string `json:"userId"`
		LocationID *string `json:"locationId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusNotFound, "not_found", "Caller is not a member of this group")
		return
	}
	for _, target := range s.groupMembersExcept(body.GroupID, user.ID) {
		s.upsertLocationFocus(body.GroupID, target)
	}
	OK(w, map[string]any{"wasHighPriorityRequest": s.hasPendingLocationRequest(user.ID, body.GroupID)})
}

func (s *Server) handlePingFocusDevice(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	s.upsertLocationFocus(personalDevicesGroupID, user.ID)
	OK(w, map[string]any{"wasHighPriorityRequest": false})
}

func (s *Server) handlePingFocusSpace(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	s.upsertLocationFocus(personalDevicesGroupID, user.ID)
	OK(w, map[string]any{"wasHighPriorityRequest": s.hasPendingLocationRequest(user.ID, personalDevicesGroupID)})
}

func (s *Server) handlePingRefreshMember(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID    string `json:"groupId"`
		UserID     string `json:"userId"`
		LocationID string `json:"locationId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.UserID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or userId")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusNotFound, "not_found", "Caller is not a member of this group")
		return
	}
	content, _ := json.Marshal(map[string]any{
		"groupId": body.GroupID, "memberUserId": body.UserID,
	})
	s.fanOut(w, []string{body.UserID}, "location_request", "high", string(content))
	OK(w, map[string]any{})
}

func (s *Server) handlePingRefreshDevice(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	content, _ := json.Marshal(map[string]any{
		"groupId": personalDevicesGroupID, "memberUserId": user.ID,
	})
	s.fanOut(w, []string{user.ID}, "location_request", "high", string(content))
	OK(w, map[string]any{})
}

// ---------- ping events (pingEvents.js) — fan-out into push_notifications;
// the app's UnifiedPush/WS path picks the docs up ----------

func (s *Server) groupMembersExcept(groupID, exceptUserID string) []string {
	members, _ := s.Docs.List("group_members", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
		{Method: "limit", Values: []any{100}},
	})
	out := []string{}
	for _, m := range members {
		if id := str(m, "ownerUserId"); id != "" && id != exceptUserID {
			out = append(out, id)
		}
	}
	return out
}

func (s *Server) fanOut(w http.ResponseWriter, userIDs []string, eventType, importance, content string) {
	seen := map[string]bool{}
	for _, uid := range userIDs {
		if uid == "" || seen[uid] {
			continue
		}
		seen[uid] = true
		_, _ = s.Docs.Create("push_notifications", store.NewID(), map[string]any{
			"type": eventType, "importance": importance, "content": content,
			"deviceId": nil, "eventId": nil, "expiresAt": nil,
			"readUserId": uid,
		})
	}
}

// POST /ping/events/places
func (s *Server) handleEventsPlaces(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		PlaceID    string `json:"placeId"`
		LocationID string `json:"locationId"`
		Event      string `json:"event"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.PlaceID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing placeId")
		return
	}
	place, err := s.Docs.Get("places", body.PlaceID)
	if err != nil {
		OK(w, map[string]any{})
		return
	}
	groupID := str(place, "groupId")
	if groupID == "" {
		OK(w, map[string]any{})
		return
	}
	if !s.isGroupMember(groupID, user.ID) && str(place, "ownerUserId") != user.ID {
		Fail(w, http.StatusForbidden, "forbidden", "Not allowed")
		return
	}
	content, _ := json.Marshal(map[string]any{
		"memberUserId": user.ID, "locationId": nilIfEmpty(body.LocationID),
		"placeId": body.PlaceID, "event": nilIfEmpty(body.Event),
		"triggerAt": store.NowUTCString(),
	})
	s.fanOut(w, s.groupMembersExcept(groupID, user.ID), "place_activity", "normal", string(content))
	OK(w, map[string]any{})
}

// POST /ping/events/battery/group
func (s *Server) handleEventsBatteryGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID    string `json:"groupId"`
		LocationID string `json:"locationId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	content, _ := json.Marshal(map[string]any{
		"memberUserId": user.ID, "locationId": nilIfEmpty(body.LocationID), "groupId": body.GroupID,
	})
	s.fanOut(w, s.groupMembersExcept(body.GroupID, user.ID), "low_battery_alert", "normal", string(content))
	OK(w, map[string]any{})
}

// POST /ping/events/battery/space
func (s *Server) handleEventsBatterySpace(w http.ResponseWriter, r *http.Request) {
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
	content, _ := json.Marshal(map[string]any{"deviceId": body.DeviceID})
	s.fanOut(w, []string{user.ID}, "personal_low_battery_alert", "normal", string(content))
	OK(w, map[string]any{})
}

// POST /ping/events/status
func (s *Server) handleEventsStatus(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		GroupID   string `json:"groupId"`
		StatusKey string `json:"statusKey"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.GroupID == "" || body.StatusKey == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing groupId or statusKey")
		return
	}
	if !s.isGroupMember(body.GroupID, user.ID) {
		Fail(w, http.StatusForbidden, "forbidden", "Caller is not a member of this group")
		return
	}
	content, _ := json.Marshal(map[string]any{
		"memberUserId": user.ID, "groupId": body.GroupID,
		"statusKey": body.StatusKey, "triggerAt": store.NowUTCString(),
	})
	s.fanOut(w, s.groupMembersExcept(body.GroupID, user.ID), "status_change", "normal", string(content))
	OK(w, map[string]any{})
}

// PUT /v2/user/devices (userDevices.js updateUserDevice) — idempotent
// per (ownerUserId, deviceId); preserves fields on update.
func (s *Server) handleUserDeviceRegister(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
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
	var current map[string]any
	if len(existing) == 1 {
		current = existing[0]
	}
	pushProviderConfig := any(nil)
	if upd, ok := body["updatePushProviderConfig"].(bool); ok && upd {
		if cfg, ok := body["pushProviderConfig"]; ok && cfg != nil {
			if b, err := json.Marshal(cfg); err == nil {
				pushProviderConfig = string(b)
			}
		}
	} else if current != nil {
		pushProviderConfig = current["pushProviderConfig"]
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
		if respondLimit(w, s.activePlan().DevicesLimit,
			s.countRows("devices", store.Query{Method: "equal", Attribute: "ownerUserId", Values: []any{user.ID}}),
			"devices") {
			return
		}
		doc, err = s.Docs.Create("devices", store.ToDocID(deviceID), data)
	}
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to register device")
		return
	}
	OK(w, doc)
}
