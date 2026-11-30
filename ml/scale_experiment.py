#!/usr/bin/env python3
"""Does a bigger CNN actually buy accuracy on real crash data?

Trains the current 11K-param arch against scaled-up variants on the same
VZCrash-derived dataset.npz and reports crash recall / negative accuracy.
Pure Python — no app changes unless a variant clearly wins.
"""
import numpy as np
import torch
import torch.nn as nn
from torch.utils.data import TensorDataset, DataLoader

device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
data = np.load("/home/blake7/Documents/GitHub/paralino/ml/dataset.npz")
train_x = torch.from_numpy(data["train_x"])
train_y = torch.from_numpy(data["train_y"])
val_x = torch.from_numpy(data["val_x"])
val_y = torch.from_numpy(data["val_y"])

counts = np.bincount(data["train_y"])
pos_weight = len(train_y) / (2.0 * max(counts[1], 1))
criterion = nn.CrossEntropyLoss(weight=torch.tensor([1.0, pos_weight], device=device, dtype=torch.float32))


class CrashCNN(nn.Module):
    def __init__(self, c1, c2, hidden):
        super().__init__()
        self.conv = nn.Sequential(
            nn.Conv1d(3, c1, 5, stride=2, padding=2),
            nn.ReLU(),
            nn.MaxPool1d(4),
            nn.Conv1d(c1, c2, 5, stride=2, padding=2),
            nn.ReLU(),
            nn.AdaptiveAvgPool1d(8),
        )
        self.head = nn.Sequential(
            nn.Flatten(),
            nn.Linear(c2 * 8, hidden),
            nn.ReLU(),
            nn.Dropout(0.3),
            nn.Linear(hidden, 2),
        )

    def forward(self, x):
        return self.head(self.conv(x))


def evaluate(model, bs=512):
    model.eval()
    correct_crash = total_crash = correct_neg = total_neg = 0
    with torch.no_grad():
        for i in range(0, len(val_y), bs):
            xb = val_x[i:i + bs].to(device)
            yb = val_y[i:i + bs].to(device)
            pred = model(xb).argmax(1)
            crash_mask = yb == 1
            neg_mask = yb == 0
            total_crash += crash_mask.sum().item()
            correct_crash += (pred[crash_mask] == 1).sum().item()
            total_neg += neg_mask.sum().item()
            correct_neg += (pred[neg_mask] == 0).sum().item()
    return correct_crash / max(total_crash, 1), correct_neg / max(total_neg, 1)


def train_variant(name, c1, c2, hidden, epochs=12, batch=256):
    model = CrashCNN(c1, c2, hidden).to(device)
    n_params = sum(p.numel() for p in model.parameters())
    optimizer = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=epochs)
    loader = DataLoader(TensorDataset(train_x, train_y), batch_size=batch,
                        shuffle=True, drop_last=True)
    best = (0.0, 0.0)
    for epoch in range(epochs):
        model.train()
        for xb, yb in loader:
            xb, yb = xb.to(device), yb.to(device)
            optimizer.zero_grad()
            loss = criterion(model(xb), yb)
            loss.backward()
            optimizer.step()
        scheduler.step()
        rec, neg = evaluate(model)
        best = max(best, (rec + neg, rec, neg), key=lambda t: t[0])
    rec, neg = best[1], best[2]
    print(f"{name}: {n_params} params ({n_params * 4 / 1024:.0f} KB fp32)  "
          f"crash_recall {rec:.4f}  neg_acc {neg:.4f}", flush=True)
    return model, n_params, rec, neg


if __name__ == "__main__":
    torch.manual_seed(42)
    np.random.seed(42)
    train_variant("current (11K) ", 16, 32, 32)
    train_variant("medium  (44K) ", 32, 64, 64)
    train_variant("large  (180K) ", 64, 128, 128)
