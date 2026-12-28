package httpapi

import (
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"runtime/debug"
	"strings"
	"time"

	"golang.org/x/crypto/blake2b"

	"app/admin"
	"app/store"
)

// Server holds the shared dependencies and mounts the route table. Route
// keys mirror backend/functions/api/src/main.js exactly — the app's
// transport speaks that contract.
type Server struct {
	DB                 *sql.DB
	Docs               *store.DocStore
	Sessions           *SessionStore
	Log                *slog.Logger
	Version            string
	MapTilerToken      string
	Admin              *admin.Admin
	ReqLog             *admin.RequestLog
	AuthGuard          *LoginGuard
	SpeedLimitPackPath string
}

// Mux builds the HTTP handler. Only the foundation routes are mounted in
// this milestone; the remaining contract routes port incrementally behind
// the same envelope.

// routeTable — the explicit contract route map, shared by Mux() and the
// function-execution dispatcher.
func (s *Server) routeTable() map[string]http.HandlerFunc {
	return map[string]http.HandlerFunc{
		"GET /config":                      s.handleConfig,
		"POST /api-test":                   s.handleAPITest,
		"POST /login":                      s.handleLoginDetails,
		"POST /account":                    s.handleAccountCreate,
		"POST /account/sessions/email":     s.handleAccountLogin,
		"GET /account":                     s.handleAccountGet,
		"GET /account/sessions":            s.handleAccountSessionsList,
		"GET /account/sessions/current":    s.handleAccountSessionGet,
		"PUT /account/sessions/current":    s.handleAccountSessionRenew,
		"DELETE /account/sessions/current": s.handleAccountSessionDelete,
		"PATCH /account/prefs":             s.handleAccountPrefs,
		"PATCH /account/password":          s.handleAccountPassword,
		"PATCH /user/email":                s.handleAccountChangeEmail,
		"POST /user/reset":                 s.requireUserWrap(s.handleAccountReset),
		"DELETE /user":                     s.requireUserWrap(s.handleAccountDelete),
		"DELETE /user/devices":             s.requireUserWrap(s.handleUserDeviceDelete),
		"POST /account/recovery":           s.handleRecoveryUnavailable,
		"PUT /account/recovery":            s.handleRecoveryUnavailable,
		"POST /account/verification":       s.handleStubOK,
		"PUT /account/verification":        s.handleStubOK,
		"POST /keys/user":                  s.requireUserWrap(s.handleKeysUpdateUser),
		"POST /v2/user/config":             s.requireUserWrap(s.handleUserConfig),
		"POST /groups":                     s.requireUserWrap(s.handleGroupCreate),
		"DELETE /groups":                   s.requireUserWrap(s.handleGroupDelete),
		"PATCH /groups":                    s.requireUserWrap(s.handleGroupUpdate),
		"PUT /groups/block":                s.requireUserWrap(s.handleGroupBlock),
		"PUT /members/block":               s.requireUserWrap(s.handleMemberBlock),
		"PUT /members":                     s.requireUserWrap(s.handleMemberCreate),
		"PATCH /members":                   s.requireUserWrap(s.handleMemberUpdate),
		"DELETE /members":                  s.requireUserWrap(s.handleMemberDelete),
		"POST /location/group":             s.requireUserWrap(s.handleLocationCreateGroup),
		"POST /location/personal":          s.requireUserWrap(s.handleLocationCreatePersonal),
		"DELETE /location/group":           s.requireUserWrap(s.handleLocationDeleteGroup),
		"DELETE /location/personal":        s.requireUserWrap(s.handleLocationDeletePersonal),
		"PATCH /location-upload/locations": s.requireUserWrap(s.handleLocationPatch),
		"POST /history-upload/history":     s.requireUserWrap(s.handleHistoryUpload),
		"POST /history/group/read":         s.requireUserWrap(s.handleHistoryReadGroup),
		"POST /history/personal/read":      s.requireUserWrap(s.handleHistoryReadPersonal),
		"PATCH /history/group":             s.requireUserWrap(s.handleHistoryUpdateGroup),
		"PATCH /history/personal":          s.requireUserWrap(s.handleHistoryUpdatePersonal),
		"DELETE /history/group":            s.requireUserWrap(s.handleHistoryDeleteGroup),
		"DELETE /history/personal":         s.requireUserWrap(s.handleHistoryDeletePersonal),
		"PUT /places":                      s.requireUserWrap(s.handlePlaceCreate),
		"PATCH /places":                    s.requireUserWrap(s.handlePlaceUpdate),
		"DELETE /places":                   s.requireUserWrap(s.handlePlaceDelete),
		"POST /keys/group":                 s.requireUserWrap(s.handleKeysUpdateGroup),
		"POST /keys/member":                s.requireUserWrap(s.handleKeysUpdateMember),
		"POST /keys/personal_group_key":    s.requireUserWrap(s.handleKeysUpdatePersonalGroupKey),
		"POST /keys/location":              s.requireUserWrap(s.handleKeysUpdateLocation),
		"POST /keys/space":                 s.requireUserWrap(s.handleKeysUpdateSpace),
		"POST /sos":                        s.requireUserWrap(s.handleSOS),
		"POST /sos/ack":                    s.requireUserWrap(s.handleSOSAck),
		"PUT /privacy-zones":               s.requireUserWrap(s.handlePrivacyZoneCreate),
		"PATCH /privacy-zones":             s.requireUserWrap(s.handlePrivacyZoneUpdate),
		"DELETE /privacy-zones":            s.requireUserWrap(s.handlePrivacyZoneDelete),
		"POST /places/search":              s.requireUserWrap(s.handlePlacesSearch),
		"POST /personal_code":              s.requireUserWrap(s.handlePersonalCodeCreate),
		"POST /personal_code/read":         s.requireUserWrap(s.handlePersonalCodeRead),
		"POST /keys/personal_code":         s.requireUserWrap(s.handlePersonalCodeRestock),
		"PATCH /personal_code":             s.requireUserWrap(s.handlePersonalCodeUpdate),
		"DELETE /personal_code":            s.requireUserWrap(s.handlePersonalCodeDelete),
		"PUT /v2/user/devices":             s.requireUserWrap(s.handleUserDeviceRegister),
		"POST /timed-share/create":         s.requireUserWrap(s.handleTimedShareCreate),
		"POST /timed-share/read":           s.handleTimedShareReadPublic,
		"POST /timed-share/stop":           s.requireUserWrap(s.handleTimedShareStop),
		"PATCH /timed-share/payload":       s.requireUserWrap(s.handleTimedShareUpdate),
		"POST /ping/focus/member":          s.handlePingFocusMember,
		"POST /ping/focus/group":           s.handlePingFocusGroup,
		"POST /ping/focus/device":          s.handlePingFocusDevice,
		"POST /ping/focus/space":           s.handlePingFocusSpace,
		"POST /ping/refresh/member":        s.handlePingRefreshMember,
		"POST /ping/refresh/device":        s.handlePingRefreshDevice,
		"POST /refresh/member":             s.handlePingRefreshMember,
		"POST /refresh/device":             s.handlePingRefreshDevice,
		"PATCH /alerts/place":              s.requireUserWrap(s.handleAlertsPlace),
		"PATCH /alerts/battery/group":      s.requireUserWrap(s.handleAlertsBatteryGroup),
		"PATCH /alerts/battery/space":      s.requireUserWrap(s.handleAlertsBatterySpace),
		"POST /ping/events/places":         s.requireUserWrap(s.handleEventsPlaces),
		"POST /ping/events/battery/group":  s.requireUserWrap(s.handleEventsBatteryGroup),
		"POST /ping/events/battery/space":  s.requireUserWrap(s.handleEventsBatterySpace),
		"POST /ping/events/status":         s.requireUserWrap(s.handleEventsStatus),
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
	if s.Admin != nil {
		if am := s.Admin.Mux(); am != nil {
			mux.Handle("/admin", am)
			mux.Handle("/admin/", am)
		}
	}
	mux.HandleFunc("POST /functions/api/executions", s.handleFunctionExecution)
	// revoke one session by id (the literal /current route above wins for "current")
	mux.HandleFunc("DELETE /account/sessions/{sessionId}", s.handleAccountSessionDeleteByID)
	// TablesDB REST — the app's DocumentsApi reads docs directly
	mux.HandleFunc("GET /tablesdb/{db}/tables/{table}/rows", s.requireUserWrap(s.handleRowsList))
	mux.HandleFunc("GET /tablesdb/{db}/tables/{table}/rows/{rowId}", s.requireUserWrap(s.handleRowsGet))
	mux.HandleFunc("PATCH /tablesdb/{db}/tables/{table}/rows/{rowId}", s.requireUserWrap(s.handleRowsUpdate))
	mux.HandleFunc("DELETE /tablesdb/{db}/tables/{table}/rows/{rowId}", s.requireUserWrap(s.handleRowsDelete))
	// encrypted blob storage (profile photos / group images)
	mux.HandleFunc("PUT /storage/buckets/{bucketId}/files/{fileId}", s.handleStorageUpload)
	mux.HandleFunc("POST /storage/buckets/{bucketId}/files", s.handleStorageUpload)
	mux.HandleFunc("GET /storage/buckets/{bucketId}/files/{fileId}/download", s.handleStorageDownload)
	mux.HandleFunc("GET /storage/buckets/{bucketId}/files/{fileId}", s.handleStorageMetadata)
	mux.HandleFunc("DELETE /storage/buckets/{bucketId}/files/{fileId}", s.handleStorageDelete)

	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "version": s.Version})
	})
	mux.HandleFunc("GET /speed-limits/pack", s.handleSpeedLimitPack)
	// root: minimal 200 for the app's connectivity ping (HEAD serverUrl)
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{
			"service": "whereabouts", "status": "ok", "version": s.Version, "admin": "/admin/",
		})
	})
	// clients prefix every call with /v1 — strip it so
	// /v1/account, /v1/functions/api/executions etc. resolve to the same
	// handlers as their bare paths. REST calls (Account service) expect
	// bare shapes (User/Session at top level), so responses that
	// carry the {"data": ...} envelope are unwrapped on the way out.
	v1 := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/v1/") {
			r.URL.Path = strings.TrimPrefix(r.URL.Path, "/v1")
			// binary downloads must stream through untouched (a ciphertext
			// body could otherwise be mistaken for an enveloped JSON reply)
			if strings.HasPrefix(r.URL.Path, "/storage/") && strings.HasSuffix(r.URL.Path, "/download") {
				if !limitBody(w, r) {
					return
				}
				mux.ServeHTTP(w, r)
				return
			}
			// /login is a function-style route called directly (non-SDK):
			// the client parses the full {"data": ...} envelope there.
			bw := &bareWriter{ResponseWriter: w, keepEnvelope: r.URL.Path == "/login"}
			if !limitBody(bw, r) {
				return
			}
			mux.ServeHTTP(bw, r)
			return
		}
		if !limitBody(w, r) {
			return
		}
		mux.ServeHTTP(w, r)
	})
	// maintenance mode: when the panel flags it, only /admin, /health and
	// /config respond — everything else gets a 503
	handler := http.Handler(v1)
	if s.Admin != nil && s.Admin.Config != nil {
		handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if s.Admin.Config.Get().MaintenanceMode &&
				!strings.HasPrefix(r.URL.Path, "/admin") &&
				r.URL.Path != "/health" && r.URL.Path != "/config" {
				Fail(w, http.StatusServiceUnavailable, "maintenance_mode", "Server is in maintenance mode")
				return
			}
			v1.ServeHTTP(w, r)
		})
	}
	return recoverMiddleware(securityHeaders(logMiddleware(handler, s.ReqLog)))
}

