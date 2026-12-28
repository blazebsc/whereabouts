#!/usr/bin/env python3
"""Build a Whereabouts offline speed-limit pack from OpenStreetMap data.

The pack is sampled onto a coarse lat/lng grid and consumed by the app's
SpeedLimitIndex (no coordinates ever sent for lookup).

Usage:
  # Overpass bbox query (south,west,north,east), e.g. central Amsterdam:
  ./speedlimit_pack.py --bbox 52.35,4.85,52.39,4.95 -o speed-limits.txt
  # or convert an already-downloaded Overpass JSON response:
  ./speedlimit_pack.py --input overpass.json -o speed-limits.txt

Serve the result with SPEED_LIMIT_PACK_PATH=/path/to/speed-limits.txt on the
Whereabouts backend; users download it from Settings -> Speed limits.
Data derived from OpenStreetMap (ODbL, (c) OpenStreetMap contributors).
"""
import argparse
import json
import math
import re
import sys
import urllib.parse
import urllib.request

DEFAULT_CELL = 0.0005  # ~55m at equator


def parse_speed_kmh(raw):
    if not raw:
        return None
    text = raw.strip().lower().replace("km/h", "").replace("kmh", "").strip()
    # take first value of multi-value maxspeed (e.g. "50;70")
    text = text.split(";")[0].strip()
    if text in ("none", "signals", "variable", "walk", "foot", "national", "rural", "urban"):
        return None
    try:
        if "mph" in text:
            value = float(re.sub(r"[^0-9.]", "", text))
            return int(round(value * 1.609344))
        if text.endswith("knots"):
            return int(round(float(re.sub(r"[^0-9.]", "", text)) * 1.852))
        value = float(re.sub(r"[^0-9.]", "", text))
        if 5 <= value <= 160:
            return int(round(value))
    except ValueError:
        pass
    return None


def cell_index(value, cell):
    return math.floor(value / cell)


def add_cell(cells, lat, lng, limit, cell):
    cells[(cell_index(lat, cell), cell_index(lng, cell))] = limit


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bbox", help="south,west,north,east")
    ap.add_argument("--input", help="Overpass JSON (way[highway][maxspeed];out geom;)")
    ap.add_argument("--endpoint", default="https://overpass-api.de/api/interpreter")
    ap.add_argument("--cell", type=float, default=DEFAULT_CELL)
    ap.add_argument("-o", "--output", default="speed-limits.txt")
    args = ap.parse_args()
    if not args.bbox and not args.input:
        ap.error("give --bbox or --input")

    if args.input:
        with open(args.input, "r", encoding="utf-8") as f:
            data = json.load(f)
    else:
        s, w, n, e = args.bbox.split(",")
        query = (
            f"[out:json][timeout:120];"
            f"way[\"highway\"][\"maxspeed\"]({s},{w},{n},{e});"
            f"out geom;"
        )
        req = urllib.request.Request(
            args.endpoint,
            data=urllib.parse.urlencode({"data": query}).encode(),
            headers={"User-Agent": "whereabouts-speedlimit-pack/1"},
        )
        with urllib.request.urlopen(req, timeout=180) as resp:
            data = json.load(resp)

    cells = {}
    for el in data.get("elements", []):
        if el.get("type") != "way":
            continue
        limit = parse_speed_kmh(el.get("tags", {}).get("maxspeed"))
        if limit is None:
            continue
        geometry = el.get("geometry") or []
        for a, b in zip(geometry, geometry[1:]):
            lat1, lng1 = a["lat"], a["lon"]
            lat2, lng2 = b["lat"], b["lon"]
            dist = math.hypot((lat2 - lat1) * 111320.0,
                              (lng2 - lng1) * 111320.0 * math.cos(math.radians((lat1 + lat2) / 2)))
            steps = max(1, int(dist / 25.0))
            for i in range(steps + 1):
                t = i / steps
                add_cell(cells, lat1 + (lat2 - lat1) * t, lng1 + (lng2 - lng1) * t, limit, args.cell)
        if len(geometry) == 1:
            add_cell(cells, geometry[0]["lat"], geometry[0]["lon"], limit, args.cell)

    if not cells:
        print("no maxspeed ways found", file=sys.stderr)
        return 1
    with open(args.output, "w", encoding="utf-8") as out:
        out.write(f"#whereabouts-speedlimits v1 cell={args.cell}\n")
        for (lat_i, lng_i), limit in sorted(cells.items()):
            out.write(f"{lat_i},{lng_i},{limit}\n")
    print(f"wrote {len(cells)} cells to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
