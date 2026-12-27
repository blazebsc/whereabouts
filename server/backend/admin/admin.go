package admin

// The admin panel: a built (vite/Cleopatra) HTML UI in internal/admin/static
// plus a JSON API under /admin/api. Rebuild the UI with:
//
//	cd server/admin-ui && pnpm run build
//
// Auth: the operator posts the admin token once to /admin/login; the server
// sets an HttpOnly cookie and every later request is authenticated by it.
// The token is never stored client-side in JS.

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"app/store"
)

// sessionCookie is distinct from the app's user-session cookie so the two
// cookie jars can never be confused or leak across scopes.
const sessionCookie = "a_session_admin"

const (
	adminLoginMaxAttempts = 10
	adminLoginWindow      = 15 * time.Minute
)

// ValidateToken rejects weak admin tokens. Empty token disables the panel.
func ValidateToken(token string) error {
	if token == "" {
		return nil
	}
	if len(token) < 16 {
		return fmt.Errorf("ADMIN_TOKEN must be at least 16 characters")
	}
	return nil
}

// loginAllowed reports whether ip may attempt another admin login. Counters
// live in SQLite (rate_limits, shared with the app limiter) so a restart does
// not reset an ongoing guess lockout.
func (a *Admin) loginAllowed(ip string) bool {
	if a.DB == nil {
		return true
	}
	now := time.Now().Unix()
	_, _ = a.DB.Exec(`DELETE FROM "rate_limits" WHERE ? - "windowStart" > 86400`, now)
	var count, start int64
	err := a.DB.QueryRow(
		`SELECT "count", "windowStart" FROM "rate_limits" WHERE "key" = ?`, "admin-login|"+ip,
	).Scan(&count, &start)
	if err != nil {
		return true
	}
	if now-start > int64(adminLoginWindow.Seconds()) {
		return true
	}
	return count < adminLoginMaxAttempts
}

func (a *Admin) recordLoginFailure(ip string) {
	if a.DB == nil {
		return
	}
	now := time.Now().Unix()
	ws := int64(adminLoginWindow.Seconds())
	_, _ = a.DB.Exec(`INSERT INTO "rate_limits" ("key", "count", "windowStart", "windowSeconds")
		VALUES (?, 1, ?, ?)
		ON CONFLICT("key") DO UPDATE SET
			"count" = CASE WHEN ? - "windowStart" > "windowSeconds" THEN 1 ELSE "count" + 1 END,
			"windowStart" = CASE WHEN ? - "windowStart" > "windowSeconds" THEN ? ELSE "windowStart" END,
			"windowSeconds" = excluded."windowSeconds"`,
		"admin-login|"+ip, now, ws, now, now, now)
}

func (a *Admin) resetLoginFailure(ip string) {
	if a.DB == nil {
		return
	}
	_, _ = a.DB.Exec(`DELETE FROM "rate_limits" WHERE "key" = ?`, "admin-login|"+ip)
}

// adminClientIP returns the caller IP; X-Forwarded-For is trusted only from a
// local/reverse-proxy peer (otherwise clients could spoof it).
func adminClientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" && peerIsLocal(host) {
		if i := strings.Index(xff, ","); i > 0 {
			return strings.TrimSpace(xff[:i])
		}
		return strings.TrimSpace(xff)
	}
	return host
}

func peerIsLocal(host string) bool {
	ip := net.ParseIP(host)
	if ip == nil {
		return false
	}
	return ip.IsLoopback() || ip.IsPrivate()
}

