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
