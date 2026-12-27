package feature_test

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"testing"

	"app/httpapi"
	"app/services"
	"app/tests"
)

// Two logged-in users with their own HTTP clients (separate cookie jars),
// a shared group (owner + member), and direct DB seeding helpers.

type testEnv struct {
	t       *testing.T
	svc     *services.Services
	base    string
	owner   *http.Client
	member  *http.Client
	other   *http.Client
	groupID string
	ownerID string
	memID   string
	otherID string
}

func (e *testEnv) client() *http.Client {
	jar, _ := cookiejar.New(nil)
	return &http.Client{Jar: jar}
}

func (e *testEnv) do(c *http.Client, method, path string, body any) (int, map[string]any) {
	e.t.Helper()
	var reader *bytes.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		reader = bytes.NewReader(b)
	} else {
		reader = bytes.NewReader(nil)
	}
	req, err := http.NewRequest(method, e.base+path, reader)
	if err != nil {
		e.t.Fatalf("new request: %v", err)
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.Do(req)
	if err != nil {
		e.t.Fatalf("%s %s: %v", method, path, err)
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&out)
	return resp.StatusCode, out
}

func (e *testEnv) signup(c *http.Client, id, email string) {
	e.t.Helper()
	// Seed directly: the signup endpoint is rate-limited per IP and the
	// guard is process-wide, which would trip across tests in one run.
	if _, err := e.svc.DB.Exec(
		`INSERT INTO users ("$id", email, passwordHash, name, emailVerification, prefs, registration, passwordUpdate)
		 VALUES (?, ?, ?, ?, 0, '{}', '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z')`,
		id, email, httpapi.HashLoginKey("pw-"+id), id,
	); err != nil {
		e.t.Fatalf("seed user %s: %v", email, err)
	}
	code, out := e.do(c, "POST", "/v1/account/sessions/email", map[string]any{
		"email": email, "password": "pw-" + id,
	})
	if code != 200 {
		e.t.Fatalf("login %s: code=%d out=%v", email, code, out)
	}
}

func newTestEnv(t *testing.T) *testEnv {
	t.Helper()
	client := tests.New(t)
	svc := services.From(client.Context())
	server := httptest.NewServer(svc.Mux())
	t.Cleanup(server.Close)

	e := &testEnv{t: t, svc: svc, base: server.URL}
	e.owner = e.client()
	e.member = e.client()
	e.other = e.client()
	e.groupID = "group-test-1"
	e.ownerID = "owner1"
	e.memID = "member1"
	e.otherID = "outsider1"
	e.signup(e.owner, e.ownerID, "owner@wbd.invalid")
	e.signup(e.member, e.memID, "member@wbd.invalid")
	e.signup(e.other, e.otherID, "outsider@wbd.invalid")

	exec := func(q string, args ...any) {
		t.Helper()
		if _, err := svc.DB.Exec(q, args...); err != nil {
			t.Fatalf("seed %q: %v", q, err)
		}
	}
	exec(`INSERT INTO groups ("$id", ownerUserId, groupKeyVersion, resourceData, serverIntegrity, schemeVersion, planType, fallbackPlanType)
		VALUES (?, ?, 1, 'x', 'x', '1', 'free', 'free')`, e.groupID, e.ownerID)
	exec(`INSERT INTO group_members ("$id", ownerUserId, groupId, groupKeyVersion, memberKeyVersion, verification, resourceData)
		VALUES ('mem-owner', ?, ?, 1, 1, 'x', 'x')`, e.ownerID, e.groupID)
	exec(`INSERT INTO group_members ("$id", ownerUserId, groupId, groupKeyVersion, memberKeyVersion, verification, resourceData)
		VALUES ('mem-member', ?, ?, 1, 1, 'x', 'x')`, e.memID, e.groupID)
	return e
}

func (e *testEnv) registerDevice(c *http.Client, deviceID string) {
	e.t.Helper()
	code, out := e.do(c, "PUT", "/v1/v2/user/devices", map[string]any{
		"sessionId": "sess-x", "deviceId": deviceID,
		"deviceType": "android", "pushProvider": "none",
	})
	if code != 200 {
		e.t.Fatalf("register device %s: code=%d out=%v", deviceID, code, out)
	}
}

