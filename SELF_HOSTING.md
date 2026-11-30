# Self-Hosting Whereabouts

Run the Whereabouts location sharing app entirely on your own infrastructure.
No Google, no third-party servers, no billing — everything unlimited, E2EE.

## Prerequisites

- A server (VPS, home server, Raspberry Pi) with Docker
- A domain name with DNS access
- Basic familiarity with the command line

## Architecture

```
┌──────────────┐     ┌─────────────────────────────────────────┐
│  Whereabouts    │────▶│  Your Server                             │
│  Android app │     │  ┌─────────────────────────────────┐    │
│  (de-googled)│     │  │  Appwrite                        │    │
│              │     │  │  ├── Auth (sessions, recovery)   │    │
│  Maps:       │     │  │  ├── Database (20 collections)   │    │
│  MapLibre    │     │  │  ├── Realtime (WebSocket)        │    │
│              │     │  │  └── Function: api (58 routes)   │    │
│  Push:       │     │  └─────────────────────────────────┘    │
│  UnifiedPush │     │  ┌─────────────────────────────────┐    │
│  (ntfy)      │     │  │  Static files (public-api)       │    │
│  or built-in │     │  │  /config → plan + server info    │    │
│  WebSocket   │     │  └─────────────────────────────────┘    │
└──────────────┘     └─────────────────────────────────────────┘
```

All location data is E2EE — the server stores ciphertext blobs and never
sees plaintext locations, names, or group data.

## Setup

### 1. Install Appwrite

Follow the [official guide](https://appwrite.io/docs/installation).
Self-hosted Appwrite has no resource limits (Cloud's free tier caps at
1 database, 2 functions, 5 functions soft limit — self-hosted has none).

### 2. Create a project

In the Appwrite console, create a project. Note the project ID and endpoint.

### 3. Register your app

In the Appwrite console → your project → Add Platform → Android.
Use the application ID: `app.paralino.android` (or your renamed ID).

### 4. Provision the schema

```sh
cd backend/provision
APPWRITE_HOST="https://your-server/v1" \
APPWRITE_PROJECT_ID="your-project-id" \
APPWRITE_API_KEY="your-api-key" \
node provision.mjs
```

This creates the database, collections, attributes, and indexes.

### 5. Deploy the function

Package and deploy `backend/functions/api` as an Appwrite Function:
- Runtime: Node 22
- Entrypoint: `src/main.js`
- Execute: `users` (logged-in users only)
- Scopes: `databases.read`, `databases.write`, `documents.read`,
  `documents.write`, `documentsdb.read`, `documentsdb.write`, `users.read`

The function reads its Appwrite connection from injected env vars —
no manual API key needed. The ephemeral key arrives in `x-appwrite-key`.

### 6. Create an API key for the function

The function needs `databases.read/write` and `users.read` scopes.
Appwrite auto-injects a scoped ephemeral key per execution via the
function's `scopes` config.

### 7. Optional: MapTiler premium maps

Set a MapTiler token as a function environment variable to unlock MapTiler
styles (streets, outdoor, dataviz) and labeled hybrid satellite for every
user of your server:

```
Appwrite console → Functions → api → Variables → Add variable
  Key:   MAPTILER_TOKEN
  Value: <your MapTiler token>
```

Clients pick it up on their next config refresh and the "MapLibre Premium"
provider + MapTiler styles appear in Settings → Map provider. Without the
variable everyone gets the free OpenFreeMap styles and keyless satellite.

### Optional: app self-update channel

Set two variables the same way and older clients get a "new version"
prompt on launch (downloaded through the app's built-in updater):

```
  Key:   APP_LATEST_VERSION_CODE    Value: 110
  Key:   APP_DOWNLOAD_URL           Value: https://github.com/blazebsc/whereabouts/releases/latest/download/Whereabouts-latest.apk
```

Bump `APP_LATEST_VERSION_CODE` whenever you publish a new APK. Unset = no
prompts. Members can also check manually: Settings → General → Check for
updates.

### 8. Serve the config endpoint

Copy `backend/public-api/config.json` to any static file server.
It serves the unlimited plan definition and server connection info.

### 8. Set up push notifications (optional)

Install a [UnifiedPush distributor](https://unifiedpush.org/players/distributors/)
on your device — [ntfy](https://ntfy.sh) is the most popular. The app
detects it automatically and offers it in Settings → App settings →
Push Notification Service.

Without a distributor, the app falls back to a built-in WebSocket
connection that runs as a foreground service.

## App setup

1. Install the APK (build `directDebug` or `directReleaseLocal`)
2. Enter your server URL (see below)
3. The app fetches `/config` and self-configures
4. Sign up, skip email verification (or configure SMTP in Appwrite)

#### Which URL to enter

The app fetches `GET {server-url}/config` on first launch. What that URL is
depends on your backend:

- **Self-hosted Appwrite behind your own domain/proxy** — the proxy host
  that routes `/config` to the `api` function (e.g. `https://api.example.com`).
- **Appwrite Cloud, no custom domain** — Cloud auto-provisions a proxy
  domain per project: `https://<project-id>.<region>.appwrite.run`
  (e.g. `https://6b028333001d3d145c31.syd.appwrite.run` — project id and
  region are both visible in the console). `/config` on that host is served
  by your function; no extra setup.

To find the region: it's shown next to the project name in the Appwrite
Console (e.g. `syd`). If `/config` returns an HTML error page, you have the
wrong host — check for `rule_not_found` (no proxy rule for that host) vs
`general_route_not_found` (host fine, wrong path).
5. Create a group, start sharing

## What's unlimited

Everything. The self-hosted plan config sets all limits to 999999
(or -1 for unlimited history). Groups, members, devices, places,
privacy zones, history days — all unlimited.

## What's NOT Google

- **Maps**: MapLibre + your own MapTiler token (optional) or free style
- **Push**: UnifiedPush (ntfy, Sunup, NextPush) or built-in WebSocket
- **Location**: native AOSP LocationManager
- **Crypto**: parasodium (libsodium wrapper)
- **Backend**: Appwrite (self-hosted, open source)

The only `com.google` artifacts in the build are code libraries
(Tink crypto, Accompanist permissions) — no Google services.

## Wire protocol

All routes use the envelope:
```json
{"data": <payload>}          // success (2xx)
{"data": {"type": "...", "message": "...", "code": 400}}  // error (4xx/5xx)
```

See `backend/README.md` for the full wire protocol documentation.
