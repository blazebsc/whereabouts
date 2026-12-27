package admin

import (
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"app/store"
)

func testAdmin(t *testing.T) *Admin {
	t.Helper()
	db, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { db.Close() })
	return &Admin{
		DB:      db,
		Token:   "test-token-0123456789",
		Config:  LoadConfig(db),
		ReqLog:  NewRequestLog(200),
		Start:   time.Now(),
		Version: "test",
	}
}

func TestTokenOK(t *testing.T) {
	a := testAdmin(t)
	a.Token = "secret-token"
	sessionToken, _, err := a.createSession()
	if err != nil {
		t.Fatalf("createSession: %v", err)
	}
	cases := []struct {
		name   string
		setup  func(r *http.Request)
		expect bool
	}{
		{"session cookie", func(r *http.Request) {
			r.AddCookie(&http.Cookie{Name: sessionCookie, Value: sessionToken})
		}, true},
		{"raw token as cookie rejected", func(r *http.Request) {
			r.AddCookie(&http.Cookie{Name: sessionCookie, Value: "secret-token"})
		}, false},
		{"bearer", func(r *http.Request) {
			r.Header.Set("Authorization", "Bearer secret-token")
		}, true},
		{"query rejected", func(r *http.Request) {
			r.URL.RawQuery = "token=secret-token"
		}, false},
		{"wrong cookie", func(r *http.Request) {
			r.AddCookie(&http.Cookie{Name: sessionCookie, Value: "nope"})
		}, false},
		{"none", func(r *http.Request) {}, false},
	}
	for _, tc := range cases {
		r := httptest.NewRequest("GET", "/admin/api/stats", nil)
		tc.setup(r)
		if got := a.tokenOK(r); got != tc.expect {
			t.Errorf("%s: tokenOK = %v, want %v", tc.name, got, tc.expect)
		}
	}
}

func TestAdminSessionLifecycle(t *testing.T) {
	a := testAdmin(t)
	token, _, err := a.createSession()
	if err != nil {
		t.Fatalf("createSession: %v", err)
	}
	if token == a.Token {
		t.Error("session token must not be the admin token itself")
	}
	req := httptest.NewRequest("GET", "/admin/api/stats", nil)
	req.AddCookie(&http.Cookie{Name: sessionCookie, Value: token})
	if !a.tokenOK(req) {
		t.Error("fresh session cookie should authenticate")
	}
	a.deleteSession(token)
	if a.tokenOK(req) {
		t.Error("revoked session cookie should not authenticate")
	}
}

func TestLoginLimiterBlocksAfterMaxAttempts(t *testing.T) {
	l := &loginLimiter{hits: map[string]*loginAttempt{}}
	ip := "203.0.113.9"
	for i := 0; i < adminLoginMaxAttempts; i++ {
		if !l.allow(ip) {
			t.Fatalf("blocked early at attempt %d", i)
		}
		l.fail(ip)
	}
	if l.allow(ip) {
		t.Fatal("expected block after max attempts")
	}
	l.reset(ip)
	if !l.allow(ip) {
		t.Fatal("reset should allow again")
	}
}

func TestAdminLoginCookieNameAndRateLimit(t *testing.T) {
	adminLoginGuard = &loginLimiter{hits: map[string]*loginAttempt{}}
	a := testAdmin(t)
	mux := a.Mux()

	post := func(ip, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest("POST", "/admin/login", strings.NewReader(body))
		req.RemoteAddr = ip + ":40000"
		rec := httptest.NewRecorder()
		mux.ServeHTTP(rec, req)
		return rec
	}
	// wrong token: 401 each time, then 429 after the limit
	for i := 0; i < adminLoginMaxAttempts; i++ {
		if rec := post("198.51.100.7", `{"token":"wrong"}`); rec.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d code=%d want 401", i, rec.Code)
		}
	}
	if rec := post("198.51.100.7", `{"token":"`+a.Token+`"}`); rec.Code != http.StatusTooManyRequests {
		t.Fatalf("after limit code=%d want 429", rec.Code)
	}

	// fresh IP with the right token: succeeds, cookie has the admin-only name
	rec := post("198.51.100.8", `{"token":"`+a.Token+`"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("valid login code=%d want 200", rec.Code)
	}
	found := false
	for _, c := range rec.Result().Cookies() {
		if c.Name == "a_session_admin" && c.Value != "" {
			found = true
		}
		if c.Name == "a_session_standalone" {
			t.Fatal("admin login set the user session cookie name")
		}
	}
	if !found {
		t.Fatalf("expected a_session_admin cookie, got %v", rec.Result().Cookies())
	}
}

func TestRequestLogRing(t *testing.T) {
	l := NewRequestLog(3)
	for _, s := range []string{"a", "b", "c", "d", "e"} {
		l.Add(s)
	}
	tail := l.Tail(10)
	if len(tail) != 3 {
		t.Fatalf("tail len = %d, want 3", len(tail))
	}
	if tail[0].Text != "c" || tail[2].Text != "e" {
		t.Errorf("tail = %+v, want [c d e]", tail)
	}
	if got := l.Tail(2); len(got) != 2 || got[0].Text != "d" {
		t.Errorf("Tail(2) = %+v, want [d e]", got)
	}
}

func TestConfigValidation(t *testing.T) {
	a := testAdmin(t)
	base := a.Config.Get()

	bad := base
	bad.DefaultPremiumPlan = "nonexistent"
	if err := a.Config.Save(a.DB, bad); err == nil {
		t.Error("unknown defaultPremiumPlan: expected validation error")
	}

	bad = base
	bad.Plans = append([]PlanConfig{}, base.Plans...)
	bad.Plans[0].GroupsLimit = -5
	if err := a.Config.Save(a.DB, bad); err == nil {
		t.Error("negative groupsLimit: expected validation error")
	}

	good := base
	good.MaxShareHours = 48
	if err := a.Config.Save(a.DB, good); err != nil {
		t.Errorf("valid config rejected: %v", err)
	}
	if got := LoadConfig(a.DB).Get().MaxShareHours; got != 48 {
		t.Errorf("persisted maxShareHours = %d, want 48", got)
	}
}