func (e *testEnv) rows(c *http.Client, table string, queries ...string) []any {
	e.t.Helper()
	path := "/v1/tablesdb/data/tables/" + table + "/rows"
	if len(queries) > 0 {
		path += "?"
		for _, q := range queries {
			path += "queries[]=" + url.QueryEscape(q) + "&"
		}
	}
	code, out := e.do(c, "GET", path, nil)
	if code != 200 {
		e.t.Fatalf("list %s: code=%d out=%v", table, code, out)
	}
	rows, _ := out["rows"].([]any)
	return rows
}

func (e *testEnv) dbCount(q string, args ...any) int {
	e.t.Helper()
	var n int
	if err := e.svc.DB.QueryRow(q, args...).Scan(&n); err != nil {
		e.t.Fatalf("count %q: %v", q, err)
	}
	return n
}

func qJSON(s string) string { return s }

func TestPingFocusMemberWritesTargetFocusRow(t *testing.T) {
	e := newTestEnv(t)

	code, out := e.do(e.owner, "POST", "/v1/ping/focus/member", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "locationId": "loc-1",
	})
	if code != 200 {
		t.Fatalf("focus/member: code=%d out=%v", code, out)
	}
	data := out // /v1 responses are bare (envelope unwrapped)
	if data["wasHighPriorityRequest"] != false {
		t.Fatalf("expected wasHighPriorityRequest=false, got %v", data)
	}

	// target sees its boost row; the focuser does not
	if got := len(e.rows(e.member, "location_focus")); got != 1 {
		t.Fatalf("member focus rows=%d want 1", got)
	}
	if got := len(e.rows(e.owner, "location_focus")); got != 0 {
		t.Fatalf("owner focus rows=%d want 0", got)
	}

	// repeat ping upserts the same row
	code, _ = e.do(e.owner, "POST", "/v1/ping/focus/member", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "locationId": "loc-1",
	})
	if code != 200 {
		t.Fatalf("focus/member again: code=%d", code)
	}
	if n := e.dbCount(`SELECT count(*) FROM location_focus WHERE "groupId" = ?`, e.groupID); n != 1 {
		t.Fatalf("focus rows in db=%d want 1", n)
	}
}

func TestPingFocusMemberRequiresMembership(t *testing.T) {
	e := newTestEnv(t)
	code, _ := e.do(e.other, "POST", "/v1/ping/focus/member", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "locationId": "loc-1",
	})
	if code != 404 {
		t.Fatalf("outsider focus: code=%d want 404", code)
	}
	if n := e.dbCount(`SELECT count(*) FROM location_focus`); n != 0 {
		t.Fatalf("focus rows=%d want 0", n)
	}
}

func TestPingRefreshMemberFansOutLocationRequest(t *testing.T) {
	e := newTestEnv(t)

	code, out := e.do(e.owner, "POST", "/v1/ping/refresh/member", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "locationId": "loc-1",
	})
	if code != 200 {
		t.Fatalf("refresh/member: code=%d out=%v", code, out)
	}

	rows := e.rows(e.member, "push_notifications")
	if len(rows) != 1 {
		t.Fatalf("member push rows=%d want 1: %v", len(rows), rows)
	}
	row := rows[0].(map[string]any)
	if row["type"] != "location_request" {
		t.Fatalf("push type=%v want location_request", row["type"])
	}
	content, _ := row["content"].(string)
	var payload map[string]any
	if err := json.Unmarshal([]byte(content), &payload); err != nil {
		t.Fatalf("content not json: %v (%q)", err, content)
	}
	if payload["groupId"] != e.groupID || payload["memberUserId"] != e.memID {
		t.Fatalf("payload=%v", payload)
	}
	// not delivered to anyone else
	if got := len(e.rows(e.owner, "push_notifications")); got != 0 {
		t.Fatalf("owner push rows=%d want 0", got)
	}
}

func TestPingFocusGroupReportsPendingRequest(t *testing.T) {
	e := newTestEnv(t)

	// member requests owner's location
	code, _ := e.do(e.member, "POST", "/v1/refresh/member", map[string]any{
		"groupId": e.groupID, "userId": e.ownerID, "locationId": "loc-9",
	})
	if code != 200 {
		t.Fatalf("alt refresh/member: code=%d", code)
	}

	// owner's group focus ping reports the pending high-priority request
	code, out := e.do(e.owner, "POST", "/v1/ping/focus/group", map[string]any{
		"groupId": e.groupID, "userId": nil, "locationId": nil,
	})
	if code != 200 {
		t.Fatalf("focus/group: code=%d out=%v", code, out)
	}
	data := out // /v1 responses are bare (envelope unwrapped)
	if data["wasHighPriorityRequest"] != true {
		t.Fatalf("expected wasHighPriorityRequest=true, got %v", data)
	}

	// and the member got a focus row for the boost
	if got := len(e.rows(e.member, "location_focus")); got != 1 {
		t.Fatalf("member focus rows=%d want 1", got)
	}
}

