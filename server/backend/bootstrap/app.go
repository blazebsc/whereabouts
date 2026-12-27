package bootstrap

import (
	laravel "go.laravel.com"
	"go.laravel.com/config"
	"go.laravel.com/db"
	"go.laravel.com/db/sqlite"
	"go.laravel.com/middleware"

	"app/commands"
	"app/jobs"
	"app/listeners"
	"app/routes"
	"app/services"
)

func Options() laravel.Options {
	return laravel.Options{
		Routes: laravel.Routes{
			Bare:   routes.Ported,
			Health: "/up",
		},

		Middleware: func(m *laravel.Middleware, cfg *config.Config) {
			// Contract purity: the pre-Laravel server had no form method
			// spoofing — a POST with a _method field must reach the mux
			// as POST, not be rewritten to PUT/PATCH/DELETE.
			m.Remove(middleware.SpoofMethods{})
			// Preserve X-Forwarded-* headers from local/private reverse
			// proxies. Without this the framework strips them, so the ported
			// backend can't detect HTTPS behind a TLS-terminating proxy
			// (Secure cookies, HSTS, /config serverUrl). The backend still
			// validates the immediate peer itself before trusting them.
			m.Proxies = []string{
				"127.0.0.0/8", "::1/128",
				"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "fc00::/7",
			}
		},

		// The ported backend owns its schema (store.Open applies the
		// embedded schema.sql on boot) and data lives in one SQLite file;
		// framework migrations/seeders are intentionally unused.
		Drivers: []db.Driver{sqlite.Driver},

		Commands:  commands.All,
		Schedule:  commands.Schedule,
		Listeners: listeners.All,
		Jobs:      jobs.All,

		Services: laravel.BuildServices(services.New),
	}
}
