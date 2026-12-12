// Package store owns the SQLite database: boot PRAGMAs, schema migration,
// and small query helpers shared by the route handlers.
package store

import (
	"database/sql"
	_ "embed"
	"encoding/json"
	"fmt"
	"log/slog"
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
	var applied, failed int
	for _, stmt := range strings.Split(script.String(), ";") {
		stmt = strings.TrimSpace(stmt)
		if stmt == "" {
			continue
		}
		if _, err := db.Exec(stmt); err != nil {
			// tolerate per-statement failures (a stale index on a legacy
			// table) — the app re-syncs its data from the server anyway
			failed++
			slog.Warn("schema statement skipped", "err", err.Error(), "stmt", stmt[:min(len(stmt), 120)])
			continue
		}
		applied++
	}
	_ = applied
	if failed > 0 {
		slog.Warn("schema applied with skipped statements", "failed", failed)
	}
	// push fan-out scoping: readUserId target (mirrors the Appwrite
	// read("user:uid") permission the JS functions used). Existing DBs
	// predate the column; CREATE TABLE IF NOT EXISTS won't add it.
	if _, err := db.Exec(`ALTER TABLE "push_notifications" ADD COLUMN "readUserId" TEXT`); err != nil &&
		!strings.Contains(err.Error(), "duplicate column") {
		slog.Warn("push_notifications readUserId migration skipped", "err", err.Error())
	}
	// modernc sqlite: a single writer; keep the pool small and serialized
	db.SetMaxOpenConns(1)
	migrateUnmarkedJSON(db)
	migrateGroupKeyVersions(db)
	return db, nil
}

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
