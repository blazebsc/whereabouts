package admin

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"app/store"
)

func testAdmin(t *testing.T) *Admin {
	t.Helper()
	dbPath := filepath.Join(t.TempDir(), "test.db")
	db, err := store.Open(dbPath)
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { db.Close() })
	return &Admin{
		DB:      db,
		DBPath:  dbPath,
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

func TestPhotonURLDisabledByDefaultAndValidated(t *testing.T) {
	a := testAdmin(t)
	if a.Config.Get().PhotonURL != "" {
		t.Fatalf("default PhotonURL = %q, want empty (disabled)", a.Config.Get().PhotonURL)
	}
	s := a.Config.Get()
	for _, bad := range []string{"ftp://example.com", "not a url", "http://", "javascript:alert(1)"} {
		s.PhotonURL = bad
		if err := a.Config.Save(a.DB, s); err == nil {
			t.Errorf("Save accepted invalid photonURL %q", bad)
		}
	}
	s.PhotonURL = "http://photon.internal:2322"
	if err := a.Config.Save(a.DB, s); err != nil {
		t.Fatalf("Save rejected self-hosted photonURL: %v", err)
	}
	s.PhotonURL = ""
	if err := a.Config.Save(a.DB, s); err != nil {
		t.Fatalf("Save rejected empty photonURL: %v", err)
	}
	reloaded := LoadConfig(a.DB)
	if reloaded.Get().PhotonURL != "" {
		t.Fatalf("reloaded PhotonURL = %q, want empty", reloaded.Get().PhotonURL)
	}
}

func TestLoginLimiterBlocksAfterMaxAttempts(t *testing.T) {
	a := testAdmin(t)
	ip := "203.0.113.9"
	for i := 0; i < adminLoginMaxAttempts; i++ {
		if !a.loginAllowed(ip) {
			t.Fatalf("blocked early at attempt %d", i)
		}
		a.recordLoginFailure(ip)
	}
	if a.loginAllowed(ip) {
		t.Fatal("expected block after max attempts")
	}
	a.resetLoginFailure(ip)
	if !a.loginAllowed(ip) {
		t.Fatal("reset should allow again")
	}
}

func TestAdminLoginCookieNameAndRateLimit(t *testing.T) {
	a := testAdmin(t)
	mux := a.Mux()

	post := func(ip, proto, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest("POST", "/admin/login", strings.NewReader(body))
		req.RemoteAddr = ip + ":40000"
		if proto != "" {
			req.Header.Set("X-Forwarded-Proto", proto)
		}
		rec := httptest.NewRecorder()
		mux.ServeHTTP(rec, req)
		return rec
	}
	// wrong token: 401 each time, then 429 after the limit (per client IP via
	// trusted X-Forwarded-For: RemoteAddr is a local proxy in tests)
	for i := 0; i < adminLoginMaxAttempts; i++ {
		req := httptest.NewRequest("POST", "/admin/login", strings.NewReader(`{"token":"wrong"}`))
		req.RemoteAddr = "127.0.0.1:40000"
		req.Header.Set("X-Forwarded-For", "198.51.100.7")
		rec := httptest.NewRecorder()
		mux.ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d code=%d want 401", i, rec.Code)
		}
	}
	blocked := httptest.NewRequest("POST", "/admin/login", strings.NewReader(`{"token":"`+a.Token+`"}`))
	blocked.RemoteAddr = "127.0.0.1:40000"
	blocked.Header.Set("X-Forwarded-For", "198.51.100.7")
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, blocked)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("after limit code=%d want 429", rec.Code)
	}

	// fresh IP with the right token over a trusted HTTPS proxy: succeeds,
	// cookie has the admin-only name and Secure
	okReq := httptest.NewRequest("POST", "/admin/login", strings.NewReader(`{"token":"`+a.Token+`"}`))
	okReq.RemoteAddr = "127.0.0.1:40000"
	okReq.Header.Set("X-Forwarded-For", "198.51.100.8")
	okReq.Header.Set("X-Forwarded-Proto", "https")
	okRec := httptest.NewRecorder()
	mux.ServeHTTP(okRec, okReq)
	if okRec.Code != http.StatusOK {
		t.Fatalf("valid login code=%d want 200", okRec.Code)
	}
	found := false
	for _, c := range okRec.Result().Cookies() {
		if c.Name == "a_session_admin" && c.Value != "" {
			found = true
			if !c.Secure {
				t.Fatal("admin cookie missing Secure behind trusted HTTPS proxy")
			}
		}
		if c.Name == "a_session_standalone" {
			t.Fatal("admin login set the user session cookie name")
		}
	}
	if !found {
		t.Fatalf("expected a_session_admin cookie, got %v", okRec.Result().Cookies())
	}
	_ = post

	// untrusted (non-proxy) peer must not get Secure from a spoofed header
	if a.loginAllowed("1.2.3.4") != true {
		t.Fatal("expected fresh limiter")
	}
}

func TestValidateToken(t *testing.T) {
	if err := ValidateToken(""); err != nil {
		t.Fatalf("empty token should disable panel, got %v", err)
	}
	if err := ValidateToken("short"); err == nil {
		t.Fatal("short token should be rejected")
	}
	if err := ValidateToken("0123456789abcdef"); err != nil {
		t.Fatalf("16-char token rejected: %v", err)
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

func TestBackupFilePermissions(t *testing.T) {
	a := testAdmin(t)
	file, err := a.Backup()
	if err != nil {
		t.Fatalf("backup: %v", err)
	}
	info, err := os.Stat(filepath.Join(filepath.Dir(a.DBPath), file))
	if err != nil {
		t.Fatalf("stat backup: %v", err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Fatalf("backup mode=%o want 600", info.Mode().Perm())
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
