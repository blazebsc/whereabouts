package httpapi

import (
	"net/http"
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
