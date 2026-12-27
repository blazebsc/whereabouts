package httpapi

// Timed shares — expiring capability links. Ported from timedShares.js.

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"app/store"
)

func randomShareID() string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

// POST /timed-share/create
func (s *Server) handleTimedShareCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	payload := str(body, "payload")
	expiresAtRaw := str(body, "expiresAt")
	if payload == "" || len(payload) > 100000 {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid payload")
		return
	}
	if expiresAtRaw == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing expiresAt")
		return
	}
	expiresTime, parseErr := time.Parse(time.RFC3339, expiresAtRaw)
	if parseErr != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid expiresAt")
		return
	}
	if !expiresTime.After(time.Now()) {
		Fail(w, http.StatusBadRequest, "validation_error", "expiresAt must be in the future")
		return
	}
	// canonical UTC form for lexical comparisons (purge, admin listing)
	expiresAt := expiresTime.UTC().Format("2006-01-02T15:04:05.000Z")
	// panel-configurable cap on share duration
	if s.Admin != nil && s.Admin.Config != nil {
		if maxH := s.Admin.Config.Get().MaxShareHours; maxH > 0 {
			if time.Until(expiresTime) > time.Duration(maxH)*time.Hour {
				Fail(w, http.StatusBadRequest, "validation_error", "Share duration exceeds the server limit")
				return
			}
		}
	}

	// lazy purge of expired shares
	if expired, err := s.Docs.List("timed_shares", []store.Query{
		{Method: "lessThan", Attribute: "expiresAt", Values: []any{time.Now().UTC().Format("2006-01-02T15:04:05.000Z")}},
		{Method: "limit", Values: []any{10}},
	}); err == nil {
		for _, d := range expired {
			_ = s.Docs.Delete("timed_shares", d["$id"].(string))
		}
	}

	shareID := randomShareID()
	doc, err := s.Docs.Create("timed_shares", shareID, map[string]any{
		"ownerUserId": user.ID,
		"payload":     payload,
		"expiresAt":   expiresAt,
	})
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create share")
		return
	}
	OK(w, map[string]any{"shareId": shareID, "expiresAt": doc["expiresAt"]})
}

// POST /timed-share/read — public; the share id is the capability
func (s *Server) handleTimedShareReadPublic(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	shareID := str(body, "shareId")
	if len(shareID) != 32 {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid share id")
		return
	}

	doc, err := s.Docs.Get("timed_shares", shareID)
	if err != nil {
		Fail(w, http.StatusGone, "gone", "This share has expired or was stopped")
		return
	}
	expiresAt, _ := doc["expiresAt"].(string)
	// expiry is enforced here, not just by the lazy sweep on create
	if exp, parseErr := time.Parse(time.RFC3339, expiresAt); parseErr != nil || !exp.After(time.Now()) {
		_ = s.Docs.Delete("timed_shares", shareID)
		Fail(w, http.StatusGone, "gone", "This share has expired or was stopped")
		return
	}
	OK(w, map[string]any{"payload": doc["payload"], "expiresAt": expiresAt})
}

// POST /timed-share/stop
func (s *Server) handleTimedShareStop(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	shareID := str(body, "shareId")
	if len(shareID) != 32 {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid share id")
		return
	}
	doc, err := s.Docs.Get("timed_shares", shareID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Share not found")
		return
	}
	if doc["ownerUserId"] != user.ID {
		Fail(w, http.StatusForbidden, "forbidden", "Not your share")
		return
	}
	_ = s.Docs.Delete("timed_shares", shareID)
	s.audit("api.timed_share.stop", shareID, "")
	OK(w, map[string]any{})
}

// PATCH /timed-share/payload — the sender pushes a fresh encrypted location
func (s *Server) handleTimedShareUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	shareID := str(body, "shareId")
	payload := str(body, "payload")
	if len(shareID) != 32 || payload == "" || len(payload) > 100000 {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid share id or payload")
		return
	}
	doc, err := s.Docs.Get("timed_shares", shareID)
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Share not found")
		return
	}
	if doc["ownerUserId"] != user.ID {
		Fail(w, http.StatusForbidden, "forbidden", "Not your share")
		return
	}
	if exp, parseErr := time.Parse(time.RFC3339, str(doc, "expiresAt")); parseErr != nil || !exp.After(time.Now()) {
		Fail(w, http.StatusGone, "gone", "This share has expired or was stopped")
		return
	}
	if _, err := s.Docs.Update("timed_shares", shareID, map[string]any{"payload": payload}); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update share")
		return
	}
	OK(w, map[string]any{})
}

// silence unused import if strings isn't referenced elsewhere
var _ = strings.TrimSpace
