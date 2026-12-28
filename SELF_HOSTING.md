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
sessions, week-old push notifications, expired timed shares, stale
location-focus rows, and history beyond the active plan's retention window
(definitions in `server/backend/commands/schedule.go`, inspect with
`schedule:list`). To run it in production, add one cron entry that invokes
the scheduler every minute from the directory containing `.env`:

```cron
* * * * * cd /path/to/server/backend && ./whereabouts-server schedule:run >> /dev/null 2>&1
```

### Backups: off-host copy and restore drill

Backups contain account metadata and ciphertext (never plaintext locations or
passwords), but they still belong off-host and encrypted. Example nightly
off-host copy with [`age`](https://age-encryption.org) and `rclone`:

```sh
#!/bin/sh
set -eu
LATEST=$(ls -t /var/lib/whereabouts/whereabouts-backup-*.db | head -n 1)
age -r age1replacewithyourrecipientpublickey "$LATEST" \
  | rclone rcat "backup-remote:whereabouts/$(basename "$LATEST").age"
```

Put the recipient public key on the server; keep the private identity offline.
Restore is an offline operation (stop the service first):

```sh
age -d -i age-key.txt whereabouts-20260101-030000.db.age > /tmp/restore.db
systemctl stop whereabouts
/path/to/whereabouts-server db:restore /tmp/restore.db
systemctl start whereabouts
```

`db:restore` validates SQLite integrity and the core schema before touching the
live file, writes a pre-restore snapshot next to the DB, removes stale
`-wal`/`-shm` sidecars, and swaps the database atomically. The restored schema
is migrated on next boot. Practice this drill periodically on a copy.

### Offline speed-limit packs (optional)

The app can show OSM speed limits on the speed bubble and highlight
over-limit speeds. Lookups run entirely on-device — the client downloads one
regional pack from the backend (`GET /speed-limits/pack`) and never sends
coordinates for lookup.

Generate a pack from OpenStreetMap `maxspeed` data (ODbL, (c) OpenStreetMap
contributors) with the bundled tool:

```sh
python3 tools/speedlimit_pack.py --bbox 52.35,4.85,52.39,4.95 -o speed-limits.txt
# then set on the server and restart:
SPEED_LIMIT_PACK_PATH=/var/lib/whereabouts/speed-limits.txt
```

Users load it in Settings → General → Speed limits (default URL is your
server's `/speed-limits/pack`). Edit the URL in that dialog for a custom host.

### Place search & map privacy

Place search (`POST /v1/places/search`) is **disabled by default** so the
server never silently forwards addresses or coordinates to a third-party
geocoder. While disabled it returns `{"results": [], "disabled": true}`
without any outbound request, and the app tells users to pick the location on
the map instead. To enable it, run your own
[Photon](https://github.com/komoot/photon) instance and set **Photon URL** in
the admin panel (or `PHOTON_URL` in `.env` at boot), e.g.
`http://photon:2322`. The configured URL must be `http(s)`, and clearing it
disables search again immediately. Users can also turn off sending their
coarse location (2 decimal places) with place searches in Settings → Place
search.

Map tiles are fetched directly by each device through MapLibre, not proxied by
the server. Default styles use OpenFreeMap (`tiles.openfreemap.org`);
configuring a MapTiler token switches styles and satellite imagery to
MapTiler, and the keyless satellite fallback uses ESRI World Imagery. Those
requests reveal the user's IP address and viewed map area to the tile
provider, independently of E2EE location data. For full network privacy,
leave the MapTiler token empty and use custom HTTPS style/tile URLs in the
app's map settings pointing at self-hosted tiles.

### Encrypted profile & group photos

Profile photos, group images and per-group member avatars are processed on the
device (center-cropped to a 512 px JPEG) and encrypted with a fresh
XChaCha20-Poly1305 key per image before upload. The image key lives only inside
the existing E2EE `ImageModel` stored in encrypted group/member/profile data;
the server stores opaque ciphertext in `storage_files` (max 5 MB) and never
receives keys or plaintext pixels.

- Own profile photo: `PATCH /v1/account/prefs` accepts `imageData` (base64
  ciphertext), stores it in the `profiles` bucket (owner-only download) and
  records only `imagePath` in the user's prefs.
- Group image and member profile photo: `POST/PATCH /v1/groups` and
  `PATCH /v1/members` accept `groupImageData`/`memberImageData` plus
  `imagePath` to keep or clear; blobs go into the `groups` bucket scoped to the
  group (only group members can download; outsiders get 404).
- The app downloads only paths referenced by local rows, caches decrypted
  images in memory and ciphertext under the app's private data directory, and
  removes unreferenced/temporary files on start and logout (logout also wipes
  the on-disk cache). Profile updates propagate an encrypted copy of the photo
  to each group membership row, so circle members can see it without exposing
  the owner-only profile blob.
- Existing installs migrate the client database automatically to schema v33
  (adds image path columns) and the server to schema version 7.

### Offline key recovery kit

Because recovery email is unavailable, users can export an **offline master
key recovery kit** from Settings → General → *Master key recovery kit*. The
kit contains the user's master key and identity key record encrypted with a
separate recovery passphrase (Argon2id + XChaCha20-Poly1305) and is shown as
armored text, a QR code (when it fits), and can be saved to a file or printed.
The plaintext keys never leave the device and are never sent to the server.

To restore, sign in (or reset keys) and use *Restore kit* with the current
account password. The recovered identity key becomes active, a fresh key is
wrapped under the current password and uploaded as ciphertext, and both the
recovered legacy key versions and the account's previous key versions are
retained in the encrypted key record so older groups/history/places can be
decrypted again. Restoring reactivates the kit's identity key; if the account
was reset and already joined new groups with a newer identity, those groups
may require the newer identity instead. Store kits offline (password manager
attachment, encrypted USB, printed copy in a safe) and practice a restore
drill before relying on it.

### Crash detection & emergency settings

Settings → General includes fork safety controls on all platforms: crash
detection opt-in and limitations, two-wheeler mode, emergency SMS contacts,
optional emergency-number auto-dial (Android `CALL_PHONE` if granted, otherwise
dialer; iOS `tel:` prompt), and offline speed limits. Crash detection arms only
while driving; poor GPS accuracy and noisy sensor baselines are rejected, and
the shared detector requires impact + velocity drop + stillness (coaster rides
and hard braking are filtered). It is a best-effort aid, not a guarantee.

Circle SOS acknowledgements: when a member taps **I'm responding** on an SOS
notification, the server stores the acknowledgement in `sos_alerts` and sends
a `sos_ack` push to the sender and the rest of the circle.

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
Optionally protect admin login with TOTP 2FA: generate a base32 secret
(`head -c 20 /dev/urandom | base32 | tr -d '='`), set `ADMIN_TOTP_SECRET` in
the environment, restart, and add the secret to your authenticator app. The
operator login screen then requires the 6-digit code. Admin sessions expire
after 30 minutes idle, plus the absolute `adminSessionHours` setting (1-168 h).

From there you control, among other things:

- **Registration open/closed**, maintenance mode, email feature toggle
- **Session TTL**, admin session lifetime, max share hours, history jitter
- **Bulk location threshold**, plan grace period, default plan
- **Plans** — limits and feature flags served to every client
- **Photon URL** — self-hosted geocoder for place search. Empty (default)
  disables remote place search entirely; no third-party geocoder is ever
  contacted. `PHOTON_URL` in `.env` overrides it at boot.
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
  (persisted in SQLite), uses a separate `a_session_admin` cookie, times out
  after 30 minutes idle, and supports optional TOTP 2FA via
  `ADMIN_TOTP_SECRET` (plus optional action in `admin_audit`).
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
  and ciphertext (but never plaintext locations or passwords). Restore with
  `db:restore` while stopped; it validates the file, snapshots the current DB
  first, and removes stale WAL/SHM sidecars.
- **Geocoder privacy**: no third-party Photon default is baked in. Place
  searches only leave the server when an operator explicitly configures a
  self-hosted Photon URL, and the server validates that URL and rejects
  non-HTTP schemes. Map tile requests go directly from the device to the tile
  host (see *Place search & map privacy* above).
- **Encrypted blob storage**: profile, group and member avatar images are
  uploaded as opaque ciphertext (`/v1/storage/buckets/{profiles|groups}/files/...`);
  `profiles` blobs are owner-only, `groups` blobs are group-member-only,
  capped at 5 MB, and cleaned up by group/account cascades. Uploads through
  the profile/group/member update routes are scoped to the authenticated
  owner/group role. The server never holds image keys or plaintext pixels.
- **Plan enforcement & retention**: plan limits are enforced on creates
  (groups/members/devices/places/zones/personal devices/personal codes) and
  history uploads older than the retention window are dropped; the nightly
  `prune-data` job enforces the same window for stored history, timed shares,
  and stale focus rows.
- **Audit trail**: destructive and sensitive actions (group/member/place/zone/
  share/device deletes, key updates/rotations, account create/email/password/
  reset/delete, storage upload/delete, and all admin mutations) are recorded in
  `admin_audit` and visible in the panel's Audit page.
- **Headers**: API/admin responses send `X-Content-Type-Options: nosniff`,
  `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` (plus a CSP on the
  admin panel) and HSTS over HTTPS. Request bodies are size-limited per route.
- **Verification**: CI runs `gofmt` check, `go vet ./...`,
  `go test -race ./...`, `govulncheck ./...` and `pnpm audit` for the admin
  panel. See `SECURITY.md` for the threat model and hardening checklist.