func TestPingRefreshAndFocusDevice(t *testing.T) {
	e := newTestEnv(t)

	code, _ := e.do(e.member, "POST", "/v1/ping/refresh/device", map[string]any{
		"locationId": "ploc-x",
	})
	if code != 200 {
		t.Fatalf("refresh/device: code=%d", code)
	}
	if got := len(e.rows(e.member, "push_notifications")); got != 1 {
		t.Fatalf("member push rows=%d want 1", got)
	}

	code, out := e.do(e.member, "POST", "/v1/ping/focus/space", map[string]any{
		"locationId": nil,
	})
	if code != 200 {
		t.Fatalf("focus/space: code=%d out=%v", code, out)
	}
	data := out // /v1 responses are bare (envelope unwrapped)
	if data["wasHighPriorityRequest"] != true {
		t.Fatalf("expected wasHighPriorityRequest=true, got %v", data)
	}
	if got := len(e.rows(e.member, "location_focus")); got != 1 {
		t.Fatalf("member focus rows=%d want 1", got)
	}
}

func TestLocationCreateStampsOwnerAndPatchEnforcesIt(t *testing.T) {
	e := newTestEnv(t)
	e.registerDevice(e.owner, "dev-owner")
	e.registerDevice(e.member, "dev-member")

	code, out := e.do(e.owner, "POST", "/v1/location/group", map[string]any{
		"groupId": e.groupID, "deviceId": "dev-owner", "groupKeyVersion": 1,
		"deviceData": "dd", "locationData": "orig", "status": "s1",
	})
	if code != 200 {
		t.Fatalf("create group location: code=%d out=%v", code, out)
	}
	data := out // /v1 responses are bare (envelope unwrapped)
	locID, _ := data["locationId"].(string)
	if locID == "" {
		t.Fatalf("no locationId in %v", out)
	}
	var storedOwner, storedData string
	if err := e.svc.DB.QueryRow(`SELECT "ownerUserId", "locationData" FROM locations WHERE "$id" = ?`, locID).Scan(&storedOwner, &storedData); err != nil {
		t.Fatalf("read location: %v", err)
	}
	if storedOwner != e.ownerID {
		t.Fatalf("ownerUserId=%q want %q", storedOwner, e.ownerID)
	}

	// member cannot patch it via the batch endpoint
	code, out = e.do(e.member, "PATCH", "/v1/location-upload/locations", map[string]any{
		"groupLocations": []map[string]any{
			{"locationId": locID, "locationData": "pwned"},
		},
	})
	if code != 200 {
		t.Fatalf("member patch: code=%d out=%v", code, out)
	}
	data = out
	gr, _ := data["groupResult"].(map[string]any)
	if ids, _ := gr["updatedIds"].([]any); len(ids) != 0 {
		t.Fatalf("member patch updated %v, want none", ids)
	}
	if errs, _ := gr["errors"].([]any); len(errs) != 1 {
		t.Fatalf("member patch errors=%v want 1", errs)
	}

	// nor via TablesDB directly
	code, _ = e.do(e.member, "PATCH", "/v1/tablesdb/data/tables/locations/rows/"+locID, map[string]any{
		"data": map[string]any{"locationData": "pwned2"},
	})
	if code != 404 {
		t.Fatalf("member tablesdb patch: code=%d want 404", code)
	}

	if err := e.svc.DB.QueryRow(`SELECT "locationData" FROM locations WHERE "$id" = ?`, locID).Scan(&storedData); err != nil {
		t.Fatal(err)
	}
	if storedData != "orig" {
		t.Fatalf("locationData=%q want orig", storedData)
	}

	// owner can patch
	code, out = e.do(e.owner, "PATCH", "/v1/location-upload/locations", map[string]any{
		"groupLocations": []map[string]any{
			{"locationId": locID, "locationData": "fresh"},
		},
	})
	if code != 200 {
		t.Fatalf("owner patch: code=%d out=%v", code, out)
	}
	data = out
	gr, _ = data["groupResult"].(map[string]any)
	if ids, _ := gr["updatedIds"].([]any); len(ids) != 1 {
		t.Fatalf("owner patch updated=%v want 1 id", ids)
	}
}

