package httpapi

// POST /functions/{functionId}/executions — the Appwrite function-execution
// protocol the vendored SDK speaks. Translates the wrapped request into an
// internal route dispatch so the app's existing code works unchanged.

import (
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/blazebsc/whereabouts/server/internal/store"
)

type executionRequest struct {
	Body    string         `json:"body"`
	Async   bool           `json:"async"`
	Path    string         `json:"path"`
	Method  string         `json:"method"`
	Headers map[string]any `json:"headers"`
}

func (s *Server) handleFunctionExecution(w http.ResponseWriter, r *http.Request) {
	// public routes (signup, login, config) skip auth — same as the JS function
	var userID string
	if token, ok := s.resolveSession(r); ok {
		if rec, found := s.Sessions.Resolve(token); found {
			userID = rec.UserID
		}
	}

	var exec executionRequest
	if err := json.NewDecoder(r.Body).Decode(&exec); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid execution request")
		return
	}
	if exec.Method == "" {
		exec.Method = "POST"
	}
	if exec.Path == "" {
		exec.Path = "/"
	}

	// build the internal request
	var bodyReader io.Reader
	if exec.Body != "" {
		bodyReader = strings.NewReader(exec.Body)
	}
	internalReq, err := http.NewRequest(exec.Method, "http://internal"+exec.Path, bodyReader)
	if err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid request")
		return
	}
	internalReq.Header.Set("Content-Type", "application/json")
	for k, v := range exec.Headers {
		internalReq.Header.Set(k, fmt.Sprint(v))
	}
	// forward the session cookie — the internal dispatch needs it for auth
	if c, err := r.Cookie(sessionCookie); err == nil {
		internalReq.AddCookie(c)
	}

	// dispatch through a response-capturing recorder
	recorder := &captureResponse{headers: http.Header{}}
	routeKey := exec.Method + " " + exec.Path

	handler := s.routeFor(routeKey)
	if handler == nil {
		// suffix match (location-upload etc.)
		suffix := exec.Path
		if idx := strings.LastIndex(suffix, "/"); idx >= 0 {
			suffix = suffix[idx:]
		}
		for key, h := range s.routeTable() {
			if strings.HasSuffix(key, suffix) && strings.HasPrefix(key, exec.Method) {
				handler = h
				break
			}
		}
	}

	statusCode := http.StatusNotFound
	respBody := `{"data":{"type":"not_found","message":"No route: ` + routeKey + `","code":404}}`
	if handler != nil {
		handler(recorder, internalReq)
		respBody = recorder.body.String()
		statusCode = recorder.status
		if statusCode == 0 {
			statusCode = http.StatusOK
		}
	}
	slog.Info("execution", "inner", routeKey, "status", statusCode)

	// full Execution shape — the SDK's Execution.from() strictly casts
	// trigger/status, so every field must be present and valid
	now := time.Now().UTC().Format("2006-01-02T15:04:05.000Z")
	writeJSON(w, http.StatusOK, map[string]any{
		"$id":                store.NewID(),
		"$createdAt":         now,
		"$updatedAt":         now,
		"$permissions":       []any{},
		"resourceId":         "api",
		"resourceType":       "functions",
		"deploymentId":       "",
		"trigger":            "http",
		"status":             "completed",
		"requestMethod":      exec.Method,
		"requestPath":        exec.Path,
		"requestHeaders":     []any{},
		"responseStatusCode": statusCode,
		"responseBody":       respBody,
		"responseHeaders":    []any{},
		"logs":               "",
		"errors":             "",
		"duration":           0.01,
		"userId":             userID,
	})
}

type captureResponse struct {
	status  int
	headers http.Header
	body    strings.Builder
}

func (c *captureResponse) Header() http.Header { return c.headers }
func (c *captureResponse) WriteHeader(code int) {
	if c.status == 0 {
		c.status = code
	}
}
func (c *captureResponse) Write(b []byte) (int, error) {
	if c.status == 0 {
		c.status = http.StatusOK
	}
	return c.body.Write(b)
}

// routeFor + routes expose the route table for the execution dispatcher.
func (s *Server) routeFor(routeKey string) http.HandlerFunc {
	if h, ok := s.routeTable()[routeKey]; ok {
		return h
	}
	return nil
}
