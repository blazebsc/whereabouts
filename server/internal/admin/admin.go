package admin

// The admin panel: plain text over HTTP. No HTML, no CSS, no JS — the
// browser renders it like curl does. Every action is a link. The token
// guards everything via ?token=… (or the Authorization header).

import (
	"crypto/subtle"
	"database/sql"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"
)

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

type logLine struct{ time, text string }

// NewRequestLog builds the ring buffer.
func NewRequestLog(max int) *RequestLog { return &RequestLog{max: max} }

// Add appends a request line.
func (l *RequestLog) Add(line string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.buf = append(l.buf, logLine{time.Now().UTC().Format("15:04:05"), line})
	if len(l.buf) > l.max {
		l.buf = l.buf[len(l.buf)-l.max:]
	}
}

// Tail returns the last n lines.
func (l *RequestLog) Tail(n int) []logLine {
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
	mux.HandleFunc("/admin", a.auth(a.overview))
	mux.HandleFunc("/admin/", a.auth(a.route))
	return mux
}

// auth — token via ?token= or Authorization header; constant-time compare.
func (a *Admin) auth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		tok := r.URL.Query().Get("token")
		if tok == "" {
			if h := r.Header.Get("Authorization"); strings.HasPrefix(h, "Bearer ") {
				tok = strings.TrimPrefix(h, "Bearer ")
			}
		}
		if subtle.ConstantTimeCompare([]byte(tok), []byte(a.Token)) != 1 {
			w.Header().Set("Content-Type", "text/plain; charset=utf-8")
			w.WriteHeader(http.StatusUnauthorized)
			fmt.Fprintln(w, "401 — missing or wrong token. Append ?token=<admin-token>.")
			return
		}
		// keep the token in the URL so links carry it
		if r.URL.Query().Get("token") == "" {
			q := r.URL.Query()
			q.Set("token", tok)
			r.URL.RawQuery = q.Encode()
		}
		next(w, r)
	}
}

// route — dispatches /admin/<section>[/<id>[/<action>]].
func (a *Admin) route(w http.ResponseWriter, r *http.Request) {
	parts := strings.Split(strings.Trim(r.URL.Path, "/"), "/")
	// parts[0] = "admin"
	section := path_at(parts, 1)
	id := path_at(parts, 2)
	action := path_at(parts, 3)
	value := path_at(parts, 4)

	if r.Method == http.MethodGet && id == "" && action == "" {
		switch section {
		case "":
			a.overview(w, r)
		case "users":
			a.usersPage(w, r)
		case "groups":
			a.groupsPage(w, r)
		case "sessions":
			a.sessionsPage(w, r)
		case "shares":
			a.sharesPage(w, r)
		case "notifications":
			a.notificationsPage(w, r)
		case "config":
			a.configPage(w, r)
		case "log":
			a.logPage(w, r)
		case "purge":
			a.purgeAction(w, r)
		case "backup":
			a.backupAction(w, r)
		default:
			notFound(w, section)
		}
		return
	}

	// mutations: /admin/<section>/<id>/<action>
	switch {
	case section == "users" && id != "" && action == "revoke":
		a.revokeUserSessions(w, r, id)
	case section == "users" && id != "" && action == "delete":
		a.deleteUserAction(w, r, id)
	case section == "groups" && id != "" && action == "delete":
		a.deleteGroupAction(w, r, id)
	case section == "shares" && id != "" && action == "delete":
		a.deleteShareAction(w, r, id)
	case section == "sessions" && action == "revoke-all":
		a.revokeAllSessionsAction(w, r)
	case section == "config" && id == "set" && action != "" && value != "":
		a.setConfigAction(w, r, action, value)
	default:
		notFound(w, r.URL.Path)
	}
}

func path_at(p []string, i int) string {
	if i < len(p) {
		return p[i]
	}
	return ""
}

func tr24(s string) string {
	if len(s) > 19 {
		return s[:19]
	}
	return s
}

func notFound(w http.ResponseWriter, what string) {
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	fmt.Fprintf(w, "404 — unknown: %s\n\nGo back to /admin\n", what)
}

// text helpers — everything is text/plain.
func text(w http.ResponseWriter) {
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
}

func kv(w http.ResponseWriter, title string, rows [][2]string) {
	text(w)
	maxw := 0
	for _, r := range rows {
		if len(r[0]) > maxw {
			maxw = len(r[0])
		}
	}
	fmt.Fprintf(w, "%s\n%s\n", title, strings.Repeat("─", maxInt(len(title), maxw)))
	for _, r := range rows {
		fmt.Fprintf(w, "  %-*s  %s\n", maxw, r[0], r[1])
	}
}

