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
func (s *Server) Mux() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /config", s.handleConfig)
	mux.HandleFunc("POST /api-test", s.handleAPITest)
	mux.HandleFunc("POST /login", s.handleLoginDetails)
	mux.HandleFunc("POST /account", s.handleAccountCreate)
	mux.HandleFunc("POST /account/sessions/email", s.handleAccountLogin)
	mux.HandleFunc("POST /account/sessions", s.handleCreateSession)
	mux.HandleFunc("GET /account", s.handleAccountGet)
	mux.HandleFunc("GET /account/sessions", s.handleAccountSessionsList)
	mux.HandleFunc("DELETE /account/sessions/current", s.handleAccountSessionDelete)
	mux.HandleFunc("PUT /groups/block", s.requireUserWrap(s.handleGroupBlock))
	mux.HandleFunc("PATCH /user/email", s.handleAccountChangeEmail)
	mux.HandleFunc("PUT /v2/user/devices", s.requireUserWrap(s.handleUserDeviceUpdate))
	mux.HandleFunc("POST /user/reset", s.requireUserWrap(s.handleAccountReset))
	mux.HandleFunc("PATCH /account/email", s.handleAccountChangeEmail)
	mux.HandleFunc("POST /history-upload/history", s.requireUserWrap(s.handleHistoryUpload))
	mux.HandleFunc("POST /history/group/read", s.requireUserWrap(s.handleHistoryRead))
	mux.HandleFunc("POST /history/personal/read", s.requireUserWrap(s.handleHistoryRead))
	mux.HandleFunc("PUT /places", s.requireUserWrap(s.handlePlaceCreate))
	mux.HandleFunc("PATCH /places", s.requireUserWrap(s.handlePlaceUpdate))
	mux.HandleFunc("DELETE /places", s.requireUserWrap(s.handlePlaceDelete))
	mux.HandleFunc("POST /keys/group", s.requireUserWrap(s.handleKeysUpdateGroup))
	mux.HandleFunc("POST /sos", s.requireUserWrap(s.handleSOS))
	mux.HandleFunc("POST /privacy-zone/create", s.requireUserWrap(s.handlePrivacyZoneCreate))
	mux.HandleFunc("PATCH /privacy-zone/update", s.requireUserWrap(s.handlePrivacyZoneUpdate))
	mux.HandleFunc("DELETE /privacy-zone/delete", s.requireUserWrap(s.handlePrivacyZoneDelete))
	mux.HandleFunc("POST /personal-codes/restock", s.requireUserWrap(s.handlePersonalCodeRestock))
	mux.HandleFunc("POST /ping/focus/member", s.handleEventsAck)
	mux.HandleFunc("POST /ping/focus/group", s.handleEventsAck)
	mux.HandleFunc("POST /ping/focus/device", s.handleEventsAck)
	mux.HandleFunc("POST /ping/focus/space", s.handleEventsAck)
	mux.HandleFunc("POST /ping/refresh/member", s.handleEventsAck)
	mux.HandleFunc("POST /ping/refresh/device", s.handleEventsAck)
	mux.HandleFunc("POST /ping/events/places", s.handleEventsAck)
	mux.HandleFunc("POST /ping/events/battery/group", s.handleEventsAck)
	mux.HandleFunc("POST /ping/events/battery/space", s.handleEventsAck)
	mux.HandleFunc("POST /ping/events/status", s.handleEventsAck)
	mux.HandleFunc("PATCH /account/prefs", s.handleAccountPrefs)
	mux.HandleFunc("PATCH /account/password", s.handleAccountPassword)
	mux.HandleFunc("POST /account/recovery", s.handleStubOK)
	mux.HandleFunc("POST /account/verification", s.handleStubOK)
	mux.HandleFunc("POST /keys/user", s.requireUserWrap(s.handleKeysUpdateUser))
	mux.HandleFunc("POST /v2/user/config", s.requireUserWrap(s.handleUserConfig))
	mux.HandleFunc("POST /groups", s.requireUserWrap(s.handleGroupCreate))
	mux.HandleFunc("PUT /members", s.requireUserWrap(s.handleMemberCreate))
	mux.HandleFunc("PATCH /members", s.requireUserWrap(s.handleMemberUpdate))
	mux.HandleFunc("DELETE /members", s.requireUserWrap(s.handleMemberDelete))
	mux.HandleFunc("POST /location/group", s.requireUserWrap(s.handleLocationCreateGroup))
	mux.HandleFunc("POST /location/personal", s.requireUserWrap(s.handleLocationCreatePersonal))
	mux.HandleFunc("DELETE /location/group", s.requireUserWrap(s.handleLocationDeleteGroup))
	mux.HandleFunc("DELETE /location/personal", s.requireUserWrap(s.handleLocationDeletePersonal))
	mux.HandleFunc("PATCH /location-upload/locations", s.requireUserWrap(s.handleLocationPatch))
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
