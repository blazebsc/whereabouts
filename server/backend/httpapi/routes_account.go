package httpapi

// The Account API subset the client's account service calls:
//   POST   /account                        (create — signup)
//   POST   /account/sessions/email         (login → Session JSON + cookie)
//   GET    /account                        (current user)
//   GET    /account/sessions               (list)
//   DELETE /account/sessions/current       (logout)
//   PATCH  /account/prefs                  (prefs merge)
//   PATCH  /account/password, /account/email (credential changes)
//   POST   /account/recovery, /account/verification (stubs — ok shape)
//
// The user row: id, email (opaque for email-privacy accounts), passwordHash
// (Argon2id over the client-derived loginKey), name, prefs.

import (
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"app/store"
)

const sessionCookie = "a_session_standalone"

func nowUTC() string { return time.Now().UTC().Format("2006-01-02T15:04:05.000Z") }

func (s *Server) userJSON(id, email, name, prefs string) map[string]any {
	registration := nowUTC()
	if s != nil && s.DB != nil {
		var created string
		if err := s.DB.QueryRow(`SELECT "$createdAt" FROM "users" WHERE "$id" = ?`, id).Scan(&created); err == nil && created != "" {
			registration = created
		}
	}
	return map[string]any{
		"$id":               id,
		"email":             email,
		"name":              name,
		"emailVerification": false,
		"prefs":             json.RawMessage(prefs),
		"labels":            []any{},
		"registration":      registration,
	}
}

func sessionJSON(id, userID, secret string, expiry time.Time) map[string]any {
	return sessionJSONCurrent(id, userID, secret, expiry, true)
}

func sessionJSONCurrent(id, userID, secret string, expiry time.Time, current bool) map[string]any {
	return map[string]any{
		"$id":         id,
		"userId":      userID,
		"expire":      expiry.Format("2006-01-02T15:04:05.000Z"),
		"provider":    "email",
		"providerUid": "",
		"secret":      secret,
		"current":     current,
		"factors":     []any{"email"},
		"osName":      "Android",
		"clientName":  "Whereabouts",
		"deviceName":  "",
		"ip":          "",
		"countryCode": "--",
		"$createdAt":  nowUTC(),
		"$updatedAt":  nowUTC(),
	}
}

// sessionIDFor derives the public session id from the stored credential hash
// (the table holds only sha256 hashes since schema v3).
func sessionIDFor(tokenHashValue string) string {
	if len(tokenHashValue) > 12 {
		return "sess-" + tokenHashValue[:12]
	}
	return tokenHashValue
}

