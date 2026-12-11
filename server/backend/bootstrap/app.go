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
