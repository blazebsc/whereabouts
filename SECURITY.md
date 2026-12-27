# Security Policy

## Reporting a Vulnerability

Please do not open public GitHub issues for security vulnerabilities.

Use GitHub's private vulnerability reporting (**Security → Report a vulnerability**)
on the repository, which opens a private advisory visible only to the maintainer.
Upstream Paralino also lists **security@paralino.com**; reports affecting the
shared client or the wire contract can be sent there as well.

Include the affected component (server backend, Android, iOS, desktop, crypto,
crash detection), version/commit, reproduction steps, and impact. Do not include
real location data, keys, or production credentials in reports.

We aim to acknowledge reports within 2 working days, confirm scope and severity
within 7 days, and coordinate disclosure after a fix is available. We support and
patch the latest release; please reproduce on the latest version before reporting.
Raw automated scanner output without a demonstrated impact is out of scope.

## Threat Model

Whereabouts (this fork) is a self-hosted, end-to-end encrypted location-sharing
app. The server is treated as **honest-but-curious at best**: a compromised or
malicious server operator, a stolen database, or a network attacker must not learn
plaintext location history, messages, profile data, or encryption keys.

### Assets

- User private/identity keys and group symmetric keys (client-side only).
- Plaintext locations, location history, places, privacy zones, personal codes,
  and member profile data.
- Profile/group images (encrypted client-side before upload).
- Session credentials and server admin credentials.
- Account metadata: email-derived opaque IDs (`@wbd.invalid`), device/session
  records, group membership IDs, push queue rows, blob sizes and timestamps.

### Trust boundaries and attacker capabilities

| Adversary | Capability | Mitigation |
| --- | --- | --- |
| Network attacker | Intercept/modify HTTP, downgrade TLS | TLS via reverse proxy; `Secure` cookies, HSTS over HTTPS; trusted `X-Forwarded-*` accepted only from loopback/private proxies |
| Malicious/compromised server operator | Read DB, serve modified clients/config, inspect traffic | All sensitive fields are E2EE ciphertext created on-device; server never receives keys; clients pin/verify the server origin; server holds only hashes of login keys/session tokens |
| Database theft / backup leak | Offline read of SQLite DB or backup | Passwords/login keys are Argon2id; sessions are SHA-256 hashes; DB and backups are `0600`; sensitive content is ciphertext. Off-host backups should still be encrypted (see `SELF_HOSTING.md`) |
| Internet scanner / bot | Hit API endpoints, brute force, resource exhaustion | Rate limits persisted in SQLite (login per-IP and per-email, signup, admin login), Argon2 worker semaphore, per-route body limits, panic recovery, default-deny TablesDB allowlist, security headers |
| Malicious authenticated user | Access other users'/groups' rows or docs | Ownership/membership authorization on every route, default-deny TablesDB, server-side IDs, transactional cascades; IDs are unguessable 128-bit values |
| Malicious group member | Read data outside the group, keep access after removal | Group keys are rotated on member removal/key reset; revoked sessions force clients to re-authenticate; removed-member data is filtered server-side |
| Stolen browser session/admin cookie | Act as admin or user | `HttpOnly`, `SameSite=Strict`, `Secure` over HTTPS cookies; admin session cookie is a random token stored only as hash, 30-minute sliding idle timeout plus configurable absolute TTL; optional TOTP 2FA on admin login; logout/revoke deletes server rows |
| Malicious model update (crash detection) | Serve a crafted crash model file | Bundled model + size/spec validation before activation (weights only, no code); HTTPS download default from the project Hugging Face repo |

### Explicit non-goals

- Compromised device, rooted/jailbroken OS, or malware with app/root access.
- A malicious group member who legitimately received keys and plaintext.
- Recipient-device compromise or screenshots.
- Metadata/traffic analysis (the server necessarily sees request timing, sizes,
  IP addresses, and which ciphertext IDs exist). Minimize by using a proxy/VPN
  and narrow history retention limits.
- Availability against a determined network-level DDoS or a host operator who
  can shut the server down.
- Compromise of a user's password on a device that lacks disk encryption.