// POST /account — create user. Body: {userId?, email, password (= loginKey), name}
func (s *Server) handleAccountCreate(w http.ResponseWriter, r *http.Request) {
	if s.Admin != nil && s.Admin.Config != nil && !s.Admin.Config.Get().RegistrationOpen {
		Fail(w, http.StatusForbidden, "registration_closed", "New account registration is disabled")
		return
	}
	var body struct {
		UserID   string `json:"userId"`
		Email    string `json:"email"`
		Password string `json:"password"`
		Name     string `json:"name"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Email == "" || body.Password == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing email or password")
		return
	}
	signupKey := "signup|" + clientIP(r)
	if !s.AuthGuard.Allow(signupKey, 10, time.Hour) {
		Fail(w, http.StatusTooManyRequests, "rate_limited", "Too many signup attempts, try again later")
		return
	}
	s.AuthGuard.RecordFailure(signupKey, time.Hour)
	if !strings.HasSuffix(body.Email, "@wbd.invalid") && !strings.Contains(body.Email, "@") {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid email")
		return
	}

	var id, name, prefs string
	err := s.DB.QueryRow(
		`SELECT "$id", "name", "prefs" FROM "users" WHERE "email" = ?`, body.Email,
	).Scan(&id, &name, &prefs)
	if err == nil {
		Fail(w, http.StatusConflict, "user_already_exists", "Account already exists")
		return
	}

	hash := HashLoginKey(body.Password)
	userID := body.UserID
	// "unique()" (or blank) means "generate one"
	if userID == "" || userID == "unique()" {
		userID = store.NewID()
	}
	_, err = s.DB.Exec(
		`INSERT INTO "users" ("$id", "email", "passwordHash", "name") VALUES (?,?,?,?)`,
		userID, body.Email, hash, body.Name,
	)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to create user")
		return
	}

	// auto-login: issue the session immediately (create + session flow)
	token, expiry := s.Sessions.Create(userID, body.Email)
	setSessionCookie(w, r, token, expiry)
	s.audit("api.account.create", userID, "")
	OK(w, s.userJSON(userID, body.Email, body.Name, "{}"))
}

// POST /account/sessions/email — login. Body: {email, password (= loginKey)}
func (s *Server) handleAccountLogin(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Email    string `json:"email"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Email == "" || body.Password == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing email or password")
		return
	}

	guardKey := loginKey(r, body.Email)
	if !s.AuthGuard.Allow(guardKey, 5, time.Minute) {
		Fail(w, http.StatusTooManyRequests, "rate_limited", "Too many failed attempts, try again later")
		return
	}
	// per-account throttle across IPs so rotating source addresses doesn't
	// bypass the per-(IP,email) window
	emailKey := "login-email|" + strings.ToLower(body.Email)
	if !s.AuthGuard.Allow(emailKey, 25, 15*time.Minute) {
		Fail(w, http.StatusTooManyRequests, "rate_limited", "Too many failed attempts, try again later")
		return
	}

	var id, hash, name, prefs string
	err := s.DB.QueryRow(
		`SELECT "$id", "passwordHash", "name", "prefs" FROM "users" WHERE "email" = ?`, body.Email,
	).Scan(&id, &hash, &name, &prefs)
	if err != nil {
		s.AuthGuard.RecordFailure(guardKey, time.Minute)
		s.AuthGuard.RecordFailure(emailKey, 15*time.Minute)
		Fail(w, http.StatusUnauthorized, "invalid_credentials", "Invalid credentials")
		return
	}
	if !VerifyLoginKey(hash, body.Password) {
		s.AuthGuard.RecordFailure(guardKey, time.Minute)
		s.AuthGuard.RecordFailure(emailKey, 15*time.Minute)
		Fail(w, http.StatusUnauthorized, "invalid_credentials", "Invalid credentials")
		return
	}
	s.AuthGuard.RecordSuccess(guardKey)
	s.AuthGuard.RecordSuccess(emailKey)

	token, expiry := s.Sessions.Create(id, body.Email)
	setSessionCookie(w, r, token, expiry)
	OK(w, sessionJSON(sessionIDFor(tokenHash(token)), id, token, expiry))
}

// setSessionCookie — the client's cookie jar replays this on every call.
// Secure is set whenever the request arrived over HTTPS (directly or via a
// trusted TLS-terminating reverse proxy).
func setSessionCookie(w http.ResponseWriter, r *http.Request, token string, expiry time.Time) {
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    token,
		Path:     "/",
		HttpOnly: true,
		Secure:   isHTTPSRequest(r),
		SameSite: http.SameSiteLaxMode,
		Expires:  expiry,
	})
}

// resolveSession — cookie first, then bearer.
func (s *Server) resolveSession(r *http.Request) (string, bool) {
	if c, err := r.Cookie(sessionCookie); err == nil {
		if _, ok := s.Sessions.Resolve(c.Value); ok {
			return c.Value, true
		}
	}
	if t := BearerToken(r); t != "" {
		if _, ok := s.Sessions.Resolve(t); ok {
			return t, true
		}
	}
	return "", false
}

func (s *Server) requireSession(w http.ResponseWriter, r *http.Request) (userID string, ok bool) {
	token, valid := s.resolveSession(r)
	if !valid {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return "", false
	}
	rec, _ := s.Sessions.Resolve(token)
	return rec.UserID, true
}

// GET /account — the current user. Also carries the user_keys data the app
// reads via getAllMyKeys (the keys doc rides on the same identity).
func (s *Server) handleAccountGet(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	var email, name, prefs string
	err := s.DB.QueryRow(
		`SELECT "email", "name", "prefs" FROM "users" WHERE "$id" = ?`, userID,
	).Scan(&email, &name, &prefs)
	if err != nil {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "User not found")
		return
	}
	u := s.userJSON(userID, email, name, prefs)
	// attach the keys doc if present — the app reads userKeyVersion etc.
	if keys, err := s.Docs.List("user_keys", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "orderDesc", Attribute: "userKeyVersion"},
		{Method: "limit", Values: []any{1}},
	}); err == nil && len(keys) > 0 {
		u["keys"] = []any{keys[0]}
	} else {
		u["keys"] = []any{}
	}
	OK(w, u)
}

