package feature_test

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"app/commands"
	"app/services"
	"app/store"
	"app/tests"
)

func TestPruneSessionsDeletesExpiredOnly(t *testing.T) {
	client := tests.New(t)
	ctx := client.Context()
	svc := services.From(ctx)

	past := time.Now().UTC().Add(-time.Hour).Format(time.RFC3339)
	future := time.Now().UTC().Add(time.Hour).Format(time.RFC3339)
	for _, row := range []struct{ token, expiry string }{
		{"old-token", past},
		{"fresh-token", future},
	} {
		if _, err := svc.DB.Exec(`INSERT INTO "sessions" ("token", "userId", "expiry") VALUES (?, ?, ?)`,
			row.token, "user-1", row.expiry); err != nil {
			t.Fatal(err)
		}
	}
	for _, row := range []struct{ hash, expiry string }{
		{"old-hash", past},
		{"fresh-hash", future},
	} {
		if _, err := svc.DB.Exec(`INSERT INTO "admin_sessions" ("tokenHash", "createdAt", "expiry") VALUES (?, ?, ?)`,
			row.hash, past, row.expiry); err != nil {
			t.Fatal(err)
		}
	}

	if err := commands.PruneSessions(ctx); err != nil {
		t.Fatal(err)
	}

	var sessions, adminSessions int
	if err := svc.DB.QueryRow(`SELECT count(*) FROM "sessions"`).Scan(&sessions); err != nil {
		t.Fatal(err)
	}
	if err := svc.DB.QueryRow(`SELECT count(*) FROM "admin_sessions"`).Scan(&adminSessions); err != nil {
		t.Fatal(err)
	}
	if sessions != 1 || adminSessions != 1 {
		t.Errorf("want 1 fresh row in each table, got sessions=%d admin_sessions=%d", sessions, adminSessions)
	}
}

func TestPrunePushNotificationsDeletesStaleOnly(t *testing.T) {
	client := tests.New(t)
	ctx := client.Context()
	svc := services.From(ctx)

	format := "2006-01-02T15:04:05.000Z"
	stale := time.Now().UTC().AddDate(0, 0, -8).Format(format)
	fresh := time.Now().UTC().Format(format)
	for _, row := range []struct{ id, createdAt string }{
		{"stale-1", stale},
		{"fresh-1", fresh},
	} {
		if _, err := svc.DB.Exec(
			`INSERT INTO "push_notifications" ("$id", "type", "importance", "$createdAt") VALUES (?, 'test', 'normal', ?)`,
			row.id, row.createdAt); err != nil {
			t.Fatal(err)
		}
	}

	if err := commands.PrunePushNotifications(ctx); err != nil {
		t.Fatal(err)
	}

	var remaining int
	if err := svc.DB.QueryRow(`SELECT count(*) FROM "push_notifications"`).Scan(&remaining); err != nil {
		t.Fatal(err)
	}
	if remaining != 1 {
		t.Errorf("want only the fresh push row kept, got %d rows", remaining)
	}
}