// adminIsHTTPS mirrors the API's HTTPS detection for cookie Secure flags.
func adminIsHTTPS(r *http.Request) bool {
	if r.TLS != nil {
		return true
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	return peerIsLocal(host) && strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https")
}

// Admin wires the panel: DB, token, live config, request log.
type Admin struct {
	DB      *sql.DB
	DBPath  string
	Token   string
	Config  *ConfigStore
	ReqLog  *RequestLog
	Log     *slog.Logger
	Start   time.Time
	Version string

	// TOTPSecret enables optional RFC 6238 2FA on admin login when non-empty.
	TOTPSecret   []byte
	totpMu       sync.Mutex
	totpLastStep int64
}

// RequestLog — a small ring buffer of recent requests.
type RequestLog struct {
	mu  sync.Mutex
	buf []logLine
	max int
}

type logLine struct {
	Time string `json:"time"`
	Text string `json:"text"`
}

// NewRequestLog builds the ring buffer.
func NewRequestLog(max int) *RequestLog { return &RequestLog{max: max} }

// Add appends a request line.
func (l *RequestLog) Add(line string) {
	if l == nil {
		return
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	l.buf = append(l.buf, logLine{Time: time.Now().UTC().Format("15:04:05"), Text: line})
	if len(l.buf) > l.max {
		l.buf = l.buf[len(l.buf)-l.max:]
	}
}

// Tail returns the last n lines.
func (l *RequestLog) Tail(n int) []logLine {
	if l == nil {
		return nil
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	if n > len(l.buf) {
		n = len(l.buf)
	}
	out := make([]logLine, n)
	copy(out, l.buf[len(l.buf)-n:])
	return out
}

// Mux returns the /admin handler subtree, or nil when the token is unset
// (the panel is disabled).
func (a *Admin) Mux() http.Handler {
	if a.Token == "" {
		return nil
	}
	mux := http.NewServeMux()

	// the page + its assets: unguarded (no secrets in them)
	mux.HandleFunc("GET /admin", a.serveStatic)
	mux.HandleFunc("GET /admin/", a.serveStatic)

	// login: exchange the token for a cookie
	mux.HandleFunc("POST /admin/login", a.login)

	// logout: clear the cookie
	mux.HandleFunc("POST /admin/logout", a.logout)

	// everything under /admin/api carries the token guard
	mux.HandleFunc("GET /admin/api/health", a.guard(a.apiHealth))
	mux.HandleFunc("GET /admin/api/stats", a.guard(a.apiStats))
	mux.HandleFunc("GET /admin/api/users", a.guard(a.apiUsers))
	mux.HandleFunc("GET /admin/api/user/detail", a.guard(a.apiUserDetail))
	mux.HandleFunc("POST /admin/api/users/revoke", a.guard(a.apiUserRevoke))
	mux.HandleFunc("POST /admin/api/users/delete", a.guard(a.apiUserDelete))
	mux.HandleFunc("GET /admin/api/groups", a.guard(a.apiGroups))
	mux.HandleFunc("GET /admin/api/group/detail", a.guard(a.apiGroupDetail))
	mux.HandleFunc("POST /admin/api/groups/delete", a.guard(a.apiGroupDelete))
	mux.HandleFunc("GET /admin/api/sessions", a.guard(a.apiSessions))
	mux.HandleFunc("POST /admin/api/sessions/revoke", a.guard(a.apiRevokeAllSessions))
	mux.HandleFunc("GET /admin/api/shares", a.guard(a.apiShares))
	mux.HandleFunc("POST /admin/api/shares/delete", a.guard(a.apiShareDelete))
	mux.HandleFunc("GET /admin/api/notifications", a.guard(a.apiNotifications))
	mux.HandleFunc("GET /admin/api/config", a.guard(a.apiConfigGet))
	mux.HandleFunc("POST /admin/api/config", a.guard(a.apiConfigSet))
	mux.HandleFunc("GET /admin/api/log", a.guard(a.apiLog))
	mux.HandleFunc("GET /admin/api/audit", a.guard(a.apiAudit))
	mux.HandleFunc("POST /admin/api/purge", a.guard(a.apiPurge))
	mux.HandleFunc("POST /admin/api/backup", a.guard(a.apiBackup))
	mux.HandleFunc("GET /admin/api/backup/download", a.guard(a.apiBackupDownload))

	return mux
}

func sessionTokenHash(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

// tokenOK — cookie (a revocable admin session, looked up by hash) or
// bearer (the raw admin token, for scripts/curl). Query-string tokens
// are deliberately not accepted: they leak into proxy/access logs and
// browser history.
func (a *Admin) tokenOK(r *http.Request) bool {
	if c, err := r.Cookie(sessionCookie); err == nil && c.Value != "" {
		if a.sessionValid(c.Value) {
			return true
		}
	}
	if h := r.Header.Get("Authorization"); strings.HasPrefix(h, "Bearer ") {
		tok := strings.TrimPrefix(h, "Bearer ")
		return subtle.ConstantTimeCompare([]byte(tok), []byte(a.Token)) == 1
	}
	return false
}

// adminIdleTimeout is the sliding inactivity limit for browser admin
// sessions, on top of the absolute AdminSessionHours cap.
const adminIdleTimeout = 30 * time.Minute

// sessionValid reports whether the session token exists, is unexpired, and
// was active within the idle timeout. Expired/idle rows are deleted lazily
// and the sliding lastSeenAt is refreshed on use.
func (a *Admin) sessionValid(token string) bool {
	if a.DB == nil {
		return false
	}
	hash := sessionTokenHash(token)
	var expiry, createdAt string
	var lastSeen sql.NullString
	err := a.DB.QueryRow(`SELECT "expiry", "createdAt", "lastSeenAt" FROM "admin_sessions" WHERE "tokenHash" = ?`, hash).
		Scan(&expiry, &createdAt, &lastSeen)
	if err != nil {
		return false
	}
	now := time.Now().UTC()
	if exp, perr := time.Parse(time.RFC3339, expiry); perr == nil && now.After(exp) {
		_, _ = a.DB.Exec(`DELETE FROM "admin_sessions" WHERE "tokenHash" = ?`, hash)
		return false
	}
	seen := createdAt
	if lastSeen.Valid && lastSeen.String != "" {
		seen = lastSeen.String
	}
	if t, perr := time.Parse(time.RFC3339, seen); perr == nil && now.Sub(t) > adminIdleTimeout {
		_, _ = a.DB.Exec(`DELETE FROM "admin_sessions" WHERE "tokenHash" = ?`, hash)
		return false
	}
	_, _ = a.DB.Exec(`UPDATE "admin_sessions" SET "lastSeenAt" = ? WHERE "tokenHash" = ?`, now.Format(time.RFC3339), hash)
	return true
}

func (a *Admin) createSession() (string, time.Time, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", time.Time{}, err
	}
	token := base64.RawURLEncoding.EncodeToString(buf)
	hours := 12
	if a.Config != nil {
		if h := a.Config.Get().AdminSessionHours; h > 0 {
			hours = h
		}
	}
	expiry := time.Now().UTC().Add(time.Duration(hours) * time.Hour)
	// sweep expired sessions opportunistically
	_, _ = a.DB.Exec(`DELETE FROM "admin_sessions" WHERE "expiry" < ?`, time.Now().UTC().Format(time.RFC3339))
	now := time.Now().UTC().Format(time.RFC3339)
	_, err := a.DB.Exec(`INSERT INTO "admin_sessions" ("tokenHash", "createdAt", "expiry", "lastSeenAt") VALUES (?, ?, ?, ?)`,
		sessionTokenHash(token), now, expiry.Format(time.RFC3339), now)
	return token, expiry, err
}

func (a *Admin) deleteSession(token string) {
	if token == "" {
		return
	}
	_, _ = a.DB.Exec(`DELETE FROM "admin_sessions" WHERE "tokenHash" = ?`, sessionTokenHash(token))
}

// Audit records a destructive/config action in the durable admin_audit
// trail. Exported so the API handlers can log sensitive client actions too.
func (a *Admin) Audit(op, target, detail string) {
	if a == nil || a.DB == nil {
		return
	}
	a.audit(op, target, detail)
}

// audit records a destructive/config admin action durably (the struct log
// stays for diagnostics; this table is the queryable trail).
func (a *Admin) audit(op, target, detail string) {
	_, _ = a.DB.Exec(`INSERT INTO "admin_audit" ("ts", "op", "target", "detail") VALUES (?, ?, ?, ?)`,
		time.Now().UTC().Format(time.RFC3339), op, target, detail)
	if a.Log != nil {
		a.Log.Info("admin", "op", op, "target", target, "detail", detail)
	}
}

// guard — cookie or bearer token, constant-time compared against the admin token.
func (a *Admin) guard(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !a.tokenOK(r) {
			jsonError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		next(w, r)
	}
}

// login — the operator posts the token once; the server sets an HttpOnly
// session cookie so the token never sits in JS-reachable storage.
func (a *Admin) login(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Token string `json:"token"`
		Code  string `json:"code"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	ip := adminClientIP(r)
	if !a.loginAllowed(ip) {
		jsonError(w, http.StatusTooManyRequests, "too many attempts, try again later")
		return
	}
	if subtle.ConstantTimeCompare([]byte(body.Token), []byte(a.Token)) != 1 {
		a.recordLoginFailure(ip)
		// damp brute-force guessing of the shared token on top of the limiter
		time.Sleep(300 * time.Millisecond)
		jsonError(w, http.StatusUnauthorized, "wrong token")
		return
	}
	if !a.CheckTOTP(body.Code, time.Now()) {
		a.recordLoginFailure(ip)
		time.Sleep(300 * time.Millisecond)
		jsonError(w, http.StatusUnauthorized, "wrong or missing authenticator code")
		return
	}
	a.resetLoginFailure(ip)
	token, _, err := a.createSession()
	if err != nil {
		jsonError(w, http.StatusInternalServerError, "session create failed")
		return
	}
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    token,
		Path:     "/admin",
		HttpOnly: true,
		Secure:   adminIsHTTPS(r),
		SameSite: http.SameSiteStrictMode,
		MaxAge:   a.adminSessionMaxAge(),
	})
	a.audit("admin.login", "", "")
	writeJSON(w, map[string]any{"ok": true})
}

// logout — revoke the admin session and expire the cookie.
func (a *Admin) logout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(sessionCookie); err == nil {
		a.deleteSession(c.Value)
	}
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    "",
		Path:     "/admin",
		HttpOnly: true,
		Secure:   adminIsHTTPS(r),
		SameSite: http.SameSiteStrictMode,
		MaxAge:   -1,
	})
	writeJSON(w, map[string]any{"ok": true})
}

// serveStatic — the embedded page, stylesheet, and script. Pages (HTML)
// require the token: without one the browser is bounced to the login page.
// Assets stay open so the login page itself can load its css/js/icons.
func (a *Admin) serveStatic(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimPrefix(r.URL.Path, "/admin")
	if name == "" || name == "/" {
		name = "/index.html"
	}
	if strings.HasSuffix(name, "/") {
		name += "index.html"
	}
	if strings.Contains(name, "..") {
		http.NotFound(w, r)
		return
	}
	isPage := strings.HasSuffix(name, ".html")
	if isPage && name != "/login.html" && !a.tokenOK(r) {
		http.Redirect(w, r, "/admin/login.html", http.StatusFound)
		return
	}
	data, err := staticFS.ReadFile("static" + name)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	switch {
	case strings.HasSuffix(name, ".css"):
		w.Header().Set("Content-Type", "text/css; charset=utf-8")
	case strings.HasSuffix(name, ".js"):
		w.Header().Set("Content-Type", "application/javascript")
	case strings.HasSuffix(name, ".svg"):
		w.Header().Set("Content-Type", "image/svg+xml")
	case strings.HasSuffix(name, ".png"):
		w.Header().Set("Content-Type", "image/png")
	case strings.HasSuffix(name, ".jpg"), strings.HasSuffix(name, ".jpeg"):
		w.Header().Set("Content-Type", "image/jpeg")
	case strings.HasSuffix(name, ".webp"):
		w.Header().Set("Content-Type", "image/webp")
	case strings.HasSuffix(name, ".ico"):
		w.Header().Set("Content-Type", "image/x-icon")
	case strings.HasSuffix(name, ".woff2"):
		w.Header().Set("Content-Type", "font/woff2")
	case strings.HasSuffix(name, ".woff"):
		w.Header().Set("Content-Type", "font/woff")
	case strings.HasSuffix(name, ".ttf"):
		w.Header().Set("Content-Type", "font/ttf")
	default:
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
	}
	// hashed bundles are immutable; everything else revalidates via ETag
	sum := sha256.Sum256(data)
	etag := `"` + hex.EncodeToString(sum[:8]) + `"`
	base := name[strings.LastIndex(name, "/")+1:]
	isHashedAsset := strings.Contains(base, "-") &&
		(strings.HasPrefix(name, "/js/") || strings.HasPrefix(name, "/vendor/") || strings.HasPrefix(name, "/css/"))
	if isHashedAsset {
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		w.Header().Set("Cache-Control", "no-cache")
		w.Header().Set("ETag", etag)
		if r.Header.Get("If-None-Match") == etag {
			w.WriteHeader(http.StatusNotModified)
			return
		}
	}
	_, _ = w.Write(data)
}

func writeJSON(w http.ResponseWriter, body any) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(body)
}

func jsonError(w http.ResponseWriter, code int, msg string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(map[string]any{"error": msg})
}

func (a *Admin) adminSessionMaxAge() int {
	hours := 12
	if a.Config != nil {
		if h := a.Config.Get().AdminSessionHours; h > 0 {
			hours = h
		}
	}
	return hours * 3600
}

// apiHealth — version, uptime, db size.
func (a *Admin) apiHealth(w http.ResponseWriter, r *http.Request) {
	var size int64
	_ = a.DB.QueryRow(`SELECT page_count * page_size FROM pragma_page_count(), pragma_page_size()`).Scan(&size)
	writeJSON(w, map[string]any{
		"version":   a.Version,
		"uptime":    time.Since(a.Start).Round(time.Second).String(),
		"startedAt": a.Start.UTC().Format(time.RFC3339),
		"dbBytes":   size,
		"now":       time.Now().UTC().Format(time.RFC3339),
	})
}

// adminTables lists the tables from sqlite_master (excluding internal
// bookkeeping) so new tables show up in stats without code changes.
func (a *Admin) adminTables() []string {
	rows, err := a.DB.Query(`SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name`)
	if err != nil {
		return nil
	}
	defer rows.Close()
	var tables []string
	for rows.Next() {
		var name string
		if rows.Scan(&name) == nil {
			tables = append(tables, name)
		}
	}
	return tables
}

// apiStats — row counts per table, one UNION ALL round-trip.
func (a *Admin) apiStats(w http.ResponseWriter, r *http.Request) {
	tables := a.adminTables()
	parts := make([]string, len(tables))
	for i, t := range tables {
		parts[i] = fmt.Sprintf(`SELECT '%s', count(*) FROM "%s"`, t, t)
	}
	rows, err := a.DB.Query(strings.Join(parts, " UNION ALL "))
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := map[string]int64{}
	for rows.Next() {
		var name string
		var n int64
		if rows.Scan(&name, &n) == nil {
			out[name] = n
		}
	}
	writeJSON(w, out)
}

// parseLimitOffset reads ?limit=&offset= with per-endpoint defaults,
// clamped to sane ranges. Totals are reported via the X-Total-Count header.
func parseLimitOffset(r *http.Request, defLimit int) (limit, offset int) {
	limit = defLimit
	if v := r.URL.Query().Get("limit"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			limit = n
		}
	}
	if limit < 1 {
		limit = 1
	}
	if limit > 1000 {
		limit = 1000
	}
	if v := r.URL.Query().Get("offset"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			offset = n
		}
	}
	return limit, offset
}

func (a *Admin) countTable(w http.ResponseWriter, table string) {
	var total int64
	_ = a.DB.QueryRow(`SELECT count(*) FROM "` + table + `"`).Scan(&total)
	w.Header().Set("X-Total-Count", strconv.FormatInt(total, 10))
}

// apiUsers — accounts with session/device/code counts.
func (a *Admin) apiUsers(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 500)
	a.countTable(w, "users")
	rows, err := a.DB.Query(`SELECT "$id", email, "$createdAt",
		(SELECT count(*) FROM sessions s WHERE s."userId" = users."$id"),
		(SELECT count(*) FROM devices d WHERE d."ownerUserId" = users."$id"),
		(SELECT count(*) FROM personal_ids p WHERE p.ownerUserId = users."$id")
		FROM users ORDER BY "$createdAt" DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var id, email, created string
		var sess, dev, codes int64
		if rows.Scan(&id, &email, &created, &sess, &dev, &codes) != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "email": email, "registered": created,
			"sessions": sess, "devices": dev, "codes": codes,
		})
	}
	writeJSON(w, out)
}

