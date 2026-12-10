package admin

// The admin panel: a token-protected single page + JSON API served by the
// same binary. The operator sets -admin-token (or ADMIN_TOKEN); an empty
// token disables the whole /admin subtree (404) — safe default.
//
// The panel sees metadata and ciphertext only. It cannot decrypt user data —
// stated in the UI footer because it's the design, not a limitation.

import (
	"crypto/subtle"
	"database/sql"
	"embed"
	"encoding/json"
	"net/http"
	"strings"
	"sync"
	"time"
)

//go:embed static
var staticFS embed.FS

// RequestLog — a small ring buffer of recent requests, filled by the HTTP
// middleware, tailed by the panel.
type RequestLog struct {
	mu  sync.Mutex
	buf []LogLine
	max int
}

type LogLine struct {
	Time string `json:"time"`
	Text string `json:"text"`
}

func NewRequestLog(max int) *RequestLog {
	return &RequestLog{max: max}
}

func (l *RequestLog) Add(line string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.buf = append(l.buf, LogLine{Time: time.Now().UTC().Format(time.RFC3339), Text: line})
	if len(l.buf) > l.max {
		l.buf = l.buf[len(l.buf)-l.max:]
	}
}

func (l *RequestLog) Tail(n int) []LogLine {
	l.mu.Lock()
	defer l.mu.Unlock()
	if n > len(l.buf) {
		n = len(l.buf)
	}
	out := make([]LogLine, n)
	copy(out, l.buf[len(l.buf)-n:])
	return out
}

// Admin wires the panel: DB, token, live config, request log.
type Admin struct {
	DB      *sql.DB
	DBPath  string // backup files land next to the database
	Token   string
	Config  *ConfigStore
	Log     *RequestLog
	Start   time.Time
	Version string
}

// Mux returns the /admin handler subtree. Returns nil when no token is
// configured — the panel is disabled.
func (a *Admin) Mux() http.Handler {
	if a.Token == "" {
		return nil
	}
	mux := http.NewServeMux()

	mux.HandleFunc("GET /admin", a.page)
	// static assets (CSS/JS) are unguarded — no secrets in them; the API
	// routes below carry the token guard
	mux.HandleFunc("GET /admin/tabler.css", a.staticFile)
	mux.HandleFunc("GET /admin/tabler.js", a.staticFile)
	mux.HandleFunc("GET /admin/", a.guard(a.api)) // unknown paths → 404
	mux.HandleFunc("GET /admin/api/health", a.guard(a.health))
	mux.HandleFunc("GET /admin/api/stats", a.guard(a.stats))
	mux.HandleFunc("GET /admin/api/users", a.guard(a.users))
	mux.HandleFunc("POST /admin/api/users/revoke", a.guard(a.revokeSessions))
	mux.HandleFunc("POST /admin/api/users/delete", a.guard(a.deleteUser))
	mux.HandleFunc("GET /admin/api/config", a.guard(a.getConfig))
	mux.HandleFunc("POST /admin/api/config", a.guard(a.postConfig))
	mux.HandleFunc("GET /admin/api/log", a.guard(a.logTail))
	mux.HandleFunc("POST /admin/api/purge", a.guard(a.purge))
	mux.HandleFunc("POST /admin/api/backup", a.guard(a.backup))
	mux.HandleFunc("GET /admin/api/groups", a.guard(a.groups))
	mux.HandleFunc("GET /admin/api/group/detail", a.guard(a.groupDetail))
	mux.HandleFunc("POST /admin/api/groups/delete", a.guard(a.deleteGroup))
	mux.HandleFunc("GET /admin/api/sessions", a.guard(a.sessions))
	mux.HandleFunc("POST /admin/api/sessions/revoke", a.guard(a.revokeAllSessions))
	mux.HandleFunc("GET /admin/api/shares", a.guard(a.shares))
	mux.HandleFunc("POST /admin/api/shares/delete", a.guard(a.deleteShare))
	mux.HandleFunc("GET /admin/api/notifications", a.guard(a.notifications))
	mux.HandleFunc("GET /admin/api/user/detail", a.guard(a.userDetail))
	return mux
}

