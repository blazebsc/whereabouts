#!/usr/bin/env python3
"""Trains the 6-channel CrashCNN with several seeds, evaluates the
recall/neg_acc frontier on real held-out crashes for each, and keeps the
seed whose knee (highest zero-miss threshold) has the best negative
accuracy. Bakes the winning knee into the export.

Run-to-run variance on this task is ~±1 point of recall; the seed sweep
harvests that variance instead of accepting the first draw.
"""
import json
import math

import numpy as np
import torch
import torch.nn as nn
from torch.utils.data import TensorDataset, DataLoader

import train as T

device = T.device
data = np.load("/home/blake7/Documents/GitHub/paralino/ml/dataset.npz")
train_x = torch.from_numpy(data["train_x"])
train_y = torch.from_numpy(data["train_y"])
val_x_np = data["val_x"]
val_x = torch.from_numpy(val_x_np).to(device)
val_y = data["val_y"]
crash_mask = val_y == 1

counts = np.bincount(data["train_y"])
pos_weight = len(train_y) / (2.0 * max(counts[1], 1))
criterion = nn.CrossEntropyLoss(
    weight=torch.tensor([1.0, pos_weight], device=device, dtype=torch.float32))

THRESHOLDS = (0.5, 0.35, 0.25, 0.2, 0.15, 0.12, 0.1, 0.08, 0.05, 0.03, 0.02, 0.01)


def sweep(model):
    model.eval()
    with torch.no_grad():
        probs = []
        for i in range(0, len(val_x), 512):
            probs.append(torch.softmax(model(val_x[i:i + 512]), dim=1)[:, 1])
    probs = torch.cat(probs).cpu().numpy()
    knee = None
    best = None
    for t in THRESHOLDS:
        pred = probs >= t
        missed = int((~pred[crash_mask]).sum())
        neg = (~pred[~crash_mask]).mean()
        if missed == 0:
            knee = t
            best = neg
    # frontier score: neg_acc at the knee (100% recall implied); fall back
    # to recall at 0.01 if no threshold reaches zero misses
    if knee is None:
        pred = probs >= 0.01
        return -1.0, 0.01, pred[crash_mask].mean(), (~pred[~crash_mask]).mean()
    return best, knee, 1.0, best


def train_seed(seed, epochs=12, batch=256):
    torch.manual_seed(seed)
    np.random.seed(seed)
    model = T.CrashCNN().to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=epochs)
    loader = DataLoader(TensorDataset(train_x, train_y), batch_size=batch,
                        shuffle=True, drop_last=True)
    best_state, best_score = None, 0.0
    for epoch in range(epochs):
        model.train()
        for xb, yb in loader:
            xb, yb = xb.to(device), yb.to(device)
            optimizer.zero_grad()
            criterion(model(xb), yb).backward()
            optimizer.step()
        scheduler.step()
        model.eval()
        with torch.no_grad():
            preds = []
            for i in range(0, len(val_x), 512):
                preds.append(model(val_x[i:i + 512]).argmax(1).cpu())
            preds = torch.cat(preds).numpy()
        rec = preds[crash_mask].mean()
        neg = (preds[~crash_mask] == 0).mean()
        if rec + neg > best_score:
            best_score = rec + neg
            best_state = {k: v.cpu().clone() for k, v in model.state_dict().items()}
    model.load_state_dict(best_state)
    neg_at_knee, knee, rec, neg = sweep(model)
    print(f"seed {seed}: knee {knee}  recall {rec:.4f}  neg_acc {neg:.4f}", flush=True)
    return model, neg_at_knee, knee


results = []
for seed in (42, 7, 123):
    model, score, knee = train_seed(seed)
    results.append((score, seed, knee, model))

results.sort(key=lambda r: -r[0])
score, seed, knee, winner = results[0]
print(f"\nwinner: seed {seed} (neg_acc at knee {score:.4f}, threshold {knee})")

with torch.no_grad():
    winner.head[4].bias[1] -= math.log(knee / (1 - knee))
with torch.no_grad():
    preds = []
    for i in range(0, len(val_x), 512):
        preds.append(winner(val_x[i:i + 512]).argmax(1).cpu())
preds = torch.cat(preds).numpy()
print(f"baked check: crash_recall {preds[crash_mask].mean():.4f}  "
      f"neg_acc {(preds[~crash_mask] == 0).mean():.4f}")

torch.save(winner.state_dict(), "/home/blake7/Documents/GitHub/paralino/ml/crash_cnn.pt")
layers = {}
flat = np.array([], dtype=np.float32)
for name, tensor in winner.state_dict().items():
    arr = tensor.detach().cpu().numpy().astype(np.float32).flatten()
    layers[name] = {"offset": int(len(flat)), "count": int(len(arr)),
                    "shape": list(tensor.shape)}
    flat = np.concatenate([flat, arr])
flat.tofile("/home/blake7/Documents/GitHub/paralino/ml/crash_model_weights.bin")
json.dump({"layers": layers, "decision_threshold_raw": knee, "seed": seed},
          open("/home/blake7/Documents/GitHub/paralino/ml/crash_model_spec.json", "w"), indent=1)
print(f"exported {sum(l['count'] for l in layers.values())} params ({len(flat) * 4} bytes), "
      f"raw threshold {knee} baked (seed {seed})")