// apiUserDetail — one account's footprint.
func (a *Admin) apiUserDetail(w http.ResponseWriter, r *http.Request) {
	uid := r.URL.Query().Get("id")
	if uid == "" {
		jsonError(w, http.StatusBadRequest, "id required")
		return
	}
	out := map[string]any{"id": uid}
	for _, spec := range []struct{ key, table, col string }{
		{"keys", "user_keys", "ownerUserId"},
		{"devices", "devices", "ownerUserId"},
		{"codes", "personal_ids", "ownerUserId"},
		{"preKeys", "personal_id_keys", "ownerUserId"},
		{"memberships", "group_members", "ownerUserId"},
		{"locations", "personal_locations", "ownerUserId"},
		{"history", "personal_history", "ownerUserId"},
		{"blocked", "blocked", "ownerUserId"},
	} {
		var n int64
		_ = a.DB.QueryRow(`SELECT count(*) FROM "`+spec.table+`" WHERE "`+spec.col+`" = ?`, uid).Scan(&n)
		out[spec.key] = n
	}
	var registered string
	_ = a.DB.QueryRow(`SELECT "$createdAt" FROM users WHERE "$id" = ?`, uid).Scan(&registered)
	out["registered"] = registered
	writeJSON(w, out)
}

// apiUserRevoke — kick one user's devices.
func (a *Admin) apiUserRevoke(w http.ResponseWriter, r *http.Request) {
	var body struct {
		UserID string `json:"userId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.UserID == "" {
		jsonError(w, http.StatusBadRequest, "userId required")
		return
	}
	res, err := a.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, body.UserID)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	n, _ := res.RowsAffected()
	a.audit("user.revoke-sessions", body.UserID, fmt.Sprintf("count=%d", n))
	writeJSON(w, map[string]any{"revoked": n})
}

// apiUserDelete — cascade delete an account (same wipe as DELETE /user).
func (a *Admin) apiUserDelete(w http.ResponseWriter, r *http.Request) {
	var body struct {
		UserID string `json:"userId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.UserID == "" {
		jsonError(w, http.StatusBadRequest, "userId required")
		return
	}
	wiped, err := store.DeleteUserCascade(a.DB, body.UserID)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	a.audit("user.delete", body.UserID, fmt.Sprintf("rows=%d", wiped))
	writeJSON(w, map[string]any{"deletedRows": wiped})
}

