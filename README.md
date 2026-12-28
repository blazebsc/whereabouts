<h1 align="center">Whereabouts</h1>

<p align="center">
  A self-hostable, fully de-Googled fork of
  <a href="https://github.com/paralino/paralino">Paralino</a> — end-to-end
  encrypted family location sharing, plus a safety stack (SOS, crash
  detection, place alerts) that runs entirely on <em>your</em> server.
</p>

<p align="center">
  <a href="https://github.com/blazebsc/whereabouts/releases">Download (Android APK)</a> |
  <a href="SELF_HOSTING.md">Self-hosting guide</a> |
  <a href="https://huggingface.co/blazebsc/whereabouts-crash-detection">Crash model</a>
</p>

---

## Why this fork

Paralino is open source but its backend is a hosted service. Whereabouts
makes the whole stack yours:

- **Your server, your data.** A single standalone server binary is the entire backend.
  Location, messages, alerts — all E2E encrypted, all stored where you put it.
- **No third-party calls.** No Sentry, no GlitchTip, no Google services, no
  analytics. Maps are MapLibre (self-hosted tiles or your MapTiler key).
  Profile and group photos are client-encrypted before upload (opaque blobs on
  your server).
- **Single-URL setup.** The app asks for your server URL on first launch and
  configures itself.

## What it does

Everything Paralino's de-Googled edition does — real-time location, E2EE
groups, personal space, privacy zones, history, battery alerts — plus a
safety stack built for the fork:

### Safety

- **SOS button** — one press alerts every group member (in-app + push) and
  optionally texts pre-configured emergency numbers by SMS.
- **Crash detection** — a three-layer stack, tuned to *not* cry wolf:
  1. **Rule gates** arm only at driving speed, then require a G-impact,
     a velocity drop (delta-v), and post-impact stillness — all together.
     Shaking the phone, roller coasters, and potholes trip one gate, not four.
  2. **A 44 KB on-device neural net** confirms the crash signature. Trained
     on 22,603 real verified collisions ([VZCrash](https://huggingface.co/datasets/vzc-research-chapter/VZCrash),
     CC-BY-NC) with real phone motion as negatives. At its shipped operating
     point it catches 100% of 786 held-out real crashes.
  3. **A full-screen "Are you OK?" countdown.** Dismiss with one tap; the
     model can extend it, never cancel the alert. Ignoring it escalates to SOS.
- **Place alerts** — geofence entry/exit notifications per group member.
- **Check-ins** — share a status ("home safe") that rides the encrypted
  device status for a set time.
- **Driving reports, distance & ETA, device network info (dual-SIM aware).**

### Model updates

Settings → *Crash model* pulls improvements from the
[model repo on Hugging Face](https://huggingface.co/blazebsc/whereabouts-crash-detection)
by default. Any architecture-compatible model URL works — downloads are
validated for size and loadability before they can ever activate, and
*Reset to bundled* is one tap away.

### Help make the model better

Settings → *Record safety data* logs your accelerometer/gyro/pressure/GPS
to a CSV while you drive (with an ongoing notification). Share the file,
and real phone-mount driving data — the one thing no public dataset has —
goes back into the next training run.

## Install (Android)

Grab the APK from [Releases](https://github.com/blazebsc/whereabouts/releases/latest)
(`Whereabouts-latest.apk`). The app self-updates when your server's
`APP_LATEST_VERSION_CODE` is bumped (see [SELF_HOSTING.md](SELF_HOSTING.md)).

**SHA-256** signing certificate:
```
95:D7:50:2D:CF:B5:FD:A4:D9:97:DC:1E:BA:44:F8:2C:60:78:C3:B4:BB:29:49:5B:CD:2F:46:AF:45:8D:58:AB
```

## Self-hosting

The short version: build the Laravel-for-Go server in `server/backend/`,
run it with an admin token, put TLS in front. Full walkthrough in
**[SELF_HOSTING.md](SELF_HOSTING.md)**.

## Building from source

Kotlin Multiplatform: Android (fully functional) + iOS (shareable code,
parity in progress).

```bash
git clone https://github.com/blazebsc/whereabouts.git
cd whereabouts
./gradlew :androidApp:assembleDirectDebug   # debug APK (direct = de-Googled flavor)
./gradlew :androidApp:installDirectDebug    # install on a connected device
```

The debug build uses the `app.whereabouts.android.dev` application id and
asks for your server URL on first launch. Release builds need a keystore —
see `user.properties.example` for the expected keys.

### Machine learning

The crash-confirmation model lives in `ml/`: `prepare_data.py` builds the
dataset (VZCrash real crashes + multisensor/S23 phone negatives + synthetic
hard negatives), `train.py` trains and exports, `bake_threshold.py` tunes
and bakes the recall-favoring decision threshold. A GPU is optional but
quick. Current model: 44K params / 171 KB, Conv1d over a (3, 400) accel
window at 50 Hz.

## Credits

- [Paralino](https://github.com/paralino/paralino) — the upstream project
  (AGPL-3.0). Whereabouts is a fork; the original team did the heavy lifting.
- [VZCrash](https://huggingface.co/datasets/vzc-research-chapter/VZCrash) —
  the real-crash IMU dataset behind the model
  ([paper](https://arxiv.org/abs/2606.06074), ITSC 2026).
- [WISDM](https://www.cis.fordham.edu/wisdm/dataset.php) — real phone-motion
  negatives.
- [InterestingITS smartphone-in-vehicle dataset](https://huggingface.co/datasets/InterestingITS/smartphone_in_vehicle_multisensor) —
  real Galaxy S10 in-vehicle negatives (CC-BY-4.0).

## License

**GNU Affero General Public License v3** — same as upstream. The crash model
is trained on CC-BY-NC data; the weights and the app are non-commercial use.