func TestNightlyBackupCreatesSnapshotAndPrunes(t *testing.T) {
	client := tests.New(t)
	ctx := client.Context()
	svc := services.From(ctx)

	dir := filepath.Dir(svc.Admin.DBPath)
	prefix := strings.TrimSuffix(filepath.Base(svc.Admin.DBPath), ".db") + "-backup-"
	for i := 1; i <= 5; i++ {
		name := filepath.Join(dir, fmt.Sprintf("%s20200101-00000%d.db", prefix, i))
		if err := os.WriteFile(name, []byte("old backup"), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	if err := commands.Backup(ctx); err != nil {
		t.Fatal(err)
	}

	matches, err := filepath.Glob(filepath.Join(dir, prefix+"*.db"))
	if err != nil {
		t.Fatal(err)
	}
	if len(matches) != 5 {
		t.Errorf("want newest 5 backups kept, got %d: %v", len(matches), matches)
	}
}

func TestPruneDataEnforcesPlanRetention(t *testing.T) {
	client := tests.New(t)
	ctx := client.Context()
	svc := services.From(ctx)

	cfg := svc.Admin.Config.Get()
	cfg.Plans[0].PersonalHistoryDaysLimit = 7
	cfg.Plans[0].HistoryDaysLimit = 30
	if err := svc.Admin.Config.Save(svc.Admin.DB, cfg); err != nil {
		t.Fatalf("save config: %v", err)
	}
	now := time.Now().UTC()
	oldPersonal := now.AddDate(0, 0, -10).Format("2006-01-02")
	freshPersonal := now.AddDate(0, 0, -2).Format("2006-01-02")
	oldGroup := now.AddDate(0, 0, -40).Format("2006-01-02")
	freshGroup := now.AddDate(0, 0, -5).Format("2006-01-02")
	mustExec := func(q string, args ...any) {
		t.Helper()
		if _, err := svc.DB.Exec(q, args...); err != nil {
			t.Fatalf("exec %q: %v", q, err)
		}
	}
	for _, d := range []string{oldPersonal, freshPersonal} {
		mustExec(`INSERT INTO personal_history ("$id", ownerUserId, deviceId, dateIdentifier, historyData) VALUES (?, 'u1', 'd1', ?, 'x')`, "ph-"+d, d)
	}
	for _, d := range []string{oldGroup, freshGroup} {
		mustExec(`INSERT INTO group_history ("$id", groupId, locationId, memberUserId, dateIdentifier, historyData) VALUES (?, 'g1', 'l1', 'u1', ?, 'x')`, "gh-"+d, d)
	}
	mustExec(`INSERT INTO timed_shares ("$id", ownerUserId, payload, expiresAt) VALUES ('ts-old', 'u1', 'x', ?)`, now.Add(-time.Hour).Format(time.RFC3339))
	mustExec(`INSERT INTO timed_shares ("$id", ownerUserId, payload, expiresAt) VALUES ('ts-new', 'u1', 'x', ?)`, now.Add(time.Hour).Format(time.RFC3339))
	oldFocus := now.AddDate(0, 0, -2).Format("2006-01-02T15:04:05.000Z")
	freshFocus := now.Format("2006-01-02T15:04:05.000Z")
	mustExec(`INSERT INTO location_focus ("$id", ownerUserId, groupId, "$updatedAt") VALUES ('lf-old', 'u1', 'g1', ?)`, oldFocus)
	mustExec(`INSERT INTO location_focus ("$id", ownerUserId, groupId, "$updatedAt") VALUES ('lf-new', 'u1', 'g1', ?)`, freshFocus)

	if err := commands.PruneData(ctx); err != nil {
		t.Fatal(err)
	}

	check := func(table, where string, want int) {
		t.Helper()
		var n int
		if err := svc.DB.QueryRow(`SELECT count(*) FROM "` + table + `" WHERE ` + where).Scan(&n); err != nil {
			t.Fatal(err)
		}
		if n != want {
			t.Errorf("%s (%s): got %d want %d", table, where, n, want)
		}
	}
	check("personal_history", "1=1", 1)
	check("personal_history", `"$id"='ph-`+freshPersonal+`'`, 1)
	check("group_history", "1=1", 1)
	check("group_history", `"$id"='gh-`+freshGroup+`'`, 1)
	check("timed_shares", "1=1", 1)
	check("timed_shares", `"$id"='ts-new'`, 1)
	check("location_focus", "1=1", 1)
	check("location_focus", `"$id"='lf-new'`, 1)

	// -1 = unlimited: old rows must survive pruning
	cfg = svc.Admin.Config.Get()
	cfg.Plans[0].PersonalHistoryDaysLimit = -1
	cfg.Plans[0].HistoryDaysLimit = -1
	if err := svc.Admin.Config.Save(svc.Admin.DB, cfg); err != nil {
		t.Fatal(err)
	}
	mustExec(`INSERT INTO personal_history ("$id", ownerUserId, deviceId, dateIdentifier, historyData) VALUES ('ph-unlimited', 'u1', 'd1', '2000-01-01', 'x')`)
	if err := commands.PruneData(ctx); err != nil {
		t.Fatal(err)
	}
	check("personal_history", `"$id"='ph-unlimited'`, 1)
}

func TestBackupRestoreRoundTrip(t *testing.T) {
	client := tests.New(t)
	ctx := client.Context()
	svc := services.From(ctx)
	seed := func() {
		if _, err := svc.DB.Exec(
			`INSERT INTO users ("$id", email, passwordHash, name, emailVerification, prefs, registration, passwordUpdate)
			 VALUES ('restore-marker', 'marker@wbd.invalid', 'x', 'marker', 0, '{}', '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z')`); err != nil {
			t.Fatal(err)
		}
	}
	seed()

	// invalid backups must be rejected without touching the live DB
	bad := filepath.Join(t.TempDir(), "bad.db")
	if err := os.WriteFile(bad, []byte("not sqlite"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.Admin.RestoreBackup(bad); err == nil {
		t.Fatal("invalid backup accepted")
	}
	var marker int
	if err := svc.DB.QueryRow(`SELECT count(*) FROM users WHERE "$id"='restore-marker'`).Scan(&marker); err != nil || marker != 1 {
		t.Fatalf("live DB broken after rejected restore: n=%d err=%v", marker, err)
	}

	if err := commands.Backup(ctx); err != nil {
		t.Fatal(err)
	}
	dir := filepath.Dir(svc.Admin.DBPath)
	prefix := strings.TrimSuffix(filepath.Base(svc.Admin.DBPath), ".db") + "-backup-"
	matches, err := filepath.Glob(filepath.Join(dir, prefix+"*.db"))
	if err != nil || len(matches) == 0 {
		t.Fatalf("backup not found: %v %v", matches, err)
	}
	backupPath := matches[len(matches)-1]

	// mutate live DB after backup
	if _, err := svc.DB.Exec(`DELETE FROM users WHERE "$id"='restore-marker'`); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.DB.Exec(
		`INSERT INTO users ("$id", email, passwordHash, name, emailVerification, prefs, registration, passwordUpdate)
		 VALUES ('after-backup', 'after@wbd.invalid', 'x', 'after', 0, '{}', '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z')`); err != nil {
		t.Fatal(err)
	}

	safety, err := svc.Admin.RestoreBackup(backupPath)
	if err != nil {
		t.Fatalf("restore: %v", err)
	}
	if _, err := os.Stat(safety); err != nil {
		t.Fatalf("safety snapshot missing: %v", err)
	}
	// reopen the restored DB and verify it has the marker, not the post-backup row
	db, err := store.Open(svc.Admin.DBPath)
	if err != nil {
		t.Fatalf("open restored DB: %v", err)
	}
	defer db.Close()
	if err := db.QueryRow(`SELECT count(*) FROM users WHERE "$id"='restore-marker'`).Scan(&marker); err != nil || marker != 1 {
		t.Fatalf("restored DB marker=%d err=%v want 1", marker, err)
	}
	var after int
	if err := db.QueryRow(`SELECT count(*) FROM users WHERE "$id"='after-backup'`).Scan(&after); err != nil || after != 0 {
		t.Fatalf("restored DB kept post-backup row: n=%d err=%v", after, err)
	}
}