// bodyLimitForPath caps request bodies per endpoint so a single large/fast
// request cannot exhaust memory.
func bodyLimitForPath(path string) int64 {
	switch {
	case strings.HasSuffix(path, "/history-upload/history"):
		return 16 << 20
	case path == "/login", path == "/account", strings.HasSuffix(path, "/account/sessions/email"),
		strings.HasSuffix(path, "/account/recovery"), strings.HasSuffix(path, "/account/verification"):
		return 64 << 10
	case strings.HasPrefix(path, "/admin/api/"):
		return 1 << 20
	case strings.HasPrefix(path, "/storage/"):
		return 8 << 20
	default:
		return 2 << 20
	}
}

// limitBody enforces the per-path body limit; returns false when the request
// was rejected (413 written to w).
func limitBody(w http.ResponseWriter, r *http.Request) bool {
	limit := bodyLimitForPath(r.URL.Path)
	if r.ContentLength > limit {
		Fail(w, http.StatusRequestEntityTooLarge, "payload_too_large", "Request body too large")
		return false
	}
	if r.Body != nil {
		r.Body = http.MaxBytesReader(w, r.Body, limit)
	}
	return true
}

// securityHeaders adds baseline browser hardening headers. HSTS is only sent
// when the request was served over HTTPS (directly or via a trusted proxy).
func securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("X-Frame-Options", "DENY")
		if strings.HasPrefix(r.URL.Path, "/admin") {
			h.Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
		}
		if isHTTPSRequest(r) {
			h.Set("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
		}
		next.ServeHTTP(w, r)
	})
}