func TestLocationDeletePersonalRequiresOwnership(t *testing.T) {
	e := newTestEnv(t)
	e.registerDevice(e.owner, "dev-owner")

	code, out := e.do(e.owner, "POST", "/v1/location/personal", map[string]any{
		"deviceId": "dev-owner", "deviceData": "dd", "locationData": "ll", "status": "s",
	})
	if code != 200 {
		t.Fatalf("create personal: code=%d out=%v", code, out)
	}

	// member attempts to delete owner's personal location (silent no-op)
	code, _ = e.do(e.member, "DELETE", "/v1/location/personal", map[string]any{
		"deviceId": "dev-owner",
	})
	if code != 200 {
		t.Fatalf("member delete personal: code=%d want 200 (idempotent shape)", code)
	}
	if n := e.dbCount(`SELECT count(*) FROM personal_locations`); n != 1 {
		t.Fatalf("personal rows=%d want 1 after foreign delete", n)
	}

	// owner can delete
	code, _ = e.do(e.owner, "DELETE", "/v1/location/personal", map[string]any{
		"deviceId": "dev-owner",
	})
	if code != 200 {
		t.Fatalf("owner delete personal: code=%d", code)
	}
	if n := e.dbCount(`SELECT count(*) FROM personal_locations`); n != 0 {
		t.Fatalf("personal rows=%d want 0 after owner delete", n)
	}
}

func TestLegacyLocationRowPatchViaRegisteredDevice(t *testing.T) {
	e := newTestEnv(t)
	e.registerDevice(e.owner, "dev-legacy")
	e.registerDevice(e.member, "dev-member")

	// row predating ownerUserId stamping
	if _, err := e.svc.DB.Exec(`INSERT INTO locations ("$id", groupId, deviceId, groupKeyVersion, deviceKeyVersion, locationData)
		VALUES ('loc-legacy', ?, 'dev-legacy', 1, 1, 'orig')`, e.groupID); err != nil {
		t.Fatalf("seed legacy: %v", err)
	}

	// member (even though in the group, device not the row's) cannot patch
	code, out := e.do(e.member, "PATCH", "/v1/location-upload/locations", map[string]any{
		"groupLocations": []map[string]any{{"locationId": "loc-legacy", "locationData": "pwned"}},
	})
	if code != 200 {
		t.Fatalf("member legacy patch: code=%d out=%v", code, out)
	}
	data := out // /v1 responses are bare (envelope unwrapped)
	gr, _ := data["groupResult"].(map[string]any)
	if ids, _ := gr["updatedIds"].([]any); len(ids) != 0 {
		t.Fatalf("member legacy patch updated=%v want none", ids)
	}

	// owner (registered device + group membership) can
	code, out = e.do(e.owner, "PATCH", "/v1/location-upload/locations", map[string]any{
		"groupLocations": []map[string]any{{"locationId": "loc-legacy", "locationData": "fresh"}},
	})
	if code != 200 {
		t.Fatalf("owner legacy patch: code=%d out=%v", code, out)
	}
	data = out
	gr, _ = data["groupResult"].(map[string]any)
	if ids, _ := gr["updatedIds"].([]any); len(ids) != 1 {
		t.Fatalf("owner legacy patch updated=%v want 1", ids)
	}
}

