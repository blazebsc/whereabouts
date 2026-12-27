---
license: agpl-3.0
tags:
- crash-detection
- safety
- accelerometer
- whereaboutss
- self-hosted
---

# Whereabouts Crash Detection Model

A 1D-CNN (~43.8K params, 175 KB as float32) that confirms vehicle crashes from
smartphone accelerometer data.

Trained on **22,603 real verified crashes** from the [VZCrash dataset]
(https://huggingface.co/datasets/vzc-research-chapter/VZCrash) (CC BY-NC 4.0)
plus real phone motion from WISDM, real driving recordings from a Samsung
S23, and synthetic FMVSS phone-mount pulses as a domain bridge.

## Architecture
- Conv1d(3→32, k=5, s=2, p=2) → ReLU → MaxPool(4) → Conv1d(32→64, k=5, s=2, p=2)
  → ReLU → AdaptiveAvgPool(8) → Flatten → Linear(512→64) → ReLU → Linear(64→2)
- Input: `(3, 400)` float32 @ 50 Hz (8 seconds of 3-axis accelerometer, m/s²)
- Output: `[not-crash, crash]` logits
- Exact layer offsets/shapes live in `crash_model_spec.json`; the runtime
  classifier validates the file against that spec (size, required tensors,
  finite values) before use.

## Decision threshold

The exported weights bake in a recall-favoring operating point: a +1.735
offset on the crash logit means the runtime classifier's softmax argmax
(`score >= 0.5`) fires at raw crash probability `p >= 0.15`. Re-evaluating the
exported weights on the `dataset.npz` validation split (8,093 windows: 776
real crashes, 7,317 negatives): 773/776 crashes score ≥ 0.5 and 775/776 score
≥ 0.3 (the extended-countdown gate); the lowest crash score is 0.058, which
still triggers the extended 90 s countdown, so the runtime never drops a
suspected crash. Negative accuracy is 96.8% at 0.5 (3.2% dismissible false
alarms). False alarms cost a dismissible "I'm OK" countdown; missed crashes
cost everything.

## Runtime integration

The model runs on-device in the direct Android flavor's `SafetyManager` as a
confirmation layer for the rule-based `CrashDetector`:

- The detector only arms while driving (sustained GPS speed ≥ 8 m/s for 30 s),
  requires an impact spike/free-fall, a GPS velocity drop, and post-impact
  stillness; gyroscope rotation and barometer altitude swings reject coaster
  rides. If GPS dies at impact, sustained accelerometer stillness confirms.
- Accelerometer timestamps and location timestamps share the monotonic
  elapsed-realtime clock (`SystemClock.elapsedRealtime`), and the 8 s ring
  buffer is throttled to ~50 Hz so 100 Hz sensors do not halve the window.
- On a suspected crash the classifier scores the last 8 s window:
  `score >= 0.5` → normal 45 s countdown; lower scores → extended 90 s
  countdown (never skipped — the model is a filter, not a hard gate).
- Model updates are downloaded only over HTTPS, streamed with a hard byte cap
  matching the bundled spec, and validated (size + loadable/finite tensors)
  before activation. The bundled asset is the fallback.

## Citation

If you use this model, please also cite the VZCrash dataset:

```bibtex
@inproceedings{bianconcini2026vzcrash,
  title={VZCrash: A Large-Scale IMU Dataset of Ego-Vehicle Crashes},
  author={Bianconcini, Tommaso and Monteagudo, Henrique Pi{\~n}eiro and Pjetri, Aurel and Trinci, Tomaso and Taccari, Leonardo},
  year={2026}
}
```

## Training
See `train.py`, `prepare_data.py` and `bake_threshold.py` in this repo.
Trained on an RTX 4070 in <1 minute. The synthetic crash pulses use the
FMVSS 208 corridor spec. `dataset.npz` is a 1 GB build artifact — download or
rebuild it with `prepare_data.py` rather than committing it.