## Hardening Implemented in This Fork

**Authentication & sessions**
- Argon2id login-key hashing with bounded concurrency; constant-time comparisons.
- Opaque session tokens persisted hashed (SHA-256); renew changes the token.
- Password/email reset revokes other sessions (unless the client explicitly keeps
  them); changing keys or resetting account revokes sessions.
- Admin panel refuses weak `ADMIN_TOKEN` (<16 chars) and disables itself rather
  than booting insecure; admin login rate-limited in SQLite with 300 ms delay on
  failure; separate `a_session_admin` cookie; optional TOTP (`ADMIN_TOTP_SECRET`);
  30-minute idle timeout + configurable absolute session lifetime.
- Recovery email deliberately unavailable (`passwordResetEnabled=false`); account
  identities are opaque `@wbd.invalid` values.

**Authorization & data handling**
- Explicit ownership/group-membership checks on groups, members, places,
  privacy zones, history, keys, ping events, timed shares, personal codes, and
  storage blobs.
- TablesDB exposes only an allowlisted set of tables; unknown/relationship tables
  are hidden by default.
- Cascading deletes in transactions clean up dependent rows, sessions, and
  uploaded blobs (group delete, account delete, member removal).
- Encrypted blob storage API (`profiles` owner-only, `groups` member-only) with
  file-ID validation, 5 MB per-file cap, no envelope rewriting on binary
  downloads, and audit records.
- Plan limits enforced server-side (`groupsLimit`, `membersLimit`, `devicesLimit`,
  `placesLimit`, `privacyZonesLimit`, `personalPlacesLimit`, `personalDevicesLimit`,
  `paralinoIdsLimit`, history retention windows) and enforced nightly by the
  scheduler for history/personal-history/timed shares/location focus rows.

**Transport & runtime**
- Request body limits per route; panic recovery; API and admin security headers
  (`nosniff`, `no-referrer`, `DENY`, CSP on admin, HSTS when HTTPS).
- Proxy trust restricted to loopback/private peers; framework proxy config matches.
- SQLite DB/WAL/SHM and backup snapshots `0600`; systemd/k3s units run unprivileged
  with hardening directives; off-host backup guidance uses encryption.

**Operational tooling**
- Nightly VACUUM INTO backup (newest 5 kept) + `db:restore` offline restore with
  integrity/schema validation and an automatic pre-restore snapshot.
- Scheduled prunes for sessions, expired push notifications, expired timed shares,
  stale location-focus rows, and history beyond the plan's retention window.
- Durable `admin_audit` trail covering admin actions and sensitive client actions
  (group/member/place/zone/share/device deletes, key updates/rotations, account
  create/email/password/reset/delete, storage upload/delete).
- CI: `gofmt` check, `go vet`, `go test -race ./...`, `govulncheck`, admin UI
  `pnpm audit`, debug APK build. On-device crash model updates are size- and
  load-validated.

## Self-Hoster Checklist

1. Terminate TLS in front of the server; never expose the backend port directly.
2. Use a random `ADMIN_TOKEN` (`openssl rand -hex 32`) and enable admin 2FA
   (`ADMIN_TOTP_SECRET`) before exposing the panel.
3. Keep the host patched, restrict SSH/firewall, and run the provided hardened
   systemd unit or read-only container.
4. Keep `-wal`/`-shm` and backups on owner-only storage; store off-host backups
   encrypted (e.g. `age`) and test `db:restore` periodically.
5. Set realistic plan retention limits; lower `sessionTTLDays`/`adminSessionHours`
   if you want shorter sessions.
6. Review `/admin/api/audit` after suspicious activity and revoke sessions/keys as
   needed.

## Out of Scope / Known Residual Risks

- Push notifications necessarily carry a wake-up payload; app content stays
  encrypted, but push providers see notification timing/device tokens.
- SMS SOS escalations go through the carrier and reveal the configured phone
  numbers to the carrier.
- Custom crash-model URLs configured by a user are trusted after size/spec
  validation; only use model files you trust over HTTPS.
- This is a fork of Paralino; vulnerabilities in third-party libraries should be
  reported upstream as well as here.
