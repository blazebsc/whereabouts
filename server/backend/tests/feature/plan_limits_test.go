package feature_test

import "testing"

func TestPlanLimitsRejectExtraGroupsAndDevices(t *testing.T) {
	e := newTestEnv(t)
	cfg := e.svc.Admin.Config.Get()
	cfg.Plans[0].GroupsLimit = 1
	cfg.Plans[0].DevicesLimit = 1
	cfg.Plans[0].PersonalDevicesLimit = 1
	if err := e.svc.Admin.Config.Save(e.svc.DB, cfg); err != nil {
		t.Fatalf("save config: %v", err)
	}
	// owner already owns the seeded group; another create must be rejected
	groupBody := map[string]any{
		"encryptedGroupKey": "k", "signedPublicKey": "k", "ownerIdentityKey": "k",
		"groupMemberIntegrity": "k", "serverIntegrity": "k", "encryptedUserKeys": "k",
		"keyId": "k", "memberVerification": "k", "groupData": "k", "memberData": "k",
		"userKeyVersion": 1,
	}
	code, out := e.do(e.owner, "POST", "/v1/groups", groupBody)
	if code != 403 || out["type"] != "plan_limit_reached" {
		t.Fatalf("group over limit: code=%d out=%v", code, out)
	}
	// one device allowed, the second rejected
	e.registerDevice(e.member, "dev-1")
	code, out = e.do(e.member, "PUT", "/v1/v2/user/devices", map[string]any{
		"sessionId": "sess-x", "deviceId": "dev-2",
		"deviceType": "android", "pushProvider": "none",
	})
	if code != 403 || out["type"] != "plan_limit_reached" {
		t.Fatalf("device over limit: code=%d out=%v", code, out)
	}
	// re-uploading the same personal device is an update, not a new slot
	personal := map[string]any{"deviceId": "pdev-1", "deviceData": "d", "locationData": "l", "status": "s"}
	for i := 0; i < 2; i++ {
		code, out = e.do(e.owner, "POST", "/v1/location/personal", personal)
		if code != 200 {
			t.Fatalf("personal device update %d: code=%d out=%v", i, code, out)
		}
	}
	personal["deviceId"] = "pdev-2"
	code, out = e.do(e.owner, "POST", "/v1/location/personal", personal)
	if code != 403 || out["type"] != "plan_limit_reached" {
		t.Fatalf("personal device over limit: code=%d out=%v", code, out)
	}
}
