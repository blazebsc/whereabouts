package httpapi

import (
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

// loginGuard is a small in-memory attempt limiter for the auth
// endpoints (login, signup, login-details). Single-process store —
// the backend runs as one binary; per-IP+identity keys survive
// restarts only in memory (attempts reset, which is acceptable:
// the window is short).
type loginGuard struct {
	mu   sync.Mutex
	hits map[string]*hitWindow
}

type hitWindow struct {
	count int
	start time.Time
}

func newLoginGuard() *loginGuard {
	return &loginGuard{hits: make(map[string]*hitWindow)}
}

// Process-wide guard (single-binary backend; one Server instance).
var globalLoginGuard = newLoginGuard()

func authGuard() *loginGuard { return globalLoginGuard }

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	// X-Forwarded-For is only trustworthy from a local/reverse-proxy peer;
	// otherwise a client could spoof it to dodge the per-IP rate limits.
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

// allow reports whether another attempt is permitted for key within
// window. It does not record the attempt — call recordFailure.
func (g *loginGuard) allow(key string, limit int, window time.Duration) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	h, ok := g.hits[key]
	if !ok {
		return true
	}
	if time.Since(h.start) > window {
		delete(g.hits, key)
		return true
	}
	return h.count < limit
}

func (g *loginGuard) recordFailure(key string) {
	g.mu.Lock()
	defer g.mu.Unlock()
	now := time.Now()
	// keep the map bounded: sweep windows that can no longer block anything
	if len(g.hits) > 256 {
		for k, h := range g.hits {
			if now.Sub(h.start) > 24*time.Hour {
				delete(g.hits, k)
			}
		}
	}
	h, ok := g.hits[key]
	if !ok || now.Sub(h.start) > time.Minute {
		g.hits[key] = &hitWindow{count: 1, start: now}
		return
	}
	h.count++
}

func (g *loginGuard) recordSuccess(key string) {
	g.mu.Lock()
	defer g.mu.Unlock()
	delete(g.hits, key)
}

func loginKey(r *http.Request, email string) string {
	return clientIP(r) + "|" + strings.ToLower(email)
}
