package feature_test

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http"
	"testing"
	"time"

	"app/httpapi"
	"app/store"
)

func TestLoginPerEmailThrottleAcrossIPs(t *testing.T) {
	e := newTestEnv(t)
	// dedicated account so the process-wide guard doesn't affect other tests
	if _, err := e.svc.DB.Exec(
		`INSERT INTO users ("$id", email, passwordHash, name, emailVerification, prefs, registration, passwordUpdate)
		 VALUES ('throttle1', 'throttle@wbd.invalid', ?, 'throttle', 0, '{}', '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z')`,
		httpapi.HashLoginKey("pw-throttle"),
	); err != nil {
		t.Fatalf("seed throttle user: %v", err)
	}
	payload, _ := json.Marshal(map[string]any{
		"email": "throttle@wbd.invalid", "password": "wrong-password",
	})
	post := func(ip string, body []byte) int {
		t.Helper()
		req, err := http.NewRequest("POST", e.base+"/v1/account/sessions/email", bytes.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Forwarded-For", ip)
		resp, err := e.client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		return resp.StatusCode
	}
	// 25 failed attempts from distinct IPs: per-IP window (5/min) never trips,
	// the per-email window (25/15min) fills up
	for i := 0; i < 25; i++ {
		ip := fmt.Sprintf("203.0.113.%d", i+1)
		if code := post(ip, payload); code != 401 {
			t.Fatalf("attempt %d from %s code=%d want 401", i, ip, code)
		}
	}
	// even the correct password is throttled now, from yet another IP
	good, _ := json.Marshal(map[string]any{"email": "throttle@wbd.invalid", "password": "pw-throttle"})
	if code := post("198.51.100.200", good); code != 429 {
		t.Fatalf("throttled login code=%d want 429", code)
	}
}

func TestConfigPlansAndPasswordResetFlag(t *testing.T) {
	e := newTestEnv(t)

	code, out := e.do(e.owner, "GET", "/v1/config", nil)
	if code != 200 {
		t.Fatalf("config code=%d", code)
	}
	if v, ok := out["passwordResetEnabled"].(bool); !ok || v {
		t.Fatalf("passwordResetEnabled=%v want false", out["passwordResetEnabled"])
	}
	if plans, _ := out["plans"].([]any); len(plans) != 1 {
		t.Fatalf("default plans=%v want 1", out["plans"])
	}

	// admin configures a second plan — both must reach /config
	cfg := e.svc.Admin.Config.Get()
	pro := cfg.Plans[0]
	pro.PlanType = "pro"
	cfg.Plans = append(cfg.Plans, pro)
	if err := e.svc.Admin.Config.Save(e.svc.DB, cfg); err != nil {
		t.Fatalf("save config: %v", err)
	}
	_, out = e.do(e.owner, "GET", "/v1/config", nil)
	plans, _ := out["plans"].([]any)
	if len(plans) != 2 {
		t.Fatalf("plans=%d want 2: %v", len(plans), plans)
	}
	seen := map[string]map[string]any{}
	for _, p := range plans {
		m, _ := p.(map[string]any)
		pt, _ := m["planType"].(string)
		seen[pt] = m
	}
	if seen["free"] == nil || seen["pro"] == nil {
		t.Fatalf("plan types missing: %v", seen)
	}
	if seen["free"]["isPremium"] != false || seen["pro"]["isPremium"] != true {
		t.Fatalf("premium flags wrong: free=%v pro=%v", seen["free"]["isPremium"], seen["pro"]["isPremium"])
	}
	if seen["free"]["planName"] != "Self-Hosted" {
		t.Fatalf("default plan name=%v want Self-Hosted", seen["free"]["planName"])
	}
}

func TestRecoveryEndpointsReturnNotFound(t *testing.T) {
	e := newTestEnv(t)
	for _, method := range []string{"POST", "PUT"} {
		code, out := e.do(e.owner, method, "/v1/account/recovery", map[string]any{
			"email": "owner@wbd.invalid", "url": "https://paralino.app/recover",
			"userId": e.ownerID, "secret": "s", "password": "p",
		})
		if code != 404 {
			t.Fatalf("%s recovery code=%d want 404 out=%v", method, code, out)
		}
		if out["type"] != "not_found" {
			t.Fatalf("%s recovery type=%v want not_found", method, out["type"])
		}
	}
}

func TestSessionsListMasksOtherSecrets(t *testing.T) {
	e := newTestEnv(t)
	c2 := e.client()
	code, loginOut := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d", code)
	}
	secondSecret, _ := loginOut["secret"].(string)

	code, out := e.do(e.owner, "GET", "/v1/account/sessions", nil)
	if code != 200 {
		t.Fatalf("sessions list code=%d out=%v", code, out)
	}
	sessions, _ := out["sessions"].([]any)
	if len(sessions) != 2 {
		t.Fatalf("sessions=%d want 2", len(sessions))
	}
	sawCurrent := false
	for _, s := range sessions {
		m, _ := s.(map[string]any)
		current, _ := m["current"].(bool)
		secret, _ := m["secret"].(string)
		if current {
			sawCurrent = true
			if secret == "" {
				t.Fatal("current session secret was masked")
			}
		} else if secret != "" && secret == secondSecret {
			t.Fatal("non-current session secret leaked")
		} else if secret != "" {
			t.Fatal("non-current session secret should be empty")
		}
	}
	if !sawCurrent {
		t.Fatal("no current session flagged")
	}
}

