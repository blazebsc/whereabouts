package feature_test

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"testing"
	"time"
)

func (e *testEnv) count(q string, args ...any) int {
	e.t.Helper()
	var n int
	if err := e.svc.DB.QueryRow(q, args...).Scan(&n); err != nil {
		e.t.Fatalf("count %q: %v", q, err)
	}
	return n
}

func (e *testEnv) createGroupLocation(c *http.Client, deviceID string) string {
	e.t.Helper()
	code, out := e.do(c, "POST", "/v1/location/group", map[string]any{
		"groupId": e.groupID, "deviceId": deviceID, "groupKeyVersion": 1,
		"deviceData": "dd", "locationData": "orig", "status": "s",
	})
	if code != 200 {
		e.t.Fatalf("create group location: code=%d out=%v", code, out)
	}
	id, _ := out["locationId"].(string)
	if id == "" {
		e.t.Fatalf("no locationId in %v", out)
	}
	return id
}

func TestTablesDBRejectsInternalTables(t *testing.T) {
	e := newTestEnv(t)
	for _, table := range []string{"users", "sessions", "server_config", "admin_sessions", "admin_audit"} {
		code, out := e.do(e.other, "GET", "/v1/tablesdb/data_main/tables/"+table+"/rows", nil)
		if code != 404 {
			t.Fatalf("%s list: code=%d want 404 out=%v", table, code, out)
		}
		if _, ok := out["rows"]; ok {
			t.Fatalf("%s leaked rows: %v", table, out)
		}
	}
	// legitimate table still readable for the caller
	if rows := e.rows(e.owner, "devices"); rows == nil {
		t.Fatal("devices rows should be a list")
	}
}

func TestGroupUpdateOwnerOnly(t *testing.T) {
	e := newTestEnv(t)
	code, _ := e.do(e.member, "PATCH", "/v1/groups", map[string]any{
		"groupId": e.groupID, "groupData": "hacked",
	})
	if code != 403 {
		t.Fatalf("member group update code=%d want 403", code)
	}
	var data string
	if err := e.svc.DB.QueryRow(`SELECT resourceData FROM groups WHERE "$id" = ?`, e.groupID).Scan(&data); err != nil {
		t.Fatal(err)
	}
	if data == "hacked" {
		t.Fatal("member modified group data")
	}
	code, out := e.do(e.owner, "PATCH", "/v1/groups", map[string]any{
		"groupId": e.groupID, "groupData": "renamed",
	})
	if code != 200 {
		t.Fatalf("owner group update code=%d out=%v", code, out)
	}
	if err := e.svc.DB.QueryRow(`SELECT resourceData FROM groups WHERE "$id" = ?`, e.groupID).Scan(&data); err != nil {
		t.Fatal(err)
	}
	if data != "renamed" {
		t.Fatalf("group resourceData=%q want renamed", data)
	}
}

func TestMemberUpdateAuthorization(t *testing.T) {
	e := newTestEnv(t)

	// outsider cannot update member1's row
	code, _ := e.do(e.other, "PATCH", "/v1/members", map[string]any{
		"memberId": "mem-member", "resourceData": "pwned",
	})
	if code != 403 {
		t.Fatalf("outsider member update code=%d want 403", code)
	}
	if n := e.count(`SELECT count(*) FROM group_members WHERE "$id"='mem-member' AND resourceData='pwned'`); n != 0 {
		t.Fatal("outsider modified member row")
	}

	// the member themselves can update
	code, _ = e.do(e.member, "PATCH", "/v1/members", map[string]any{
		"memberId": "mem-member", "resourceData": "self-edit",
	})
	if code != 200 {
		t.Fatalf("member self update code=%d want 200", code)
	}
	// the group owner can update
	code, _ = e.do(e.owner, "PATCH", "/v1/members", map[string]any{
		"memberId": "mem-member", "resourceData": "owner-edit",
	})
	if code != 200 {
		t.Fatalf("owner member update code=%d want 200", code)
	}

	// batch form: outsider gets updated=0, owner gets updated=1
	payload := map[string]any{"data": []map[string]any{{"memberId": "mem-member", "memberData": "batch-pwn"}}}
	code, out := e.do(e.other, "PATCH", "/v1/members", payload)
	if code != 200 {
		t.Fatalf("outsider batch code=%d", code)
	}
	if n, _ := out["updated"].(float64); n != 0 {
		t.Fatalf("outsider batch updated=%v want 0", out["updated"])
	}
	code, out = e.do(e.owner, "PATCH", "/v1/members", payload)
	if code != 200 {
		t.Fatalf("owner batch code=%d", code)
	}
	if n, _ := out["updated"].(float64); n != 1 {
		t.Fatalf("owner batch updated=%v want 1", out["updated"])
	}
}