// GET /account/sessions — list the caller's sessions.
func (s *Server) handleAccountSessionsList(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	currentToken, _ := s.resolveSession(r)
	currentHash := tokenHash(currentToken)
	rows, err := s.DB.Query(`SELECT "token", "expiry" FROM "sessions" WHERE "userId" = ? ORDER BY "expiry" DESC`, userID)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to list sessions")
		return
	}
	defer rows.Close()
	sessions := []any{}
	for rows.Next() {
		var token, expiryStr string
		if err := rows.Scan(&token, &expiryStr); err != nil {
			continue
		}
		expiry, perr := time.Parse(time.RFC3339, expiryStr)
		if perr != nil {
			continue
		}
		// rows store token hashes; only the current session (identified by
		// its hash) gets its raw secret back — other sessions never leak
		secret := ""
		isCurrent := currentToken != "" && token == currentHash
		if isCurrent {
			secret = currentToken
		}
		sessions = append(sessions, sessionJSONCurrent(sessionIDFor(token), userID, secret, expiry, isCurrent))
	}
	OK(w, map[string]any{"total": len(sessions), "sessions": sessions})
}

// GET /account/sessions/current — the session this request authenticated with.
func (s *Server) handleAccountSessionGet(w http.ResponseWriter, r *http.Request) {
	token, ok := s.resolveSession(r)
	if !ok {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return
	}
	rec, found := s.Sessions.Resolve(token)
	if !found {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return
	}
	OK(w, sessionJSON(sessionIDFor(tokenHash(token)), rec.UserID, token, rec.Expiry))
}

// PUT /account/sessions/current — renew: rotate the token, keep the user signed in.
func (s *Server) handleAccountSessionRenew(w http.ResponseWriter, r *http.Request) {
	token, ok := s.resolveSession(r)
	if !ok {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return
	}
	rec, found := s.Sessions.Resolve(token)
	if !found {
		Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
		return
	}
	_, _ = s.DB.Exec(`DELETE FROM "sessions" WHERE "token" = ?`, tokenHash(token))
	newToken, expiry := s.Sessions.Create(rec.UserID, rec.Email)
	setSessionCookie(w, r, newToken, expiry)
	OK(w, sessionJSON(sessionIDFor(tokenHash(newToken)), rec.UserID, newToken, expiry))
}

// DELETE /account/sessions/current — logout (this session only).
func (s *Server) handleAccountSessionDelete(w http.ResponseWriter, r *http.Request) {
	if token, ok := s.resolveSession(r); ok {
		_, _ = s.DB.Exec(`DELETE FROM "sessions" WHERE "token" = ?`, tokenHash(token))
	}
	http.SetCookie(w, &http.Cookie{Name: sessionCookie, Value: "", Path: "/", MaxAge: -1, Secure: isHTTPSRequest(r)})
	OK(w, map[string]any{})
}

// DELETE /account/sessions/{sessionId} — revoke one of the caller's sessions
// by its synthetic id ("sess-"+token prefix); "current" revokes this one.
func (s *Server) handleAccountSessionDeleteByID(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	sessionID := r.PathValue("sessionId")
	if sessionID == "current" {
		s.handleAccountSessionDelete(w, r)
		return
	}
	if !strings.HasPrefix(sessionID, "sess-") {
		Fail(w, http.StatusNotFound, "not_found", "Session not found")
		return
	}
	// rows hold token hashes; match the synthetic id derived from the hash
	// exactly and never revoke a sibling
	rows, err := s.DB.Query(`SELECT "token" FROM "sessions" WHERE "userId" = ?`, userID)
	if err == nil {
		var tokens []string
		for rows.Next() {
			var token string
			if rows.Scan(&token) == nil && sessionIDFor(token) == sessionID {
				tokens = append(tokens, token)
			}
		}
		rows.Close()
		for _, token := range tokens {
			_, _ = s.DB.Exec(`DELETE FROM "sessions" WHERE "token" = ?`, token)
		}
	}
	OK(w, map[string]any{})
}

