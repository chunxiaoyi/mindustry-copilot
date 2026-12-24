#!/usr/bin/env python3
"""Predicted against real fights. usage: fight.py [name …] [--rounds n]   (game running, MDT_DATA set)
Clears a field on Glacier, puts up a base, asks `odds`, then gives exactly the orders the algorithms give and watches."""
import os, pathlib, re, statistics, subprocess, sys, time

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))


KEEP = 0.25  # an attack that costs more counts as lost


def run(text):
    p = subprocess.run([sys.executable, MDT], input=text, capture_output=True, text=True, timeout=500)
    return p.stdout + p.stderr


def ring(x, y, r, block="titanium-wall"):
    return [(block, x + a, y + b) for a in range(-r, r + 1) for b in range(-r, r + 1) if max(abs(a), abs(b)) == r]


def row(block, x, y, n, dx=2):
    return [(block, x + i * dx, y) for i in range(n)]


SM = ("silicon-smelter", 75, 150)
T = (75, 150)
# name: buildings, group, target, ammunition
S = {
    # flying
    "flares-duo": ([SM, ("duo", 78, 146)], [("flare", 8)], T, "graphite"),
    "flares-many-duos": ([SM] + row("duo", 69, 146, 7), [("flare", 12)], T, "graphite"),
    "flares-scatter": ([SM, ("scatter", 75, 146)], [("flare", 15)], T, "metaglass"),
    "horizons-bare": ([SM], [("horizon", 4)], T, "graphite"),
    "horizons-duos": ([SM] + row("duo", 71, 146, 5), [("horizon", 8)], T, "graphite"),
    "horizons-2scatter": ([SM, ("scatter", 72, 146), ("scatter", 78, 146)], [("horizon", 8)], T, "metaglass"),
    "horizons-5scatter": ([SM] + row("scatter", 67, 146, 5, 4), [("horizon", 10)], T, "metaglass"),
    "horizons-salvos": ([SM, ("salvo", 72, 146), ("salvo", 78, 146), ("salvo", 75, 154)], [("horizon", 12)], T, "graphite"),
    "horizons-spectre": ([SM, ("spectre", 75, 144), ("cyclone", 68, 146), ("salvo", 82, 146), ("ripple", 75, 158), ("scatter", 70, 153), ("scatter", 80, 153)], [("horizon", 24)], T, "graphite"),
    "horizons-ripples": ([SM, ("ripple", 70, 146), ("ripple", 80, 146)], [("horizon", 6)], T, "graphite"),
    "horizons-walls": ([SM, ("scatter", 75, 146)] + ring(75, 150, 6), [("horizon", 10)], T, "metaglass"),
    "horizons-core": ([("core-shard", 75, 150), ("scatter", 71, 146), ("duo", 79, 146), ("duo", 71, 154)], [("horizon", 12)], T, "graphite"),
    "zeniths-duos": ([SM] + row("duo", 71, 146, 5), [("zenith", 3)], T, "graphite"),
    "zeniths-scatters": ([SM] + row("scatter", 69, 146, 4, 4), [("zenith", 5)], T, "metaglass"),
    "zeniths-salvos": ([SM, ("salvo", 72, 146), ("salvo", 78, 146), ("salvo", 72, 154), ("salvo", 78, 154)], [("zenith", 6)], T, "graphite"),
    "zeniths-cyclones": ([SM, ("cyclone", 70, 146), ("cyclone", 80, 146)], [("zenith", 6)], T, "metaglass"),
    "zeniths-core": ([("core-shard", 75, 150), ("scatter", 71, 146), ("salvo", 79, 146), ("duo", 71, 154)], [("zenith", 8)], T, "graphite"),
    "zenith-1turret": ([("salvo", 75, 150)], [("zenith", 2)], T, "graphite"),
    "zeniths-spectre": ([SM, ("spectre", 75, 144)], [("zenith", 10)], T, "graphite"),
    # ground
    "daggers-duo": ([SM, ("duo", 75, 146)], [("dagger", 5)], T, "graphite"),
    "daggers-duos": ([SM] + row("duo", 69, 146, 7), [("dagger", 8)], T, "graphite"),
    "daggers-hails": ([SM] + row("hail", 71, 146, 5), [("dagger", 10)], T, "graphite"),
    "daggers-lancers": ([SM, ("lancer", 72, 146), ("lancer", 78, 146)], [("dagger", 10)], T, "graphite"),
    "daggers-walls": ([SM, ("duo", 73, 146), ("duo", 77, 146)] + row("titanium-wall", 66, 142, 19, 1), [("dagger", 10)], T, "graphite"),
    "maces-duos": ([SM] + row("duo", 71, 146, 5), [("mace", 4)], T, "graphite"),
    "maces-ripple": ([SM, ("ripple", 75, 145), ("duo", 71, 146)], [("mace", 6)], T, "graphite"),
    "fortresses-duos": ([SM] + row("duo", 69, 146, 7), [("fortress", 3)], T, "graphite"),
    "fortresses-ripples": ([SM, ("ripple", 70, 146), ("ripple", 80, 146)], [("fortress", 4)], T, "graphite"),
    "fortress-turret": ([("ripple", 75, 150), ("salvo", 71, 150)], [("fortress", 5)], T, "graphite"),
    "novas-duos": ([SM] + row("duo", 71, 146, 3), [("nova", 8)], T, "graphite"),
    "crawlers-duos": ([SM] + row("duo", 71, 146, 5), [("crawler", 12)], T, "graphite"),
    "crawlers-bare": ([SM], [("crawler", 10)], T, "graphite"),
    "atrax-duos": ([SM] + row("duo", 71, 146, 5), [("atrax", 5)], T, "graphite"),
    "atrax-lancers": ([SM, ("lancer", 72, 146), ("lancer", 78, 146), ("arc", 75, 146)] + ring(75, 150, 7), [("atrax", 6)], T, "graphite"),
    "daggers-arcs": ([SM] + row("arc", 71, 146, 4), [("dagger", 8)], T, "graphite"),
    "fortresses-core": ([("core-shard", 75, 150), ("ripple", 70, 146), ("lancer", 79, 145), ("duo", 75, 146)], [("fortress", 8)], T, "graphite"),
    # unlike ones
    "mixed-air": ([SM, ("salvo", 72, 146), ("scatter", 78, 146)], [("horizon", 8), ("zenith", 3)], T, "graphite"),
    "mixed-ground": ([SM, ("ripple", 75, 145)] + row("duo", 69, 143, 7), [("mace", 4), ("fortress", 3)], T, "graphite"),
    "horizons-20-cyclones": ([SM, ("cyclone", 70, 146), ("cyclone", 80, 146), ("cyclone", 75, 156)], [("horizon", 20)], T, "metaglass"),
    "horizons-turret": ([("ripple", 75, 150), ("scatter", 70, 146), ("scatter", 80, 146)], [("horizon", 14)], T, "metaglass"),
    "zeniths-weak": ([SM, ("salvo", 72, 146), ("salvo", 78, 146), ("salvo", 72, 154), ("salvo", 78, 154)], [("zenith", 3)], T, "graphite"),
    "zeniths-shield": ([SM, ("force-projector", 75, 146), ("salvo", 79, 146), ("mender", 78, 150)], [("zenith", 5)], T, "graphite"),
    "zeniths-strong": ([SM, ("cyclone", 70, 146), ("cyclone", 80, 146), ("spectre", 75, 144), ("salvo", 75, 156)], [("zenith", 8)], T, "plastanium"),
    "daggers-strong": ([SM, ("ripple", 70, 146), ("ripple", 80, 146), ("lancer", 75, 145)], [("dagger", 10)], T, "graphite"),
    "daggers-spectre": ([SM, ("spectre", 75, 144)], [("dagger", 20)], T, "graphite"),
    "maces-lancers": ([SM] + row("lancer", 67, 145, 5, 4), [("mace", 6)], T, "graphite"),
    "maces-salvos": ([SM, ("salvo", 72, 146), ("salvo", 78, 146)] + row("titanium-wall-large", 66, 142, 10, 2), [("mace", 8)], T, "graphite"),
    "fortresses-spectre": ([SM, ("spectre", 75, 144), ("ripple", 80, 150)], [("fortress", 6)], T, "graphite"),
    "fortresses-many-ripples": ([SM] + row("ripple", 63, 145, 7, 4), [("fortress", 6)], T, "graphite"),
    "crawlers-salvo": ([SM, ("salvo", 75, 145), ("duo", 71, 146), ("duo", 79, 146)], [("crawler", 15)], T, "graphite"),
    "atrax-ripples": ([SM, ("ripple", 70, 146), ("ripple", 80, 146), ("hail", 75, 145)], [("atrax", 6)], T, "graphite"),
    "novas-salvo": ([SM, ("salvo", 75, 145), ("hail", 71, 146)], [("nova", 10)], T, "graphite"),
    # these were written after everything was tuned, and nothing was changed for them
    "new-disaster-core": ([("core-foundation", 60, 155), ("spectre", 60, 148), ("cyclone", 52, 150), ("cyclone", 68, 150), ("salvo", 66, 160), ("scatter", 54, 160), ("ripple", 60, 163)], [("horizon", 24)], (60, 155), "graphite"),
    "new-disaster-spectre": ([("spectre", 60, 148), ("salvo", 52, 150), ("scatter", 68, 150), ("scatter", 54, 158), ("ripple", 62, 158)], [("horizon", 24)], (60, 148), "graphite"),
    "new-horizons-smelters": ([("silicon-smelter", 90, 140), ("silicon-smelter", 94, 140), ("kiln", 90, 145), ("scatter", 99, 136), ("salvo", 84, 144)], [("horizon", 16)], (94, 140), "metaglass"),
    "new-zeniths-ripple": ([("ripple", 100, 140), ("lancer", 96, 136), ("scatter", 105, 144), ("salvo", 95, 145)], [("zenith", 7)], (100, 140), "graphite"),
    "new-flares-mender": ([("mender", 50, 150), ("duo", 47, 147), ("duo", 53, 147), ("hail", 50, 146)], [("flare", 10)], (50, 150), "silicon"),
    "new-maces-hails": ([("graphite-press", 100, 145)] + row("hail", 94, 141, 6), [("mace", 7)], (100, 145), "graphite"),
    "new-daggers-salvo": ([("graphite-press", 60, 145), ("salvo", 60, 140), ("arc", 57, 141), ("arc", 63, 141)], [("dagger", 14)], (60, 145), "silicon"),
    "new-fortresses-cyclone": ([("cyclone", 75, 150), ("duo", 71, 147), ("duo", 79, 147), ("lancer", 75, 145)], [("fortress", 4)], (75, 150), "metaglass"),
    "new-atrax-duos": ([("laser-drill", 95, 150)] + row("duo", 88, 146, 8), [("atrax", 7)], (95, 150), "silicon"),
    "new-novas-lancers": ([("kiln", 55, 150), ("lancer", 52, 146), ("lancer", 58, 146), ("lancer", 55, 154)], [("nova", 12)], (55, 150), "graphite"),
    "new-crawlers-walls": ([("salvo", 75, 150), ("duo", 72, 147), ("duo", 78, 147)] + ring(75, 150, 5), [("crawler", 14)], (75, 150), "graphite"),
    "new-mixed": ([("thermal-generator", 100, 150), ("ripple", 100, 144), ("cyclone", 94, 150), ("salvo", 106, 150)], [("mace", 6), ("zenith", 4)], (100, 150), "graphite"),
}