func TestUserJSONRegistrationMatchesRow(t *testing.T) {
	e := newTestEnv(t)
	code, out := e.do(e.owner, "GET", "/v1/account", nil)
	if code != 200 {
		t.Fatalf("account code=%d", code)
	}
	var stored string
	if err := e.svc.DB.QueryRow(`SELECT "$createdAt" FROM users WHERE "$id" = ?`, e.ownerID).Scan(&stored); err != nil {
		t.Fatal(err)
	}
	if got, _ := out["registration"].(string); got != stored {
		t.Fatalf("registration=%q want %q", got, stored)
	}
	// prefs update must return the real email/name too
	code, out = e.do(e.owner, "PATCH", "/v1/account/prefs", map[string]any{
		"prefs": map[string]any{"theme": "dark"},
	})
	if code != 200 {
		t.Fatalf("prefs code=%d", code)
	}
	if out["email"] != "owner@wbd.invalid" || out["name"] != "owner1" {
		t.Fatalf("prefs response identity wrong: %v", out)
	}
}

func TestMemberDeleteCleansUpOrphanRows(t *testing.T) {
	e := newTestEnv(t)
	// member's group location + keys/history/device keys
	locID := e.createGroupLocation(e.member, "dev-member")
	seed := []struct {
		table string
		data  map[string]any
	}{
		{"group_keys", map[string]any{"groupId": e.groupID, "memberUserId": e.memID, "ownerUserId": e.memID, "groupKeyVersion": 1, "memberKeyVersion": 1, "encryptedGroupKey": "x"}},
		{"group_member_keys", map[string]any{"groupId": e.groupID, "ownerUserId": e.memID, "memberKeyVersion": 1, "signedMembershipPublicKey": "x"}},
		{"group_device_keys", map[string]any{"groupId": e.groupID, "ownerUserId": e.memID, "memberUserId": e.memID, "locationId": locID, "encryptedSenderKey": "x", "deviceKeyVersion": 1, "memberKeyVersion": 1}},
		{"group_history", map[string]any{"groupId": e.groupID, "ownerUserId": e.memID, "memberUserId": e.memID, "locationId": locID, "deviceId": "dev-member", "dateIdentifier": "2026-12-26", "historyData": "h"}},
		{"group_history_keys", map[string]any{"groupId": e.groupID, "ownerUserId": e.memID, "memberId": "mem-member", "memberUserId": e.memID, "historyKeyVersion": "k", "memberKeyVersion": 1, "encryptedHistoryKey": "ek"}},
		{"personal_group_keys", map[string]any{"groupId": e.groupID, "ownerUserId": e.memID, "encryptedUserKeys": "ek", "personalGroupKeyVersion": 0, "userKeyVersion": 1}},
	}
	for _, s := range seed {
		if _, err := e.svc.Docs.Create(s.table, store.NewID(), s.data); err != nil {
			t.Fatalf("seed %s: %v", s.table, err)
		}
	}
	if n := e.count(`SELECT count(*) FROM locations WHERE groupId = ?`, e.groupID); n != 1 {
		t.Fatalf("seeded locations=%d want 1", n)
	}

	code, out := e.do(e.owner, "DELETE", "/v1/members", map[string]any{"memberId": "mem-member"})
	if code != 200 {
		t.Fatalf("delete member code=%d out=%v", code, out)
	}
	checks := []struct {
		table, where string
		args         []any
	}{
		{"group_members", `"$id"='mem-member'`, nil},
		{"group_settings", `"$id"='mem-member'`, nil},
		{"group_keys", `"groupId"=? AND "memberUserId"=?`, []any{e.groupID, e.memID}},
		{"group_member_keys", `"groupId"=? AND "ownerUserId"=?`, []any{e.groupID, e.memID}},
		{"group_device_keys", `"groupId"=? AND ("ownerUserId"=? OR "memberUserId"=?)`, []any{e.groupID, e.memID, e.memID}},
		{"locations", `"groupId"=? AND "ownerUserId"=?`, []any{e.groupID, e.memID}},
		{"group_history", `"groupId"=? AND "memberUserId"=?`, []any{e.groupID, e.memID}},
		{"group_history_keys", `"groupId"=? AND "memberUserId"=?`, []any{e.groupID, e.memID}},
		{"personal_group_keys", `"groupId"=? AND "ownerUserId"=?`, []any{e.groupID, e.memID}},
	}
	for _, c := range checks {
		if n := e.count(`SELECT count(*) FROM "`+c.table+`" WHERE `+c.where, c.args...); n != 0 {
			t.Fatalf("%s still has %d rows for removed member", c.table, n)
		}
	}
}

