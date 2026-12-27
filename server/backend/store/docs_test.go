package store

import (
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"os"
	"path/filepath"
	"testing"
)

// TestOpenUpgradesLegacyDatabase simulates a pre-hardening SQLite file (no
// readUserId column, plaintext session tokens, zero group key versions, no
// rate_limits table/indexes) and checks Open migrates it in place without
// losing data.
func TestOpenUpgradesLegacyDatabase(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy.db")
	raw, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatalf("raw open: %v", err)
	}
	exec := func(q string, args ...any) {
		t.Helper()
		if _, err := raw.Exec(q, args...); err != nil {
			t.Fatalf("seed %q: %v", q, err)
		}
	}
	exec(`CREATE TABLE "push_notifications" ("$id" TEXT PRIMARY KEY, "type" TEXT NOT NULL, "importance" TEXT NOT NULL, "content" TEXT, "deviceId" TEXT, "eventId" TEXT, "expiresAt" TEXT, "$createdAt" TEXT, "$updatedAt" TEXT)`)
	exec(`INSERT INTO push_notifications ("$id","type","importance","content") VALUES ('p1','sos','high','x')`)
	exec(`CREATE TABLE "sessions" ("token" TEXT PRIMARY KEY, "userId" TEXT NOT NULL, "email" TEXT NOT NULL DEFAULT '', "expiry" TEXT NOT NULL)`)
	exec(`INSERT INTO sessions (token,userId,expiry) VALUES ('legacy-raw-token','u1','2099-01-01T00:00:00Z')`)
	exec(`CREATE TABLE "groups" ("$id" TEXT PRIMARY KEY, "ownerUserId" TEXT NOT NULL, "groupKeyVersion" INTEGER NOT NULL, "resourceData" TEXT NOT NULL, "serverIntegrity" TEXT NOT NULL, "schemeVersion" TEXT NOT NULL, "planType" TEXT NOT NULL, "fallbackPlanType" TEXT NOT NULL, "$createdAt" TEXT, "$updatedAt" TEXT)`)
	exec(`INSERT INTO groups ("$id", ownerUserId, groupKeyVersion, resourceData, serverIntegrity, schemeVersion, planType, fallbackPlanType) VALUES ('g1','u1',0,'d','i','1','free','free')`)
	if err := raw.Close(); err != nil {
		t.Fatal(err)
	}

	db, err := Open(path)
	if err != nil {
		t.Fatalf("Open legacy DB: %v", err)
	}
	defer db.Close()

	var version int
	if err := db.QueryRow(`PRAGMA user_version`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("user_version=%d err=%v want %d", version, err, SchemaVersion)
	}
	// legacy push row preserved and readUserId column added
	var pid string
	if err := db.QueryRow(`SELECT "$id" FROM push_notifications WHERE "readUserId" IS NULL`).Scan(&pid); err != nil || pid != "p1" {
		t.Fatalf("legacy push row readUserId migration failed: id=%q err=%v", pid, err)
	}
	// plaintext session token replaced by its sha256 hash, row kept
	var token string
	if err := db.QueryRow(`SELECT token FROM sessions`).Scan(&token); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256([]byte("legacy-raw-token"))
	if token != hex.EncodeToString(sum[:]) {
		t.Fatalf("session token=%q want hashed legacy token", token)
	}
	// zero group key version migrated to 1
	var gkv int
	if err := db.QueryRow(`SELECT groupKeyVersion FROM groups WHERE "$id"='g1'`).Scan(&gkv); err != nil || gkv != 1 {
		t.Fatalf("groupKeyVersion=%d err=%v want 1", gkv, err)
	}
	// new table + indexes exist
	if _, err := db.Exec(`SELECT count(*) FROM rate_limits`); err != nil {
		t.Fatalf("rate_limits missing: %v", err)
	}
	if _, err := db.Exec(`SELECT readUserId, type FROM push_notifications`); err != nil {
		t.Fatalf("push_notifications read index/column missing: %v", err)
	}

	// reopening is idempotent (must not double-hash the token)
	db2, err := Open(path)
	if err != nil {
		t.Fatalf("second Open: %v", err)
	}
	defer db2.Close()
	var token2 string
	if err := db2.QueryRow(`SELECT token FROM sessions`).Scan(&token2); err != nil || token2 != token {
		t.Fatalf("token changed on second Open: %q vs %q", token2, token)
	}
}

