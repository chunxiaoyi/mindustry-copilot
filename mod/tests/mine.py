#!/usr/bin/env python3
"""A/B for `auto mine`: the same start, the same length, once as the game does it, once with `auto on`.
usage: mine.py [scenario …] [-n runs] [-m minutes]   (game already running, MDT_DATA set)
arms: default = nothing touched · allmine = a person pressed "mine" for every unit once · auto = only the job `mine`"""
import argparse, os, pathlib, re, statistics as st, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))


def run(text):
    p = subprocess.run([sys.executable, MDT], input=text, capture_output=True, text=True, timeout=900)
    return p.stdout + p.stderr


SPAWN = "cheat spawn mono 8 core+0,4 me\ncheat spawn poly 4 core+0,4 me\ncheat spawn mega 2 core+0,4 me"
MONOS = "cheat spawn mono 12 core+0,4 me"
# covers the ore fields within this many tiles of the core with scrap walls, as drills do it in a real match
NEAR = "cheat cover {} {}"


GUNS = "\n".join(f"cheat set {b} core+{x},{y} 0 me" for x, y in ((7, 0), (-7, 0), (0, 8), (0, -7)) for b in ("scatter",)) + "\n" + "\n".join(f"cheat set hail core+{x},{y} 0 me" for x, y in ((6, 4), (6, -4), (-6, 4), (-6, -4)))

SCEN = {
    # name: (map, setup, commands before each minute)
    "a_mixed": ("Fork survival", SPAWN, "cheat give copper -500\ncheat give lead -500"),
    "b_monos": ("Fork survival", MONOS, None),
    "c1_leadfar": ("Fork survival", MONOS + "\n" + NEAR.format("lead", 50), None),
    "c2_bothfar": ("Fork survival", MONOS + "\n" + NEAR.format("lead", 35) + "\n" + NEAR.format("copper", 35), None),
    "c3_farmixed": ("Fork survival", SPAWN + "\n" + NEAR.format("lead", 35) + "\n" + NEAR.format("copper", 35), None),
    "d_full": ("Fork survival", SPAWN + "\ncheat give lead 8800", None),
    "d2_used": ("Fork survival", SPAWN + "\ncheat give lead 8800", "cheat give copper -900"),
    "e_flares": ("Fork survival", SPAWN, "cheat spawn flare 4 core+25,-25 enemy"),
    "e3_zeniths": ("Fork survival", SPAWN + "\n" + GUNS, "cheat ammo\ncheat spawn zenith 1 core+30,-30 enemy"),
    "e4_flares10": ("Fork survival", SPAWN, "cheat spawn flare 10 core+25,-25 enemy"),
    "e2_daggers": ("Fork survival", SPAWN + "\n" + GUNS, "cheat ammo\ncheat spawn dagger 3 core+20,2 enemy"),
}


def items(out):
    """gained per item: the pluses of every step"""
    g = {}
    for line in out.splitlines():
        if not line.startswith("   core "):
            continue
        for k, n in re.findall(r"([a-z-]+) \d+ \(\+(\d+)", line):
            g[k] = g.get(k, 0) + int(n)
    return g


def lost(out):
    n = 0
    for m in re.findall(r"units lost ([^·\n]*)", out):
        n += sum(int(x) for x in re.findall(r"×(\d+)", m))
    return n


def one(name, arm, minutes):
    mp, setup, each = SCEN[name]
    pre = f"auto off\nstart {mp}\ncheat rule waveTimer false\ncheat rule unitAmmo false\n{setup}\nstep 1s !"
    if arm == "allmine":
        pre += "\ncmd poly mine\ncmd mega mine" if "poly" in setup else ""
    if arm == "auto":
        pre += "\nauto crew off\nauto mine on\nauto on"
    steps = "\n".join((each + "\n" if each else "") + "step 60s !" for _ in range(minutes))
    out = run(pre + "\n" + steps + "\nauto log 200\nauto off")
    if out.count("▶") < minutes + 1:
        print("  broke off after", out.count("▶") - 1, "minutes:", [x for x in out.splitlines() if "■" in x][-1:], flush=True)
    if "(60s)" not in out or out.count("(60s)") < minutes:
        print("  only", out.count("(60s)"), "whole minutes", re.findall(r"\(([\d.]+s)\)", out), flush=True)
    g = items(out)
    return g, lost(out), out


def main():
    p = argparse.ArgumentParser()
    p.add_argument("scen", nargs="*")
    p.add_argument("-n", type=int, default=5)
    p.add_argument("-m", type=int, default=10)
    p.add_argument("-a", default="default,allmine,auto")
    p.add_argument("-v", action="store_true")
    a = p.parse_args()
    for s in a.scen or SCEN:
        for arm in a.a.split(","):
            if arm == "allmine" and "poly" not in SCEN[s][1]:
                continue
            tot, low, dead, sums = [], [], [], {}
            for _ in range(a.n):
                g, l, out = one(s, arm, a.m)
                want = ["copper", "lead"] + (["titanium"] if "mega" in SCEN[s][1] else [])
                tot.append(sum(g.get(i, 0) for i in want))
                low.append(min(g.get(i, 0) for i in want))
                dead.append(l)
                for i in want:
                    sums.setdefault(i, []).append(g.get(i, 0))
                if a.v:
                    print(out)
            print(f"{s:12} {arm:8} total {st.median(tot):6.0f} (worst {min(tot):6})  scarcest {st.median(low):6.0f} (worst {min(low):6})  lost {st.median(dead):4.0f} (worst {max(dead)})   "
                  + " ".join(f"{k} {st.median(v):.0f}" for k, v in sums.items()), flush=True)


main()
