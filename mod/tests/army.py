#!/usr/bin/env python3
"""A/B of the army algorithm against the game's own unit logic, same save for both sides.
usage: army.py setup | defence|small|medium|strong|hopeless [runs] [auto|default|both] · MDT_DATA points at a running game with the mod"""
import os, pathlib, re, statistics, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))


def run(text):
    p = subprocess.run([sys.executable, MDT], input=text, capture_output=True, text=True, timeout=540)
    return p.stdout + p.stderr


def count(out):
    line = re.findall(r"COUNT (.*)", out)[-1]
    return {k: int(v) for k, v in (w.split("=") for w in line.split())}


def must(out):
    if "✗" in out:
        sys.exit(out)
    return out


def table(name, rows, keys, low):
    """median and worst; low: the keys where less is better"""
    print(f"\n{name}, {len(rows)} runs")
    for k in keys:
        v = [r[k] for r in rows]
        print(f"  {k:16} median {statistics.median(v):8g}   worst {(max if k in low else min)(v):8g}   {v}")


# ---- defence: Fork, core at 145,51, ground enemies come from the north-west and the north-east ----

def base():
    s = ["auto off", "start Fork survival", "cheat rule waveTimer false", "cheat fill"]
    for y in (56, 60):  # production north-west of the core
        for x in (128, 132, 136):
            s.append(f"cheat set silicon-smelter {x},{y}")
    for y in (55, 59, 63):  # and north-east
        for x in (154, 158):
            s.append(f"cheat set combustion-generator {x},{y}")
            s.append(f"cheat set graphite-press {x + 1},{y + 2}")
    s += [f"cheat set conveyor {x},52 0" for x in range(128, 143)]
    s += [f"cheat set conveyor {x},51 2" for x in range(148, 163)]
    s += [f"cheat set mechanical-drill {x},{y}" for x in range(128, 142, 3) for y in (50, 53)]
    for x, y in ((133, 67), (157, 69)):  # few turrets, fed for ever
        s += [f"cheat set item-source {x},{y}", f"config {x},{y} graphite"]
        s += [f"cheat set duo {x - 1},{y}", f"cheat set duo {x + 1},{y}", f"cheat set hail {x},{y + 1}"]
    # fighters where factories let them out
    s += ["cheat spawn dagger 3 126,45 me", "cheat spawn dagger 3 163,46 me", "cheat spawn mace 2 128,47 me", "cheat spawn mace 1 161,43 me",
          "cheat spawn fortress 1 160,46 me", "cheat spawn nova 2 145,42 me", "cheat spawn flare 3 150,42 me", "cheat spawn horizon 1 140,42 me"]
    s += ["step 3s !", "save army-defence"]
    must(run("\n".join(s)))


NW, NE = "101,97", "180,98"  # half a minute away on the two ground ways
WAVES = [  # one a minute, stronger and stronger
    [("dagger", 3, NW)],
    [("dagger", 4, NE), ("flare", 3, NE)],
    [("dagger", 4, NW), ("crawler", 5, NW)],
    [("mace", 2, NE), ("dagger", 4, NE)],
    [("horizon", 4, NW), ("dagger", 5, NW)],
    [("mace", 3, NE), ("dagger", 4, NW)],
    [("fortress", 1, NW), ("dagger", 6, NW)],
    [("crawler", 10, NE), ("mace", 3, NE)],
    [("fortress", 2, NE), ("mace", 2, NE), ("dagger", 4, NW)],
    [("fortress", 2, NW), ("mace", 4, NW), ("horizon", 5, NE)],
]


def defence(auto):
    s = ["load army-defence", "auto off", "auto crew off", "auto army on", "auto army mode mine"] + [x for x in os.environ.get("EXTRA", "").split(";") if x]
    if auto:
        s += ["auto on", "step 20s !"]
    else:
        s += ["step 20s !"]
    s += ["cheat count"]
    for w in WAVES:
        s += [f"cheat spawn {u} {n} {at}" for u, n, at in w] + ["step 60s !", "cheat count"]
    s += ["auto log 24", "auto off"]
    out = run("\n".join(s))
    a, b = [{k: int(v) for k, v in (w.split("=") for w in l.split())} for l in (re.findall(r"COUNT (.*)", out)[i] for i in (0, -1))]
    r = {"buildings_lost": a["meBuildings"] - b["meBuildings"], "units_alive": b["meUnits"], "units_health": b["meHealth"], "core": b["meCore"], "minutes_held": round((b["t"] - a["t"]) / 3600, 1),
         "orders_per_min": round((b["orders"] - a["orders"]) * 3600 / (b["t"] - a["t"]))}
    return r, out