// apiGroups — every group with its member count and key version.
func (a *Admin) apiGroups(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 500)
	a.countTable(w, "groups")
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, groupKeyVersion, planType,
		"$createdAt", resourceData,
		(SELECT count(*) FROM group_members m WHERE m.groupId = groups."$id")
		FROM groups ORDER BY "$createdAt" DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var id, owner, plan, created, resource string
		var ver, members int64
		if rows.Scan(&id, &owner, &ver, &plan, &created, &resource, &members) != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "owner": owner, "groupKeyVersion": ver, "plan": plan,
			"created": created, "members": members,
		})
	}
	writeJSON(w, out)
}

// apiGroupDetail — one group's rows per collection.
func (a *Admin) apiGroupDetail(w http.ResponseWriter, r *http.Request) {
	gid := r.URL.Query().Get("id")
	if gid == "" {
		jsonError(w, http.StatusBadRequest, "id required")
		return
	}
	// counts + a small id sample per collection — returning every row id
	// (e.g. all location history) makes this endpoint unbounded
	counts := map[string]int64{}
	samples := map[string][]string{}
	for _, spec := range []struct {
		key, table, col string
	}{
		{"members", "group_members", "groupId"},
		{"keys", "group_keys", "groupId"},
		{"memberKeys", "group_member_keys", "groupId"},
		{"deviceKeys", "group_device_keys", "groupId"},
		{"locations", "locations", "groupId"},
		{"history", "group_history", "groupId"},
		{"places", "places", "groupId"},
	} {
		var n int64
		_ = a.DB.QueryRow(`SELECT count(*) FROM "`+spec.table+`" WHERE "`+spec.col+`" = ?`, gid).Scan(&n)
		counts[spec.key] = n
		ids := []string{}
		rows, err := a.DB.Query(`SELECT "$id" FROM "`+spec.table+`" WHERE "`+spec.col+`" = ? LIMIT 5`, gid)
		if err == nil {
			for rows.Next() {
				var id string
				if rows.Scan(&id) == nil {
					ids = append(ids, id)
				}
			}
			rows.Close()
		}
		samples[spec.key] = ids
	}
	writeJSON(w, map[string]any{"id": gid, "counts": counts, "samples": samples})
}

