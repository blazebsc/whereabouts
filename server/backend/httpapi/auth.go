package httpapi

import (
	"crypto/rand"
	"crypto/subtle"
	"database/sql"
	"encoding/base64"
	"fmt"
	"net/http"
	"strings"
	"time"

	"golang.org/x/crypto/argon2"
)

// Sessions: the client authenticates with the
// Argon2id-derived loginKey (derived on-device -- the server never sees the
// password), and the server issues an opaque bearer token. Login keys are
// additionally hashed server-side with Argon2id so a DB leak does not expose
// usable credentials. Sessions persist in SQLite so restarts keep users
// logged in.
type SessionStore struct {
	DB  *sql.DB
	TTL func() time.Duration // live session TTL (admin-configurable); nil = 90d
}

type SessionRecord struct {
	Token  string
	UserID string
	Email  string
	Expiry time.Time
}

func NewSessionStore(db *sql.DB) *SessionStore {
	return &SessionStore{DB: db}
}

func (s *SessionStore) Create(userID, email string) (string, time.Time) {
	buf := make([]byte, 32)
	_, _ = rand.Read(buf)
	token := base64.RawURLEncoding.EncodeToString(buf)
	ttl := 90 * 24 * time.Hour
	if s.TTL != nil {
		ttl = s.TTL()
	}
	expiry := time.Now().Add(ttl)
	_, _ = s.DB.Exec(
		"INSERT OR REPLACE INTO \"sessions\" (\"token\", \"userId\", \"email\", \"expiry\") VALUES (?,?,?,?)",
		token, userID, email, expiry.Format(time.RFC3339),
	)
	return token, expiry
}

func (s *SessionStore) Resolve(token string) (SessionRecord, bool) {
	var rec SessionRecord
	var expiryStr string
	err := s.DB.QueryRow(
		"SELECT \"token\", \"userId\", \"email\", \"expiry\" FROM \"sessions\" WHERE \"token\" = ?", token,
	).Scan(&rec.Token, &rec.UserID, &rec.Email, &expiryStr)
	if err != nil {
		return SessionRecord{}, false
	}
	expiry, err := time.Parse(time.RFC3339, expiryStr)
	if err != nil || time.Now().After(expiry) {
		_, _ = s.DB.Exec("DELETE FROM \"sessions\" WHERE \"token\" = ?", token)
		return SessionRecord{}, false
	}
	rec.Expiry = expiry
	return rec, true
}

func (s *SessionStore) RevokeAll(userID string) {
	if userID == "" {
		return
	}
	_, _ = s.DB.Exec("DELETE FROM \"sessions\" WHERE \"userId\" = ?", userID)
}

// PruneExpired deletes sessions past their expiry. Resolve already
// rejects (and lazily deletes) expired sessions; this sweep keeps the
// table bounded for users who never return. Expiry is stored RFC3339
// text, so the comparison is lexicographic — with mixed UTC offsets
// it may prune a run late, never early.
func (s *SessionStore) PruneExpired(now time.Time) (int64, error) {
	res, err := s.DB.Exec(`DELETE FROM "sessions" WHERE "expiry" < ?`,
		now.UTC().Format(time.RFC3339))
	if err != nil {
		return 0, err
	}
	return res.RowsAffected()
}

// VerifyLoginKey checks a client-supplied loginKey against the stored hash.
// PHC format: $argon2id$v=<ver>$m=<KB>,t=<passes>,p=<lanes>$<salt-b64>$<hash-b64>
// (split by "$" gives 6 parts -- the leading empty + 5 segments)
func VerifyLoginKey(storedHash, loginKey string) bool {
	parts := strings.Split(storedHash, "$")
	if len(parts) != 6 || parts[1] != "argon2id" {
		return false
	}
	var m, t, p uint32
	for _, kv := range strings.Split(parts[3], ",") {
		kv = strings.TrimSpace(kv)
		switch {
		case strings.HasPrefix(kv, "m="):
			fmt.Sscanf(kv[2:], "%d", &m)
		case strings.HasPrefix(kv, "t="):
			fmt.Sscanf(kv[2:], "%d", &t)
		case strings.HasPrefix(kv, "p="):
			fmt.Sscanf(kv[2:], "%d", &p)
		}
	}
	salt, err := base64.RawStdEncoding.DecodeString(parts[4])
	if err != nil {
		return false
	}
	derived := argon2.IDKey([]byte(loginKey), salt, t, m, 1, 32)
	return subtle.ConstantTimeCompare(derived, mustB64(parts[5])) == 1
}

func mustB64(s string) []byte {
	out, err := base64.RawStdEncoding.DecodeString(s)
	if err != nil {
		return nil
	}
	return out
}

// HashLoginKey produces the stored hash for a new loginKey.
func HashLoginKey(loginKey string) string {
	salt := make([]byte, 16)
	_, _ = rand.Read(salt)
	derived := argon2.IDKey([]byte(loginKey), salt, 3, 64*1024, 1, 32)
	return "$argon2id$v=19$m=65536,t=3,p=1$" +
		base64.RawStdEncoding.EncodeToString(salt) + "$" +
		base64.RawStdEncoding.EncodeToString(derived)
}

// BearerToken extracts the session token from the Authorization header.
func BearerToken(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if strings.HasPrefix(h, "Bearer ") {
		return strings.TrimPrefix(h, "Bearer ")
	}
	return ""
}