def fight(name):
    base, group, (tx, ty), ammo = S[name]
    air = group[0][0] in ("flare", "horizon", "zenith")
    y = 85 if air else 103
    who = group[0][0] if len(group) == 1 else "all"
    o = run("cheat kill\ncheat kill me\ncheat clear 5,60 145,185\nstep 2s !\ncheat kill\ncheat kill me\n"
            + "".join(f"cheat set {b} {x},{y0} enemy\n" for b, x, y0 in base)
            + f"cheat ammo enemy {ammo}\n" + "".join(f"cheat spawn {u} {n} {72 + 5 * i},{y} me\n" for i, (u, n) in enumerate(group))
            + f"step 2s !\ncheat tally {tx},{ty}\nodds {who} {tx},{ty}")
    m = re.search(r"tally target (\d+) mine (\d+) (\d+)", o)
    p = re.search(r"^(go|don't): .*?, (\d+)% health left, (\d+) s\. (.*)", o, re.M)
    if not m or not p:
        print(o)
        raise SystemExit("no prediction for " + name)
    full, way = int(m[3]), re.search(r"way: (.*)", o)
    ms = re.search(r"worked out in ([\d.]+) \+ ([\d.]+)", o)
    run(f"cheat storm {who} {tx},{ty}")
    t, still, last = 0, 0, None
    while t < 240 and still < 45:
        out = run(f"step 1s !\ncheat tally {tx},{ty}")
        k = re.search(r"tally target (\d+) mine (\d+) (\d+)", out)
        if not k:
            print("no answer, asking again:", out[-300:])
            continue
        k = [int(x) for x in k.groups()]
        t += 1
        still = still + 1 if k == last else 0
        last = k
        if k[0] == 0 or k[1] == 0:
            break
    won, left = last[0] == 0, max(0, last[2]) / full
    fell, won = won, won and left >= KEEP
    return dict(name=name, go=p[1] == "go", left=int(p[2]) / 100, sec=int(p[3]), why=p[4], won=won, fell=fell, rleft=left, rsec=t, alive=last[1], n=sum(n for _, n in group), way=way and way[1], ms=(float(ms[1]), float(ms[2])), target=last[0])


