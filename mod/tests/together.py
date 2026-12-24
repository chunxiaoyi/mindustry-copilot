#!/usr/bin/env python3
"""Every algorithm switched on at once on big real bases and maps for some minutes: errors, tugging at the same units, time per frame.
usage: together.py <data folder> <minutes> <save file or map file>…   (game running; map files must lie in its maps folder)"""
import os, pathlib, re, shutil, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
D, MIN = sys.argv[1], int(sys.argv[2])
bad = 0


def run(text, limit=560):
    p = subprocess.run([sys.executable, MDT, "--data", D], input=text, capture_output=True, text=True, timeout=limit)
    return p.stdout + p.stderr


for f in sys.argv[3:]:
    name = pathlib.Path(f).stem
    run("quit")
    if "saves" in f or "存档" in f:
        out = run(f"import {f}\nload {name}")
        kind = "save"
    else:
        if "/" in f:
            #any map file: into the maps folder under a plain name
            name = "t_" + re.sub(r"\W", "_", name)
            shutil.copy(f, pathlib.Path(D) / "maps" / (name + ".msav"))
        run("maps")
        for mode in ("attack", "survival"):
            out = run(f"start {name} {mode}")
            if "started" in out:
                break
        kind = "map"
    if not re.search(r"^(started|loaded) ", out, re.M):
        print(f"FAIL {name}: did not open\n" + out[-400:])
        bad += 1
        continue
    if kind == "map":
        run("cheat fill\ncheat spawn mono core+6,6 6 me\ncheat spawn poly core+6,6 4 me\ncheat spawn mega core+6,6 2 me\ncheat spawn dagger core+6,-6 8 me\ncheat spawn zenith core+6,-6 4 me\ncheat spawn flare core+6,6 6 me")
    head = run("status").splitlines()
    run("auto on\n" + "\n".join(f"auto {a} on" for a in re.findall(r"^  (\w+)[: ]", run("auto"), re.M) if a not in ("role", "units")) + "\nauto aim all\nauto army mode auto\nauto times")
    left, worst, total, tug, orders, errors, halts = MIN, 0.0, 0.0, 0, 0, 0, 0
    per, slow, tugs = {}, [], []
    while left > 0:
        out = run(f"step 1m !\nauto times")
        for n, avg, top, every, rounds, halt, err in re.findall(r"^  (\w+): ([\d.]+), ([\d.]+), every (\d+) ticks, (\d+) rounds(?:, (\d+) over 8 ms)?(?:, (\d+) ERRORS)?", out, re.M):
            per.setdefault(n, []).append((float(avg) / int(every), float(top)))
            errors += int(err or 0)
            halts += int(halt or 0)
        m = re.search(r"units: (\d+) orders, (\d+) went to another job, (\d+) straight back", out)
        if m:
            orders += int(m[1])
            tug += int(m[3])
        m = re.search(r"over 6 ms: (.*)", out)
        if m:
            slow += m[1].split("; ")
        tugs += re.findall(r"tugged: (.*)", out)
        left -= 1
        if "GAME OVER" in out:
            break
    log = (pathlib.Path(D) / "game.log").read_text(errors="replace") if (pathlib.Path(D) / "game.log").exists() else ""
    trace = len(re.findall(r"\[claude-control\] (?!listening)", log))
    each = {n: (sum(a for a, _ in l) / len(l), max(t for _, t in l)) for n, l in per.items()}
    total = sum(a for a, _ in each.values())
    worst = max((t for _, t in each.values()), default=0)
    good = errors == 0 and total < 2 and halts == 0 and tug < 5 * MIN
    bad += not good
    print(("ok   " if good else "FAIL ") + f"{name}: {MIN - left} min, {errors} errors, {total:.2f} ms a tick on average, longest halt {worst:.1f} ms, {halts} over 8 ms, {orders} orders, {tug} units pulled to and fro")
    print("       " + "; ".join(f"{n} {a:.3f}/{t:.1f}" for n, (a, t) in sorted(each.items(), key=lambda e: -e[1][1])))
    for x in slow:
        print("       slow: " + x)
    for x in tugs:
        print("       tugged: " + x)
    print("       " + " | ".join(head[1:3]))
    print("\n".join("       " + l for l in run("auto").splitlines()[1:16]))
sys.exit(bad > 0)
