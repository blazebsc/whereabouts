package admin

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestTOTP_RFC6238Vector(t *testing.T) {
	key, err := ValidateTOTPSecret("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
	if err != nil {
		t.Fatalf("decode secret: %v", err)
	}
	// RFC 6238 SHA-1 vector at T=59: 94287082; 6-digit truncation is 287082.
	if got := GenerateTOTP(key, time.Unix(59, 0)); got != "287082" {
		t.Fatalf("code=%q want 287082", got)
	}
	step, ok := ValidateTOTP(key, "287082", time.Unix(59, 0))
	if !ok || step != 1 {
		t.Fatalf("validate: step=%d ok=%v", step, ok)
	}
	if _, ok := ValidateTOTP(key, "000000", time.Unix(59, 0)); ok {
		t.Fatal("wrong code accepted")
	}
}

func TestValidateTOTPSecret(t *testing.T) {
	if key, err := ValidateTOTPSecret(""); err != nil || key != nil {
		t.Fatalf("empty secret should disable TOTP: key=%v err=%v", key, err)
	}
	if _, err := ValidateTOTPSecret("not-base32!!"); err == nil {
		t.Fatal("invalid base32 accepted")
	}
	if _, err := ValidateTOTPSecret("JBSWY3DP"); err == nil { // "Hello" = 5 bytes
		t.Fatal("short secret accepted")
	}
}

func TestAdminTOTPLoginAndReplayRejection(t *testing.T) {
	a := testAdmin(t)
	key, _ := ValidateTOTPSecret("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
	a.TOTPSecret = key
	code := GenerateTOTP(key, time.Now())

	login := func(body map[string]string) *httptest.ResponseRecorder {
		b, _ := json.Marshal(body)
		req := httptest.NewRequest(http.MethodPost, "/admin/login", bytes.NewReader(b))
		req.RemoteAddr = "192.0.2.10:1234"
		w := httptest.NewRecorder()
		a.login(w, req)
		return w
	}
	w := login(map[string]string{"token": a.Token})
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("login without TOTP code: code=%d want 401", w.Code)
	}
	w = login(map[string]string{"token": a.Token, "code": "000000"})
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("login with wrong code: code=%d want 401", w.Code)
	}
	// the limiter tolerates the failures above, so the right code succeeds
	w = login(map[string]string{"token": a.Token, "code": code})
	if w.Code != http.StatusOK {
		t.Fatalf("login with valid code: code=%d body=%s", w.Code, w.Body.String())
	}
	// replaying the same code must fail
	w = login(map[string]string{"token": a.Token, "code": code})
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("replayed TOTP accepted: code=%d", w.Code)
	}
}

func TestAdminSessionIdleExpiry(t *testing.T) {
	a := testAdmin(t)
	token, _, err := a.createSession()
	if err != nil {
		t.Fatal(err)
	}
	if !a.sessionValid(token) {
		t.Fatal("fresh session invalid")
	}
	old := time.Now().UTC().Add(-adminIdleTimeout - time.Minute).Format(time.RFC3339)
	if _, err := a.DB.Exec(`UPDATE admin_sessions SET lastSeenAt = ? WHERE tokenHash = ?`,
		old, sessionTokenHash(token)); err != nil {
		t.Fatal(err)
	}
	if a.sessionValid(token) {
		t.Fatal("idle session still valid")
	}
	var n int
	if err := a.DB.QueryRow(`SELECT count(*) FROM admin_sessions WHERE tokenHash = ?`, sessionTokenHash(token)).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 0 {
		t.Fatalf("idle session row not deleted: %d", n)
	}
}