func TestOpenLocksDownDBPermissions(t *testing.T) {
	path := filepath.Join(t.TempDir(), "perm.db")
	db, err := Open(path)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()
	info, err := os.Stat(path)
	if err != nil {
		t.Fatalf("stat: %v", err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Fatalf("db mode=%o want 600", info.Mode().Perm())
	}
}

func TestTransactionRollbackAndSchemaVersion(t *testing.T) {
	db, err := Open(filepath.Join(t.TempDir(), "tx.db"))
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()

	var version int
	if err := db.QueryRow(`PRAGMA user_version`).Scan(&version); err != nil {
		t.Fatalf("user_version: %v", err)
	}
	if version != SchemaVersion {
		t.Fatalf("user_version=%d want %d", version, SchemaVersion)
	}

	ds := NewDocStore(db)
	row := map[string]any{"groupId": "g1", "deviceId": "d1", "groupKeyVersion": 1, "deviceKeyVersion": 1}
	boom := errors.New("boom")
	if err := ds.Transaction(func(tx *Tx) error {
		if _, err := tx.Create("locations", "tx-loc-rollback", row); err != nil {
			return err
		}
		return boom
	}); err != boom {
		t.Fatalf("transaction err=%v want boom", err)
	}
	if _, err := ds.Get("locations", "tx-loc-rollback"); err == nil {
		t.Fatal("row from rolled-back transaction is visible")
	}

	if err := ds.Transaction(func(tx *Tx) error {
		_, err := tx.Create("locations", "tx-loc-commit", row)
		return err
	}); err != nil {
		t.Fatalf("commit transaction: %v", err)
	}
	if _, err := ds.Get("locations", "tx-loc-commit"); err != nil {
		t.Fatalf("committed row missing: %v", err)
	}
}

func TestListOrLimitAndEmptyValues(t *testing.T) {
	db, err := Open(filepath.Join(t.TempDir(), "docs.db"))
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()
	ds := NewDocStore(db)

	mk := func(id, deviceID string) {
		t.Helper()
		if _, err := ds.Create("locations", id, map[string]any{
			"groupId": "g1", "deviceId": deviceID,
			"groupKeyVersion": 1, "deviceKeyVersion": 1,
		}); err != nil {
			t.Fatalf("create %s: %v", id, err)
		}
	}
	mk("loc1", "dev-a")
	mk("loc2", "dev-b")
	mk("loc3", "dev-b")

	orQ := Query{Method: "or", Queries: []Query{
		{Method: "equal", Attribute: "deviceId", Values: []any{"dev-a"}},
		{Method: "equal", Attribute: "$id", Values: []any{"loc2"}},
	}}
	rows, err := ds.List("locations", []Query{orQ})
	if err != nil {
		t.Fatalf("or list: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("or rows=%d want 2", len(rows))
	}

	// legacy wire form: OR sub-queries arrive as map values
	legacy := Query{Method: "or", Values: []any{map[string]any{
		"method": "equal", "attribute": "deviceId", "values": []any{"dev-b"},
	}}}
	rows, err = ds.List("locations", []Query{legacy})
	if err != nil {
		t.Fatalf("legacy or list: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("legacy or rows=%d want 2", len(rows))
	}

	// float64 limit (as decoded from JSON)
	rows, err = ds.List("locations", []Query{{Method: "limit", Values: []any{float64(1)}}})
	if err != nil {
		t.Fatalf("limit list: %v", err)
	}
	if len(rows) != 1 {
		t.Fatalf("limit rows=%d want 1", len(rows))
	}

	// nested list value (client sends [[a, b]] for membership) flattens
	rows, err = ds.List("locations", []Query{{
		Method: "equal", Attribute: "deviceId",
		Values: []any{[]any{"dev-a", "dev-b"}},
	}})
	if err != nil {
		t.Fatalf("nested equal list: %v", err)
	}
	if len(rows) != 3 {
		t.Fatalf("nested equal rows=%d want 3", len(rows))
	}

	// empty values must not panic and must not match
	rows, err = ds.List("locations", []Query{
		{Method: "equal", Attribute: "deviceId", Values: []any{}},
		{Method: "greaterThan", Attribute: "deviceId"},
	})
	if err != nil {
		t.Fatalf("empty-values list: %v", err)
	}
	if len(rows) != 0 {
		t.Fatalf("empty-values rows=%d want 0", len(rows))
	}
}
