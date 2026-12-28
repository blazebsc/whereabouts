package routes

import (
	"net/http"

	"go.laravel.com/config"
	"go.laravel.com/routing"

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
	// Timeout(0): the pre-Laravel server had no per-route deadline;
	// framework default (30s) must not 503 long history reads.
	route.Handle("/v1", lazyPorted{}).Timeout(0)
	route.Handle("/v1/{path...}", lazyPorted{}).Timeout(0)
	route.Handle("/config", lazyPorted{}).Timeout(0)
	route.Handle("/health", lazyPorted{}).Timeout(0)
	route.Handle("/admin", lazyPorted{}).Timeout(0)
	route.Handle("/admin/{path...}", lazyPorted{}).Timeout(0)
	route.Handle("/speed-limits/pack", lazyPorted{}).Timeout(0)
	// root answers the app's connectivity ping with 200 (it HEADs serverUrl
	// before every request); an admin redirect/404 made clients go offline
	route.Handle("/", lazyPorted{}).Timeout(0)
}
