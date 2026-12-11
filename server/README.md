# Whereabouts Server (Laravel for Go)

The self-hosted backend: a Laravel-for-Go application in `backend/`
implementing the Whereabouts wire contract with no external backend
service. Speaks the exact JSON envelope the Android app parses; all user
data stays end-to-end encrypted (the server is a ciphertext relay and
holds no decryption keys by design).

## Run

```sh
cd backend
cp .env.example .env
go run . key:generate
DATABASE_URL=sqlite:/data/whereabouts.db ADMIN_TOKEN=<token> \
  ./whereabouts-server serve --host=127.0.0.1 --port=8081
```

The binary needs a `.env` in its working directory. See `../SELF_HOSTING.md`
for full setup, deployment (systemd/k3s/Docker in `deploy/` + `Dockerfile`),
and the wire protocol.

Layout:

- `backend/routes/ported.go` — Bare-route mounts for the contract + admin panel
- `backend/internal/httpapi/` — the `/v1` contract handlers (route table in `server.go`)
- `backend/internal/store/` — SQLite doc store + schema (owns the schema; framework migrations unused)
- `backend/internal/admin/` — admin panel API + embedded static UI
- `backend/admin-ui/` — admin panel UI source (`npm run build` → `internal/admin/static`)
- `backend/services/` — wires DB/sessions/admin into the Laravel app
