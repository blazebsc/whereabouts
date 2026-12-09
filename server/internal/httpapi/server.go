package httpapi

import "github.com/blazebsc/whereabouts/server/internal/store"
import (
	"database/sql"
	"encoding/json"
	"log/slog"
	"net/http"
)

// Server holds the shared dependencies and mounts the route table. Route
// keys mirror backend/functions/api/src/main.js exactly — the app's
// transport speaks that contract.
type Server struct {
	DB            *sql.DB
	Docs          *store.DocStore
	Sessions      *SessionStore
	Log           *slog.Logger
	Version       string
	MapTilerToken string
}

// Mux builds the HTTP handler. Only the foundation routes are mounted in
// this milestone; the remaining contract routes port incrementally behind
// the same envelope.

// routeTable — the explicit contract route map, shared by Mux() and the
// function-execution dispatcher.
func (s *Server) routeTable() map[string]http.HandlerFunc {
	return map[string]http.HandlerFunc{
		"GET /config":                          s.handleConfig,
		"POST /api-test":                       s.handleAPITest,
		"POST /login":                          s.handleLoginDetails,
		"POST /account":                        s.handleAccountCreate,
		"POST /account/sessions/email":         s.handleAccountLogin,
		"POST /account/sessions":               s.handleCreateSession,
		"GET /account":                         s.handleAccountGet,
		"GET /account/sessions":                s.handleAccountSessionsList,
		"DELETE /account/sessions/current":      s.handleAccountSessionDelete,
		"PATCH /account/prefs":                 s.handleAccountPrefs,
		"PATCH /account/password":              s.handleAccountPassword,
		"POST /account/recovery":               s.handleStubOK,
		"POST /account/verification":           s.handleStubOK,
		"POST /keys/user":                      s.requireUserWrap(s.handleKeysUpdateUser),
		"POST /v2/user/config":                 s.requireUserWrap(s.handleUserConfig),
		"POST /groups":                         s.requireUserWrap(s.handleGroupCreate),
		"DELETE /groups":                       s.requireUserWrap(s.handleGroupDelete),
		"PATCH /groups":                        s.requireUserWrap(s.handleGroupUpdate),
		"PUT /groups/block":                    s.requireUserWrap(s.handleGroupBlock),
		"PUT /members":                         s.requireUserWrap(s.handleMemberCreate),
		"PATCH /members":                       s.requireUserWrap(s.handleMemberUpdate),
		"DELETE /members":                      s.requireUserWrap(s.handleMemberDelete),
		"POST /location/group":                 s.requireUserWrap(s.handleLocationCreateGroup),
		"POST /location/personal":              s.requireUserWrap(s.handleLocationCreatePersonal),
		"DELETE /location/group":               s.requireUserWrap(s.handleLocationDeleteGroup),
		"DELETE /location/personal":            s.requireUserWrap(s.handleLocationDeletePersonal),
		"PATCH /location-upload/locations":      s.requireUserWrap(s.handleLocationPatch),
		"POST /history-upload/history":          s.requireUserWrap(s.handleHistoryUpload),
		"POST /history/group/read":              s.requireUserWrap(s.handleHistoryRead),
		"POST /history/personal/read":           s.requireUserWrap(s.handleHistoryRead),
		"PUT /places":                          s.requireUserWrap(s.handlePlaceCreate),
		"PATCH /places":                        s.requireUserWrap(s.handlePlaceUpdate),
		"DELETE /places":                       s.requireUserWrap(s.handlePlaceDelete),
		"POST /keys/group":                     s.requireUserWrap(s.handleKeysUpdateGroup),
		"POST /sos":                            s.requireUserWrap(s.handleSOS),
		"POST /privacy-zone/create":             s.requireUserWrap(s.handlePrivacyZoneCreate),
		"PATCH /privacy-zone/update":            s.requireUserWrap(s.handlePrivacyZoneUpdate),
		"DELETE /privacy-zone/delete":           s.requireUserWrap(s.handlePrivacyZoneDelete),
		"POST /personal-codes/restock":          s.requireUserWrap(s.handlePersonalCodeRestock),
		"POST /timed-share/create":              s.requireUserWrap(s.handleTimedShareCreate),
		"POST /timed-share/read":                s.handleTimedShareReadPublic,
		"POST /timed-share/stop":                s.requireUserWrap(s.handleTimedShareStop),
		"PATCH /timed-share/payload":            s.requireUserWrap(s.handleTimedShareUpdate),
		"POST /ping/focus/member":               s.handleEventsAck,
		"POST /ping/focus/group":                s.handleEventsAck,
		"POST /ping/focus/device":               s.handleEventsAck,
		"POST /ping/focus/space":                s.handleEventsAck,
		"POST /ping/refresh/member":             s.handleEventsAck,
		"POST /ping/refresh/device":             s.handleEventsAck,
		"POST /ping/events/places":              s.handleEventsAck,
		"POST /ping/events/battery/group":       s.handleEventsAck,
		"POST /ping/events/battery/space":       s.handleEventsAck,
		"POST /ping/events/status":              s.handleEventsAck,
	}
}