func fmtBytes(n int64) string {
	if n <= 0 {
		return "0 B"
	}
	units := []string{"B", "KB", "MB", "GB"}
	i := 0
	f := float64(n)
	for f >= 1024 && i < 3 {
		f /= 1024
		i++
	}
	return strings.TrimSpace(fmt.Sprintf("%.1f %s", f, units[i]))
}

func width(rows [][2]string) int {
	m := 0
	for _, r := range rows {
		if len(r[0]) > m {
			m = len(r[0])
		}
	}
	return m
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}

// overview — the landing page.
func (a *Admin) overview(w http.ResponseWriter, r *http.Request) {
	var size int64
	_ = a.DB.QueryRow(`SELECT page_count * page_size FROM pragma_page_count(), pragma_page_size()`).Scan(&size)
	counts := a.tableCounts()

	text(w)
	fmt.Fprintf(w, "WHEREABOUTS SERVER ADMIN  (v%s)\n", a.Version)
	fmt.Fprintf(w, "uptime %s   db %s   started %s\n\n",
		time.Since(a.Start).Round(time.Second), fmtBytes(size), a.Start.UTC().Format("2006-01-02 15:04"))

	fmt.Fprint(w, "counts\n")
	for _, t := range tableOrder {
		fmt.Fprintf(w, "  %-22s %d\n", t, counts[t])
	}

	cfg := a.Config.Get()
	fmt.Fprintf(w, "\nconfig\n")
	fmt.Fprintf(w, "  email login:            %t\n", cfg.EmailEnabled)
	fmt.Fprintf(w, "  registration open:      %t\n", cfg.RegistrationOpen)
	fmt.Fprintf(w, "  maintenance mode:       %t\n", cfg.MaintenanceMode)
	fmt.Fprintf(w, "  session TTL:            %d days\n", cfg.SessionTTLDays)
	fmt.Fprintf(w, "  max share duration:     %d hours\n", cfg.MaxShareHours)
	fmt.Fprintf(w, "  geocoder:               %s\n", cfg.PhotonURL)

	fmt.Fprint(w, "\nsections\n")
	for _, s := range []string{"users", "groups", "sessions", "shares", "notifications", "config", "log", "purge", "backup"} {
		fmt.Fprintf(w, "  /admin/%s\n", s)
	}
	fmt.Fprintf(w, "\nactions\n")
	fmt.Fprintf(w, "  /admin/sessions/revoke-all          kick every device\n")
	fmt.Fprintf(w, "  /admin/purge                        delete expired shares + sessions\n")
	fmt.Fprintf(w, "  /admin/backup                       write a DB backup\n")
	fmt.Fprintf(w, "\nthis console reads metadata and ciphertext only — user data is E2EE and invisible here.\n")
}

var tableOrder = []string{
	"users", "sessions", "user_keys", "groups", "group_members", "group_keys",
	"group_member_keys", "group_device_keys", "locations", "personal_locations",
	"group_history", "personal_history", "personal_history_keys", "places",
	"places_settings", "privacy_zones", "personal_ids", "personal_id_keys",
	"timed_shares", "blocked", "push_notifications",
}

func (a *Admin) tableCounts() map[string]int64 {
	out := map[string]int64{}
	for _, t := range tableOrder {
		var n int64
		_ = a.DB.QueryRow(`SELECT count(*) FROM "` + t + `"`).Scan(&n)
		out[t] = n
	}
	return out
}

