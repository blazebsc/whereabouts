package feature_test

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"go.laravel.com/laraveltest"

	"app/httpapi"
	"app/services"
	"app/tests"
)

func (e *testEnv) raw(method, path string, body string, headers map[string]string) *http.Response {
	e.t.Helper()
	req, err := http.NewRequest(method, e.base+path, strings.NewReader(body))
	if err != nil {
		e.t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		e.t.Fatal(err)
	}
	return resp
}

func TestSessionCookieSecureBehindTrustedProxy(t *testing.T) {
	e := newTestEnv(t)
	login := `{"email":"owner@wbd.invalid","password":"pw-owner1"}`
	// behind a trusted TLS-terminating proxy (RemoteAddr is loopback in tests)
	resp := e.raw("POST", "/v1/account/sessions/email", login, map[string]string{"X-Forwarded-Proto": "https"})
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("login code=%d", resp.StatusCode)
	}
	var cookieHttps string
	for _, c := range resp.Cookies() {
		if c.Name == "a_session_standalone" {
			cookieHttps = c.Value
			if !c.Secure {
				t.Fatal("session cookie missing Secure behind trusted HTTPS proxy")
			}
		}
	}
	if cookieHttps == "" {
		t.Fatal("no session cookie set")
	}
	resp.Body.Close()

	// plain HTTP request: no Secure flag
	resp2 := e.raw("POST", "/v1/account/sessions/email", login, nil)
	defer resp2.Body.Close()
	for _, c := range resp2.Cookies() {
		if c.Name == "a_session_standalone" && c.Secure {
			t.Fatal("cookie marked Secure on plain HTTP")
		}
	}
}

func TestBodySizeLimit(t *testing.T) {
	e := newTestEnv(t)
	big := strings.Repeat("a", 200*1024)
	resp := e.raw("POST", "/v1/account", `{"email":"x@wbd.invalid","password":"p","name":"`+big+`"}`, nil)
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusRequestEntityTooLarge {
		t.Fatalf("oversized signup body code=%d want 413", resp.StatusCode)
	}
	body, _ := io.ReadAll(resp.Body)
	if !strings.Contains(string(body), "payload_too_large") {
		t.Fatalf("413 body=%s", body)
	}

	// large body to the default-limit endpoint also rejected (Content-Length)
	big2 := strings.Repeat("b", 3*1024*1024)
	resp2 := e.raw("POST", "/v1/account/prefs", `{"prefs":{"x":"`+big2+`"}}`, nil)
	defer resp2.Body.Close()
	if resp2.StatusCode != http.StatusRequestEntityTooLarge {
		t.Fatalf("oversized prefs body code=%d want 413", resp2.StatusCode)
	}
}

func TestSecurityHeaders(t *testing.T) {
	e := newTestEnv(t)
	resp := e.raw("GET", "/v1/config", "", nil)
	defer resp.Body.Close()
	h := resp.Header
	if h.Get("X-Content-Type-Options") != "nosniff" {
		t.Fatalf("X-Content-Type-Options=%q", h.Get("X-Content-Type-Options"))
	}
	if h.Get("X-Frame-Options") != "DENY" {
		t.Fatalf("X-Frame-Options=%q", h.Get("X-Frame-Options"))
	}
	if h.Get("Referrer-Policy") != "no-referrer" {
		t.Fatalf("Referrer-Policy=%q", h.Get("Referrer-Policy"))
	}
	if h.Get("Strict-Transport-Security") != "" {
		t.Fatal("HSTS sent over plain HTTP")
	}

	// trusted HTTPS proxy: HSTS added
	resp2 := e.raw("GET", "/v1/config", "", map[string]string{"X-Forwarded-Proto": "https"})
	defer resp2.Body.Close()
	if resp2.Header.Get("Strict-Transport-Security") == "" {
		t.Fatal("missing HSTS over https")
	}
}

