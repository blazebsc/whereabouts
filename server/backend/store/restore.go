package store

import (
	"database/sql"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
)

// ValidateDatabaseFile opens a SQLite file read-only, runs PRAGMA
// integrity_check, and verifies the core Whereabouts tables are present.
func ValidateDatabaseFile(path string) error {
	abs, err := filepath.Abs(path)
	if err != nil {
		return fmt.Errorf("resolve backup path: %w", err)
	}
	info, err := os.Stat(abs)
	if err != nil {
		return fmt.Errorf("open backup: %w", err)
	}
	if info.IsDir() {
		return fmt.Errorf("backup path is a directory")
	}
	if info.Size() == 0 {
		return fmt.Errorf("backup file is empty")
	}
	u := url.URL{Scheme: "file", Path: abs, RawQuery: "mode=ro"}
	db, err := sql.Open("sqlite", u.String())
	if err != nil {
		return fmt.Errorf("open backup: %w", err)
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	var check string
	if err := db.QueryRow(`PRAGMA integrity_check`).Scan(&check); err != nil {
		return fmt.Errorf("integrity check: %w", err)
	}
	if check != "ok" {
		return fmt.Errorf("integrity check failed: %s", check)
	}
	for _, table := range []string{"users", "groups", "group_members", "sessions"} {
		var n int
		if err := db.QueryRow(`SELECT count(*) FROM sqlite_master WHERE type='table' AND name=?`, table).Scan(&n); err != nil {
			return fmt.Errorf("check table %s: %w", table, err)
		}
		if n != 1 {
			return fmt.Errorf("not a Whereabouts backup: missing table %q", table)
		}
	}
	return nil
}

// ReplaceDatabaseFile atomically swaps dbPath with a copy of backupPath,
// dropping stale WAL/SHM sidecars. The caller must close any open connection
// to dbPath first.
func ReplaceDatabaseFile(dbPath, backupPath string) error {
	absDB, err := filepath.Abs(dbPath)
	if err != nil {
		return err
	}
	absBackup, err := filepath.Abs(backupPath)
	if err != nil {
		return err
	}
	if absDB == absBackup {
		return fmt.Errorf("backup path is the live database")
	}
	src, err := os.Open(absBackup)
	if err != nil {
		return fmt.Errorf("open backup: %w", err)
	}
	defer src.Close()

	tmp := absDB + ".restore-tmp"
	dst, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return fmt.Errorf("create temp database: %w", err)
	}
	if _, err := io.Copy(dst, src); err != nil {
		dst.Close()
		os.Remove(tmp)
		return fmt.Errorf("copy backup: %w", err)
	}
	if err := dst.Sync(); err != nil {
		dst.Close()
		os.Remove(tmp)
		return fmt.Errorf("sync temp database: %w", err)
	}
	if err := dst.Close(); err != nil {
		os.Remove(tmp)
		return fmt.Errorf("close temp database: %w", err)
	}
	_ = os.Chmod(tmp, 0o600)
	for _, sidecar := range []string{absDB + "-wal", absDB + "-shm"} {
		_ = os.Remove(sidecar)
	}
	if err := os.Rename(tmp, absDB); err != nil {
		os.Remove(tmp)
		return fmt.Errorf("swap database: %w", err)
	}
	lockDownFile(absDB)
	return nil
}
