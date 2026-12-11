# Self-Hosting Whereabouts

Run the Whereabouts location sharing app entirely on your own infrastructure.
No Google, no third-party servers, no billing — everything unlimited, E2EE.

## Prerequisites

- A server (VPS, home server, Raspberry Pi) with Go (to build) or the
  prebuilt binary from the releases page
- A domain name with DNS access (for TLS in front of the server)
- Basic familiarity with the command line

## Architecture

```
┌──────────────┐     ┌─────────────────────────────────────────┐
│  Whereabouts    │────▶│  Your Server                          │
│  Android app │     │  ┌─────────────────────────────────┐    │
│  (de-googled)│     │  │  whereabouts-server (Go)       │    │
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

```sh
cd server
go build -o whereabouts-server ./cmd/server
```

### 2. Run it

```sh
openssl rand -hex 32   # your admin-panel token — keep it safe
./whereabouts-server -addr :8081 -db ./whereabouts.db -admin-token <token>
```

Or set `ADMIN_TOKEN` in the environment instead of the flag. A ready-made
hardened systemd unit lives at `server/deploy/whereabouts-server.service`
(token via `/etc/default/whereabouts-server`); there is also a k3s manifest
in the same directory.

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
- **Backend**: the standalone Go server in `server/` — no external backend
  service involved at any point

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
The full route table lives in `server/internal/httpapi/server.go`.
