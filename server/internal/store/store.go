// Package store owns the SQLite database: boot PRAGMAs, schema migration,
// and small query helpers shared by the route handlers.
package store

import (
	"database/sql"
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
	if _, err := db.Exec(schemaSQL); err != nil {
		db.Close()
		return nil, fmt.Errorf("apply schema: %w", err)
	}
	// modernc sqlite: a single writer; keep the pool small and serialized
	db.SetMaxOpenConns(1)
	return db, nil
}
