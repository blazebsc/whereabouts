package services

import (
	"context"
	"database/sql"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"

	laravel "go.laravel.com"
	"go.laravel.com/config"

	"app/admin"
	"app/httpapi"
	"app/store"
)

// Services carries the ported Whereabouts backend (doc store, sessions,
// admin panel) into the Laravel application. The wire contract itself is
// served by httpapi.Server behind routes/api.go mounts; these services
// only own construction and lifecycle.
type Services struct {
	DB       *sql.DB
	Docs     *store.DocStore
	Sessions *httpapi.SessionStore
	Admin    *admin.Admin
	Server   *httpapi.Server

	muxOnce sync.Once
	mux     http.Handler
}

func New(env *config.Env, app *laravel.App) Services {
	dbPath := sqlitePath(env.String("DATABASE_URL", "sqlite:whereabouts.db"))

	db, err := store.Open(dbPath)
	if err != nil {
		// store.Open applies the embedded schema; a failure here is fatal
		// to the whole backend, so fail loudly at boot.
		panic("open database: " + err.Error())
	}

	logger := slog.Default()
	cfg := admin.LoadConfig(db)
	if photonURL, ok := env.Lookup("PHOTON_URL"); ok {
		cfg.SetPhotonURL(photonURL)
	}
	reqLog := admin.NewRequestLog(cfg.Get().RequestLogLines)
	adminToken := env.String("ADMIN_TOKEN", "")
	if err := admin.ValidateToken(adminToken); err != nil {
		// refuse weak tokens: disable the admin panel rather than crashing
		// the whole service at boot
		logger.Error("admin panel disabled: invalid ADMIN_TOKEN", "err", err)
		adminToken = ""
	}
	totpSecret, err := admin.ValidateTOTPSecret(env.String("ADMIN_TOTP_SECRET", ""))
	if err != nil {
		logger.Error("admin panel disabled: invalid ADMIN_TOTP_SECRET", "err", err)
		adminToken = ""
		totpSecret = nil
	}
	panel := &admin.Admin{
		DB:         db,
		DBPath:     dbPath,
		Token:      adminToken,
		TOTPSecret: totpSecret,
		Config:     cfg,
		ReqLog:     reqLog,
		Log:        logger,
		Start:      time.Now(),
		Version:    "0.1.0",
	}

	sessions := httpapi.NewSessionStore(db)
	sessions.TTL = func() time.Duration {
		return time.Duration(cfg.Get().SessionTTLDays) * 24 * time.Hour
	}

	srv := &httpapi.Server{
		DB:                 db,
		Docs:               store.NewDocStore(db),
		Sessions:           sessions,
		Log:                logger,
		Version:            "0.1.0",
		MapTilerToken:      env.String("MAPTILER_TOKEN", ""),
		Admin:              panel,
		ReqLog:             reqLog,
		AuthGuard:          httpapi.NewLoginGuard(db),
		SpeedLimitPackPath: env.String("SPEED_LIMIT_PACK_PATH", ""),
	}

	return Services{
		DB:       db,
		Docs:     srv.Docs,
		Sessions: sessions,
		Admin:    panel,
		Server:   srv,
	}
}

func From(ctx context.Context) *Services {
	return laravel.ServicesOf[*Services](ctx)
}

// Mux builds (once) and returns the ported backend's HTTP handler.
func (s *Services) Mux() http.Handler {
	s.muxOnce.Do(func() {
		s.mux = s.Server.Mux()
	})
	return s.mux
}

// sqlitePath extracts the file path from a DATABASE_URL of the form
// sqlite:<path>, sqlite://<path>, or sqlite:///<abs-path>.
func sqlitePath(databaseURL string) string {
	path := databaseURL
	path = strings.TrimPrefix(path, "sqlite://")
	path = strings.TrimPrefix(path, "sqlite:")
	if path == "" {
		return "whereabouts.db"
	}
	return path
}
