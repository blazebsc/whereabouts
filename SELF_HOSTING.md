# Self-Hosting Whereabouts

Run the Whereabouts location sharing app entirely on your own infrastructure.
No Google, no third-party servers, no billing — everything unlimited, E2EE.

## Prerequisites

- A server (VPS, home server, Raspberry Pi) with Go 1.27 (to build) or the
  prebuilt binary from the releases page
- A domain name with DNS access (for TLS in front of the server)
- Basic familiarity with the command line

## Architecture

```
┌──────────────┐     ┌─────────────────────────────────────────┐
│  Whereabouts    │────▶│  Your Server                          │
│  Android app │     │  ┌─────────────────────────────────┐    │
│  (de-googled)│     │  │  whereabouts-server (Laravel)  │    │
│              │     │  │  ├── Accounts & sessions        │    │
│  Maps:       │     │  │  ├── SQLite database (1 file)   │    │
│  MapLibre    │     │  │  ├── Realtime-free sync + push  │    │
│  Push:       │     │  │  │   notifications over REST    │    │
│  UnifiedPush │     │  │  ├── Admin panel at /admin      │    │
│  (ntfy)      │     │  │  └── /config → plan + server    │    │
│  or built-in │     │  │      info                       │    │
│  WebSocket   │     │  └─────────────────────────────────┘    │
└──────────────┘     └─────────────────────────────────────────┘
```

All location data is E2EE — the server stores ciphertext blobs in a single
SQLite database and never sees plaintext locations, names, or group data.

## Setup

### 1. Build (or download) the server

