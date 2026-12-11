# Whereabouts Backend (Laravel for Go)

Laravel-for-Go application serving the Whereabouts wire contract and the
admin panel from one SQLite database. See `../../SELF_HOSTING.md` for
setup and deployment.

```sh
cp .env.example .env
go run . key:generate
DATABASE_URL=sqlite:/data/whereabouts.db ADMIN_TOKEN=<token> \
  go run . serve --host=127.0.0.1 --port=8081
```

The binary needs a `.env` in its working directory (run from this
directory). `DATABASE_URL` is `sqlite:<path>`; the app opens the same file
twice (framework connection + the ported doc store) — one SQLite file, WAL.

## Layout

- `bootstrap/app.go` — framework options: SQLite driver, Bare routes, health `/up`
- `routes/ported.go` — mounts the ported backend (`/v1/*`, `/config`, `/health`, `/admin/*`) as Bare routes: no `/api` prefix, no framework session/CSRF in front
- `services/` — builds the doc store, sessions, and admin panel (`store.Open` applies the embedded schema on boot; framework migrations are intentionally unused)
- `internal/httpapi/` — contract handlers; route table in `server.go`, `/v1` stripping + envelope unwrapping in `Mux()`
- `internal/store/` — document store + `schema.sql`
- `internal/admin/` — admin API, sessions, audit, embedded static panel
- `admin-ui/` — admin panel UI source; `npm run build` writes into `internal/admin/static`
- `tests/feature/` — contract smoke tests (temp SQLite per test)

Framework session/cache/queue drivers are set to `cookie`/`memory`/`sync`
in `.env.example` so they never touch the shared database (the app's own
`sessions` table has a different shape from Laravel's).

## Development (`laravel dev`)

With the `laravel` CLI and `air` installed (`go install github.com/air-verse/air@latest`),
one command runs the whole loop from this directory:

```sh
laravel dev
```

It runs the `package.json` scripts: `dev:server` (`air` — rebuilds and
restarts the Go server on `:8100` when `.go`/`.env` files change, config in
`.air.toml`), `dev:queue` (`queue:work`; idle no-op on the sync queue), and
`dev:vite` (the admin panel dev server on `http://localhost:8081/admin/`,
HMR enabled, with `/admin/api|login|logout` proxied to `:8100` — see
`admin-ui/vite.config.js`). Needs `air` on `PATH`. Emulators keep using
`:8100` via `adb reverse tcp:8100 tcp:8100` as before.

## Commands

- Run: `go run . serve --host=127.0.0.1 --port=8081` (or no args with `SERVER_PORT` set)
- Tests: `go test ./...`
- Routes: `go run . route:list`
- Preserve the wire contract exactly: clients and the panel depend on
  path-for-path, envelope-for-envelope compatibility with the pre-Laravel
  standalone server.