// Exercises the real framework request path (Bare routes through Laravel):
// trusted proxy headers must survive into the ported backend so HTTPS
// detection, Secure cookies and HSTS work in production.
func TestFrameworkPreservesTrustedProxyHeaders(t *testing.T) {
	client := tests.New(t)
	// WithIP simulates a request arriving from the cluster's local reverse proxy
	res := client.WithIP("127.0.0.1").
		WithHeader("X-Forwarded-Proto", "https").
		WithHeader("X-Forwarded-Host", "whereabouts.example.org").
		GetJSON("/v1/config")
	if res.Status != 200 {
		t.Fatalf("status=%d body=%s", res.Status, res.Body)
	}
	if !strings.Contains(res.Body, `"serverUrl":"https://whereabouts.example.org"`) {
		t.Fatalf("proxied config body=%s", res.Body)
	}
	if res.Header.Get("Strict-Transport-Security") == "" {
		t.Fatal("framework path dropped trusted X-Forwarded-Proto (no HSTS)")
	}

	// untrusted public peer: headers must be ignored
	res2 := client.
		WithHeader("X-Forwarded-Proto", "https").
		WithHeader("X-Forwarded-Host", "evil.example").
		GetJSON("/v1/config")
	if strings.Contains(res2.Body, `"serverUrl":"https://evil.example"`) {
		t.Fatalf("untrusted peer spoofed forwarded host: %s", res2.Body)
	}
}

func TestAdminPanelSecurityHeaders(t *testing.T) {
	client := tests.New(t, laraveltest.Env(map[string]string{
		"ADMIN_TOKEN": "0123456789abcdef",
	}))
	svc := services.From(client.Context())
	srv := httptest.NewServer(svc.Mux())
	defer srv.Close()

	resp, err := http.Get(srv.URL + "/admin/login.html")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("admin login page code=%d", resp.StatusCode)
	}
	if csp := resp.Header.Get("Content-Security-Policy"); !strings.Contains(csp, "frame-ancestors 'none'") || !strings.Contains(csp, "default-src 'self'") {
		t.Fatalf("admin CSP=%q", csp)
	}
	if resp.Header.Get("X-Frame-Options") != "DENY" {
		t.Fatalf("X-Frame-Options=%q", resp.Header.Get("X-Frame-Options"))
	}
}

func TestPasswordChangeSessionPolicy(t *testing.T) {
	e := newTestEnv(t)
	c2 := e.client()
	code, _ := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d", code)
	}

	// wrong old password rejected
	code, _ = e.do(e.owner, "PATCH", "/v1/account/password", map[string]any{
		"password": "new-key-1", "oldPassword": "wrong", "keepSessions": true,
	})
	if code != 401 {
		t.Fatalf("wrong oldPassword code=%d want 401", code)
	}
	// keepSessions=true keeps the other session
	code, _ = e.do(e.owner, "PATCH", "/v1/account/password", map[string]any{
		"password": "new-key-1", "oldPassword": "pw-owner1", "keepSessions": true,
	})
	if code != 200 {
		t.Fatalf("password change keepSessions code=%d", code)
	}
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("other session revoked despite keepSessions=true: code=%d", code)
	}
	// default (keepSessions omitted/false) revokes the other session
	code, _ = e.do(e.owner, "PATCH", "/v1/account/password", map[string]any{
		"password": "new-key-2", "oldPassword": "new-key-1",
	})
	if code != 200 {
		t.Fatalf("second password change code=%d", code)
	}
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 401 {
		t.Fatalf("other session not revoked after password change: code=%d", code)
	}
	if code, _ := e.do(e.owner, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("current session broken: code=%d", code)
	}
}

