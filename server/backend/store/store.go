// Package store owns the SQLite database: boot PRAGMAs, schema migration,
// and small query helpers shared by the route handlers.
package store

import (
	"crypto/sha256"
	"database/sql"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log/slog"
	"os"
	"strings"

	_ "modernc.org/sqlite"
)

//go:embed schema.sql
var schemaSQL string

// Open opens (creating if needed) the database file and applies the schema
// and boot PRAGMAs. The file is created encrypted-free by design: the server
// only ever stores ciphertext, so disk-level protection is the OS's job.
func Open(path string) (*sql.DB, error) {
	db, err := sql.Open("sqlite", path+"?_pragma=journal_mode(WAL)&_pragma=foreign_keys(1)&_pragma=busy_timeout(5000)")
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	// per-statement execution: one bad statement (e.g. an index on a table
	// whose create failed) must not abort the rest of the schema.
	// Comment lines are stripped BEFORE splitting on ";" — comments may
	// contain semicolons of their own.
	var script strings.Builder
	for _, line := range strings.Split(schemaSQL, "\n") {
		if strings.HasPrefix(strings.TrimSpace(line), "--") {
			continue
		}
		script.WriteString(line)
		script.WriteString("\n")
	}
	var failedStmts []string
	for _, stmt := range strings.Split(script.String(), ";") {
		stmt = strings.TrimSpace(stmt)
		if stmt == "" {
			continue
		}
		if _, err := db.Exec(stmt); err != nil {
			// keep the erroring statement and retry after the legacy column
			// migrations below (an index on a column added to schema.sql
			// after an old DB was created fails on the first pass)
			failedStmts = append(failedStmts, stmt)
		}
	}
	// legacy columns added after the initial schema (CREATE TABLE IF NOT
	// EXISTS does not alter existing tables)
	for _, spec := range []struct{ table, col, typ string }{
		{"push_notifications", "readUserId", "TEXT"},
		{"admin_sessions", "lastSeenAt", "TEXT"},
		{"groups", "imagePath", "TEXT"},
		{"group_members", "imagePath", "TEXT"},
		{"places", "imagePath", "TEXT"},
	} {
		if _, err := db.Exec(`ALTER TABLE "` + spec.table + `" ADD COLUMN "` + spec.col + `" ` + spec.typ); err != nil &&
			!strings.Contains(err.Error(), "duplicate column") {
			slog.Warn("legacy column migration skipped", "table", spec.table, "col", spec.col, "err", err.Error())
		}
	}
	for _, stmt := range failedStmts {
		if _, err := db.Exec(stmt); err != nil {
			_ = db.Close()
			return nil, fmt.Errorf("apply schema statement failed: %w (stmt: %s)", err, stmt[:min(len(stmt), 160)])
		}
	}
	// schema version bookkeeping (PRAGMA user_version survives restarts and
	// lets future code branch on the DB layout)
	if _, err := db.Exec(fmt.Sprintf("PRAGMA user_version = %d", SchemaVersion)); err != nil {
		slog.Warn("set schema version failed", "err", err.Error())
	}
	// modernc sqlite: a single writer; keep the pool small and serialized
	db.SetMaxOpenConns(1)
	migrateUnmarkedJSON(db)
	migrateGroupKeyVersions(db)
	migrateSessionTokens(db)
	// the DB holds sessions, keys metadata and account data: owner-only
	lockDownFile(path)
	return db, nil
}

// lockDownFile restricts the SQLite database (and its WAL sidecars) to the
// process owner. Best-effort — files may be owned/managed by a container
// volume with its own permissions.
func lockDownFile(path string) {
	if path == "" || path == ":memory:" {
		return
	}
	for _, p := range []string{path, path + "-wal", path + "-shm"} {
		_ = os.Chmod(p, 0o600)
	}
}

