// Package store owns the SQLite database: boot PRAGMAs, schema migration,
// and small query helpers shared by the route handlers.
package store

import (
	"log/slog"
	"database/sql"
	"strings"
	_ "embed"
	"fmt"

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
	// modernc sqlite: a single writer; keep the pool small and serialized
	db.SetMaxOpenConns(1)
	return db, nil
}
