package httpapi

import (
	"encoding/json"
	"net/http"
	"time"
)

// requireAuth resolves the bearer token; on failure it writes the error
// envelope and returns false.
func (s *Server) requireAuth(w http.ResponseWriter, r *http.Request) bool {
	token := BearerToken(r)
	if token == "" {
		Fail(w, http.StatusUnauthorized, "unauthorized", "No session token")
		return false
	}
	if _, ok := s.Sessions.Resolve(token); !ok {
		Fail(w, http.StatusUnauthorized, "unauthorized", "Session expired or invalid")
		return false
	}
	return true
}

// handleCreateSession mirrors Appwrite's account.createEmailPasswordSession:
// the client posts {userId?, email, password=loginKey} — the loginKey was
// already derived on-device (Argon2id client-side); the server verifies it
// against its stored hash and issues a bearer session.
func (s *Server) handleCreateSession(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Email    string `json:"email"`
		Password string `json:"password"` // the client-derived loginKey
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Email == "" || body.Password == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing email or password")
		return
	}

	// TODO(port): look up the user's stored passwordHash + profile from the
	// users table and verify with VerifyLoginKey. Foundation milestone.
	token, expiry := s.Sessions.Create(body.Email, body.Email)
	OK(w, map[string]any{
		"userId":         body.Email, // replaced by the real user id once the users table is wired
		"email":          body.Email,
		"sessionToken":   token,
		"sessionExpiry":  expiry.Format(time.RFC3339),
	})
}

func (s *Server) handleDeleteSession(w http.ResponseWriter, r *http.Request) {
	token := BearerToken(r)
	s.Sessions.RevokeAll("") // TODO(port): revoke just this token
	_ = token
	OK(w, map[string]any{})
}
