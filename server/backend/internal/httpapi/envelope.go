// Package httpapi implements the Whereabouts wire protocol: the exact JSON
// envelope the Android app's FunctionsApi parses. Shapes are contractual —
// see backend/functions/api/src/lib/envelope.js ("do not improve").
package httpapi

import (
	"encoding/json"
	"net/http"
)

// Envelope mirrors the function contract the clients were built against:
//
//	success: {"data": <payload>}
//	failure: {"data": {"type": ..., "message": ..., "code": ...}}
func OK(w http.ResponseWriter, data any) {
	writeJSON(w, http.StatusOK, map[string]any{"data": data})
}

// Fail writes an error envelope with the HTTP status mirroring the code.
func Fail(w http.ResponseWriter, code int, errType, message string) {
	writeJSON(w, code, map[string]any{
		"data": map[string]any{"type": errType, "message": message, "code": code},
	})
}

func writeJSON(w http.ResponseWriter, status int, body any) {
	// json.Marshal (not Encoder) — no trailing newline, which would corrupt
	// the responseBody field when the client parses it
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	b, _ := json.Marshal(body)
	_, _ = w.Write(b)
}

// ReadBody decodes a JSON request body into T. The app sends JSON objects;
// POST /login sends a bare JSON string (the email) — handled by callers.
func ReadBody[T any](r *http.Request) (T, error) {
	var out T
	err := json.NewDecoder(r.Body).Decode(&out)
	return out, err
}