// apiGroupDelete — the same cascade as the app's group delete.
func (a *Admin) apiGroupDelete(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID string `json:"id"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.ID == "" {
		jsonError(w, http.StatusBadRequest, "id required")
		return
	}
	wiped, err := store.DeleteGroupCascade(a.DB, body.ID)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	a.audit("group.delete", body.ID, fmt.Sprintf("rows=%d", wiped))
	writeJSON(w, map[string]any{"deletedRows": wiped})
}

// apiSessions — every live session with its user.
func (a *Admin) apiSessions(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 500)
	a.countTable(w, "sessions")
	rows, err := a.DB.Query(`SELECT s."userId", u.email, s.expiry FROM sessions s
		LEFT JOIN users u ON u."$id" = s."userId" ORDER BY s.expiry DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var uid, expiry string
		var email *string
		if err := rows.Scan(&uid, &email, &expiry); err != nil {
			continue
		}
		e := ""
		if email != nil {
			e = *email
		}
		out = append(out, map[string]any{"userId": uid, "email": e, "expiry": expiry})
	}
	writeJSON(w, out)
}

// apiRevokeAllSessions — global session reset.
func (a *Admin) apiRevokeAllSessions(w http.ResponseWriter, r *http.Request) {
	res, err := a.DB.Exec(`DELETE FROM sessions`)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	n, _ := res.RowsAffected()
	a.audit("sessions.revoke-all", "", fmt.Sprintf("count=%d", n))
	writeJSON(w, map[string]any{"revoked": n})
}