func TestMemberBlockOwnerOnly(t *testing.T) {
	e := newTestEnv(t)
	code, _ := e.do(e.other, "PUT", "/v1/members/block", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "userData": "x", "userKeyVersion": 1,
	})
	if code != 403 {
		t.Fatalf("outsider block code=%d want 403", code)
	}
	if n := e.count(`SELECT count(*) FROM group_members WHERE "$id"='mem-member'`); n != 1 {
		t.Fatal("outsider removed member from group")
	}
	code, _ = e.do(e.owner, "PUT", "/v1/members/block", map[string]any{
		"groupId": e.groupID, "userId": e.memID, "userData": "x", "userKeyVersion": 1,
	})
	if code != 200 {
		t.Fatalf("owner block code=%d want 200", code)
	}
	if n := e.count(`SELECT count(*) FROM group_members WHERE "$id"='mem-member'`); n != 0 {
		t.Fatal("owner block did not remove member")
	}
}

func TestPlacesAndPrivacyZonesAuthorization(t *testing.T) {
	e := newTestEnv(t)

	// outsider cannot create in the group
	code, _ := e.do(e.other, "PUT", "/v1/places", map[string]any{
		"keyVersion": 1, "data": "p", "isInPersonalSpace": false, "groupId": e.groupID,
	})
	if code != 403 {
		t.Fatalf("outsider place create code=%d want 403", code)
	}
	// owner can
	code, out := e.do(e.owner, "PUT", "/v1/places", map[string]any{
		"keyVersion": 1, "data": "home", "isInPersonalSpace": false, "groupId": e.groupID,
	})
	if code != 200 {
		t.Fatalf("owner place create code=%d out=%v", code, out)
	}
	placeID, _ := out["placeId"].(string)

	code, _ = e.do(e.other, "PATCH", "/v1/places", map[string]any{"placeId": placeID, "placeData": "pwn"})
	if code != 403 {
		t.Fatalf("outsider place update code=%d want 403", code)
	}
	code, _ = e.do(e.other, "DELETE", "/v1/places", map[string]any{"placeId": placeID})
	if code != 403 {
		t.Fatalf("outsider place delete code=%d want 403", code)
	}
	if n := e.count(`SELECT count(*) FROM places WHERE "$id" = ? AND resourceData='home'`, placeID); n != 1 {
		t.Fatal("place was modified/deleted by outsider")
	}
	code, _ = e.do(e.owner, "PATCH", "/v1/places", map[string]any{"placeId": placeID, "placeData": "home2"})
	if code != 200 {
		t.Fatalf("owner place update code=%d want 200", code)
	}

	// personal place is readable by owner via tablesdb
	code, out = e.do(e.owner, "PUT", "/v1/places", map[string]any{
		"keyVersion": 1, "data": "mine", "isInPersonalSpace": true,
	})
	if code != 200 {
		t.Fatalf("personal place create code=%d out=%v", code, out)
	}
	rows := e.rows(e.owner, "places")
	if len(rows) != 2 {
		t.Fatalf("owner places rows=%d want 2 (group+personal)", len(rows))
	}

	// privacy zones
	code, _ = e.do(e.other, "PUT", "/v1/privacy-zones", map[string]any{
		"groupId": e.groupID, "userKeyVersion": 1, "data": "z",
	})
	if code != 403 {
		t.Fatalf("outsider zone create code=%d want 403", code)
	}
	code, out = e.do(e.owner, "PUT", "/v1/privacy-zones", map[string]any{
		"groupId": e.groupID, "userKeyVersion": 1, "data": "z",
	})
	if code != 200 {
		t.Fatalf("owner zone create code=%d out=%v", code, out)
	}
	zoneID, _ := out["$id"].(string)
	code, _ = e.do(e.other, "PATCH", "/v1/privacy-zones", map[string]any{"privacyZoneId": zoneID, "zoneData": "pwn"})
	if code != 403 {
		t.Fatalf("outsider zone update code=%d want 403", code)
	}
	code, _ = e.do(e.other, "DELETE", "/v1/privacy-zones", map[string]any{"privacyZoneId": zoneID})
	if code != 403 {
		t.Fatalf("outsider zone delete code=%d want 403", code)
	}
	code, _ = e.do(e.owner, "PATCH", "/v1/privacy-zones", map[string]any{"privacyZoneId": zoneID, "zoneData": "z2"})
	if code != 200 {
		t.Fatalf("owner zone update code=%d want 200", code)
	}
}