// trackingWriter records whether a response started, so panic recovery can
// still emit a JSON 500 when nothing was written yet.
type trackingWriter struct {
	http.ResponseWriter
	wrote bool
}

func (t *trackingWriter) WriteHeader(code int) {
	t.wrote = true
	t.ResponseWriter.WriteHeader(code)
}

func (t *trackingWriter) Write(b []byte) (int, error) {
	t.wrote = true
	return t.ResponseWriter.Write(b)
}

// recoverMiddleware turns handler panics into logged 500 responses instead of
// dropped connections.
func recoverMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		tw := &trackingWriter{ResponseWriter: w}
		defer func() {
			if rec := recover(); rec != nil {
				slog.Error("panic recovered", "method", r.Method, "path", r.URL.Path,
					"panic", rec, "stack", string(debug.Stack()))
				if !tw.wrote {
					Fail(w, http.StatusInternalServerError, "general_error", "Internal server error")
				}
			}
		}()
		next.ServeHTTP(tw, r)
	})
}

// bareWriter unwraps the {"data": ...} envelope so responses match the
// REST shapes the clients parse.
type bareWriter struct {
	http.ResponseWriter
	keepEnvelope bool
}

func (b *bareWriter) Write(p []byte) (int, error) {
	if b.keepEnvelope {
		return b.ResponseWriter.Write(p)
	}
	var m map[string]json.RawMessage
	if err := json.Unmarshal(p, &m); err == nil {
		if inner, ok := m["data"]; ok && len(m) == 1 {
			return b.ResponseWriter.Write(inner)
		}
	}
	return b.ResponseWriter.Write(p)
}

