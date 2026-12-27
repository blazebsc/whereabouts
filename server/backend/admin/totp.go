package admin

import (
	"crypto/hmac"
	"crypto/sha1"
	"crypto/subtle"
	"encoding/base32"
	"encoding/binary"
	"fmt"
	"strings"
	"time"
)

// ValidateTOTPSecret decodes a base32 RFC 4648 secret (spaces and '='
// padding tolerated). Empty input disables TOTP. At least 10 bytes (80 bits)
// are required.
func ValidateTOTPSecret(raw string) ([]byte, error) {
	raw = strings.ToUpper(strings.ReplaceAll(strings.TrimSpace(raw), " ", ""))
	raw = strings.TrimRight(raw, "=")
	if raw == "" {
		return nil, nil
	}
	key, err := base32.StdEncoding.WithPadding(base32.NoPadding).DecodeString(raw)
	if err != nil {
		return nil, fmt.Errorf("ADMIN_TOTP_SECRET must be base32: %w", err)
	}
	if len(key) < 10 {
		return nil, fmt.Errorf("ADMIN_TOTP_SECRET must decode to at least 10 bytes")
	}
	return key, nil
}

// totpAt returns the 6-digit TOTP code for counter step.
func totpAt(key []byte, step int64) string {
	var buf [8]byte
	binary.BigEndian.PutUint64(buf[:], uint64(step))
	mac := hmac.New(sha1.New, key)
	mac.Write(buf[:])
	sum := mac.Sum(nil)
	off := sum[len(sum)-1] & 0x0f
	code := (uint32(sum[off]&0x7f)<<24 |
		uint32(sum[off+1])<<16 |
		uint32(sum[off+2])<<8 |
		uint32(sum[off+3])) % 1_000_000
	return fmt.Sprintf("%06d", code)
}

// GenerateTOTP returns the 6-digit code for the 30-second step at t.
func GenerateTOTP(key []byte, t time.Time) string {
	return totpAt(key, t.Unix()/30)
}

// ValidateTOTP checks a 6-digit code against the current step ±1. It
// returns the matched step so callers can reject replays.
func ValidateTOTP(key []byte, code string, t time.Time) (int64, bool) {
	code = strings.TrimSpace(code)
	if len(code) != 6 {
		return 0, false
	}
	step := t.Unix() / 30
	for _, delta := range []int64{0, -1, 1} {
		if subtle.ConstantTimeCompare([]byte(code), []byte(totpAt(key, step+delta))) == 1 {
			return step + delta, true
		}
	}
	return 0, false
}

// CheckTOTP validates a code for login and rejects reuse of a previously
// accepted step (within the same or earlier 30s window).
func (a *Admin) CheckTOTP(code string, now time.Time) bool {
	if len(a.TOTPSecret) == 0 {
		return true
	}
	step, ok := ValidateTOTP(a.TOTPSecret, code, now)
	if !ok {
		return false
	}
	a.totpMu.Lock()
	defer a.totpMu.Unlock()
	if step <= a.totpLastStep {
		return false
	}
	a.totpLastStep = step
	return true
}