func TestEmailChangeRequiresOldPasswordAndRotatesSessions(t *testing.T) {
	e := newTestEnv(t)
	c2 := e.client()
	code, _ := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d", code)
	}

	// missing or wrong old password rejected
	code, _ = e.do(e.owner, "PATCH", "/v1/user/email", map[string]any{
		"email": "new@wbd.invalid",
	})
	if code != 401 {
		t.Fatalf("email change without oldPassword code=%d want 401", code)
	}
	code, _ = e.do(e.owner, "PATCH", "/v1/user/email", map[string]any{
		"email": "new@wbd.invalid", "oldPassword": "wrong",
	})
	if code != 401 {
		t.Fatalf("email change wrong oldPassword code=%d want 401", code)
	}
	var email string
	if err := e.svc.DB.QueryRow(`SELECT email FROM users WHERE "$id" = ?`, e.ownerID).Scan(&email); err != nil {
		t.Fatal(err)
	}
	if email != "owner@wbd.invalid" {
		t.Fatalf("email changed without valid password: %q", email)
	}

	// valid old password + new password: rotates hash and revokes others
	code, _ = e.do(e.owner, "PATCH", "/v1/user/email", map[string]any{
		"email": "new@wbd.invalid", "oldPassword": "pw-owner1", "newPassword": "new-key",
	})
	if code != 200 {
		t.Fatalf("email change code=%d", code)
	}
	if err := e.svc.DB.QueryRow(`SELECT email FROM users WHERE "$id" = ?`, e.ownerID).Scan(&email); err != nil {
		t.Fatal(err)
	}
	if email != "new@wbd.invalid" {
		t.Fatalf("email=%q want new@wbd.invalid", email)
	}
	var hash string
	if err := e.svc.DB.QueryRow(`SELECT passwordHash FROM users WHERE "$id" = ?`, e.ownerID).Scan(&hash); err != nil {
		t.Fatal(err)
	}
	if !httpapi.VerifyLoginKey(hash, "new-key") || httpapi.VerifyLoginKey(hash, "pw-owner1") {
		t.Fatal("password hash not rotated to newPassword")
	}
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 401 {
		t.Fatalf("other session not revoked after email change: code=%d", code)
	}
	if code, _ := e.do(e.owner, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("current session broken: code=%d", code)
	}
}

func TestEmailChangeKeepSessions(t *testing.T) {
	e := newTestEnv(t)
	c2 := e.client()
	code, _ := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d", code)
	}
	code, _ = e.do(e.owner, "PATCH", "/v1/user/email", map[string]any{
		"email": "kept@wbd.invalid", "oldPassword": "pw-owner1", "newPassword": "new-key", "keepSessions": true,
	})
	if code != 200 {
		t.Fatalf("email change keepSessions code=%d", code)
	}
	// the other session remains valid (client requested keepSessions)
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("other session revoked despite keepSessions=true: code=%d", code)
	}
}

func TestAccountResetRevokesOtherSessions(t *testing.T) {
	e := newTestEnv(t)
	c2 := e.client()
	code, _ := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d", code)
	}
	code, _ = e.do(e.owner, "POST", "/v1/user/reset", map[string]any{})
	if code != 200 {
		t.Fatalf("reset code=%d", code)
	}
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 401 {
		t.Fatalf("other session survived account reset: code=%d", code)
	}
	if code, _ := e.do(e.owner, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("current session broken: code=%d", code)
	}
}

func TestRateLimitGuardPersistsInSQLite(t *testing.T) {
	e := newTestEnv(t)
	payload, _ := json.Marshal(map[string]any{
		"email": "persist@wbd.invalid", "password": "wrong",
	})
	ip := "203.0.113.77"
	for i := 0; i < 5; i++ {
		req, _ := http.NewRequest("POST", e.base+"/v1/account/sessions/email", bytes.NewReader(payload))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Forwarded-For", ip)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != 401 {
			t.Fatalf("attempt %d code=%d want 401", i, resp.StatusCode)
		}
	}
	if n := e.count(`SELECT count(*) FROM rate_limits`); n < 2 {
		t.Fatalf("rate_limits rows=%d want >=2 (per-ip + per-email)", n)
	}
	// a brand-new guard instance backed by the same DB still blocks
	fresh := httpapi.NewLoginGuard(e.svc.DB)
	if fresh.Allow(ip+"|persist@wbd.invalid", 5, time.Minute) {
		t.Fatal("fresh guard did not see persisted per-IP window")
	}
	if fresh.Allow("login-email|persist@wbd.invalid", 3, 15*time.Minute) {
		t.Fatal("fresh guard did not see persisted per-email window")
	}
}
