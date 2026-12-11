package bootstrap

import (
	laravel "go.laravel.com"
	"go.laravel.com/db"
	"go.laravel.com/db/sqlite"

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
