package httpapi

import (
	"database/sql"
	"net"
	"net/http"
	"strings"
	"time"
)

// loginGuard is a persistent attempt limiter for the auth endpoints
// (login, signup, login-details). Counters live in SQLite (rate_limits) so
// restarts don't reset them; windows are per key (ip+identity or email).
type LoginGuard struct {
	db *sql.DB
}

// NewLoginGuard builds a persistent limiter backed by db (rate_limits table).
func NewLoginGuard(db *sql.DB) *LoginGuard { return &LoginGuard{db: db} }

// allow reports whether another attempt is permitted for key within
// window. It does not record the attempt — call recordFailure.
func (g *LoginGuard) Allow(key string, limit int, window time.Duration) bool {
	if g == nil || g.db == nil {
		return true
	}
	now := time.Now().Unix()
	g.prune(now)
	var count, start int64
	err := g.db.QueryRow(
		`SELECT "count", "windowStart" FROM "rate_limits" WHERE "key" = ?`, key,
	).Scan(&count, &start)
	if err != nil {
		return true
	}
	if now-start > int64(window.Seconds()) {
		return true
	}
	return count < int64(limit)
}

func (g *LoginGuard) RecordFailure(key string, window time.Duration) {
	if g == nil || g.db == nil {
		return
	}
	now := time.Now().Unix()
	ws := int64(window.Seconds())
	_, _ = g.db.Exec(`INSERT INTO "rate_limits" ("key", "count", "windowStart", "windowSeconds")
		VALUES (?, 1, ?, ?)
		ON CONFLICT("key") DO UPDATE SET
			"count" = CASE WHEN ? - "windowStart" > "windowSeconds" THEN 1 ELSE "count" + 1 END,
			"windowStart" = CASE WHEN ? - "windowStart" > "windowSeconds" THEN ? ELSE "windowStart" END,
			"windowSeconds" = excluded."windowSeconds"`,
		key, now, ws, now, now, now)
}

func (g *LoginGuard) RecordSuccess(key string) {
	if g == nil || g.db == nil {
		return
	}
	_, _ = g.db.Exec(`DELETE FROM "rate_limits" WHERE "key" = ?`, key)
}

// prune drops counters whose window ended more than a day ago.
func (g *LoginGuard) prune(now int64) {
	_, _ = g.db.Exec(`DELETE FROM "rate_limits" WHERE ? - "windowStart" > 86400`, now)
}

// clientIP returns the caller's IP. X-Forwarded-For is only trusted when the
// direct peer is a local/reverse-proxy address; otherwise a client could
// spoof it to dodge the per-IP rate limits.
func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" && isLocalPeer(host) {
		if i := strings.Index(xff, ","); i > 0 {
			return strings.TrimSpace(xff[:i])
		}
		return strings.TrimSpace(xff)
	}
	return host
}

func isLocalPeer(host string) bool {
	ip := net.ParseIP(host)
	if ip == nil {
		return false
	}
	return ip.IsLoopback() || ip.IsPrivate()
}

// peerIsLocalProxy reports whether the request came directly from a
// loopback/private reverse proxy (so forwarded headers can be trusted).
func peerIsLocalProxy(r *http.Request) bool {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	return isLocalPeer(host)
}

// isHTTPSRequest reports whether the client reached us over HTTPS, either
// directly or through a trusted TLS-terminating reverse proxy.
func isHTTPSRequest(r *http.Request) bool {
	if r.TLS != nil {
		return true
	}
	return peerIsLocalProxy(r) && strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https")
}

func loginKey(r *http.Request, email string) string {
	return clientIP(r) + "|" + strings.ToLower(email)
}