func TestTablesDBOrQueryAndLimit(t *testing.T) {
	e := newTestEnv(t)
	exec := func(q string, args ...any) {
		t.Helper()
		if _, err := e.svc.DB.Exec(q, args...); err != nil {
			t.Fatalf("seed %q: %v", q, err)
		}
	}
	exec(`INSERT INTO push_notifications ("$id", type, importance, deviceId, readUserId) VALUES ('pn1','sos','high','dev1',?)`, e.ownerID)
	exec(`INSERT INTO push_notifications ("$id", type, importance, deviceId, readUserId) VALUES ('pn2','sos','high',NULL,?)`, e.ownerID)
	exec(`INSERT INTO push_notifications ("$id", type, importance, deviceId, readUserId) VALUES ('pn3','sos','high',NULL,?)`, e.memID)

	orQ := `{"method":"or","values":[{"method":"equal","attribute":"deviceId","values":["dev1"]},{"method":"isNull","attribute":"deviceId"}]}`
	rows := e.rows(e.owner, "push_notifications", orQ)
	if len(rows) != 2 {
		t.Fatalf("or query rows=%d want 2 (pn1,pn2; pn3 belongs to member): %v", len(rows), rows)
	}

	// limit is honoured over the wire (JSON numbers decode as float64)
	e.registerDevice(e.owner, "dev-a")
	e.registerDevice(e.owner, "dev-b")
	e.registerDevice(e.owner, "dev-c")
	rows = e.rows(e.owner, "devices",
		`{"method":"equal","attribute":"ownerUserId","values":["`+e.ownerID+`"]}`,
		`{"method":"limit","values":[2]}`,
	)
	if len(rows) != 2 {
		t.Fatalf("limit query rows=%d want 2: %v", len(rows), rows)
	}
}

// PushNotificationHandler queries push_notifications with
// OR(equal deviceId [[deviceId, sessionId]], isNull deviceId). The nested
// list is valid Appwrite value syntax and must not 500 the SQLite store.
func TestTablesDBOrQueryWithListValue(t *testing.T) {
	e := newTestEnv(t)
	if _, err := e.svc.DB.Exec(`INSERT INTO push_notifications ("$id", type, importance, deviceId, readUserId) VALUES ('pn-a','sos','high','dev1',?), ('pn-b','sos','high',NULL,?)`, e.ownerID, e.ownerID); err != nil {
		t.Fatalf("seed: %v", err)
	}
	orQ := `{"method":"or","values":[{"method":"equal","attribute":"deviceId","values":[["dev1","sess1"]]},{"method":"isNull","attribute":"deviceId"}]}`
	path := "/v1/tablesdb/data_main/tables/push_notifications/rows?queries[]=" + url.QueryEscape(orQ)
	code, out := e.do(e.owner, "GET", path, nil)
	if code != 200 {
		t.Fatalf("list push_notifications: code=%d out=%v", code, out)
	}
	rows, _ := out["rows"].([]any)
	if len(rows) != 2 {
		t.Fatalf("rows=%d want 2: %v", len(rows), out)
	}
}

// Session-invalid 401s must use the Appwrite error type the clients'
// session monitor recognizes (general_unauthorized_scope); with a plain
// "unauthorized" type the client never runs its expiry/logout flow and
// a stale-token install spins forever on the loading screen.
func TestUnauthorizedTypeIsGeneralUnauthorizedScope(t *testing.T) {
	e := newTestEnv(t)
	code, out := e.do(e.other, "GET", "/v1/account", nil)
	_ = code
	// outsider is logged in; use a fresh cookieless client instead
	fresh := e.client()
	code, out = e.do(fresh, "GET", "/v1/account", nil)
	if code != 401 {
		t.Fatalf("code=%d want 401, out=%v", code, out)
	}
	data, _ := out["data"].(map[string]any)
	// bare /v1 shape: error payload is at top level after unwrap? the
	// envelope for errors keeps {"data":{...}} — accept either location
	errType, _ := data["type"].(string)
	if errType == "" {
		errType, _ = out["type"].(string)
	}
	if errType != "general_unauthorized_scope" {
		t.Fatalf("401 type=%q want general_unauthorized_scope (out=%v)", errType, out)
	}
}

func TestTablesDBUpdatePlansForbidden(t *testing.T) {
	e := newTestEnv(t)
	if _, err := e.svc.DB.Exec(`INSERT INTO plans ("$id", planType, billingPeriod) VALUES ('plan1','free','monthly')`); err != nil {
		t.Fatalf("seed plan: %v", err)
	}
	code, _ := e.do(e.owner, "PATCH", "/v1/tablesdb/product/tables/plans/rows/plan1", map[string]any{
		"data": map[string]any{"planType": "premium"},
	})
	if code != 404 {
		t.Fatalf("plans patch code=%d want 404", code)
	}
	var planType string
	if err := e.svc.DB.QueryRow(`SELECT "planType" FROM plans WHERE "$id" = 'plan1'`).Scan(&planType); err != nil {
		t.Fatal(err)
	}
	if planType != "free" {
		t.Fatalf("planType=%q want free", planType)
	}
}
