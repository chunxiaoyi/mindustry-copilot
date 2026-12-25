"""Inspect MapDump v1 data without inferring inventory, ownership or a usable route."""
from collections import Counter
import json
import math
from pathlib import Path
import sys


def require(ok, path):
    if not ok:
        raise ValueError(path)


def integer(value):
    return type(value) is int


def number(value):
    return type(value) in (float, int) and math.isfinite(value)


def check(snapshot):
    d = snapshot
    require(isinstance(d, dict) and integer(d.get("version")) and d["version"] == 1
            and d.get("game") == "160.9", "expected MapDump v1 / game 160.9")
    m = d.get("map")
    require(isinstance(m, dict), "map")
    w, h = m.get("width"), m.get("height")
    require(integer(w) and integer(h) and w > 0 and h > 0, "map dimensions")
    for layer in ("floor", "overlay", "wall"):
        obj = d.get(layer)
        require(isinstance(obj, dict), layer)
        palette, rows = obj.get("palette"), obj.get("rows")
        require(isinstance(palette, list) and all(isinstance(s, str) and s for s in palette),
                layer + ".palette")
        require(isinstance(rows, list) and len(rows) == h, layer + ".height")
        for y, row in enumerate(rows):
            where = f"{layer}.rows[{y}]"
            require(isinstance(row, list) and len(row) % 2 == 0, where)
            width = 0
            for i in range(0, len(row), 2):
                color, count = row[i:i+2]
                require(integer(color) and 0 <= color < len(palette)
                        and integer(count) and count > 0, where)
                width += count
            require(width == w, where + ".width")

    def inside(pair):
        require(isinstance(pair, list) and len(pair) == 2 and all(map(integer, pair)), "point")
        return 0 <= pair[0] < w and 0 <= pair[1] < h

    rules = d.get("rules")
    require(isinstance(rules, dict) and isinstance(rules.get("defaultTeam"), str)
            and isinstance(rules.get("bannedBlocks"), list)
            and type(rules.get("polygonCoreProtection")) is bool, "rules")
    for key in ("enemyCoreBuildRadius", "buildCostMultiplier", "deconstructRefundMultiplier"):
        require(number(rules.get(key)) and rules[key] >= 0, "rules." + key)

    counts = Counter(maps=1)
    for key in ("spawns", "cores", "buildings", "waves"):
        require(isinstance(d.get(key), list), key)
    require(all(inside(p) for p in d["spawns"]), "spawns")
    for kind in ("cores", "buildings"):
        for b in d[kind]:
            require(isinstance(b, dict) and inside([b.get("x"), b.get("y")])
                    and isinstance(b.get("team"), str) and isinstance(b.get("block"), str), kind)
            if kind == "cores":
                require(integer(b.get("capacity")) and b["capacity"] >= 0, "core.capacity")
                continue
            require(integer(b.get("rot")) and isinstance(b.get("link", []), list), "building")
            if b["rot"] not in range(4):
                counts["non_direction_rot"] += 1
            for p in b.get("link", []):
                if not inside(p):
                    counts["unlinked_marker" if p == [-1, -1] else "outside_link"] += 1
    for wave in d["waves"]:
        require(isinstance(wave, dict) and integer(wave.get("wave")) and 1 <= wave["wave"] <= 60
                and isinstance(wave.get("units"), list), "waves")
        for unit in wave["units"]:
            require(isinstance(unit, dict) and isinstance(unit.get("unit"), str)
                    and integer(unit.get("count")) and unit["count"] > 0
                    and type(unit.get("boss")) is bool and number(unit.get("shield")), "wave.units")
    # Presence and type only. The consumer must still require individual item keys,
    # a compatible grid and a fresh protection mask before making a decision.
    live = d.get("live", {})
    require(isinstance(live, dict), "live")
    need = []
    for key, typ in (("tick", int), ("items", dict), ("perMinute", dict), ("unlocked", list),
                     ("idle", list), ("ours", list), ("touched", list)):
        if key not in live:
            need.append("live." + key)
        else:
            require(type(live[key]) is typ, "live." + key)
    for name in ("items", "perMinute"):
        for value in live.get(name, {}).values():
            require(number(value) and (name == "perMinute" or value >= 0), "live." + name)
    power = live.get("power", {})
    require(isinstance(power, dict), "live.power")
    for key in ("made", "used", "battery"):
        if key not in power:
            need.append("live.power." + key)
        else:
            require(number(power[key]) and 0 <= power[key] and (key != "battery" or power[key] <= 1),
                    "live.power." + key)
    counts["needs_live"] = int(bool(need))
    return counts, need


def inspect(paths):
    summary, missing = Counter(), set()
    for path in paths:
        try:
            counts, need = check(json.loads(path.read_bytes()))
        except ValueError as error:
            raise ValueError(f"{path}: {error}") from error
        summary.update(counts)
        missing.update(need)
    require(summary["maps"] > 0, "no snapshots")
    print(json.dumps(dict(counts=summary, missing=sorted(missing)), sort_keys=True))


if __name__ == "__main__":
    inspect(map(Path, sys.argv[1:]))
