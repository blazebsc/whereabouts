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

A 1D-CNN (~11K params, 44 KB) that confirms vehicle crashes from
smartphone accelerometer data. Trained on synthesized FMVSS crash-pulse
corridors (positive) vs real phone motion from WISDM + real driving
recordings from a Samsung S23 (negative).

## Architecture
- Conv1d(3→16, k=5, s=2) → ReLU → MaxPool(4) → Conv1d(16→32, k=5, s=2) → ReLU → AdaptiveAvgPool(8) → Linear(256→32) → ReLU → Linear(32→2)
- Input: (3, 400) float32 @ 50 Hz (8 seconds of 3-axis accelerometer)
- Output: [not-crash, crash] logits

## Usage
The model runs on-device in the Whereabouts app as a confirmation layer
for the rule-based crash detector. The weights binary is loaded at init
from assets, with support for hot-swapping via a downloaded update.

## Training
See `train.py` and `prepare_data.py` in this repo. Trained on an RTX 4070
in <1 minute. The synthetic crash pulses use the FMVSS 208 corridor spec.