// apiShares — timed shares with expiry state.
func (a *Admin) apiShares(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 500)
	a.countTable(w, "timed_shares")
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, expiresAt FROM timed_shares
		ORDER BY expiresAt DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	now := time.Now().UTC().Format(time.RFC3339)
	out := []map[string]any{}
	for rows.Next() {
		var id, owner, expiry string
		if rows.Scan(&id, &owner, &expiry) != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "owner": owner, "expiresAt": expiry, "expired": expiry < now,
		})
	}
	writeJSON(w, out)
}

// apiShareDelete — remove one timed share.
func (a *Admin) apiShareDelete(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID string `json:"id"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.ID == "" {
		jsonError(w, http.StatusBadRequest, "id required")
		return
	}
	res, err := a.DB.Exec(`DELETE FROM timed_shares WHERE "$id" = ?`, body.ID)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	n, _ := res.RowsAffected()
	a.audit("share.delete", body.ID, fmt.Sprintf("count=%d", n))
	writeJSON(w, map[string]any{"deleted": n})
}

// apiNotifications — the push fan-out queue.
func (a *Admin) apiNotifications(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 200)
	a.countTable(w, "push_notifications")
	rows, err := a.DB.Query(`SELECT type, importance, substr(content,1,80), "$createdAt"
		FROM push_notifications ORDER BY "$createdAt" DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var typ, imp, content, created string
		if rows.Scan(&typ, &imp, &content, &created) != nil {
			continue
		}
		out = append(out, map[string]any{
			"type": typ, "importance": imp, "content": content, "created": created,
		})
	}
	writeJSON(w, out)
}