// migrateSessionTokens hashes legacy plaintext session tokens at rest.
// Current tokens are stored as sha256 hex (64 chars); anything else is a
// pre-hardening plaintext token and gets replaced by its hash.
func migrateSessionTokens(db *sql.DB) {
	rows, err := db.Query(`SELECT "token" FROM "sessions"`)
	if err != nil {
		return
	}
	type pair struct{ old, hashed string }
	var fixes []pair
	for rows.Next() {
		var tok string
		if rows.Scan(&tok) == nil && !isHexTokenHash(tok) {
			sum := sha256.Sum256([]byte(tok))
			fixes = append(fixes, pair{tok, hex.EncodeToString(sum[:])})
		}
	}
	rows.Close()
	for _, f := range fixes {
		_, _ = db.Exec(`UPDATE "sessions" SET "token" = ? WHERE "token" = ?`, f.hashed, f.old)
	}
	if len(fixes) > 0 {
		slog.Info("hashed legacy session tokens at rest", "count", len(fixes))
	}
}

func isHexTokenHash(s string) bool {
	if len(s) != 64 {
		return false
	}
	for _, c := range s {
		if !((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) {
			return false
		}
	}
	return true
}

// SchemaVersion is stored in PRAGMA user_version after Open applies schema.sql.
// 1: original schema; 2: readUserId + derived doc-id fixes' indexes;
// 3: hardening tables/indexes; 4: admin_sessions.lastSeenAt;
// 5: storage_files; 6: sos_alerts; 7: image paths on groups, members, places.
const SchemaVersion = 7

// migrateGroupKeyVersions — groups created with groupKeyVersion 0 (an older
// binary wrote the client's userKeyVersion instead of the contract's
// GROUP_KEY_VERSION=1). The app treats 0 as "no version" and fails key
// lookups (MissingGroupKeyException). Bump every 0 to 1 consistently across
// the group doc and its key/member rows.
func migrateGroupKeyVersions(db *sql.DB) {
	res, err := db.Exec(`UPDATE "groups" SET "groupKeyVersion" = 1 WHERE "groupKeyVersion" = 0`)
	if err != nil {
		return
	}
	if n, _ := res.RowsAffected(); n > 0 {
		slog.Info("migrated group key versions", "groups", n)
		for _, q := range []string{
			`UPDATE "group_keys" SET "groupKeyVersion" = 1 WHERE "groupKeyVersion" = 0`,
			`UPDATE "group_members" SET "groupKeyVersion" = 1 WHERE "groupKeyVersion" = 0`,
			`UPDATE "group_member_keys" SET "memberKeyVersion" = 1 WHERE "memberKeyVersion" = 0`,
			`UPDATE "group_members" SET "memberKeyVersion" = 1 WHERE "memberKeyVersion" = 0`,
			`UPDATE "locations" SET "groupKeyVersion" = 1 WHERE "groupKeyVersion" = 0`,
		} {
			db.Exec(q)
		}
	}
}

// migrateUnmarkedJSON marks pre-marker JSON array values (written before the
// read-side decode existed) so the client sees real arrays. Only the columns
// the app strict-casts to List are migrated — client strings that merely look
// like JSON (loginAlg) stay strings.
func migrateUnmarkedJSON(db *sql.DB) {
	for _, spec := range []struct{ table, col string }{
		{"group_members", "locationIds"},
		{"places", "eventKeys"},
	} {
		rows, err := db.Query(`SELECT "$id", "` + spec.col + `" FROM "` + spec.table + `" WHERE "` + spec.col + `" LIKE '[%'`)
		if err != nil {
			continue // table may not exist yet
		}
		type fix struct{ id, marked string }
		var fixes []fix
		for rows.Next() {
			var id, v string
			if err := rows.Scan(&id, &v); err != nil {
				continue
			}
			var decoded any
			if json.Unmarshal([]byte(v), &decoded) == nil {
				fixes = append(fixes, fix{id, jsonMarker + v})
			}
		}
		rows.Close()
		for _, fx := range fixes {
			_, _ = db.Exec(`UPDATE "`+spec.table+`" SET "`+spec.col+`" = ? WHERE "$id" = ?`, fx.marked, fx.id)
		}
		if len(fixes) > 0 {
			slog.Info("migrated legacy JSON column", "table", spec.table, "col", spec.col, "rows", len(fixes))
		}
	}
}