func TestGroupHistoryAuthorization(t *testing.T) {
	e := newTestEnv(t)
	locID := e.createGroupLocation(e.owner, "dev-owner")

	uploadBody := func(groupID string) map[string]any {
		return map[string]any{
			"deviceId": "dev-owner",
			"groupHistory": []map[string]any{{
				"groupId": groupID, "locationId": locID,
				"entries": []map[string]any{{
					"pendingUploadId": "p1", "dateIdentifier": "2026-12-26",
					"historyData": "h1", "historyKeyVersion": "k1",
				}},
				"historyKeys": []map[string]any{{
					"historyKeyVersion": "k1", "encryptedHistoryKey": "ek",
					"userKeyVersion": 1, "memberKeyVersion": 1, "memberId": "mem-owner",
				}},
			}},
		}
	}
	// outsider upload rejected
	code, out := e.do(e.other, "POST", "/v1/history-upload/history", uploadBody(e.groupID))
	if code != 200 {
		t.Fatalf("outsider history upload code=%d", code)
	}
	if n := e.countRows("group_history", `"groupId" = ?`, e.groupID); n != 0 {
		t.Fatal("outsider uploaded group history")
	}

	// owner uploads twice (retry) — one entry row + one key row (no duplicates)
	for i := 0; i < 2; i++ {
		code, out = e.do(e.owner, "POST", "/v1/history-upload/history", uploadBody(e.groupID))
		if code != 200 {
			t.Fatalf("owner history upload code=%d out=%v", code, out)
		}
	}
	if n := e.count(`SELECT count(*) FROM group_history`); n != 1 {
		t.Fatalf("group_history rows=%d want 1", n)
	}
	if n := e.count(`SELECT count(*) FROM group_history_keys`); n != 1 {
		t.Fatalf("group_history_keys rows=%d want 1", n)
	}

	// read: outsider forbidden, member allowed
	readBody := map[string]any{"groupId": e.groupID, "dateKeys": []string{"2026-12-26"}}
	code, _ = e.do(e.other, "POST", "/v1/history/group/read", readBody)
	if code != 403 {
		t.Fatalf("outsider group history read code=%d want 403", code)
	}
	code, out = e.do(e.member, "POST", "/v1/history/group/read", readBody)
	if code != 200 {
		t.Fatalf("member group history read code=%d out=%v", code, out)
	}
	entries, _ := out["entries"].([]any)
	if len(entries) != 1 {
		t.Fatalf("read entries=%d want 1", len(entries))
	}
	entryID, _ := entries[0].(map[string]any)["$id"].(string)

	// update/delete: outsider gets no effect; owner allowed
	upd := map[string]any{"entries": []map[string]any{{"id": entryID, "historyData": "h2", "historyKeyVersion": "k1"}}}
	code, out = e.do(e.other, "PATCH", "/v1/history/group", upd)
	if code != 200 {
		t.Fatalf("outsider history update code=%d", code)
	}
	if n, _ := out["updated"].(float64); n != 0 {
		t.Fatalf("outsider updated=%v want 0", out["updated"])
	}
	code, out = e.do(e.owner, "PATCH", "/v1/history/group", upd)
	if code != 200 {
		t.Fatalf("owner history update code=%d", code)
	}
	if n, _ := out["updated"].(float64); n != 1 {
		t.Fatalf("owner updated=%v want 1", out["updated"])
	}
	del := map[string]any{"entries": []map[string]any{{"id": entryID}}}
	code, out = e.do(e.other, "DELETE", "/v1/history/group", del)
	if code != 200 {
		t.Fatalf("outsider history delete code=%d", code)
	}
	if n := e.count(`SELECT count(*) FROM group_history`); n != 1 {
		t.Fatal("outsider deleted group history")
	}
	code, _ = e.do(e.owner, "DELETE", "/v1/history/group", del)
	if code != 200 {
		t.Fatalf("owner history delete code=%d", code)
	}
	if n := e.count(`SELECT count(*) FROM group_history`); n != 0 {
		t.Fatal("owner delete did not remove history")
	}
}

