package httpapi

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/argon2"
)

// Sessions mirror Appwrite's model: the client authenticates with the
// Argon2id-derived loginKey (derived on-device from the email + password —
// the server never sees the password), and the server issues an opaque
// bearer token. Login keys are additionally hashed server-side with
// Argon2id so a DB leak does not expose usable credentials.
type SessionStore struct {
	mu       sync.RWMutex
	sessions map[string]sessionRecord // token -> record
	byUser   map[string][]string      // userId -> tokens
}

type sessionRecord struct {
	UserID    string
	Email     string
	CreatedAt time.Time
	Expiry    time.Time
}

const sessionTTL = 90 * 24 * time.Hour

func NewSessionStore() *SessionStore {
	return &SessionStore{
		sessions: map[string]sessionRecord{},
		byUser:   map[string][]string{},
	}
}

// VerifyLoginKey checks a client-supplied loginKey against the stored hash.
func VerifyLoginKey(storedHash, loginKey string) bool {
	// storedHash format: $argon2id$v=19$m=65536,t=3,p=1$<salt>$<hash>
	parts := strings.Split(storedHash, "$")
	if len(parts) != 6 || parts[1] != "argon2id" {
		return false
	}
	derived := argon2.IDKey([]byte(loginKey), []byte(parts[4]), parseUint(parts[3], "t"), parseUint(parts[3], "m"), 1, 32)
	return constantTimeEqual(derived, parts[5])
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

func (s *SessionStore) Create(userID, email string) (token string, expiry time.Time) {
	buf := make([]byte, 32)
	_, _ = rand.Read(buf)
	token = base64.RawURLEncoding.EncodeToString(buf)
	expiry = time.Now().Add(sessionTTL)

	s.mu.Lock()
	defer s.mu.Unlock()
	s.sessions[token] = sessionRecord{UserID: userID, Email: email, CreatedAt: time.Now(), Expiry: expiry}
	s.byUser[userID] = append(s.byUser[userID], token)
	return token, expiry
}

func (s *SessionStore) Resolve(token string) (sessionRecord, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	rec, ok := s.sessions[token]
	if !ok || time.Now().After(rec.Expiry) {
		return sessionRecord{}, false
	}
	return rec, true
}

func (s *SessionStore) RevokeAll(userID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, t := range s.byUser[userID] {
		delete(s.sessions, t)
	}
	delete(s.byUser, userID)
}

// BearerToken extracts the session token from the Authorization header.
func BearerToken(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if strings.HasPrefix(h, "Bearer ") {
		return strings.TrimPrefix(h, "Bearer ")
	}
	return ""
}

func constantTimeEqual(derived []byte, storedB64 string) bool {
	stored, err := base64.RawStdEncoding.DecodeString(storedB64)
	if err != nil || len(derived) != len(stored) {
		return false
	}
	var diff byte
	for i := range derived {
		diff |= derived[i] ^ stored[i]
	}
	return diff == 0
}

func parseUint(commaSeparated, key string) uint32 {
	for _, part := range strings.Split(commaSeparated, ",") {
		kv := strings.SplitN(strings.TrimSpace(part), "=", 2)
		if len(kv) == 2 && kv[0] == key {
			var v uint32
			_ = json.Unmarshal([]byte(kv[1]), &v)
			return v
		}
	}
	return 0
}
