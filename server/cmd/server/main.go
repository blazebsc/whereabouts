// Whereabouts Server — a single-binary self-hosted backend implementing the
// Whereabouts wire contract (accounts, tables, functions, SQLite storage)
// with no external backend service. The contract is specified by the
// clients' expectations (core-domain) and the route table in
// internal/httpapi/server.go.
//
// All user data is end-to-end encrypted on devices: this server stores and
// relays ciphertext and holds no decryption keys by design.
package main

import (
	"flag"
	"log/slog"
	"net/http"
	"os"
	"time"

	"github.com/blazebsc/whereabouts/server/internal/admin"
	"github.com/blazebsc/whereabouts/server/internal/httpapi"
	"github.com/blazebsc/whereabouts/server/internal/store"
)

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

func main() {
	addr := flag.String("addr", ":8081", "listen address")
	dbPath := flag.String("db", "whereabouts.db", "sqlite database path")
	adminToken := flag.String("admin-token", envOr("ADMIN_TOKEN", ""),
		"admin panel token — empty disables the /admin panel")
	flag.Parse()

	_ = os.Setenv("TZ", "UTC")

	logger := slog.New(slog.NewTextHandler(os.Stdout, nil))

	db, err := store.Open(*dbPath)
	if err != nil {
		logger.Error("database open failed", "err", err)
		os.Exit(1)
	}
	defer db.Close()

	version := "0.1.0"
	cfg := admin.LoadConfig(db)
	reqLog := admin.NewRequestLog(cfg.Get().RequestLogLines)
	panel := &admin.Admin{
		DB:      db,
		DBPath:  *dbPath,
		Token:   *adminToken,
		Config:  cfg,
		ReqLog:  reqLog,
		Log:     logger,
		Start:   time.Now(),
		Version: version,
	}

	srv := &httpapi.Server{
		DB:            db,
		Docs:          store.NewDocStore(db),
		Sessions:      httpapi.NewSessionStore(db),
		Log:           logger,
		Version:       version,
		MapTilerToken: envOr("MAPTILER_TOKEN", ""),
		Admin:         panel,
		ReqLog:        reqLog,
	}
	srv.Sessions.TTL = func() time.Duration {
		return time.Duration(cfg.Get().SessionTTLDays) * 24 * time.Hour
	}

	if *adminToken == "" {
		logger.Warn("admin panel disabled — set -admin-token or ADMIN_TOKEN to enable /admin")
	} else {
		logger.Info("admin panel enabled at /admin")
	}

	logger.Info("whereabouts server listening", "addr", *addr)
	if err := http.ListenAndServe(*addr, srv.Mux()); err != nil {
		logger.Error("server stopped", "err", err)
		os.Exit(1)
	}
}
