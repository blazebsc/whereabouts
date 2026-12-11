package routes

import (
	"net/http"

	"go.laravel.com/config"
	"go.laravel.com/routing"
	"go.laravel.com/web"

	"app/services"
)

// lazyPorted resolves the ported backend handler per request (services are
// built by the framework after routes are registered).
type lazyPorted struct{}

func (lazyPorted) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	services.From(r.Context()).Mux().ServeHTTP(w, r)
}

// Ported mounts the ported Whereabouts backend (wire contract + admin
// panel) as Bare routes: no URL prefix and no session/CSRF middleware, so
// clients and the panel see exactly the paths the old binary served. The
// ported mux owns /v1 stripping, the response envelope, and 404s.
func Ported(route *routing.Router, cfg *config.Config) {
	route.Handle("/v1", lazyPorted{})
	route.Handle("/v1/{path...}", lazyPorted{})
	route.Handle("/config", lazyPorted{})
	route.Handle("/health", lazyPorted{})
	route.Handle("/admin", lazyPorted{})
	route.Handle("/admin/{path...}", lazyPorted{})

	route.Get("/", func(r *web.Request) *web.Response {
		return web.Redirect("/admin/")
	})
}