func (e *testEnv) countRows(table, where string, args ...any) int {
	e.t.Helper()
	var n int
	if err := e.svc.DB.QueryRow(`SELECT count(*) FROM "`+table+`" WHERE `+where, args...).Scan(&n); err != nil {
		e.t.Fatalf("count %s: %v", table, err)
	}
	return n
}

func TestPersonalHistoryDatesAndPeriodDelete(t *testing.T) {
	e := newTestEnv(t)
	dev := "dev-personal-0123456789abcdefghijklmnopqrstuv"
	upload := func(date, data string) {
		t.Helper()
		code, out := e.do(e.owner, "POST", "/v1/history-upload/history", map[string]any{
			"deviceId": dev,
			"personalHistory": map[string]any{"entries": []map[string]any{{
				"pendingUploadId": "p-" + date, "dateIdentifier": date,
				"historyData": data, "historyKeyVersion": "k1",
			}}},
		})
		if code != 200 {
			t.Fatalf("personal upload %s: code=%d out=%v", date, code, out)
		}
	}
	upload("2026-12-26", "d26")
	upload("2026-12-27", "d27")
	upload("2026-12-27", "d27b") // retry/update same day
	if n := e.count(`SELECT count(*) FROM personal_history`); n != 2 {
		t.Fatalf("personal_history rows=%d want 2 (distinct dates)", n)
	}
	code, out := e.do(e.owner, "POST", "/v1/history/personal/read", map[string]any{
		"dateKeys": []string{"2026-12-26", "2026-12-27"},
	})
	if code != 200 {
		t.Fatalf("personal read code=%d out=%v", code, out)
	}
	if entries, _ := out["entries"].([]any); len(entries) != 2 {
		t.Fatalf("personal read entries=%d want 2", len(entries))
	}

	// outsider cannot delete owner's entries by id
	code, out = e.do(e.owner, "POST", "/v1/history/personal/read", map[string]any{"dateKeys": []string{"2026-12-26"}})
	entries, _ := out["entries"].([]any)
	entryID, _ := entries[0].(map[string]any)["$id"].(string)
	code, _ = e.do(e.other, "DELETE", "/v1/history/personal", map[string]any{
		"entries": []map[string]any{{"id": entryID}},
	})
	if code != 200 || e.count(`SELECT count(*) FROM personal_history WHERE "$id" = ?`, entryID) != 1 {
		t.Fatal("outsider deleted personal history entry")
	}

	// create the personal location doc so the device-id mapping resolves
	code, out = e.do(e.owner, "POST", "/v1/location/personal", map[string]any{
		"deviceId": dev, "deviceData": "dd", "locationData": "ll", "status": "s",
	})
	if code != 200 {
		t.Fatalf("personal location create code=%d out=%v", code, out)
	}
	plocID, _ := out["locationId"].(string)
	start, end := "2026-12-27", "2026-12-27"
	code, out = e.do(e.owner, "DELETE", "/v1/history/personal", map[string]any{
		"startDateKey": start, "endDateKey": end,
		"locationIds": []string{plocID},
	})
	if code != 200 {
		t.Fatalf("personal period delete code=%d out=%v", code, out)
	}
	if n := e.count(`SELECT count(*) FROM personal_history WHERE dateIdentifier='2026-12-27'`); n != 0 {
		t.Fatal("period delete did not remove selected device's day")
	}
	if n := e.count(`SELECT count(*) FROM personal_history WHERE dateIdentifier='2026-12-26'`); n != 1 {
		t.Fatal("period delete removed the other day")
	}
}