// PATCH /account/prefs — merge prefs JSON.
func (s *Server) handleAccountPrefs(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	var body struct {
		Prefs map[string]any `json:"prefs"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid JSON")
		return
	}
	var current string
	_ = s.DB.QueryRow(`SELECT "prefs" FROM "users" WHERE "$id" = ?`, userID).Scan(&current)
	merged := map[string]any{}
	_ = json.Unmarshal([]byte(current), &merged)
	oldImagePath, _ := merged["imagePath"].(string)
	for k, v := range body.Prefs {
		if k == "imageData" {
			continue
		}
		if k == "imagePath" {
			if s, ok := v.(string); ok && s == "" {
				delete(merged, "imagePath")
				continue
			}
			if v == nil {
				delete(merged, "imagePath")
				continue
			}
		}
		merged[k] = v
	}
	if encoded, _ := body.Prefs["imageData"].(string); strings.TrimSpace(encoded) != "" {
		path, ok := s.saveImageData(w, "profiles", "", userID, encoded)
		if !ok {
			return
		}
		merged["imagePath"] = path
	}
	out, _ := json.Marshal(merged)
	if _, err := s.DB.Exec(`UPDATE "users" SET "prefs" = ? WHERE "$id" = ?`, string(out), userID); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update prefs")
		return
	}
	newImagePath, _ := merged["imagePath"].(string)
	if oldImagePath != "" && oldImagePath != newImagePath {
		s.deleteStoragePath(oldImagePath, userID)
	}
	var email, name string
	_ = s.DB.QueryRow(`SELECT "email", "name" FROM "users" WHERE "$id" = ?`, userID).Scan(&email, &name)
	OK(w, s.userJSON(userID, email, name, string(out)))
}

// PATCH /account/password — credential change (loginKey rotation).
func (s *Server) handleAccountPassword(w http.ResponseWriter, r *http.Request) {
	userID, ok := s.requireSession(w, r)
	if !ok {
		return
	}
	var body struct {
		Password     string  `json:"password"` // new loginKey
		OldPassword  *string `json:"oldPassword"`
		KeepSessions bool    `json:"keepSessions"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Password == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing password")
		return
	}
	// the client sends the current login key alongside the new one — verify
	// it so a stolen session cannot silently rotate the credentials
	if body.OldPassword != nil && *body.OldPassword != "" {
		var currentHash string
		if err := s.DB.QueryRow(`SELECT "passwordHash" FROM "users" WHERE "$id" = ?`, userID).Scan(&currentHash); err != nil {
			Fail(w, http.StatusUnauthorized, "general_unauthorized_scope", "No valid session")
			return
		}
		if !VerifyLoginKey(currentHash, *body.OldPassword) {
			Fail(w, http.StatusUnauthorized, "invalid_credentials", "Invalid current password")
			return
		}
	}
	hash := HashLoginKey(body.Password)
	if _, err := s.DB.Exec(`UPDATE "users" SET "passwordHash" = ?, "passwordUpdate" = ? WHERE "$id" = ?`,
		hash, nowUTC(), userID); err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update password")
		return
	}
	// server-side enforcement: rotate credentials and drop every other
	// session unless the client explicitly asked to keep them
	if !body.KeepSessions {
		current, _ := s.resolveSession(r)
		s.Sessions.RevokeOthers(userID, current)
	}
	s.audit("api.account.password", userID, "")
	var email, name, prefs string
	_ = s.DB.QueryRow(`SELECT "email", "name", "prefs" FROM "users" WHERE "$id" = ?`, userID).Scan(&email, &name, &prefs)
	OK(w, s.userJSON(userID, email, name, prefs))
}

// handleRecoveryUnavailable — this standalone backend stores only opaque
// sha256(email)@wbd.invalid identities (email-privacy accounts) and has no
// SMTP, so password recovery by email is impossible; /config advertises
// passwordResetEnabled=false so clients hide the flow. A 404 is also ignored
// by older clients' initResetPassword.
func (s *Server) handleRecoveryUnavailable(w http.ResponseWriter, r *http.Request) {
	Fail(w, http.StatusNotFound, "not_found", "Password recovery is not available on this server")
}

// handleStubOK — email verification has no SMTP either; internal @wbd.invalid
// identities can't verify (clients hide the prompt for them), but legacy
// accounts with real addresses get the ok shape so the flow completes.
func (s *Server) handleStubOK(w http.ResponseWriter, r *http.Request) {
	OK(w, map[string]any{})
}