// guard — constant-time token check; empty token never matches.
func (a *Admin) guard(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if a.Token == "" {
			http.NotFound(w, r)
			return
		}
		auth := r.Header.Get("Authorization")
		if !strings.HasPrefix(auth, "Bearer ") ||
			subtle.ConstantTimeCompare([]byte(strings.TrimPrefix(auth, "Bearer ")), []byte(a.Token)) != 1 {
			w.WriteHeader(http.StatusUnauthorized)
			_, _ = w.Write([]byte(`{"error":"unauthorized"}`))
			return
		}
		next(w, r)
	}
}

// page serves the embedded single-file UI.
func (a *Admin) page(w http.ResponseWriter, r *http.Request) {
	data, err := staticFS.ReadFile("static/index.html")
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, _ = w.Write(data)
}

// staticFile — serves vendored CSS/JS/assets from the embedded FS.
func (a *Admin) staticFile(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimPrefix(r.URL.Path, "/admin/")
	if strings.Contains(name, "..") || name == "" {
		http.NotFound(w, r)
		return
	}
	data, err := staticFS.ReadFile("static/" + name)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	switch {
	case strings.HasSuffix(name, ".css"):
		w.Header().Set("Content-Type", "text/css; charset=utf-8")
	case strings.HasSuffix(name, ".js"):
		w.Header().Set("Content-Type", "application/javascript")
	default:
		w.Header().Set("Content-Type", "application/octet-stream")
	}
	w.Header().Set("Cache-Control", "public, max-age=86400")
	_, _ = w.Write(data)
}

// api — for unknown /admin/api/* paths.
func (a *Admin) api(w http.ResponseWriter, r *http.Request) {
	http.NotFound(w, r)
}

func writeJSON(w http.ResponseWriter, body any) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(body)
}

// health — version, uptime, db size.
func (a *Admin) health(w http.ResponseWriter, r *http.Request) {
	var size int64
	_ = a.DB.QueryRow(`SELECT page_count * page_size FROM pragma_page_count(), pragma_page_size()`).Scan(&size)
	writeJSON(w, map[string]any{
		"version": a.Version,
		"uptime":  time.Since(a.Start).Round(time.Second).String(),
		"dbBytes": size,
		"now":     time.Now().UTC().Format(time.RFC3339),
	})
}

// stats — row counts per table.
func (a *Admin) stats(w http.ResponseWriter, r *http.Request) {
	tables := []string{
		"users", "sessions", "user_keys", "groups", "group_members",
		"group_keys", "group_member_keys", "group_device_keys",
		"locations", "personal_locations", "group_history", "personal_history",
		"places", "privacy_zones", "personal_ids", "personal_id_keys",
		"timed_shares", "blocked", "server_config",
	}
	out := map[string]int64{}
	for _, t := range tables {
		var n int64
		if err := a.DB.QueryRow(`SELECT count(*) FROM "` + t + `"`).Scan(&n); err == nil {
			out[t] = n
		}
	}
	writeJSON(w, out)
}

// users — accounts with session counts.
func (a *Admin) users(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT u."$id", u.email, u.registration,
		(SELECT count(*) FROM sessions s WHERE s."userId" = u."$id") AS sessions
		FROM users u ORDER BY u.registration DESC LIMIT 500`)
	if err != nil {
		writeJSON(w, map[string]any{"error": err.Error()})
		return
	}
	defer rows.Close()
	users := []map[string]any{}
	for rows.Next() {
		var id, email, reg string
		var sessions int64
		if err := rows.Scan(&id, &email, &reg, &sessions); err != nil {
			continue
		}
		// metadata only: the opaque identity email is shown as-is
		users = append(users, map[string]any{
			"id": id, "email": email, "registered": reg, "sessions": sessions,
		})
	}
	writeJSON(w, users)
}

func (a *Admin) revokeSessions(w http.ResponseWriter, r *http.Request) {
	var body struct {
		UserID string `json:"userId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.UserID == "" {
		http.Error(w, `{"error":"userId required"}`, http.StatusBadRequest)
		return
	}
	res, err := a.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, body.UserID)
	if err != nil {
		http.Error(w, `{"error":"`+err.Error()+`"}`, http.StatusInternalServerError)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Add("admin: revoked " + itoa(int(n)) + " sessions for " + body.UserID)
	writeJSON(w, map[string]any{"revoked": n})
}