# units against units: ours, theirs, our turrets
M = {
    "meet-daggers": ([("dagger", 10)], [("dagger", 6)], []),
    "meet-daggers-lost": ([("dagger", 5)], [("dagger", 10)], []),
    "meet-maces": ([("mace", 5)], [("dagger", 12)], []),
    "meet-fortress": ([("dagger", 10)], [("fortress", 3)], []),
    "meet-turrets": ([("dagger", 4)], [("dagger", 10)], [("salvo", 72, 118), ("lancer", 78, 118), ("ripple", 75, 114)]),
    "meet-flares": ([("zenith", 2)], [("flare", 12)], []),
    "meet-zeniths": ([("zenith", 4)], [("zenith", 3)], []),
    "meet-zeniths-lost": ([("zenith", 2)], [("zenith", 5)], []),
}


def meet(name):
    ours, theirs, guns = M[name]
    o = run("cheat kill\ncheat kill me\ncheat clear 5,60 145,185\nstep 2s !\ncheat kill\ncheat kill me\ncheat free me\n"
            + "".join(f"cheat set {b} {x},{y} me\n" for b, x, y in guns) + "cheat ammo me graphite\n"
            + "".join(f"cheat spawn {u} {n} 75,122 me\n" for u, n in ours) + "step 1s !\n"
            + "".join(f"cheat spawn {u} {n} 75,148 enemy\n" for u, n in theirs) + f"cheat tally 75,122\nodds all 75,122")
    m = re.search(r"tally target (\d+) mine (\d+) (\d+) theirs (\d+) (\d+)", o)
    p = re.search(r"^(go|don't): .*?, (\d+)% health left, (\d+) s\. (.*)", o, re.M)
    t, k = 0, None
    if not p:
        raise SystemExit(o)
    if not guns:
        run("cmd all move 75,136")
    while t < 90:
        k = re.search(r"tally target (\d+) mine (\d+) (\d+) theirs (\d+) (\d+)", run("step 1s !\ncheat tally 75,122"))
        t += 1
        if k[2] == "0" or k[4] in "012" and int(k[5]) <= 440 and theirs[0][0] != "zenith" or k[4] == "0":
            break
    left = int(k[3]) / int(m[3])
    won = k[2] != "0" and (k[4] in "012")
    return dict(name=name, go=p[1] == "go", left=int(p[2]) / 100, sec=int(p[3]), why=p[4], won=won and left >= KEEP, fell=won, rleft=left, rsec=t, alive=int(k[2]), n=sum(n for _, n in ours), ms=(0, 0))


