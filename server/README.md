# Whereabouts Server (Go)

A single-binary, dependency-free backend implementing the Whereabouts wire
contract with no external backend service. Speaks the exact JSON envelope the Android app
parses; all user data stays end-to-end encryp9Tted (the server is a ciphertext
relay and holds no decryption keys by design).

## Run

```sh
./whereabouts-server -addr :8081 -db /data/whereabouts.db
# or
docker run -p 8081:8081 -v whereabouts-data:/data ghcr.io/blazebsc/whereabouts-server
```

Point the app at `http://your-host:8081` during onboarding.

## Status

Foundation milestone: envelope, sessions, `/config`, `/login`, health.
The remaining contract routes (68 total, see
`backend/functions/api/src/main.js`) port incrementally behind the same
router; the SQLite schema is the mechanical port of `provision.mjs`
(`internal/store/schema.sql`).

## Contract sources

- Routes: `backend/functions/api/src/main.js`
- Schema: `backend/provision/provision.mjs`
- Envelope: `backend/functions/api/src/lib/envelope.js` exact shapes, do not "improve"