// apiConfigGet — the live settings.
func (a *Admin) apiConfigGet(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, a.Config.Get())
}

// apiConfigSet — validate and persist new settings.
func (a *Admin) apiConfigSet(w http.ResponseWriter, r *http.Request) {
	var s Settings
	if err := json.NewDecoder(r.Body).Decode(&s); err != nil {
		jsonError(w, http.StatusBadRequest, "invalid JSON")
		return
	}
	if err := a.Config.Save(a.DB, s); err != nil {
		jsonError(w, http.StatusBadRequest, err.Error())
		return
	}
	a.audit("config.update", "", "")
	writeJSON(w, map[string]any{"saved": true})
}

// apiLog — the request log tail (up to the configured capacity).
func (a *Admin) apiLog(w http.ResponseWriter, r *http.Request) {
	n := 200
	if a.Config != nil {
		if c := a.Config.Get().RequestLogLines; c > 0 {
			n = c
		}
	}
	writeJSON(w, a.ReqLog.Tail(n))
}

// apiPurge — expired shares + sessions.
func (a *Admin) apiPurge(w http.ResponseWriter, r *http.Request) {
	now := time.Now().UTC().Format(time.RFC3339)
	var shn, sen int64
	if res, err := a.DB.Exec(`DELETE FROM timed_shares WHERE expiresAt < ?`, now); err == nil {
		shn, _ = res.RowsAffected()
	}
	if res, err := a.DB.Exec(`DELETE FROM sessions WHERE expiry < ?`, now); err == nil {
		sen, _ = res.RowsAffected()
	}
	a.audit("purge", "", fmt.Sprintf("shares=%d sessions=%d", shn, sen))
	writeJSON(w, map[string]any{"shares": shn, "sessions": sen})
}

// backupPrefix is the filename prefix used for backups next to the DB.
func (a *Admin) backupPrefix() string {
	if a.DBPath != "" {
		return strings.TrimSuffix(a.DBPath, ".db") + "-backup-"
	}
	return "backup-"
}