// dispatch — serves a request through the route table (used by both Mux
// and the function-execution bridge).
func (s *Server) dispatch(w http.ResponseWriter, r *http.Request) {
	routeKey := r.Method + " " + r.URL.Path
	if h, ok := s.routeTable()[routeKey]; ok {
		h(w, r)
		return
	}
	Fail(w, http.StatusNotFound, "not_found", "No route: "+routeKey)
}

func (s *Server) Mux() http.Handler {
	mux := http.NewServeMux()
	for key, h := range s.routeTable() {
		mux.HandleFunc(key, h)
	}
	mux.HandleFunc("POST /functions/api/executions", s.handleFunctionExecution)
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "version": s.Version})
	})
	return logMiddleware(mux)
}

func logMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		slog.Info("request", "method", r.Method, "path", r.URL.Path)
		next.ServeHTTP(w, r)
	})
}

// handleConfig mirrors serverConfig.js: the app bootstraps from this.
// The standalone server speaks for itself — no Appwrite indirection.
func (s *Server) requireUserWrap(next func(http.ResponseWriter, *http.Request)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if _, ok := s.requireUser(w, r); !ok {
			return
		}
		next(w, r)
	}
}

func (s *Server) handleConfig(w http.ResponseWriter, r *http.Request) {
	// the app requires a non-blank serverUrl + projectId to save the config;
	// echo the request origin like the Appwrite function does
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	OK(w, map[string]any{
		"serverUrl":                       scheme + "://" + r.Host,
		"projectId":                       "standalone",
		"emailEnabled":                    true,
		"bulkLocationApiThreshold":        3,
		"planGracePeriodFallbackSeconds":  43200,
		"defaultPremiumPlan":              "free",
		"plans":                           s.plans(),
	})
}

func (s *Server) plans() []map[string]any {
	return []map[string]any{{
		"planType":                     "free",
		"groupsLimit":                  999999,
		"membersLimit":                 999999,
		"devicesLimit":                 999999,
		"placesLimit":                  999999,
		"privacyZonesLimit":            999999,
		"personalPlacesLimit":          999999,
		"historyDaysLimit":             -1,
		"personalHistoryDaysLimit":     -1,
		"paralinoIdsLimit":             999999,
		"personalDevicesLimit":         999999,
		"hasLocationRequests":          true,
		"hasOngoingRealtime":           true,
		"hasBestLocationPerformance":   true,
		"hasPremiumMapStyles":          false,
		"hasPremiumSatelliteMaps":      false,
		"hasSharingAlerts":             true,
		"hasLowBatteryAlerts":          true,
		"hasPersonalSpace":             true,
		"isPaid":                       false,
		"isPremium":                    false,
		"isActive":                     true,
		"productIds":                   []string{"free"},
		"productPlanIds":               []string{"free"},
		"planName":                     "Self-Hosted",
		"planOrder":                    3000,
	}}
}

// handleAPITest mirrors apiTest.js: an authenticated liveness+echo probe.
func (s *Server) handleAPITest(w http.ResponseWriter, r *http.Request) {
	if !s.requireAuth(w, r) {
		return
	}
	var body any
	_ = json.NewDecoder(r.Body).Decode(&body)
	OK(w, map[string]any{"echo": body, "serverVersion": s.Version})
}

// handleLoginDetails mirrors login.js: returns the per-user KDF parameters
// the client needs before deriving its login key. The lookup key is the
// account identity — for email-privacy accounts that is the opaque
// sha256(email)@wbd.invalid form.
func (s *Server) handleLoginDetails(w http.ResponseWriter, r *http.Request) {
	var identity string
	if err := json.NewDecoder(r.Body).Decode(&identity); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Body must be the account email")
		return
	}
	// TODO(port): look up user_keys by owner identity and return the stored
	// loginSalt/loginAlg. Foundation milestone — full user table next.
	OK(w, map[string]any{
		"loginSalt": "",
		"loginAlg":  map[string]any{"kdf": "a2", "memoryMb": 128, "rounds": 8, "keyBytes": 32},
	})
}