func logMiddleware(next http.Handler, reqLog *admin.RequestLog) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		slog.Info("request", "method", r.Method, "path", r.URL.Path)
		if reqLog != nil && !strings.HasPrefix(r.URL.Path, "/admin") {
			reqLog.Add(r.Method + " " + r.URL.Path)
		}
		next.ServeHTTP(w, r)
	})
}

// handleConfig mirrors serverConfig.js: the app bootstraps from this.
// The standalone server speaks for itself — no indirection.
func (s *Server) requireUserWrap(next func(http.ResponseWriter, *http.Request)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if _, ok := s.requireUser(w, r); !ok {
			return
		}
		next(w, r)
	}
}

// apiVersion is the wire-contract version advertised in /config.
// Bump only on breaking contract changes; clients warn on mismatch.
const apiVersion = 1

func (s *Server) handleConfig(w http.ResponseWriter, r *http.Request) {
	// the app requires a non-blank serverUrl + projectId to save the config;
	// echo the request origin like the original function does
	scheme := "http"
	if isHTTPSRequest(r) {
		scheme = "https"
	}
	host := r.Host
	if peerIsLocalProxy(r) {
		if fh := r.Header.Get("X-Forwarded-Host"); fh != "" {
			host = fh
		}
	}
	cfg := admin.Settings{EmailEnabled: true, BulkLocationAPIThreshold: 3,
		PlanGracePeriodFallbackSecs: 43200, DefaultPremiumPlan: "free"}
	if s.Admin != nil && s.Admin.Config != nil {
		cfg = s.Admin.Config.Get()
	}
	OK(w, map[string]any{
		"serverUrl":                      scheme + "://" + host,
		"projectId":                      "standalone",
		"apiVersion":                     apiVersion,
		"emailEnabled":                   cfg.EmailEnabled,
		"passwordResetEnabled":           false,
		"bulkLocationApiThreshold":       cfg.BulkLocationAPIThreshold,
		"planGracePeriodFallbackSeconds": cfg.PlanGracePeriodFallbackSecs,
		"defaultPremiumPlan":             cfg.DefaultPremiumPlan,
		"plans":                          s.plans(),
	})
}