# ---- attack: Fork, a small enemy base on the plain north-east, our units come out of factories over two minutes ----

ENEMY = "157,140"
BASES = {  # turrets around the enemy core
    "small": [("duo", 0, -7), ("duo", 4, -6), ("hail", -4, -6)],
    "medium": [("duo", -4, -7), ("duo", 4, -7), ("duo", 0, -8), ("hail", 3, -5), ("hail", -6, -5), ("scatter", -3, -5)],
    "strong": [("ripple", -4, -7), ("ripple", 4, -7), ("salvo", 0, -8), ("hail", 7, -5), ("hail", -7, -5), ("ripple", 0, 7), ("cyclone", 0, -12)],
    "hopeless": [("spectre", 0, -9), ("cyclone", 6, -7), ("cyclone", -6, -7), ("ripple", 6, 5), ("ripple", -6, 5), ("salvo", 10, -4), ("salvo", -10, -4)],
}
UNITS = [("dagger", 3), ("mace", 1), ("nova", 2), ("dagger", 3), ("fortress", 1), ("zenith", 1), ("mace", 2), ("horizon", 2), ("dagger", 3), ("fortress", 1), ("zenith", 1), ("horizon", 2)]


def attackbase(kind):
    ex, ey = map(int, ENEMY.split(","))
    s = ["auto off", "start Fork survival", "cheat rule waveTimer false", "cheat rule attackMode true", "cheat fill", f"cheat set core-foundation {ex},{ey} enemy"]
    for b, dx, dy in BASES[kind]:
        s.append(f"cheat set {b} {ex + dx},{ey + dy} enemy")
    s += ["cheat ammo enemy always", "step 3s !", "cheat count", f"builds enemy turrets", f"save army-{kind}"]
    print(must(run("\n".join(s)))[-900:])


def attack(kind, minutes=6):
    def f(auto):
        s = [f"load army-{kind}", "auto off", "auto crew off", "auto army on", "auto army mode " + ("attack" if auto else "mine")]
        if auto:
            s.append("auto on")
        s += ["step 5s !", "cheat count"]
        for i in range(minutes * 6):
            if i < len(UNITS):
                u, n = UNITS[i]
                s.append(f"cheat spawn {u} {n} {145 + (i % 3 - 1) * 14},44 me")
            s.append("step 1s !")
            if not auto and i < len(UNITS):  # the usual way: whoever comes out is sent at the core
                s.append(f"cmd {UNITS[i][0]} attack {ENEMY}")
            s.append("step 9s !")
        s += ["cheat count", "auto army", "auto log 14", "auto off"]
        out = run("\n".join(s))
        a, b = [{k: int(v) for k, v in (w.split("=") for w in l.split())} for l in (re.findall(r"COUNT (.*)", out)[i] for i in (0, -1))]
        won = "YOU WON" in out
        r = {"won": int(won), "units_lost": sum(int(n) for l in re.findall(r"units lost ([^·\n]*)", out) for n in re.findall(r"×(\d+)", l)), "health_left": b["meHealth"], "enemy_core": b["foeCore"], "enemy_buildings": b["foeBuildings"], "seconds": round((b["t"] - a["t"]) / 60),
             "orders_per_min": round((b["orders"] - a["orders"]) * 3600 / max(1, b["t"] - a["t"]))}
        return r, out
    return f


def ab(name, f, runs, who, keys, low):
    for side in ("default", "auto") if who == "both" else (who,):
        rows = []
        for i in range(runs):
            r, out = f(side == "auto")
            rows.append(r)
            print(side, i + 1, r, flush=True)
            pathlib.Path(os.environ.get("OUT", "/tmp") + f"/army-{name}-{side}-{i + 1}.txt").write_text(out)
        table(f"{name} {side}", rows, keys, low)


if __name__ == "__main__":
    what = sys.argv[1]
    runs = int(sys.argv[2]) if len(sys.argv) > 2 else 5
    who = sys.argv[3] if len(sys.argv) > 3 else "both"
    if what == "setup":
        base()
        for k in BASES:
            attackbase(k)
    elif what in BASES:
        ab(what, attack(what), runs, who, ["won", "units_lost", "health_left", "enemy_core", "enemy_buildings", "seconds", "orders_per_min"], {"units_lost", "enemy_core", "enemy_buildings", "seconds", "orders_per_min"})
    elif what == "defence":
        ab(what, defence, runs, who, ["minutes_held", "buildings_lost", "units_alive", "units_health", "core", "orders_per_min"], {"buildings_lost", "orders_per_min"})