// usersPage — all accounts with session counts and per-user links.
func (a *Admin) usersPage(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id" AS uid, email, "$createdAt" AS reg,
		(SELECT count(*) FROM sessions s WHERE s."userId" = users."$id"),
		(SELECT count(*) FROM devices d WHERE d."ownerUserId" = users."$id"),
		(SELECT count(*) FROM personal_ids p WHERE p.ownerUserId = users."$id")
		FROM users ORDER BY reg DESC`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	defer rows.Close()
	var out [][2]string
	ids := []string{}
	for rows.Next() {
		var id, email, created string
		var sess, dev, codes int64
		if rows.Scan(&id, &email, &created, &sess, &dev, &codes) != nil {
			continue
		}
		out = append(out, [2]string{id, fmt.Sprintf("%s  registered %s  sessions %d  devices %d  codes %d",
			email, created[:10], sess, dev, codes)})
		ids = append(ids, id)
	}
	kv(w, fmt.Sprintf("ACCOUNTS (%d)", len(out)), out)
	fmt.Fprint(w, "\nper account:\n")
	for _, id := range ids {
		fmt.Fprintf(w, "  /admin/users/%s/revoke   kick this user's devices\n", id)
		fmt.Fprintf(w, "  /admin/users/%s/delete   delete account + data\n", id)
	}
}

// revokeUserSessions — kick one user's devices.
func (a *Admin) revokeUserSessions(w http.ResponseWriter, r *http.Request, uid string) {
	res, err := a.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, uid)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Info("admin", "op", "revoke sessions", "user", uid, "count", n)
	text(w)
	fmt.Fprintf(w, "revoked %d session(s) for %s\n\n", n, uid)
	fmt.Fprintf(w, "back: /admin/users\n")
}

// deleteUserAction — cascade delete an account (same wipe as DELETE /user).
func (a *Admin) deleteUserAction(w http.ResponseWriter, r *http.Request, uid string) {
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
		res, err := a.DB.Exec(`DELETE FROM "`+spec[0]+`" WHERE "`+spec[1]+`" = ?`, uid)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	for _, col := range []string{"locations", "group_history"} {
		res, err := a.DB.Exec(`DELETE FROM "`+col+`" WHERE "memberUserId" = ?`, uid)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	a.DB.Exec(`DELETE FROM sessions WHERE "userId" = ?`, uid)
	a.DB.Exec(`DELETE FROM users WHERE "$id" = ?`, uid)
	a.Log.Info("admin", "op", "delete account", "user", uid)
	text(w)
	fmt.Fprintf(w, "account %s deleted — %d rows wiped\n\n", uid, wiped)
	fmt.Fprintf(w, "back: /admin/users\n")
}

// groupsPage — groups with member counts and per-group links.
func (a *Admin) groupsPage(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT g."$id", g.ownerUserId, g.groupKeyVersion, g.planType,
		(SELECT count(*) FROM group_members m WHERE m.groupId = g."$id")
		FROM groups g ORDER BY g."$createdAt" DESC`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	defer rows.Close()
	var out [][2]string
	ids := []string{}
	for rows.Next() {
		var id, owner string
		var ver, members int64
		if rows.Scan(&id, &owner, &ver, &members) != nil {
			continue
		}
		out = append(out, [2]string{id, fmt.Sprintf("owner %s…  key v%d  members %d  plan %s",
			owner[:12], ver, members, "free")})
		ids = append(ids, id)
	}
	kv(w, fmt.Sprintf("GROUPS (%d)", len(out)), out)
	fmt.Fprint(w, "\nper group:\n")
	for _, id := range ids {
		fmt.Fprintf(w, "  /admin/groups/%s/delete   delete group (cascade)\n", id)
	}
}