func TestKeysAndPingEventsAuthorization(t *testing.T) {
	e := newTestEnv(t)
	e.registerDevice(e.owner, "dev-owner")
	locID := e.createGroupLocation(e.owner, "dev-owner")

	patchLoc := func(c *http.Client) (int, map[string]any) {
		return e.do(c, "POST", "/v1/keys/location", map[string]any{
			"groupId": e.groupID,
			"locationData": map[string]any{
				"locationId": locID, "deviceId": "dev-owner",
				"locationData": "pwn", "status": "s",
			},
		})
	}
	for name, c := range map[string]*http.Client{"outsider": e.other, "member": e.member} {
		code, _ := patchLoc(c)
		if code != 403 {
			t.Fatalf("%s keys/location code=%d want 403", name, code)
		}
	}
	var data string
	if err := e.svc.DB.QueryRow(`SELECT locationData FROM locations WHERE "$id" = ?`, locID).Scan(&data); err != nil {
		t.Fatal(err)
	}
	if data != "orig" {
		t.Fatalf("locationData=%q want orig (unauthorized patch landed)", data)
	}
	if code, out := patchLoc(e.owner); code != 200 {
		t.Fatalf("owner keys/location code=%d out=%v", code, out)
	}

	// keys/member requires group membership
	code, _ := e.do(e.other, "POST", "/v1/keys/member", map[string]any{
		"groupId": e.groupID, "signedPublicKey": "spk", "encryptedMemberPersonalKeys": "epk",
		"userKeyVersion": 1,
	})
	if code != 403 {
		t.Fatalf("outsider keys/member code=%d want 403", code)
	}

	// ping events: membership required
	for _, path := range []string{"/v1/ping/events/status", "/v1/ping/events/battery/group"} {
		body := map[string]any{"groupId": e.groupID, "statusKey": "gps_off", "locationId": "x"}
		code, _ := e.do(e.other, "POST", path, body)
		if code != 403 {
			t.Fatalf("outsider %s code=%d want 403", path, code)
		}
		code, _ = e.do(e.member, "POST", path, body)
		if code != 200 {
			t.Fatalf("member %s code=%d want 200", path, code)
		}
	}

	// ping events place: outsider rejected, group member accepted
	code, out := e.do(e.owner, "PUT", "/v1/places", map[string]any{
		"keyVersion": 1, "data": "p", "isInPersonalSpace": false, "groupId": e.groupID,
	})
	if code != 200 {
		t.Fatalf("place create code=%d out=%v", code, out)
	}
	placeID, _ := out["placeId"].(string)
	code, _ = e.do(e.other, "POST", "/v1/ping/events/places", map[string]any{
		"placeId": placeID, "locationId": locID, "event": "enter",
	})
	if code != 403 {
		t.Fatalf("outsider event/places code=%d want 403", code)
	}
	code, _ = e.do(e.member, "POST", "/v1/ping/events/places", map[string]any{
		"placeId": placeID, "locationId": locID, "event": "enter",
	})
	if code != 200 {
		t.Fatalf("member event/places code=%d want 200", code)
	}

	// keys/space updates the caller's personal location row
	code, out = e.do(e.owner, "POST", "/v1/location/personal", map[string]any{
		"deviceId": "dev-owner", "deviceData": "dd", "locationData": "old", "status": "s",
	})
	if code != 200 {
		t.Fatalf("personal location create code=%d", code)
	}
	code, out = e.do(e.owner, "POST", "/v1/keys/space", map[string]any{
		"deviceId": "dev-owner", "locationData": "newloc", "status": "s2",
		"locationHistory": "h2", "encryptedSenderKey": "k", "userKeyVersion": 1,
	})
	if code != 200 {
		t.Fatalf("keys/space code=%d out=%v", code, out)
	}
	if n := e.count(`SELECT count(*) FROM personal_locations WHERE ownerUserId = ? AND locationData = 'newloc'`, e.ownerID); n != 1 {
		t.Fatal("keys/space did not update the personal location row")
	}
}