// Backup writes a VACUUM INTO snapshot next to the DB, prunes to the
// newest 5 backups, and audits the creation. Shared by the admin API
// handler and the nightly scheduled task.
func (a *Admin) Backup() (string, error) {
	base := a.backupPrefix() + time.Now().UTC().Format("20060102-150405")
	name := base + ".db"
	for i := 1; ; i++ {
		if _, err := os.Stat(name); os.IsNotExist(err) {
			break
		}
		name = fmt.Sprintf("%s-%d.db", base, i)
	}
	quoted := strings.ReplaceAll(name, "'", "''")
	if _, err := a.DB.Exec(`VACUUM INTO '` + quoted + `'`); err != nil {
		return "", err
	}
	// backups contain the full DB (metadata, hashed sessions): owner-only
	_ = os.Chmod(name, 0o600)
	a.pruneBackups()
	a.audit("backup.create", filepath.Base(name), "")
	return filepath.Base(name), nil
}

// apiBackup — VACUUM INTO next to the DB, keeping the newest 5 backups.
func (a *Admin) apiBackup(w http.ResponseWriter, r *http.Request) {
	file, err := a.Backup()
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, map[string]any{"file": file})
}

// pruneBackups deletes all but the newest 5 backup files next to the DB.
func (a *Admin) pruneBackups() {
	dir := filepath.Dir(a.DBPath)
	if a.DBPath == "" {
		dir = "."
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	prefix := filepath.Base(a.backupPrefix())
	var files []string
	for _, e := range entries {
		if !e.IsDir() && strings.HasPrefix(e.Name(), prefix) && strings.HasSuffix(e.Name(), ".db") {
			files = append(files, e.Name())
		}
	}
	sort.Strings(files) // timestamped names sort chronologically
	for len(files) > 5 {
		_ = os.Remove(filepath.Join(dir, files[0]))
		files = files[1:]
	}
}

// apiBackupDownload — stream one backup file created by apiBackup.
func (a *Admin) apiBackupDownload(w http.ResponseWriter, r *http.Request) {
	file := filepath.Base(r.URL.Query().Get("file"))
	prefix := filepath.Base(a.backupPrefix())
	if file == "" || !strings.HasPrefix(file, prefix) || !strings.HasSuffix(file, ".db") {
		jsonError(w, http.StatusBadRequest, "invalid backup file")
		return
	}
	dir := filepath.Dir(a.DBPath)
	if a.DBPath == "" {
		dir = "."
	}
	path := filepath.Join(dir, file)
	info, err := os.Stat(path)
	if err != nil || info.IsDir() {
		jsonError(w, http.StatusNotFound, "backup not found")
		return
	}
	f, err := os.Open(path)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, "open backup failed")
		return
	}
	defer f.Close()
	a.audit("backup.download", file, "")
	w.Header().Set("Content-Disposition", `attachment; filename="`+file+`"`)
	http.ServeContent(w, r, file, info.ModTime(), f)
}

// RestoreBackup validates a backup snapshot, saves a pre-restore snapshot,
// closes the live DB handle, and atomically swaps the backup into place.
// The caller must restart the process to reopen the restored database.
func (a *Admin) RestoreBackup(backupPath string) (string, error) {
	if a == nil || a.DB == nil || a.DBPath == "" {
		return "", fmt.Errorf("database path is not configured")
	}
	if err := store.ValidateDatabaseFile(backupPath); err != nil {
		return "", err
	}
	a.audit("restore", filepath.Base(backupPath), "")
	safety, err := a.Backup()
	if err != nil {
		return "", fmt.Errorf("pre-restore snapshot: %w", err)
	}
	safetyPath := filepath.Join(filepath.Dir(a.DBPath), safety)
	if err := a.DB.Close(); err != nil {
		return "", fmt.Errorf("close database: %w", err)
	}
	if err := store.ReplaceDatabaseFile(a.DBPath, backupPath); err != nil {
		return "", err
	}
	return safetyPath, nil
}

// apiAudit — the durable admin action trail, newest first.
func (a *Admin) apiAudit(w http.ResponseWriter, r *http.Request) {
	limit, offset := parseLimitOffset(r, 200)
	var total int64
	_ = a.DB.QueryRow(`SELECT count(*) FROM "admin_audit"`).Scan(&total)
	w.Header().Set("X-Total-Count", strconv.FormatInt(total, 10))
	rows, err := a.DB.Query(`SELECT "ts", "op", "target", "detail" FROM "admin_audit" ORDER BY "id" DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var ts, op, target, detail string
		if rows.Scan(&ts, &op, &target, &detail) == nil {
			out = append(out, map[string]any{"time": ts, "op": op, "target": target, "detail": detail})
		}
	}
	writeJSON(w, out)
}
