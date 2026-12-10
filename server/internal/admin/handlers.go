package admin

// Management endpoints: groups, sessions, timed shares, push queue, and
// per-user / per-group drill-downs. All read-only unless the route says
// otherwise — destructive actions cascade like the app's own flows.

import (
	"encoding/json"
	"net/http"
	"time"
)

// groups — every group with its member count and key version.
func (a *Admin) groups(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT g."$id", g.ownerUserId, g.groupKeyVersion, g.planType,
		g."$createdAt", g.resourceData,
		(SELECT count(*) FROM group_members m WHERE m.groupId = g."$id") AS members
		FROM groups g ORDER BY g."$createdAt" DESC LIMIT 500`)
	if err != nil {
		writeJSON(w, map[string]any{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var id, owner, plan, created, resource string
		var ver, members int64
		if err := rows.Scan(&id, &owner, &ver, &plan, &created, &resource, &members); err != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "owner": owner, "groupKeyVersion": ver,
			"plan": plan, "created": created, "members": members,
			"encryptedName": len(resource) > 0, // ciphertext — never decrypted here
		})
	}
	writeJSON(w, out)
}

// groupDetail — one group's members, keys, locations, history counts.
func (a *Admin) groupDetail(w http.ResponseWriter, r *http.Request) {
	gid := r.URL.Query().Get("id")
	if gid == "" {
		http.Error(w, `{"error":"id required"}`, http.StatusBadRequest)
		return
	}
	out := map[string]any{"id": gid}
	for _, spec := range []struct {
		key, table, col string
	}{
		{"members", "group_members", "groupId"},
		{"keys", "group_keys", "groupId"},
		{"memberKeys", "group_member_keys", "groupId"},
		{"deviceKeys", "group_device_keys", "groupId"},
		{"locations", "locations", "groupId"},
		{"history", "group_history", "groupId"},
		{"places", "places", "groupId"},
	} {
		rows, err := a.DB.Query(`SELECT "$id" FROM "`+spec.table+`" WHERE "`+spec.col+`" = ?`, gid)
		if err != nil {
			out[spec.key] = []string{}
			continue
		}
		ids := []string{}
		for rows.Next() {
			var id string
			if rows.Scan(&id) == nil {
				ids = append(ids, id)
			}
		}
		rows.Close()
		out[spec.key] = ids
	}
	writeJSON(w, out)
}

// deleteGroup — the same cascade as the app's group delete.
func (a *Admin) deleteGroup(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID string `json:"id"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.ID == "" {
		http.Error(w, `{"error":"id required"}`, http.StatusBadRequest)
		return
	}
	wiped := int64(0)
	for _, col := range []string{
		"group_members", "group_settings", "group_keys", "group_member_keys",
		"group_device_keys", "group_history", "group_history_keys",
		"locations", "places", "places_settings", "privacy_zones",
	} {
		res, err := a.DB.Exec(`DELETE FROM "`+col+`" WHERE "groupId" = ?`, body.ID)
		if err == nil {
			if n, _ := res.RowsAffected(); n > 0 {
				wiped += n
			}
		}
	}
	res, err := a.DB.Exec(`DELETE FROM groups WHERE "$id" = ?`, body.ID)
	if err == nil {
		if n, _ := res.RowsAffected(); n > 0 {
			wiped += n
		}
	}
	a.Log.Add("admin: deleted group " + body.ID)
	writeJSON(w, map[string]any{"deletedRows": wiped})
}