def main():
    a = sys.argv[1:]
    rounds = 1
    if "--rounds" in a:
        i = a.index("--rounds")
        rounds = int(a[i + 1])
        del a[i:i + 2]
    if "map Glacier" not in run("status"):
        print(run("start Glacier attack\ncheat free enemy\nstep 1s\ncheat rule fire false\ncheat rule canGameOver false").splitlines()[0])
    r = []
    print(f"{'':20} {'says':>6} {'left':>5} {'s':>4} | {'real':>5} {'left':>5} {'s':>4}  units")
    for _ in range(rounds):
        for name in a or list(S) + list(M):
            t0 = time.time()
            f = (fight if name in S else meet)(name)
            if time.time() - t0 > 4 + f["rsec"] * 0.5:
                print("slow:", run("status")[:600])
            r.append(f)
            ok = f["go"] == f["won"]
            print(f"{name:20} {'go' if f['go'] else 'no':>6} {f['left']:5.0%} {f['sec']:4} | {'won' if f['won'] else 'dear' if f['fell'] else 'lost':>5} {f['rleft']:5.0%} {f['rsec']:4}  {f['alive']}/{f['n']}  {'' if ok else 'WRONG YES' if f['go'] else 'wrong no'}  {f['why']} [{f['ms'][0]}+{f['ms'][1]} ms]", flush=True)
    ok = sum(f["go"] == f["won"] for f in r)
    yes = sum(f["go"] and not f["won"] for f in r)
    both = [abs(f["left"] - f["rleft"]) for f in r if f["go"] or f["won"]]
    print(f"right {ok} of {len(r)} ({ok / len(r):.0%}), wrong yes {yes}, wrong no {len(r) - ok - yes}; health of survivors off by {statistics.median(both or [0]):.0%} in the median, {max(both or [0]):.0%} at worst; ms median {statistics.median(f['ms'][0] for f in r):.1f} + {statistics.median(f['ms'][1] for f in r):.1f}")


main()