// deleteGroupAction — cascade delete (same wipe as the app's DELETE /groups).
func (a *Admin) deleteGroupAction(w http.ResponseWriter, r *http.Request, gid string) {
	wiped := int64(0)
	for _, col := range []string{
		"group_members", "group_settings", "group_keys", "group_member_keys",
		"group_device_keys", "group_history", "group_history_keys",
		"locations", "places", "places_settings", "privacy_zones",
	} {
		res, err := a.DB.Exec(`DELETE FROM "`+col+`" WHERE "groupId" = ?`, gid)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	a.DB.Exec(`DELETE FROM groups WHERE "$id" = ?`, gid)
	a.Log.Info("admin", "op", "delete group", "group", gid)
	text(w)
	fmt.Fprintf(w, "group %s deleted — %d rows wiped\n\n", gid, wiped)
	fmt.Fprintf(w, "back: /admin/groups\n")
}

// sessionsPage — all live sessions.
func (a *Admin) sessionsPage(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT s."userId", u.email, s.expiry
		FROM sessions s LEFT JOIN users u ON u."$id" = s."userId"
		ORDER BY s.expiry DESC`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	defer rows.Close()
	var out [][2]string
	for rows.Next() {
		var uid, expiry string
		var email *string
		if rows.Scan(&uid, &email, &expiry) != nil {
			continue
		}
		e := "—"
		if email != nil {
			e = *email
		}
		out = append(out, [2]string{uid, fmt.Sprintf("%s  expires %s", e, expiry[:10])})
	}
	kv(w, fmt.Sprintf("SESSIONS (%d)", len(out)), out)
	fmt.Fprint(w, "\nactions:\n  /admin/sessions/revoke-all   kick every device\n")
	fmt.Fprintf(w, "  /admin/users/<id>/revoke   kick one user's sessions\n")
}

// revokeAllSessionsAction — global session reset.
func (a *Admin) revokeAllSessionsAction(w http.ResponseWriter, r *http.Request) {
	res, err := a.DB.Exec(`DELETE FROM sessions`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Info("admin", "op", "revoke all sessions")
	text(w)
	fmt.Fprintf(w, "revoked all %d sessions — every device must log in again\n\n", n)
	fmt.Fprintf(w, "back: /admin\n")
}

// sharesPage — timed shares with expiry state.
func (a *Admin) sharesPage(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, expiresAt FROM timed_shares
		ORDER BY expiresAt DESC`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	defer rows.Close()
	now := time.Now().UTC().Format(time.RFC3339)
	var out [][2]string
	ids := []string{}
	live, expired := 0, 0
	for rows.Next() {
		var id, owner, expiry string
		if rows.Scan(&id, &owner, &expiry) != nil {
			continue
		}
		state := "LIVE"
		if expiry < now {
			state = "EXPIRED"
			expired++
		} else {
			live++
		}
		out = append(out, [2]string{id[:16] + "…", fmt.Sprintf("owner %s…  expires %s  [%s]",
			owner[:12], expiry[:16], state)})
		ids = append(ids, id)
	}
	kv(w, fmt.Sprintf("TIMED SHARES (%d live, %d expired)", live, expired), out)
	fmt.Fprint(w, "\nper share:\n")
	for _, id := range ids {
		fmt.Fprintf(w, "  /admin/shares/%s/delete   delete\n", id)
	}
}

// deleteShareAction — remove one timed share.
func (a *Admin) deleteShareAction(w http.ResponseWriter, r *http.Request, id string) {
	res, err := a.DB.Exec(`DELETE FROM timed_shares WHERE "$id" = ?`, id)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Info("admin", "op", "delete share", "share", id)
	text(w)
	fmt.Fprintf(w, "share deleted (%d)\n\n", n)
	fmt.Fprintf(w, "back: /admin/shares\n")
}

// notificationsPage — the push fan-out queue.
func (a *Admin) notificationsPage(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT type, importance, substr(content,1,60), "$createdAt"
		FROM push_notifications ORDER BY "$createdAt" DESC LIMIT 100`)
	if err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	defer rows.Close()
	var out [][2]string
	for rows.Next() {
		var typ, imp, content, created string
		if rows.Scan(&typ, &imp, &content, &created) != nil {
			continue
		}
		out = append(out, [2]string{typ, fmt.Sprintf("%s  %s", created, content)})
	}
	kv(w, fmt.Sprintf("PUSH QUEUE (%d)", len(out)), out)
}

// configPage — current settings as plain text.
func (a *Admin) configPage(w http.ResponseWriter, r *http.Request) {
	cfg := a.Config.Get()
	text(w)
	fmt.Fprint(w, "CONFIGURATION\n\n")
	fmt.Fprintf(w, "  email login enabled:    %t\n", cfg.EmailEnabled)
	fmt.Fprintf(w, "  registration open:      %t\n", cfg.RegistrationOpen)
	fmt.Fprintf(w, "  maintenance mode:       %t\n", cfg.MaintenanceMode)
	fmt.Fprintf(w, "  session TTL:            %d days\n", cfg.SessionTTLDays)
	fmt.Fprintf(w, "  max share duration:     %d hours\n", cfg.MaxShareHours)
	fmt.Fprintf(w, "  geocoder URL:           %s\n", cfg.PhotonURL)
	fmt.Fprintf(w, "  maptiler token set:     %t\n", cfg.MapTilerToken != "")
	if len(cfg.Plans) > 0 {
		p := cfg.Plans[0]
		fmt.Fprintf(w, "\nplan %s\n", p.PlanType)
		fmt.Fprintf(w, "  groups %d  members %d  devices %d\n", p.GroupsLimit, p.MembersLimit, p.DevicesLimit)
		fmt.Fprintf(w, "  places %d  privacy zones %d  personal places %d\n", p.PlacesLimit, p.PrivacyZonesLimit, p.PersonalPlacesLimit)
		fmt.Fprintf(w, "  codes %d  personal devices %d\n", p.ParalinoIdsLimit, p.PersonalDevicesLimit)
		fmt.Fprintf(w, "  history %d days  personal history %d days\n", p.HistoryDaysLimit, p.PersonalHistoryDaysLimit)
	}
	fmt.Fprint(w, "\nset a value:\n")
	for _, k := range []string{"emailEnabled", "registrationOpen", "maintenanceMode",
		"sessionTTLDays", "maxShareHours", "photonURL", "mapTilerToken"} {
		fmt.Fprintf(w, "  /admin/config/set/%s/<value>\n", k)
	}
}

// setConfigAction — sets one config value: /admin/config/set/<key>/<value>
func (a *Admin) setConfigAction(w http.ResponseWriter, r *http.Request, key, rawValue string) {
	cfg := a.Config.Get()
	ok, errMsg := applyConfigValue(&cfg, key, rawValue)
	if !ok {
		text(w)
		fmt.Fprintf(w, "error: %s\n\nunknown key or bad value: %s\n", errMsg, key)
		return
	}
	if err := a.Config.Save(a.DB, cfg); err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	a.Log.Info("admin", "op", "config set", "key", key, "value", rawValue)
	text(w)
	fmt.Fprintf(w, "config %s = %s — applied immediately\n\n", key, rawValue)
	fmt.Fprintf(w, "back: /admin/config\n")
}

func applyConfigValue(cfg *Settings, key, rawValue string) (bool, string) {
	switch key {
	case "emailEnabled":
		cfg.EmailEnabled = rawValue == "true" || rawValue == "1"
	case "registrationOpen":
		cfg.RegistrationOpen = rawValue == "true" || rawValue == "1"
	case "maintenanceMode":
		cfg.MaintenanceMode = rawValue == "true" || rawValue == "1"
	case "sessionTTLDays":
		var n int
		if _, err := fmt.Sscanf(rawValue, "%d", &n); err != nil || n < 1 || n > 3650 {
			return false, "sessionTTLDays must be 1..3650"
		}
		cfg.SessionTTLDays = n
	case "maxShareHours":
		var n int
		if _, err := fmt.Sscanf(rawValue, "%d", &n); err != nil || n < 1 || n > 8760 {
			return false, "maxShareHours must be 1..8760"
		}
		cfg.MaxShareHours = n
	case "photonURL":
		cfg.PhotonURL = rawValue
	case "mapTilerToken":
		cfg.MapTilerToken = rawValue
	default:
		return false, ""
	}
	return true, ""
}

// logPage — the request log tail.
func (a *Admin) logPage(w http.ResponseWriter, r *http.Request) {
	lines := a.ReqLog.Tail(200)
	text(w)
	fmt.Fprintf(w, "REQUEST LOG (last %d)\n\n", len(lines))
	for _, l := range lines {
		fmt.Fprintf(w, "%s  %s\n", l.time, l.text)
	}
}

// purgeAction — expired shares + sessions.
func (a *Admin) purgeAction(w http.ResponseWriter, r *http.Request) {
	now := time.Now().UTC().Format(time.RFC3339)
	sh, _ := a.DB.Exec(`DELETE FROM timed_shares WHERE expiresAt < ?`, now)
	se, _ := a.DB.Exec(`DELETE FROM sessions WHERE expiry < ?`, now)
	shn, _ := sh.RowsAffected()
	sen, _ := se.RowsAffected()
	a.Log.Info("admin", "op", "purge", "shares", shn, "sessions", sen)
	text(w)
	fmt.Fprintf(w, "purged %d expired shares, %d expired sessions\n\n", shn, sen)
	fmt.Fprintf(w, "back: /admin\n")
}

// backupAction — VACUUM INTO next to the DB.
func (a *Admin) backupAction(w http.ResponseWriter, r *http.Request) {
	name := "backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	if a.DBPath != "" {
		name = strings.TrimSuffix(a.DBPath, ".db") + "-backup-" + time.Now().UTC().Format("20060102-150405") + ".db"
	}
	if _, err := a.DB.Exec(`VACUUM INTO '` + name + `'`); err != nil {
		text(w)
		fmt.Fprintln(w, "error:", err)
		return
	}
	a.Log.Info("admin", "op", "backup", "file", name)
	text(w)
	fmt.Fprintf(w, "backup written: %s\n", name)
}

// fmtInt — int to decimal string.
func fmtInt(n int) string {
	return strings.TrimSpace(fmt.Sprint(n))
}