// plans returns every plan the panel configures (the default plan included
// first-class), so multi-plan admin configs are actually delivered to clients.
func (s *Server) plans() []map[string]any {
	defaultPlan := admin.PlanConfig{
		PlanType: "free", GroupsLimit: 999999, MembersLimit: 999999,
		DevicesLimit: 999999, PlacesLimit: 999999, PrivacyZonesLimit: 999999,
		PersonalPlacesLimit: 999999, HistoryDaysLimit: -1,
		PersonalHistoryDaysLimit: -1, ParalinoIdsLimit: 999999,
		PersonalDevicesLimit: 999999, HasLocationRequests: true,
		HasOngoingRealtime: true, HasBestLocationPerformance: true,
		HasSharingAlerts: true, HasLowBatteryAlerts: true, HasPersonalSpace: true,
	}
	plans := []admin.PlanConfig{defaultPlan}
	defaultName := "free"
	if s.Admin != nil && s.Admin.Config != nil {
		cfg := s.Admin.Config.Get()
		if len(cfg.Plans) > 0 {
			plans = cfg.Plans
		}
		if cfg.DefaultPremiumPlan != "" {
			defaultName = cfg.DefaultPremiumPlan
		}
	}
	out := make([]map[string]any, 0, len(plans))
	for i, p := range plans {
		isDefault := p.PlanType == defaultName
		planName := "Self-Hosted"
		if !isDefault {
			planName = p.PlanType
		}
		out = append(out, map[string]any{
			"planType":                   p.PlanType,
			"groupsLimit":                p.GroupsLimit,
			"membersLimit":               p.MembersLimit,
			"devicesLimit":               p.DevicesLimit,
			"placesLimit":                p.PlacesLimit,
			"privacyZonesLimit":          p.PrivacyZonesLimit,
			"personalPlacesLimit":        p.PersonalPlacesLimit,
			"historyDaysLimit":           p.HistoryDaysLimit,
			"personalHistoryDaysLimit":   p.PersonalHistoryDaysLimit,
			"paralinoIdsLimit":           p.ParalinoIdsLimit,
			"personalDevicesLimit":       p.PersonalDevicesLimit,
			"hasLocationRequests":        p.HasLocationRequests,
			"hasOngoingRealtime":         p.HasOngoingRealtime,
			"hasBestLocationPerformance": p.HasBestLocationPerformance,
			"hasPremiumMapStyles":        false,
			"hasPremiumSatelliteMaps":    false,
			"hasSharingAlerts":           p.HasSharingAlerts,
			"hasLowBatteryAlerts":        p.HasLowBatteryAlerts,
			"hasPersonalSpace":           p.HasPersonalSpace,
			"isPaid":                     !isDefault,
			"isPremium":                  !isDefault,
			"isActive":                   true,
			"productIds":                 []string{p.PlanType},
			"productPlanIds":             []string{p.PlanType},
			"planName":                   planName,
			"planOrder":                  (i + 1) * 1000,
		})
	}
	return out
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
	detailsKey := "login-details|" + clientIP(r)
	if !s.AuthGuard.Allow(detailsKey, 20, time.Minute) {
		Fail(w, http.StatusTooManyRequests, "rate_limited", "Too many attempts, try again later")
		return
	}
	s.AuthGuard.RecordFailure(detailsKey, time.Minute)
	identity := parseLoginEmail(r)
	if identity == "" || !strings.Contains(identity, "@") {
		Fail(w, http.StatusBadRequest, "validation_error", "Body must be the account email")
		return
	}
	var userID string
	_ = s.DB.QueryRow(`SELECT "$id" FROM "users" WHERE "email" = ? LIMIT 1`, identity).Scan(&userID)
	if userID == "" {
		// email-privacy accounts are stored under the opaque identity
		// (blake2b-256 of the normalized email, upper-hex @wbd.invalid) —
		// resolve it so the caller gets this account's real KDF params
		// instead of the defaults (which derive a login key that can
		// never match the stored hash)
		opaque := opaqueIdentity(identity)
		_ = s.DB.QueryRow(`SELECT "$id" FROM "users" WHERE "email" = ? LIMIT 1`, opaque).Scan(&userID)
		if userID == "" {
			// desktop-derived opaque emails are lowercase hex (platform
			// hex case differs) — accept both
			_ = s.DB.QueryRow(`SELECT "$id" FROM "users" WHERE "email" = ? LIMIT 1`, strings.ToLower(opaque)).Scan(&userID)
		}
	}

	loginSalt := ""
	loginAlg := map[string]any{"encoding": "b64u", "kdf": "a2", "memoryMb": 64, "rounds": 3, "keyBytes": 32}
	if userID != "" {
		keys, err := s.Docs.List("user_keys", []store.Query{
			{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
			{Method: "orderDesc", Attribute: "userKeyVersion"},
			{Method: "limit", Values: []any{1}},
		})
		if err == nil && len(keys) > 0 {
			if s_, ok := keys[0]["loginSalt"].(string); ok {
				loginSalt = s_
			}
			if a, ok := keys[0]["loginAlg"].(string); ok && a != "" {
				var parsed map[string]any
				if json.Unmarshal([]byte(a), &parsed) == nil && len(parsed) > 0 {
					loginAlg = parsed
				}
			}
		}
	}
	OK(w, map[string]any{"loginSalt": loginSalt, "loginAlg": loginAlg})
}

// opaqueIdentity mirrors the client's deriveInternalEmail: blake2b-256 of
// the trimmed, lowercased email as upper-case hex + "@wbd.invalid".
func opaqueIdentity(email string) string {
	sum := blake2b.Sum256([]byte(strings.ToLower(strings.TrimSpace(email))))
	return strings.ToUpper(hex.EncodeToString(sum[:])) + "@wbd.invalid"
}

// parseLoginEmail mirrors login.js parseEmail: raw text, a JSON-quoted
// string, or {"email": ...} all resolve to the identity.
func parseLoginEmail(r *http.Request) string {
	raw, err := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	if err != nil {
		return ""
	}
	t := strings.TrimSpace(string(raw))
	if t == "" {
		return ""
	}
	if strings.HasPrefix(t, "{") {
		var m map[string]any
		if json.Unmarshal([]byte(t), &m) == nil {
			if e, ok := m["email"].(string); ok {
				return strings.TrimSpace(e)
			}
		}
		return ""
	}
	if strings.HasPrefix(t, "\"") && strings.HasSuffix(t, "\"") && len(t) >= 2 {
		var s string
		if json.Unmarshal([]byte(t), &s) == nil {
			return strings.TrimSpace(s)
		}
	}
	return t
}
