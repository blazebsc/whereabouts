package httpapi

import (
	"crypto/rand"
	"crypto/tls"
	"encoding/base64"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"golang.org/x/crypto/argon2"
)

func TestVerifyLoginKeyHonoursLanes(t *testing.T) {
	salt := make([]byte, 16)
	_, _ = rand.Read(salt)
	derived := argon2.IDKey([]byte("login-key"), salt, 2, 64, 3, 32)
	hash := "$argon2id$v=19$m=64,t=2,p=3$" +
		base64.RawStdEncoding.EncodeToString(salt) + "$" +
		base64.RawStdEncoding.EncodeToString(derived)
	if !VerifyLoginKey(hash, "login-key") {
		t.Fatal("p=3 hash rejected (lanes parameter ignored?)")
	}
	if VerifyLoginKey(hash, "wrong") {
		t.Fatal("wrong login key accepted")
	}
}

func TestRecoverMiddlewareReturns500Envelope(t *testing.T) {
	h := recoverMiddleware(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		panic("boom")
	}))
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest("GET", "/x", nil))
	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("code=%d want 500", rec.Code)
	}
	if !strings.Contains(rec.Body.String(), "general_error") {
		t.Fatalf("body=%s", rec.Body.String())
	}
}

func TestIsHTTPSRequestTrustsOnlyLocalProxy(t *testing.T) {
	r := httptest.NewRequest("GET", "/", nil)
	r.RemoteAddr = "127.0.0.1:1234"
	r.Header.Set("X-Forwarded-Proto", "https")
	if !isHTTPSRequest(r) {
		t.Fatal("trusted proxy https not detected")
	}
	r2 := httptest.NewRequest("GET", "/", nil)
	r2.RemoteAddr = "203.0.113.9:1234"
	r2.Header.Set("X-Forwarded-Proto", "https")
	if isHTTPSRequest(r2) {
		t.Fatal("spoofed forwarded proto trusted from public peer")
	}
	r3 := httptest.NewRequest("GET", "/", nil)
	r3.TLS = &tls.ConnectionState{}
	if !isHTTPSRequest(r3) {
		t.Fatal("direct TLS not detected")
	}
}
