# Whereabouts Backend (Laravel for Go)

Laravel for Go application serving the Whereabouts wire contract (`/v1/*`)
and admin panel (`/admin`) from one SQLite database. There is no Inertia
frontend — the panel is the static UI in `internal/admin/static` (source in
`admin-ui/`), and the contract handlers were ported wholesale from the
pre-Laravel standalone server into `internal/`.

## Project Layout

- `bootstrap/app.go` — application options (SQLite driver; Bare routes; health at `/up`). The ported backend owns its schema via `store.Open` — framework migrations/seeders are intentionally unused.
- `routes/ported.go` — Bare-route mounts (`/v1/*`, `/config`, `/health`, `/admin/*`) delegating to the ported mux. Bare = no `/api` prefix and no framework session/CSRF middleware; the ported mux owns `/v1` stripping, the response envelope, and 404s. Do not add these paths to web/api route files.
- `internal/httpapi/` — contract handlers (route table in `server.go`).
- `internal/store/` — SQLite doc store + embedded `schema.sql`.
- `internal/admin/` — admin API/sessions/audit + embedded static panel.
- `services/` — builds DB/doc store/sessions/admin and exposes the ported mux. `services.From(ctx).Mux()` is the whole backend handler.
- `admin-ui/` — panel UI source (Vite); `npm run build` writes into `internal/admin/static`.
- `tests/feature/` — contract tests via `tests.New(t)` (fresh temp SQLite per test).

## Commands

- Dev loop: `laravel dev` (server via `air` on `:8100` with rebuild-on-save, queue worker, admin-ui Vite on `:8081` with `/admin/api|login|logout` proxied to `:8100`; needs the `laravel` CLI and `air` on PATH)
- Run: `go run . serve --host=127.0.0.1 --port=8081` (needs `.env` in the working directory)
- Tests: `go test ./...`
- Vet: `go vet ./...`
- Format: `gofmt -w .`
- Routes: `go run . route:list`
- Rebuild admin panel: `npm run build` in `admin-ui/`

## Conventions

- Preserve the wire contract exactly — paths, envelope (`{"data": ...}` unwrapped under `/v1`), cookie name `a_session_standalone`, and status codes are what the clients parse. Parity with the old standalone server is the acceptance bar (byte-compare responses when in doubt).
- Never enable the framework `database` session/cache/queue drivers against the shared SQLite DB — the app's `sessions` table collides with Laravel's. `.env.example` pins `cookie`/`memory`/`sync`; keep it that way.
- Check the bundled framework docs before using an API: `<docs>` from `.agents/skills/writing-laravel-go-apps/scripts/docs-path.sh`. Never guess Laravel-for-Go APIs from Laravel PHP.
- New contract endpoints go in `internal/httpapi/` (route table in `server.go`), not in framework handlers, until there's a deliberate reason to remodel a slice into idiomatic Laravel handlers/models.
- Keep tests as HTTP feature tests in `tests/feature/` (plus package tests under `internal/`).

## Skills

Load the relevant skill under `.agents/skills/` when working on these areas:

- `writing-laravel-go-apps` — version-matched framework docs, app structure, Go style.
- `database-and-models` — only if remodeling slices into framework models (currently unused by design).
- `validation-and-input`, `auth-and-authorization`, `queues-and-workflows` — framework features, mostly unused by the ported code paths.
- `testing-laravel-go-apps` — feature tests with subsystem fakes.