func TestUserDeleteCascadeCleansPushAndShares(t *testing.T) {
	e := newTestEnv(t)
	code, out := e.do(e.other, "POST", "/v1/timed-share/create", map[string]any{
		"payload": "p", "expiresAt": time.Now().Add(time.Hour).UTC().Format(time.RFC3339),
	})
	if code != 200 {
		t.Fatalf("share create code=%d out=%v", code, out)
	}
	if _, err := e.svc.Docs.Create("push_notifications", store.NewID(), map[string]any{
		"type": "sos", "importance": "high", "readUserId": e.otherID, "content": "{}",
	}); err != nil {
		t.Fatalf("seed push: %v", err)
	}
	if _, err := e.svc.Docs.Create("group_device_keys", store.NewID(), map[string]any{
		"groupId": e.groupID, "ownerUserId": e.otherID, "memberUserId": e.otherID,
		"locationId": "l", "encryptedSenderKey": "x", "deviceKeyVersion": 1, "memberKeyVersion": 1,
	}); err != nil {
		t.Fatalf("seed dk: %v", err)
	}
	if n := e.count(`SELECT count(*) FROM push_notifications WHERE readUserId = ?`, e.otherID); n != 1 {
		t.Fatal("seed push missing")
	}
	code, _ = e.do(e.other, "DELETE", "/v1/user", nil)
	if code != 200 {
		t.Fatalf("delete user code=%d", code)
	}
	for _, table := range []string{"push_notifications", "timed_shares", "group_device_keys", "sessions"} {
		col := map[string]string{
			"push_notifications": "readUserId",
			"timed_shares":       "ownerUserId",
			"group_device_keys":  "ownerUserId",
			"sessions":           "userId",
		}[table]
		if n := e.count(`SELECT count(*) FROM "`+table+`" WHERE "`+col+`" = ?`, e.otherID); n != 0 {
			t.Fatalf("%s still has %d rows for deleted user", table, n)
		}
	}
}

func TestRootIsReachableForClientConnectivityPing(t *testing.T) {
	e := newTestEnv(t)
	// iOS ConnectionStatusProvider HEADs serverUrl expecting HTTP 200; root
	// must answer even when the admin panel is disabled.
	for _, method := range []string{"HEAD", "GET"} {
		req, err := http.NewRequest(method, e.base+"/", nil)
		if err != nil {
			t.Fatal(err)
		}
		resp, err := e.client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			t.Fatalf("%s / = %d want 200", method, resp.StatusCode)
		}
	}
}
