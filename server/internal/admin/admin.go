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
	"crypto/subtle"
	"database/sql"
	"encoding/json"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"
)

const sessionCookie = "a_session_standalone"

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
	mux.HandleFunc("POST /admin/api/purge", a.guard(a.apiPurge))
	mux.HandleFunc("POST /admin/api/backup", a.guard(a.apiBackup))

	return mux
}

// tokenOK — cookie or bearer, constant-time compared against the admin
// token. Query-string tokens are deliberately not accepted: they leak
// into proxy/access logs and browser history.
func (a *Admin) tokenOK(r *http.Request) bool {
	tok := ""
	if c, err := r.Cookie(sessionCookie); err == nil {
		tok = c.Value
	}
	if tok == "" {
		if h := r.Header.Get("Authorization"); strings.HasPrefix(h, "Bearer ") {
			tok = strings.TrimPrefix(h, "Bearer ")
		}
	}
	return subtle.ConstantTimeCompare([]byte(tok), []byte(a.Token)) == 1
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
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if subtle.ConstantTimeCompare([]byte(body.Token), []byte(a.Token)) != 1 {
		// damp brute-force guessing of the shared token
		time.Sleep(300 * time.Millisecond)
		jsonError(w, http.StatusUnauthorized, "wrong token")
		return
	}
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    a.Token,
		Path:     "/admin",
		HttpOnly: true,
		Secure:   r.TLS != nil,
		SameSite: http.SameSiteStrictMode,
		MaxAge:   12 * 3600,
	})
	writeJSON(w, map[string]any{"ok": true})
}

// logout — expire the session cookie.
func (a *Admin) logout(w http.ResponseWriter, r *http.Request) {
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    "",
		Path:     "/admin",
		HttpOnly: true,
		Secure:   r.TLS != nil,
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
	w.Header().Set("Cache-Control", "no-cache")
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

var adminTables = []string{
	"users", "sessions", "user_keys", "groups", "group_members", "group_keys",
	"group_member_keys", "group_device_keys", "locations", "personal_locations",
	"group_history", "personal_history", "personal_history_keys", "places",
	"places_settings", "privacy_zones", "personal_ids", "personal_id_keys",
	"timed_shares", "blocked", "push_notifications",
}

// apiStats — row counts per table.
func (a *Admin) apiStats(w http.ResponseWriter, r *http.Request) {
	out := map[string]int64{}
	for _, t := range adminTables {
		var n int64
		_ = a.DB.QueryRow(`SELECT count(*) FROM "` + t + `"`).Scan(&n)
		out[t] = n
	}
	writeJSON(w, out)
}

// apiUsers — accounts with session/device/code counts.
func (a *Admin) apiUsers(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", email, "$createdAt",
		(SELECT count(*) FROM sessions s WHERE s."userId" = users."$id"),
		(SELECT count(*) FROM devices d WHERE d."ownerUserId" = users."$id"),
		(SELECT count(*) FROM personal_ids p WHERE p.ownerUserId = users."$id")
		FROM users ORDER BY "$createdAt" DESC`)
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
	a.Log.Info("admin", "op", "revoke sessions", "user", body.UserID, "count", n)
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
	owned := [][2]string{
		{"group_members", "ownerUserId"}, {"group_settings", "ownerUserId"},
		{"group_keys", "memberUserId"}, {"group_member_keys", "ownerUserId"},
		{"personal_group_keys", "ownerUserId"}, {"personal_locations", "ownerUserId"},
		{"personal_history", "ownerUserId"}, {"personal_history_keys", "ownerUserId"},
		{"personal_ids", "ownerUserId"}, {"personal_id_keys", "ownerUserId"},
		{"blocked", "ownerUserId"}, {"places", "ownerUserId"},
		{"places_settings", "ownerUserId"}, {"privacy_zones", "ownerUserId"},
		{"devices", "ownerUserId"}, {"user_keys", "ownerUserId"},
	}
	wiped := int64(0)
	for _, spec := range owned {
		res, err := a.DB.Exec(`DELETE FROM "`+spec[0]+`" WHERE "`+spec[1]+`" = ?`, body.UserID)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	for _, col := range []string{"locations", "group_history"} {
		res, err := a.DB.Exec(`DELETE FROM "`+col+`" WHERE "memberUserId" = ?`, body.UserID)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	a.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, body.UserID)
	a.DB.Exec(`DELETE FROM users WHERE "$id" = ?`, body.UserID)
	a.Log.Info("admin", "op", "delete account", "user", body.UserID, "rows", wiped)
	writeJSON(w, map[string]any{"deletedRows": wiped})
}

// apiGroups — every group with its member count and key version.
func (a *Admin) apiGroups(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, groupKeyVersion, planType,
		"$createdAt", resourceData,
		(SELECT count(*) FROM group_members m WHERE m.groupId = groups."$id")
		FROM groups ORDER BY "$createdAt" DESC LIMIT 500`)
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
	wiped := int64(0)
	for _, col := range []string{
		"group_members", "group_settings", "group_keys", "group_member_keys",
		"group_device_keys", "group_history", "group_history_keys",
		"locations", "places", "places_settings", "privacy_zones",
	} {
		res, err := a.DB.Exec(`DELETE FROM "`+col+`" WHERE "groupId" = ?`, body.ID)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	res, err := a.DB.Exec(`DELETE FROM groups WHERE "$id" = ?`, body.ID)
	if err == nil {
		if n, _ := res.RowsAffected(); n > 0 {
			wiped += n
		}
	}
	a.Log.Info("admin", "op", "delete group", "group", body.ID, "rows", wiped)
	writeJSON(w, map[string]any{"deletedRows": wiped})
}

// apiSessions — every live session with its user.
func (a *Admin) apiSessions(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT s."userId", u.email, s.expiry FROM sessions s
		LEFT JOIN users u ON u."$id" = s."userId" ORDER BY s.expiry DESC LIMIT 500`)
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
	a.Log.Info("admin", "op", "revoke all sessions", "count", n)
	writeJSON(w, map[string]any{"revoked": n})
}

// apiShares — timed shares with expiry state.
func (a *Admin) apiShares(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, expiresAt FROM timed_shares
		ORDER BY expiresAt DESC LIMIT 500`)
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
	a.Log.Info("admin", "op", "delete share", "share", body.ID, "count", n)
	writeJSON(w, map[string]any{"deleted": n})
}

// apiNotifications — the push fan-out queue.
func (a *Admin) apiNotifications(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT type, importance, substr(content,1,80), "$createdAt"
		FROM push_notifications ORDER BY "$createdAt" DESC LIMIT 200`)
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
	a.Log.Info("admin", "op", "config updated")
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
	a.Log.Info("admin", "op", "purge", "shares", shn, "sessions", sen)
	writeJSON(w, map[string]any{"shares": shn, "sessions": sen})
}

// apiBackup — VACUUM INTO next to the DB.
func (a *Admin) apiBackup(w http.ResponseWriter, r *http.Request) {
	name := "backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	if a.DBPath != "" {
		name = strings.TrimSuffix(a.DBPath, ".db") + "-backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	}
	quoted := strings.ReplaceAll(name, "'", "''")
	if _, err := a.DB.Exec(`VACUUM INTO '` + quoted + `'`); err != nil {
		jsonError(w, http.StatusInternalServerError, err.Error())
		return
	}
	a.Log.Info("admin", "op", "backup", "file", name)
	writeJSON(w, map[string]any{"file": name})
}
