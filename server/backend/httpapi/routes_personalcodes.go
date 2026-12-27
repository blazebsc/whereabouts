package httpapi

// Personal codes: the contact-qr invite flow. Ported 1:1 from
// personalCodes.js — create/update/delete (revoke), restock (pre-keys),
// read (consume a pre-key).

import (
	"encoding/json"
	"net/http"

	"app/store"
)

// storePreKeys mirrors personalCodes.js storePreKeys.
func (s *Server) storePreKeys(userID string, keys any) {
	list, ok := keys.([]any)
	if !ok {
		return
	}
	for _, k := range list {
		kk, ok := k.(map[string]any)
		if !ok {
			continue
		}
		keyID := str(kk, "keyId")
		encKeys, ok := kk["encryptedUserKeys"].(string)
		if keyID == "" || !ok || encKeys == "" {
			continue
		}
		_, _ = s.Docs.Create("personal_id_keys", store.ToDocID("pre"+trunc(userID, 8)+keyID[:min(24, len(keyID))]), map[string]any{
			"ownerUserId":          userID,
			"encryptedUserKeys":    encKeys,
			"integrity":            str(kk, "integrity"),
			"userKeyVersion":       num(kk, "userKeyVersion"),
			"keyId":                keyID,
			"encryptedCodeKeyData": kk["encryptedCodeKeyData"],
		})
	}
}

// revokeFor deletes every personal code owned by the user, along with its
// unconsumed pre-keys — stale pre-keys from an old code must not be handed
// out for a newly created code (they decrypt with the wrong key material).
func (s *Server) revokeFor(userID string) int {
	codes, err := s.Docs.List("personal_ids", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
	})
	if err != nil {
		return 0
	}
	removed := 0
	for _, d := range codes {
		if id, ok := d["$id"].(string); ok {
			_ = s.Docs.Delete("personal_ids", id)
			removed++
		}
	}
	if keys, err := s.Docs.List("personal_id_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
	}); err == nil {
		for _, k := range keys {
			if id, ok := k["$id"].(string); ok {
				_ = s.Docs.Delete("personal_id_keys", id)
			}
		}
	}
	return removed
}

// POST /personal_code (personalCodeCreate)
func (s *Server) handlePersonalCodeCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	keyID := str(body, "keyId")
	encCode := str(body, "encryptedCode")
	encUserData := str(body, "encryptedCodeUserData")
	if keyID == "" || encCode == "" || encUserData == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing fields")
		return
	}
	if s.activePlan().ParalinoIdsLimit == 0 {
		Fail(w, http.StatusForbidden, "plan_limit_reached", "Plan limit reached: personal codes")
		return
	}
	_ = s.revokeFor(user.ID)
	_, err := s.Docs.Create("personal_ids", store.ToDocID("pc"+keyID[:min(30, len(keyID))]), map[string]any{
		"keyId":                 keyID,
		"ownerUserId":           user.ID,
		"encryptedCode":         encCode,
		"encryptedCodeUserData": encUserData,
		"userKeyVersion":        num(body, "userKeyVersion"),
	})
	if err != nil && err != store.ErrDuplicate {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create personal code")
		return
	}
	s.storePreKeys(user.ID, body["keys"])
	s.audit("api.personal_code.create", user.ID, keyID)
	OK(w, map[string]any{})
}

// POST /personal_code/read (personalCodeRead) — consumes one pre-key
func (s *Server) handlePersonalCodeRead(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	keyID := str(body, "keyId")
	if keyID == "" {
		if s, ok := body["$id"].(string); ok {
			keyID = s
		}
	}
	if keyID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing keyId")
		return
	}
	codes, err := s.Docs.List("personal_ids", []store.Query{
		{Method: "equal", Attribute: "keyId", Values: []any{keyID}},
	})
	if err != nil || len(codes) == 0 {
		Fail(w, http.StatusNotFound, "not_found", "Personal code not found")
		return
	}
	codeDoc := codes[0]
	preKeys, _ := s.Docs.List("personal_id_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{codeDoc["ownerUserId"]}},
	})
	for _, d := range preKeys {
		encKeyData, _ := d["encryptedCodeKeyData"].(string)
		if encKeyData == "" {
			continue
		}
		_, _ = s.Docs.Update("personal_id_keys", d["$id"].(string), map[string]any{"encryptedCodeKeyData": nil})
		OK(w, map[string]any{
			"userId":                codeDoc["ownerUserId"],
			"encryptedCodeUserData": codeDoc["encryptedCodeUserData"],
			"encryptedCodeKeyData":  encKeyData,
		})
		return
	}
	Fail(w, http.StatusNotFound, "not_found", "No pre-keys available for this code")
}

// POST /keys/personal_code (personalCodeRestock) — store pre-keys only
func (s *Server) handlePersonalCodeRestock(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	s.storePreKeys(user.ID, body["keys"])
	OK(w, map[string]any{})
}

// POST /personal_code/update (personalCodeUpdate)
func (s *Server) handlePersonalCodeUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	body, ok := decodeBody(w, r)
	if !ok {
		return
	}
	keyID := str(body, "keyId")
	if keyID == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing keyId")
		return
	}
	codes, err := s.Docs.List("personal_ids", []store.Query{
		{Method: "equal", Attribute: "keyId", Values: []any{keyID}},
	})
	if err != nil || len(codes) == 0 {
		Fail(w, http.StatusNotFound, "not_found", "Personal code not found")
		return
	}
	for _, d := range codes {
		if d["ownerUserId"] != user.ID {
			continue
		}
		if enc, ok := body["encryptedCodeUserData"].(string); ok && enc != "" {
			_, _ = s.Docs.Update("personal_ids", d["$id"].(string), map[string]any{"encryptedCodeUserData": enc})
		}
		break
	}
	s.storePreKeys(user.ID, body["keys"])
	OK(w, map[string]any{})
}

// POST /personal_code/delete (personalCodeDelete)
func (s *Server) handlePersonalCodeDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	removed := s.revokeFor(user.ID)
	s.audit("api.personal_code.delete", user.ID, "")
	OK(w, map[string]any{"removed": removed})
}

func min(a, b int) int {
	if a < b {
		return a
	}
	return b
}

// decodeBody parses the JSON body, writing a 400 on failure.
func decodeBody(w http.ResponseWriter, r *http.Request) (map[string]any, bool) {
	var body map[string]any
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return nil, false
	}
	return body, true
}
