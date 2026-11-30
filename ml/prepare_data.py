#!/usr/bin/env python3
"""
Builds the crash-confirmation training set.

Channels: 6 — accel xyz (m/s²) + gyro xyz (rad/s), (6, 400) @ 50 Hz.

Positive class  : REAL crashes from VZCrash (100 Hz vehicle IMU, downsampled)
                  with mount-softness augmentation (axis permute, low-pass,
                  cross-axis bleed) to bridge vehicle-IMU → phone gap, plus a
                  small set of synthesized FMVSS phone-mount pulses.
Negative classes: VZCrash near-miss + normal-driving events (the hard set),
                  real S23 phone recordings, synthetic hard negatives
                  (pothole, hard brake, phone drop, bumpy road, door slam).

WISDM is dropped: no gyroscope, and the detector only runs while driving.
The model is a CONFIRMATION layer for the rule-based detector, which has
already gated on impact + delta-v + stillness.
"""
import math
import random
import numpy as np

SEED = 42
random.seed(SEED)
np.random.seed(SEED)

FS = 50                 # model sample rate (Hz) — matches real phone sensors
WINDOW_SEC = 8          # 4 s pre-impact + 4 s post
WINDOW = FS * WINDOW_SEC
GRAVITY = 9.81
CH = 6                  # accel xyz + gyro xyz


# ---------------------------------------------------------------- utilities
def rotation_matrix():
    """Random 3D rotation applied so the impact axis is arbitrary (phone orientation)."""
    a, b, c = (random.uniform(0, 2 * math.pi) for _ in range(3))
    ca, sa = math.cos(a), math.sin(a)
    cb, sb = math.cos(b), math.sin(b)
    cc, sc = math.cos(c), math.sin(c)
    rx = np.array([[1, 0, 0], [0, ca, -sa], [0, sa, ca]])
    ry = np.array([[cb, 0, sb], [0, 1, 0], [-sb, 0, cb]])
    rz = np.array([[cc, -sc, 0], [sc, cc, 0], [0, 0, 1]])
    return rz @ ry @ rx


def resample(signal, src_hz, dst_hz=FS):
    n_out = max(2, int(len(signal) * dst_hz / src_hz))
    x = np.arange(len(signal))
    return np.interp(np.linspace(0, len(signal) - 1, n_out), x, signal)


def add_gravity_and_noise(sig, rotation, noise_g=0.04):
    g = rotation @ np.array([0.0, 0.0, GRAVITY])
    noise = np.random.normal(0, noise_g * GRAVITY, (len(sig), 3))
    return sig + g + noise


def downmix(sig):
    """(N,C) → (C,N) transposed view for windowing."""
    return sig.T.copy()


def gyro_context(n):
    """Plausible phone gyro context: slow drift + sensor noise (rad/s)."""
    t = np.arange(n) / FS
    g = np.random.normal(0, 0.08, (n, 3))
    g += 0.1 * np.sin(2 * np.pi * 0.3 * t + random.uniform(0, 6))[:, None]
    return g


def gyro_impact(n, pos, mag):
    """Damped rotational transient at an impact (rad/s), like a phone being
    knocked about in its mount."""
    g = gyro_context(n)
    tail = n - pos
    for ax in range(3):
        t = np.arange(tail) / FS
        g[pos:, ax] += (mag * random.uniform(0.3, 1.0) * random.choice([-1, 1])
                        * np.exp(-t / 0.15) * np.sin(2 * np.pi * random.uniform(8, 15) * t))
    return g


def augment_mount(acc, gyro):
    """Simulate phone-mount effects on vehicle-IMU data: random axis
    permutation with sign flips, soft-mount low-pass, cross-axis bleed,
    and gyro AMPLITUDE scaling — the chassis IMU whips at tens of rad/s
    in a crash (median peak 59 rad/s in VZCrash) while a phone in a mount
    sees a fraction of that. Without the scale-down the model learns
    "huge gyro = crash" and misses phone-scale crashes.
    The low-pass kernel maxes at 3 samples (60 ms @ 50 Hz): a real mount
    sits near 15-30 ms, and heavier smoothing erases the crash pulse."""
    perm = random.sample(range(3), 3)
    signs = [random.choice([-1, 1]) for _ in range(3)]

    def xf(sig):
        out = sig[:, perm] * signs
        k = random.choice([1, 1, 2, 3])
        if k > 1:
            sm = np.zeros_like(out)
            for i in range(k):
                sm += np.roll(out, i, axis=0)
            out = sm / k
        bleed = random.uniform(0, 0.1)  # cross-axis leak
        return out + bleed * np.roll(out, 1, axis=1)

    gscale = random.uniform(0.1, 0.6)
    return xf(acc), xf(gyro) * gscale