func TestTimedShareExpiry(t *testing.T) {
	e := newTestEnv(t)

	// expired share can no longer be read
	shareID := "0123456789abcdef0123456789abcdef"
	if _, err := e.svc.DB.Exec(`INSERT INTO timed_shares ("$id", ownerUserId, payload, expiresAt)
		VALUES (?, ?, 'secret', '2020-01-01T00:00:00.000Z')`, shareID, e.ownerID); err != nil {
		t.Fatal(err)
	}
	code, _ := e.do(e.other, "POST", "/v1/timed-share/read", map[string]any{"shareId": shareID})
	if code != 410 {
		t.Fatalf("expired share read code=%d want 410", code)
	}

	// creating with a past or unparseable expiry is rejected
	code, _ = e.do(e.owner, "POST", "/v1/timed-share/create", map[string]any{
		"payload": "p", "expiresAt": "2020-01-01T00:00:00Z",
	})
	if code != 400 {
		t.Fatalf("past expiresAt create code=%d want 400", code)
	}
	code, _ = e.do(e.owner, "POST", "/v1/timed-share/create", map[string]any{
		"payload": "p", "expiresAt": "not-a-date",
	})
	if code != 400 {
		t.Fatalf("garbage expiresAt create code=%d want 400", code)
	}
	// valid share works end-to-end
	code, out := e.do(e.owner, "POST", "/v1/timed-share/create", map[string]any{
		"payload": "p", "expiresAt": time.Now().Add(time.Hour).UTC().Format(time.RFC3339),
	})
	if code != 200 {
		t.Fatalf("valid share create code=%d out=%v", code, out)
	}
	newID, _ := out["shareId"].(string)
	code, readOut := e.do(e.other, "POST", "/v1/timed-share/read", map[string]any{"shareId": newID})
	if code != 200 || readOut["payload"] != "p" {
		t.Fatalf("valid share read code=%d out=%v", code, readOut)
	}
}

func TestPersonalCodeRotateClearsOldPrekeys(t *testing.T) {
	e := newTestEnv(t)
	create := func(keyID string, withKeys bool) {
		t.Helper()
		body := map[string]any{
			"keyId": keyID, "encryptedCode": "ec-" + keyID,
			"encryptedCodeUserData": "eu-" + keyID, "userKeyVersion": 1,
		}
		if withKeys {
			body["keys"] = []map[string]any{{
				"keyId": "pk-" + keyID, "encryptedUserKeys": "eu",
				"encryptedCodeKeyData": "ckd", "integrity": "i", "userKeyVersion": 1,
			}}
		}
		code, out := e.do(e.owner, "POST", "/v1/personal_code", body)
		if code != 200 {
			t.Fatalf("personal_code create %s code=%d out=%v", keyID, code, out)
		}
	}
	create("code1", true)
	if n := e.count(`SELECT count(*) FROM personal_id_keys`); n != 1 {
		t.Fatalf("prekeys after first create=%d want 1", n)
	}
	// rotate to a new code without uploading pre-keys — old pre-keys must be gone
	create("code2", false)
	if n := e.count(`SELECT count(*) FROM personal_id_keys`); n != 0 {
		t.Fatalf("prekeys after rotate=%d want 0 (old prekeys leaked into new code)", n)
	}
}

