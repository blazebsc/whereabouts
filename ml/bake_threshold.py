#!/usr/bin/env python3
"""Sweeps the decision threshold on real held-out crashes, picks the knee
(highest threshold with zero missed crashes — best negative accuracy among
zero-miss points), bakes it into the exported weights as a crash-logit bias
offset, and writes crash_model_weights.bin + crash_model_spec.json.

Kotlin fires at p' >= 0.5 (argmax); after the offset that equals
raw p >= THRESHOLD. False alarms cost a dismissible "I'm OK" countdown;
missed crashes are not recoverable, so recall wins the trade.
"""
import json
import math

import numpy as np
import torch

import train as T

data = np.load("/home/blake7/Documents/GitHub/paralino/ml/dataset.npz")
val_x = torch.from_numpy(data["val_x"][:, :3].copy()).to(T.device)  # accel only
val_y = data["val_y"]

model = T.CrashCNN().to(T.device)
model.load_state_dict(torch.load("/home/blake7/Documents/GitHub/paralino/ml/crash_cnn.pt",
                                 map_location=T.device, weights_only=True))
model.eval()

probs = []
with torch.no_grad():
    for i in range(0, len(val_x), 512):
        probs.append(torch.softmax(model(val_x[i:i + 512]), dim=1)[:, 1])
probs = torch.cat(probs).cpu().numpy()

crash_mask = val_y == 1
print(f"val: {int(crash_mask.sum())} real crashes, {int((~crash_mask).sum())} negatives")
print(f"{'thr':>7} {'recall':>8} {'neg_acc':>8}  missed")
knee = None
for t in (0.5, 0.35, 0.25, 0.2, 0.15, 0.12, 0.1, 0.08, 0.05, 0.03, 0.02, 0.01):
    pred = probs >= t
    rec = pred[crash_mask].mean()
    neg = (~pred[~crash_mask]).mean()
    missed = int((~pred[crash_mask]).sum())
    print(f"{t:>7} {rec:>8.4f} {neg:>8.4f}  {missed}")
    if missed == 0 and knee is None:
        knee = t  # first (highest) threshold with zero misses

if knee is None:
    knee = 0.01  # never leave the default at 0.5 for a safety filter
print(f"knee threshold: {knee}")

# bake: Kotlin fires at z1' - z0 >= 0, we want fire when raw z1 - z0 >=
# log(t/(1-t)); so subtract the (negative) log-odds to RAISE the crash logit
with torch.no_grad():
    model.head[4].bias[1] -= math.log(knee / (1 - knee))

# verify through the shifted model
with torch.no_grad():
    preds = []
    for i in range(0, len(val_x), 512):
        preds.append(model(val_x[i:i + 512]).argmax(1).cpu())
preds = torch.cat(preds).numpy()
print(f"baked check: crash_recall {preds[crash_mask].mean():.4f}  "
      f"neg_acc {(preds[~crash_mask] == 0).mean():.4f}")

layers = {}
flat = np.array([], dtype=np.float32)
for name, tensor in model.state_dict().items():
    arr = tensor.detach().cpu().numpy().astype(np.float32).flatten()
    layers[name] = {"offset": int(len(flat)), "count": int(len(arr)),
                    "shape": list(tensor.shape)}
    flat = np.concatenate([flat, arr])
flat.tofile("/home/blake7/Documents/GitHub/paralino/ml/crash_model_weights.bin")
json.dump({"layers": layers, "decision_threshold_raw": knee},
          open("/home/blake7/Documents/GitHub/paralino/ml/crash_model_spec.json", "w"), indent=1)
print(f"exported {sum(l['count'] for l in layers.values())} params ({len(flat) * 4} bytes), "
      f"raw threshold {knee} baked")