def windows_from(signal_Cn, window=WINDOW, stride=WINDOW // 2):
    out = []
    for start in range(0, len(signal_Cn[0]) - window + 1, stride):
        out.append(signal_Cn[:, start:start + window])
    return out


# ------------------------------------------------- synthesis: crash + events
def crash_pulse(duration_ms=None, peak_g=None):
    """FMVSS 208-style frontal crash deceleration: haversine pulse + structural
    ringing + mount low-pass, per the published corridor (20-28 G, 80-120 ms)."""
    duration_ms = duration_ms or random.uniform(80, 120)
    peak_g = peak_g or random.uniform(20, 28)
    n = int(duration_ms / 1000 * 1000)  # 1 kHz internal
    t = np.linspace(0, duration_ms / 1000, n)
    # haversine deceleration pulse
    pulse = peak_g * 0.5 * (1 - np.cos(2 * np.pi * t / (duration_ms / 1000)))
    # vehicle structural ringing: 35 Hz damped oscillation
    ringing = np.random.uniform(2, 5) * np.sin(2 * np.pi * 35 * t) * np.exp(-t / 0.03)
    sig = (pulse + ringing) * GRAVITY
    # phone-mount low-pass (~35 Hz) applied by simple moving average
    k = max(1, int(1000 / 35))
    sig = np.convolve(sig, np.ones(k) / k, mode="same")
    return sig  # 1 kHz, single axis (deceleration direction)


def embed_impact(context_3xn, fs, impact_signal_1k):
    """Embed a crash pulse mid-context with a random orientation + delta-v."""
    rot = rotation_matrix()
    n_imp = len(impact_signal_1k)
    imp = resample(impact_signal_1k, 1000, fs)
    imp_3 = (rot @ np.vstack([imp, np.zeros_like(imp), np.zeros_like(imp)])).T

    ctx = context_3xn.copy()
    n = ctx.shape[0]
    start = n // 2 - n_imp // 2
    end = min(n, start + len(imp_3))
    ctx[start:end] += imp_3[: end - start]

    # delta-v: velocity drop across the impact — decelerate the driving-noise
    # amplitude slightly after impact (car has stopped)
    half = ctx.shape[0] // 2
    ctx[half:] *= 0.15
    return ctx


def driving_context(seconds):
    """Simulated driving: gravity (random orientation) + road noise + engine vibration."""
    n = int(seconds * FS)
    rot = rotation_matrix()
    t = np.arange(n) / FS
    road = np.random.normal(0, 0.12, (n, 3))
    engine = 0.03 * np.sin(2 * np.pi * random.uniform(8, 14) * t)[:, None] * np.ones((1, 3))
    g = (rot @ np.array([0.0, 0.0, GRAVITY]))[None, :]
    return g + road + engine


def stationary_context(seconds):
    n = int(seconds * FS)
    rot = rotation_matrix()
    g = (rot @ np.array([0.0, 0.0, GRAVITY]))[None, :]
    return g + np.random.normal(0, 0.03, (n, 3))


# --------------------------------------------------------- synthetic events
def synth_pothole(ctx):
    """Sharp 3-5 G spike + damped ringing; driving continues (no delta-v)."""
    ctx = ctx.copy()
    n = ctx.shape[0]
    pos = n // 3
    spike_n = int(0.04 * FS)
    rot = rotation_matrix()
    spike = np.random.uniform(3, 5) * GRAVITY
    t = np.linspace(0, math.pi, spike_n)
    wave = spike * np.sin(t)
    imp = (rot @ np.vstack([wave, np.zeros_like(wave), np.zeros_like(wave)])).T
    ctx[pos:pos + spike_n] += imp
    return ctx


def synth_hard_brake(ctx):
    """Sustained -0.5 g along travel axis for 1.5 s; no impact spike."""
    ctx = ctx.copy()
    n = ctx.shape[0]
    rot = rotation_matrix()
    brake_n = int(1.5 * FS)
    pos = min(n // 3, n - brake_n)
    brake = -0.5 * GRAVITY * np.ones(brake_n) * np.hanning(brake_n) * 2
    ctx[pos:pos + brake_n] += (rot @ np.vstack([brake, np.zeros_like(brake), np.zeros_like(brake)])).T
    return ctx


def synth_phone_drop():
    """5-10 G brief spikes + bounces while parked (no delta-v — speed ~0)."""
    ctx = stationary_context(WINDOW_SEC / FS)
    rot = rotation_matrix()
    for bounce_t in (0.3, 0.45, 0.65):
        spike_n = int(0.03 * FS)
        pos = int(bounce_t * FS)
        spike = np.random.uniform(5, 10) * GRAVITY * np.hanning(spike_n)
        imp = (rot @ np.vstack([spike, np.zeros_like(spike), np.zeros_like(spike)])).T
        pos = min(pos, ctx.shape[1] - spike_n)
        ctx[pos:pos + spike_n] += imp
    return ctx


def synth_bumpy_road(ctx):
    """Repeated 0.5-2 G oscillation; driving continues."""
    ctx = ctx.copy()
    n = ctx.shape[0]
    t = np.arange(n) / FS
    bump = np.random.uniform(0.5, 2.0) * GRAVITY * np.sin(2 * np.pi * np.random.uniform(3, 6) * t)
    rot = rotation_matrix()
    ctx += (rot @ np.vstack([bump, bump * 0.3, -bump * 0.5])).T
    return ctx


def synth_door_slam(ctx):
    """2-6 G spike while parked."""
    ctx = ctx.copy()
    rot = rotation_matrix()
    spike_n = int(0.05 * FS)
    pos = ctx.shape[1] // 2
    spike = np.random.uniform(2, 6) * GRAVITY * np.hanning(spike_n)
    ctx[pos:pos + spike_n] += (rot @ np.vstack([spike, np.zeros_like(spike), np.zeros_like(spike)])).T
    return ctx


# ------------------------------------------------------------ WISDM loader
def load_wisdm():
    """Real phone motion at 20 Hz: dict activity → (N,3) accel array in m/s²."""
    if not __import__("os").path.exists(WISDM_LOCAL):
        urllib.request.urlretrieve(WISDM_URL, WISDM_LOCAL)
    rows = {}
    with tarfile.open(WISDM_LOCAL) as tar:
        raw = tar.extractfile("WISDM_ar_v1.1/WISDM_ar_v1.1_raw.txt").read().decode()
    for line in io.StringIO(raw):
        parts = line.strip().rstrip(";").split(",")
        if len(parts) != 6:
            continue
        try:
            activity, x, y, z = parts[1], float(parts[3]), float(parts[4]), float(parts[5])
        except ValueError:
            continue
        rows.setdefault(activity, []).append([x, y, z])
    out = {}
    for activity, samples in rows.items():
        arr = np.array(samples) * GRAVITY  # WISDM stores in g
        out[activity] = arr
    return out


# ------------------------------------------------------------------ dataset
def build_dataset():
    train_x, train_y = [], []
    val_x, val_y = [], []

    def add(sig_Cn, label, split="train"):
        if sig_Cn.shape[0] not in (3, 6) or sig_Cn.shape[0] > sig_Cn.shape[1]:
            sig_Cn = sig_Cn.T  # (N, C) row-oriented → (C, N)
        for w in windows_from(sig_Cn):
            (train_x if split == "train" else val_x).append(w)
            (train_y if split == "train" else val_y).append(label)

    def split_sig(sig, train_frac=0.8):
        cut = int(len(sig[0]) * train_frac)
        return sig[:, :cut], sig[:, cut:]

    # ---- negatives: synthetic hard negatives (the false-positive set)
    # accel synthesized as before; gyro is plain context (negatives don't
    # need event-correlated rotation)
    hard = [
        synth_pothole(driving_context(WINDOW_SEC)),
        synth_hard_brake(driving_context(WINDOW_SEC)),
        synth_phone_drop(),
        synth_bumpy_road(driving_context(WINDOW_SEC)),
        synth_door_slam(stationary_context(WINDOW_SEC / FS)),
    ]
    for i, sig in enumerate(hard):
        # jitter the context so no two are identical
        acc = sig + np.random.normal(0, 0.05 * GRAVITY, sig.shape)
        ev6 = np.hstack([acc, gyro_context(len(acc))])
        add(ev6.T, 0)
        acc2 = sig + np.random.normal(0, 0.05 * GRAVITY, sig.shape)
        ev6b = np.hstack([acc2, gyro_context(len(acc2))])
        add(ev6b.T, 0, "val")

    # ---- negatives: REAL driving data from the S23 (6-channel CSVs)
    import csv as csv_mod
    for csv_file in ("drive_home.csv", "drive_trip.csv"):
        try:
            rows = []
            with open(csv_file) as f:
                for r in csv_mod.DictReader(f):
                    try:
                        rows.append([float(r[c]) for c in
                                     ("accel_x", "accel_y", "accel_z",
                                      "gyro_x", "gyro_y", "gyro_z")])
                    except (ValueError, KeyError):
                        pass
            if len(rows) < WINDOW:
                continue
            sig = np.array(rows, dtype=np.float32).T  # (6, N)
            tr, va = split_sig(sig)
            for w in windows_from(tr):
                train_x.append(w)
                train_y.append(0)
            for w in windows_from(va):
                val_x.append(w)
                val_y.append(0)
        except Exception:
            pass

    # ---- negatives: REAL phone-in-vehicle (multisensor dataset, Galaxy S10
    # on a windshield mount in a VW Golf). Accelerometer.csv is LINEAR accel
    # in m/s² (gravity stripped) — add Gravity.csv back so the channels match
    # everything else; gyro is rad/s. ~217 Hz → 50 Hz.
    def load_multisensor():
        import csv as csv_mod
        import glob as glob_mod
        events = []
        for acc_fn in sorted(glob_mod.glob("multisensor/VW_Golf/urban/rec*_Accelerometer.csv")):
            rec = acc_fn.replace("_Accelerometer.csv", "")
            grv_fn = rec + "_Gravity.csv"
            try:
                def load_cols(fn):
                    t, xyz = [], []
                    with open(fn) as f:
                        for r in csv_mod.DictReader(f):
                            t.append(float(r["seconds_elapsed"]))
                            xyz.append([float(r["x"]), float(r["y"]), float(r["z"])])
                    return np.array(t), np.array(xyz, dtype=np.float32)

                ta, acc_lin = load_cols(acc_fn)
                tg, grav = load_cols(grv_fn)
                # grid the faster stream onto the slower one's timestamps
                total = np.stack([
                    acc_lin[:, k] + np.interp(ta, tg, grav[:, k]) for k in range(3)
                ], axis=1)  # (N, 3) m/s² incl. gravity
                tg2, gyro = load_cols(rec + "_Gyroscope.csv")
                gyro = np.stack([
                    np.interp(ta, tg2, gyro[:, k]) for k in range(3)
                ], axis=1)  # (N, 3) rad/s
                # ~217 Hz → 50 Hz by block-averaging blocks of 4 (ceil-trimmed)
                n = (len(total) // 4) * 4
                ev6 = np.hstack([
                    total[:n].reshape(-1, 4, 3).mean(axis=1),
                    gyro[:n].reshape(-1, 4, 3).mean(axis=1),
                ])
                events.append(ev6)
            except Exception as e:
                print(f"  multisensor {rec}: skipped ({e})")
        return events

    ms_events = load_multisensor()
    print(f"  multisensor: {len(ms_events)} events, "
          f"{sum(len(e) for e in ms_events) / 50:.0f} s total")
    for ev6 in ms_events:
        tr, va = split_sig(ev6.T.copy())
        for w in windows_from(tr):
            train_x.append(w)
            train_y.append(0)
        for w in windows_from(va):
            val_x.append(w)
            val_y.append(0)

    # ---- VZCrash: REAL crashes + real near-miss/normal-driving negatives
    # 100 Hz vehicle-mounted IMU (accel in g, gyro in deg/s), 16 s events;
    # downsample to 50 Hz (m/s², rad/s). Mount augmentation bridges the
    # vehicle-IMU → phone gap. Crash windows are centered on the peak
    # |accel| sample; negatives use strided windows. Validation uses the
    # dataset's own val files.
    def vzcrash_events(split, max_neg_events=None):
        import glob as glob_mod
        import pyarrow as pa
        files = sorted(glob_mod.glob(f"vzcrash/data/{split}-*.parquet"))
        crashes, negs = [], []

        def nested_events(col):
            """list<fixed_size_list<float32,3>> → iterator of (N,3) arrays."""
            col = col.combine_chunks()
            if isinstance(col, pa.ChunkedArray):
                col = pa.concat_arrays(col.chunks)
            try:
                offs = np.asarray(col.offsets)
                flat = (col.flatten().flatten()
                        .to_numpy(zero_copy_only=False)
                        .astype(np.float32).reshape(-1, 3))
                return ((flat[offs[i]:offs[i + 1]] for i in range(len(offs) - 1)), True)
            except Exception:
                return ((np.asarray(x, dtype=np.float32) for x in col.to_pylist()), False)

        for fp in files:
            tbl = pq_read.read_table(fp, columns=["label", "gsensor", "gyro"])
            lab = np.asarray(tbl["label"].to_pylist(), dtype=np.int64)
            accs, _ = nested_events(tbl["gsensor"])
            gyros, _ = nested_events(tbl["gyro"])
            for i, (arr, garr) in enumerate(zip(accs, gyros)):
                if arr.ndim != 2 or arr.shape[0] < WINDOW * 2:
                    continue
                if garr.shape != arr.shape:
                    continue
                acc = (arr[0::2] + arr[1::2]) * 0.5 * GRAVITY       # 100→50 Hz, g→m/s²
                gyr = (garr[0::2] + garr[1::2]) * 0.5 * (math.pi / 180)  # deg/s → rad/s
                ev6 = np.hstack([acc, gyr])  # (N, 6)
                (crashes if lab[i] == 0 else negs).append(ev6)
        if max_neg_events is not None and len(negs) > max_neg_events:
            rng = random.Random(SEED)
            rng.shuffle(negs)
            negs = negs[:max_neg_events]
        return crashes, negs

    import pyarrow.parquet as pq_read  # noqa: local alias for clarity

    def add_vzcrash(split, max_neg_events=None, frac=1.0):
        crashes, negs = vzcrash_events(split, max_neg_events)
        print(f"  vzcrash {split}: {len(crashes)} crash events, {len(negs)} negative events")
        # augmentation is TRAIN-ONLY: val stays clean so metrics are
        # comparable across runs and measure standard VZCrash performance
        for ev6 in crashes:
            pk = int(np.argmax(np.abs(ev6[:, :3]).max(axis=1)))
            start = min(max(0, pk - WINDOW // 2), len(ev6) - WINDOW)
            w = ev6[start:start + WINDOW]
            if split == "train" and random.random() <= 0.5:
                acc, gyr = augment_mount(w[:, :3], w[:, 3:])
                w = np.hstack([acc, gyr])
            if random.random() <= frac:
                (train_x if split == "train" else val_x).append(w.T.copy())
                (train_y if split == "train" else val_y).append(1)
        for ev6 in negs:
            if split == "train" and random.random() <= 0.5:
                acc, gyr = augment_mount(ev6[:, :3], ev6[:, 3:])
                ev6 = np.hstack([acc, gyr])
            for w in windows_from(ev6.T.copy())[:2]:
                if random.random() <= frac:
                    (train_x if split == "train" else val_x).append(w)
                    (train_y if split == "train" else val_y).append(0)

    add_vzcrash("train", max_neg_events=62000)
    add_vzcrash("validation", frac=0.15)  # sample val to keep the npz small

    # ---- positives: synthetic phone-mount crash pulses (extra domain bridge)
    for i in range(600):
        ctx = driving_context(WINDOW_SEC)
        pulse = crash_pulse()
        acc = embed_impact(ctx, FS, pulse * random.uniform(0.8, 1.3))
        gyr = gyro_impact(len(acc), len(acc) // 2, random.uniform(2.0, 6.0))
        ev6 = np.hstack([acc + np.random.normal(0, 0.04 * GRAVITY, acc.shape), gyr])
        add(ev6.T, 1, "val" if i % 5 == 0 else "train")

    # ---- extra negatives: driving with NO event (context only)
    for i in range(200):
        acc = driving_context(WINDOW_SEC) + np.random.normal(0, 0.05 * GRAVITY, (WINDOW, 3))
        ev6 = np.hstack([acc, gyro_context(len(acc))])
        add(ev6.T, 0, "val" if i % 5 == 0 else "train")

    # shuffle (train only)
    idx = list(range(len(train_x)))
    random.shuffle(idx)
    train_x = [train_x[i] for i in idx]
    train_y = [train_y[i] for i in idx]

    return (np.array(train_x, dtype=np.float32), np.array(train_y, dtype=np.int64),
            np.array(val_x, dtype=np.float32), np.array(val_y, dtype=np.int64))


if __name__ == "__main__":
    tr_x, tr_y, va_x, va_y = build_dataset()
    print(f"train: {len(tr_y)} ({sum(tr_y)} crash)  val: {len(va_y)} ({sum(va_y)} crash)")
    np.savez_compressed("/home/blake7/Documents/GitHub/paralino/ml/dataset.npz",
                        train_x=tr_x, train_y=tr_y, val_x=va_x, val_y=va_y)
    print("saved ml/dataset.npz")