func (a *Admin) deleteUser(w http.ResponseWriter, r *http.Request) {
	var body struct {
		UserID string `json:"userId"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.UserID == "" {
		http.Error(w, `{"error":"userId required"}`, http.StatusBadRequest)
		return
	}
	// cascade: everything keyed by ownerUserId or userId, then the account
	queries := []string{
		`DELETE FROM sessions WHERE "userId" = ?`,
		`DELETE FROM user_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM personal_ids WHERE "ownerUserId" = ?`,
		`DELETE FROM personal_id_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM personal_locations WHERE "ownerUserId" = ?`,
		`DELETE FROM personal_history WHERE "ownerUserId" = ?`,
		`DELETE FROM personal_group_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM group_members WHERE "ownerUserId" = ?`,
		`DELETE FROM group_member_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM group_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM group_device_keys WHERE "ownerUserId" = ?`,
		`DELETE FROM devices WHERE "ownerUserId" = ?`,
		`DELETE FROM users WHERE "$id" = ?`,
	}
	total := int64(0)
	for _, q := range queries {
		res, err := a.DB.Exec(q, body.UserID)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				total += n
			}
		}
	}
	a.Log.Add("admin: deleted user " + body.UserID)
	writeJSON(w, map[string]any{"deletedRows": total})
}

func (a *Admin) getConfig(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, a.Config.Get())
}

func (a *Admin) postConfig(w http.ResponseWriter, r *http.Request) {
	var s Settings
	if err := json.NewDecoder(r.Body).Decode(&s); err != nil {
		http.Error(w, `{"error":"invalid JSON"}`, http.StatusBadRequest)
		return
	}
	if err := a.Config.Save(a.DB, s); err != nil {
		http.Error(w, `{"error":"`+err.Error()+`"}`, http.StatusBadRequest)
		return
	}
	a.Log.Add("admin: config updated")
	writeJSON(w, map[string]any{"saved": true})
}

func (a *Admin) logTail(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, a.Log.Tail(200))
}

// purge — expired timed shares + expired sessions.
func (a *Admin) purge(w http.ResponseWriter, r *http.Request) {
	now := time.Now().UTC().Format(time.RFC3339)
	sh, _ := a.DB.Exec(`DELETE FROM timed_shares WHERE expiresAt < ?`, now)
	se, _ := a.DB.Exec(`DELETE FROM sessions WHERE expiry < ?`, now)
	shn, _ := sh.RowsAffected()
	sen, _ := se.RowsAffected()
	a.Log.Add("admin: purged shares=" + itoa(int(shn)) + " sessions=" + itoa(int(sen)))
	writeJSON(w, map[string]any{"shares": shn, "sessions": sen})
}

// backup — VACUUM INTO a timestamped copy next to the DB.
func (a *Admin) backup(w http.ResponseWriter, r *http.Request) {
	name := "backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	if a.DBPath != "" {
		name = strings.TrimSuffix(a.DBPath, ".db") + "-backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	}
	if _, err := a.DB.Exec(`VACUUM INTO '` + name + `'`); err != nil {
		http.Error(w, `{"error":"`+err.Error()+`"}`, http.StatusInternalServerError)
		return
	}
	a.Log.Add("admin: backup written " + name)
	writeJSON(w, map[string]any{"file": name})
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	neg := n < 0
	if neg {
		n = -n
	}
	var b [20]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	if neg {
		i--
		b[i] = '-'
	}
	return string(b[i:])
}