The backend is a [Laravel for Go](https://laravel.com) application in
`server/backend/`:

```sh
cd server/backend
go build -o whereabouts-server .
```

### 2. Configure and run it

The binary needs a `.env` file in its working directory (it refuses to
serve without one):

```sh
cp .env.example .env
go run . key:generate   # fills APP_KEY in .env
openssl rand -hex 32    # your admin-panel token — keep it safe
DATABASE_URL=sqlite:/data/whereabouts.db ADMIN_TOKEN=<token> \
  ./whereabouts-server serve --host=127.0.0.1 --port=8081
```

Run it from the directory containing `.env` (normally `server/backend/`).
`DATABASE_URL` defaults to `sqlite:whereabouts.db` (relative to that
directory) when unset. A ready-made hardened systemd unit lives at
`server/deploy/whereabouts-server.service` (token via
`/etc/default/whereabouts-server`), a k3s manifest in the same directory,
and a `Dockerfile` at `server/Dockerfile` (build context `server/backend/`).

### Scheduled maintenance

The binary schedules nightly housekeeping itself — a 03:00 UTC database
backup (next to the DB file, newest 5 kept) and daily pruning of expired
sessions and week-old push notifications (definitions in
`server/backend/commands/schedule.go`, inspect with `schedule:list`). To
run it in production, add one cron entry that invokes the scheduler every
minute from the directory containing `.env`:

```cron
* * * * * cd /path/to/server/backend && ./whereabouts-server schedule:run >> /dev/null 2>&1
```

### Admin panel source

The panel UI source lives in `server/backend/admin-ui/`; rebuild the
embedded static assets it serves with `npm run build` there (output goes
straight into `server/backend/admin/static/`).

The server creates the SQLite database and schema on first boot — there is
no separate provisioning step.

### 3. Put TLS in front of it

The binary speaks plain HTTP. Terminate TLS in front of it (Caddy, nginx,
Traefik, …) and point your domain at the server, e.g. `https://api.example.com`
→ `http://localhost:8081`. The app fetches `{url}/config` on first launch,
so the public URL is all users enter.

### 4. Configure via the admin panel

Visit `https://api.example.com/admin` and unlock it with your admin token.
From there you control, among other things:

- **Registration open/closed**, maintenance mode, email feature toggle
- **Session TTL**, max share hours, history jitter
- **Bulk location threshold**, plan grace period, default plan
- **Plans** — limits and feature flags served to every client
- **MapTiler token** — unlocks MapTiler styles and labeled hybrid satellite
  for every user of your server. Without it everyone gets the free
  OpenFreeMap styles and keyless satellite.
- User/group/session management, timed shares, push queue, backups and
  purges, and the live request log

Settings apply instantly (no restart), except the request-log capacity,
which applies on the next server restart.

### 5. Push notifications (optional)

Install a [UnifiedPush distributor](https://unifiedpush.org/players/distributors/)
on your device — [ntfy](https://ntfy.sh) is the most popular. The app
detects it automatically and offers it in Settings → App settings →
Push Notification Service.

Without a distributor, the app falls back to a built-in WebSocket
connection that runs as a foreground service.

## App setup

1. Install the APK (build `directDebug` or `directReleaseLocal`)
2. Enter your server URL (e.g. `https://api.example.com`)
3. The app fetches `/config` and self-configures
4. Sign up (email verification is optional — accounts are identified by an
   opaque, email-derived identity; there is no SMTP dependency)
5. Create a group, start sharing

## What's unlimited

Everything. The default plan config sets all limits to 999999
(or -1 for unlimited history). Groups, members, devices, places,
privacy zones, history days — all unlimited. Limits are editable per plan
in the admin panel.

## What's NOT Google (or anyone else)

- **Maps**: MapLibre + your own MapTiler token (optional) or free styles
- **Push**: UnifiedPush (ntfy, Sunup, NextPush) or built-in WebSocket
- **Location**: native AOSP LocationManager
- **Crypto**: parasodium (libsodium wrapper)
- **Backend**: the Laravel-for-Go server in `server/backend/` — no external
  backend service involved at any point

The only `com.google` artifacts in the build are code libraries
(Tink crypto, Accompanist permissions) — no Google services.

## Wire protocol

The server speaks the REST contract the clients were built against:
accounts/sessions, table-row CRUD, function executions (wrapped inner
routes), timed shares, and history upload, all under `/v1`. Success and
error responses use the envelope:

```json
{"data": <payload>}          // success (2xx)
{"data": {"type": "...", "message": "...", "code": 400}}  // error (4xx/5xx)
```

On `/v1` paths the envelope is unwrapped for the app's REST transport.
The full route table lives in `server/backend/httpapi/server.go`;
Laravel mounts that handler as Bare routes in `server/backend/routes/ported.go`
(no `/api` prefix, no framework session/CSRF in front of the contract).


## Security notes

- **TLS**: run the server behind a TLS-terminating reverse proxy (Traefik/
  Caddy/nginx, or a Cloudflare tunnel with *Always Use HTTPS* enabled) and
  never expose the server port directly. The server trusts
  `X-Forwarded-Proto` only from loopback/private peers; when it sees HTTPS it
  sets `Secure` cookies and sends HSTS.
- **Admin token**: `ADMIN_TOKEN` must be at least 16 characters (use
  `openssl rand -hex 32`). Empty disables the panel; a weak token disables the
  panel with an error log at boot. Admin login is rate-limited per client IP
  (persisted in SQLite) and uses a separate `a_session_admin` cookie.
- **Sessions & hashing**: login keys are hashed server-side with Argon2id;
  session tokens are stored only as SHA-256 hashes. Password and email changes
  require the current login key and revoke other sessions unless the client
  explicitly keeps them.
- **Rate limiting**: login/signup/login-details and admin login counters are
  persisted in the `rate_limits` table, so restarts do not reset lockouts.
- **Recovery email**: this backend stores only opaque email-derived identities
  and has no SMTP, so password recovery/verification email is unavailable;
  `/config` advertises `passwordResetEnabled=false` and the app hides the flow.
- **Data files & backups**: the SQLite DB (plus `-wal`/`-shm`) and admin
  backups are chmod 0600. The systemd unit uses `UMask=0077` and hardening
  directives. Keep backups off-host/encrypted; they contain account metadata
  and ciphertext (but never plaintext locations or passwords).
- **Headers**: API/admin responses send `X-Content-Type-Options: nosniff`,
  `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` (plus a CSP on the
  admin panel) and HSTS over HTTPS. Request bodies are size-limited per route.
- **Verification**: CI runs `go test ./...`, `go vet ./...`, `govulncheck ./...`
  and `pnpm audit` for the admin panel.