func TestAccountChangeEmailDuplicate(t *testing.T) {
	e := newTestEnv(t)
	code, _ := e.do(e.other, "PATCH", "/v1/user/email", map[string]any{
		"email": "owner@wbd.invalid", "oldPassword": "pw-outsider1",
	})
	if code != 409 {
		t.Fatalf("duplicate email change code=%d want 409", code)
	}
	code, _ = e.do(e.other, "PATCH", "/v1/user/email", map[string]any{
		"email": "outsider2@wbd.invalid", "oldPassword": "pw-outsider1",
	})
	if code != 200 {
		t.Fatalf("fresh email change code=%d want 200", code)
	}
}

func TestPasswordChangeVerifiesOldKey(t *testing.T) {
	e := newTestEnv(t)
	code, _ := e.do(e.owner, "PATCH", "/v1/account/password", map[string]any{
		"password": "new-login-key", "oldPassword": "wrong-old-key",
	})
	if code != 401 {
		t.Fatalf("wrong old password code=%d want 401", code)
	}
	code, _ = e.do(e.owner, "PATCH", "/v1/account/password", map[string]any{
		"password": "new-login-key", "oldPassword": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("valid password change code=%d want 200", code)
	}
}

func TestSessionDeleteByIDExact(t *testing.T) {
	e := newTestEnv(t)
	// second session for the owner via a fresh login
	c2 := e.client()
	code, loginOut := e.do(c2, "POST", "/v1/account/sessions/email", map[string]any{
		"email": "owner@wbd.invalid", "password": "pw-owner1",
	})
	if code != 200 {
		t.Fatalf("second login code=%d out=%v", code, loginOut)
	}
	secondToken, _ := loginOut["secret"].(string)
	secondID, _ := loginOut["$id"].(string)
	if secondToken == "" || secondID == "" {
		t.Fatalf("missing secret/id in login response: %v", loginOut)
	}
	// the token is stored hashed, never plaintext
	if n := e.count(`SELECT count(*) FROM sessions WHERE token = ?`, secondToken); n != 0 {
		t.Fatal("plaintext session token stored in DB")
	}
	sum := sha256.Sum256([]byte(secondToken))
	if n := e.count(`SELECT count(*) FROM sessions WHERE token = ?`, hex.EncodeToString(sum[:])); n != 1 {
		t.Fatal("hashed session token missing from DB")
	}
	// revoke the second session by its synthetic id from the first
	code, _ = e.do(e.owner, "DELETE", "/v1/account/sessions/"+secondID, nil)
	if code != 200 {
		t.Fatalf("revoke by id code=%d", code)
	}
	if code, _ := e.do(c2, "GET", "/v1/account", nil); code != 401 {
		t.Fatalf("revoked session still valid: code=%d", code)
	}
	if code, _ := e.do(e.owner, "GET", "/v1/account", nil); code != 200 {
		t.Fatalf("current session broken by revoke: code=%d", code)
	}
}

func TestConfigRespectsForwardedProto(t *testing.T) {
	e := newTestEnv(t)
	req, err := http.NewRequest("GET", e.base+"/v1/config", nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("X-Forwarded-Proto", "https")
	req.Header.Set("X-Forwarded-Host", "whereabouts.example.org")
	resp, err := e.owner.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var cfg map[string]any
	if err := json.NewDecoder(resp.Body).Decode(&cfg); err != nil {
		t.Fatal(err)
	}
	if url, _ := cfg["serverUrl"].(string); url != "https://whereabouts.example.org" {
		t.Fatalf("serverUrl=%q want https://whereabouts.example.org behind proxy", url)
	}
}
