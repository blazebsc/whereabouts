package store

import (
	"path/filepath"
	"testing"
)

func TestDeleteUserCascade(t *testing.T) {
	db, err := Open(filepath.Join(t.TempDir(), "cascade.db"))
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()

	exec := func(query string, args ...any) {
		t.Helper()
		if _, err := db.Exec(query, args...); err != nil {
			t.Fatalf("exec %q: %v", query, err)
		}
	}
	// owner + member + bystander; owner's own group; member's location there
	exec(`INSERT INTO users ("$id", email, passwordHash, name, emailVerification, prefs, registration, passwordUpdate) VALUES
		('owner1','owner@x.invalid','h','Owner',0,'{}','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z'),
		('member1','member@x.invalid','h','Member',0,'{}','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z'),
		('bystander','by@x.invalid','h','By',0,'{}','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z')`)
	exec(`INSERT INTO groups ("$id", ownerUserId, groupKeyVersion, resourceData, serverIntegrity, schemeVersion, planType, fallbackPlanType, "$createdAt", "$updatedAt")
		VALUES ('g1','owner1',1,'enc','srv','1.0','free','free','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z')`)
	exec(`INSERT INTO group_members ("$id", ownerUserId, groupId, groupKeyVersion, memberKeyVersion, verification, resourceData, "$createdAt", "$updatedAt") VALUES
		('m-owner','owner1','g1',1,0,'v','enc','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z'),
		('m-member','member1','g1',1,0,'v','enc','2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z')`)
	exec(`INSERT INTO locations ("$id", ownerUserId, groupId, deviceId, groupKeyVersion, deviceKeyVersion, "$createdAt", "$updatedAt")
		VALUES ('loc1','member1','g1','dev1',1,1,'2026-01-01T00:00:00.000Z','2026-01-01T00:00:00.000Z')`)
	exec(`INSERT INTO sessions ("token", userId, email, expiry) VALUES ('tok','member1','member@x.invalid','2027-01-01T00:00:00Z')`)

	if _, err := DeleteUserCascade(db, "member1"); err != nil {
		t.Fatalf("DeleteUserCascade: %v", err)
	}

	count := func(table, where string, arg any) int {
		var n int
		if err := db.QueryRow(`SELECT count(*) FROM "`+table+`" WHERE `+where, arg).Scan(&n); err != nil {
			t.Fatalf("count %s: %v", table, err)
		}
		return n
	}
	if got := count("group_members", `"ownerUserId" = ?`, "member1"); got != 0 {
		t.Errorf("member rows left: %d", got)
	}
	if got := count("locations", `"ownerUserId" = ?`, "member1"); got != 0 {
		t.Errorf("member locations left: %d", got)
	}
	if got := count("sessions", `"userId" = ?`, "member1"); got != 0 {
		t.Errorf("member sessions left: %d", got)
	}
	if got := count("users", `"$id" = ?`, "member1"); got != 0 {
		t.Errorf("user row left: %d", got)
	}
	// bystander + owner's group untouched
	if got := count("users", `"$id" = ?`, "bystander"); got != 1 {
		t.Errorf("bystander wiped: %d", got)
	}
	if got := count("groups", `"$id" = ?`, "g1"); got != 1 {
		t.Errorf("owner group wrongly deleted: %d", got)
	}

	// deleting the owner removes the owned group too
	if _, err := DeleteUserCascade(db, "owner1"); err != nil {
		t.Fatalf("DeleteUserCascade owner: %v", err)
	}
	if got := count("groups", `"$id" = ?`, "g1"); got != 0 {
		t.Errorf("owned group left: %d", got)
	}
	if got := count("group_members", `"groupId" = ?`, "g1"); got != 0 {
		t.Errorf("owned group members left: %d", got)
	}
}