// sessions — every live session with its user.
func (a *Admin) sessions(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT s.token, s."userId", u.email, s.expiry FROM sessions s
		LEFT JOIN users u ON u."$id" = s."userId" ORDER BY s.expiry DESC LIMIT 500`)
	if err != nil {
		writeJSON(w, map[string]any{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var token, uid, expiry string
		var email *string
		if err := rows.Scan(&token, &uid, &email, &expiry); err != nil {
			continue
		}
		e := ""
		if email != nil {
			e = *email
		}
		out = append(out, map[string]any{
			"userId": uid, "email": e, "expiry": expiry,
			"tokenPrefix": token[:min(8, len(token))] + "…",
		})
	}
	writeJSON(w, out)
}

// revokeAllSessions — global session reset (forces every device to re-login).
func (a *Admin) revokeAllSessions(w http.ResponseWriter, r *http.Request) {
	res, err := a.DB.Exec(`DELETE FROM sessions`)
	if err != nil {
		http.Error(w, `{"error":"`+err.Error()+`"}`, http.StatusInternalServerError)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Add("admin: revoked ALL sessions (" + itoa(int(n)) + ")")
	writeJSON(w, map[string]any{"revoked": n})
}

// shares — timed shares with expiry state.
func (a *Admin) shares(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", ownerUserId, expiresAt, "$createdAt"
		FROM timed_shares ORDER BY "$createdAt" DESC LIMIT 500`)
	if err != nil {
		writeJSON(w, map[string]any{"error": err.Error()})
		return
	}
	defer rows.Close()
	now := time.Now().UTC().Format(time.RFC3339)
	out := []map[string]any{}
	for rows.Next() {
		var id, owner, expiry, created string
		if err := rows.Scan(&id, &owner, &expiry, &created); err != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "owner": owner, "expiresAt": expiry, "created": created,
			"expired": expiry < now,
		})
	}
	writeJSON(w, out)
}

// deleteShare — remove one timed share.
func (a *Admin) deleteShare(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID string `json:"id"`
	}
	_ = json.NewDecoder(r.Body).Decode(&body)
	if body.ID == "" {
		http.Error(w, `{"error":"id required"}`, http.StatusBadRequest)
		return
	}
	res, err := a.DB.Exec(`DELETE FROM timed_shares WHERE "$id" = ?`, body.ID)
	if err != nil {
		http.Error(w, `{"error":"`+err.Error()+`"}`, http.StatusInternalServerError)
		return
	}
	n, _ := res.RowsAffected()
	a.Log.Add("admin: deleted share " + body.ID)
	writeJSON(w, map[string]any{"deleted": n})
}

// notifications — the push fan-out queue.
func (a *Admin) notifications(w http.ResponseWriter, r *http.Request) {
	rows, err := a.DB.Query(`SELECT "$id", type, importance, substr(content,1,80), "$createdAt"
		FROM push_notifications ORDER BY "$createdAt" DESC LIMIT 200`)
	if err != nil {
		writeJSON(w, map[string]any{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := []map[string]any{}
	for rows.Next() {
		var id, typ, imp, content, created string
		if err := rows.Scan(&id, &typ, &imp, &content, &created); err != nil {
			continue
		}
		out = append(out, map[string]any{
			"id": id, "type": typ, "importance": imp, "content": content, "created": created,
		})
	}
	writeJSON(w, out)
}

// userDetail — one account's full footprint (metadata + ciphertext counts).
func (a *Admin) userDetail(w http.ResponseWriter, r *http.Request) {
	uid := r.URL.Query().Get("id")
	if uid == "" {
		http.Error(w, `{"error":"id required"}`, http.StatusBadRequest)
		return
	}
	out := map[string]any{"id": uid}
	for _, spec := range []struct {
		key, table, col string
	}{
		{"keys", "user_keys", "ownerUserId"},
		{"sessions", "sessions", "userId"},
		{"codes", "personal_ids", "ownerUserId"},
		{"preKeys", "personal_id_keys", "ownerUserId"},
		{"devices", "devices", "ownerUserId"},
		{"memberships", "group_members", "ownerUserId"},
		{"locations", "personal_locations", "ownerUserId"},
		{"history", "personal_history", "ownerUserId"},
		{"blocked", "blocked", "ownerUserId"},
	} {
		var n int64
		_ = a.DB.QueryRow(`SELECT count(*) FROM "`+spec.table+`" WHERE "`+spec.col+`" = ?`, uid).Scan(&n)
		out[spec.key] = n
	}
	var registration string
	_ = a.DB.QueryRow(`SELECT "$createdAt" FROM users WHERE "$id" = ?`, uid).Scan(&registration)
	out["registered"] = registration
	writeJSON(w, out)
}
