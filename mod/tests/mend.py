#!/usr/bin/env python3
"""Repairing and rebuilding, the game's default against `auto on` with fix and heal, from the same save.
usage: mend.py <rebuild|fire|repair|daggers|zeniths> [runs]   (mendbase.py first; MDT, MDT_DATA set, game running)"""
import statistics, sys
from mendlib import probe, run

ON = "auto on\nauto crew on\nauto fix on\nauto heal on"
OFF = "auto off"
CREW = "cheat spawn poly 3 core+0,8 me\ncheat spawn mega 2 core+0,8 me"


def rounds(sec, every):
    return "\n".join([f"step {every}s !", "cheat probe"] * (sec // every))


def rebuild(on, k):
    p = probe(run(f"load mendbase\n{ON if on else OFF}\n{CREW}\ncheat smash core 40 45 {k}\ncheat probe\n" + rounds(400, 2)))
    t0 = p[0]["t"]
    first = lambda ok: next(((x["t"] - t0) / 60 for x in p if ok(x)), 999)
    return {"turrets 80%": first(lambda x: x["ready"] >= 17), "all turrets": first(lambda x: x["ready"] >= 21), "everything": first(lambda x: x["ghosts"] == 0 and x["damaged"] == 0), "left": p[-1]["ghosts"], "lost": p[0]["ghosts"]}


def fire(on, k):
    #two waves from the north west come while the base lies in ruins, the second one 45 s later
    foes = lambda *l: "\n".join(f"cheat spawn {x} core-23,32 enemy" for x in l) + "\n"
    p = probe(run(f"load mendbase\n{ON if on else OFF}\n{CREW}\ncheat smash core 40 45 {k}\ncheat probe\n{foes('zenith 3', 'dagger 8')}{rounds(45, 5)}\n{foes('zenith 4', 'mace 4')}{rounds(135, 5)}"))
    units = lambda x: sum(int(u.split("×")[1]) for u in x["units"].split(",") if "×" in u)
    return {"seconds the core stood": (p[-1]["t"] - p[0]["t"]) / 60, "builders left of 5": units(p[-1]), "buildings back": p[-1]["builds"], "ghosts left": p[-1]["ghosts"], "turrets ready": p[-1]["ready"], "turrets after 45 s": p[9]["ready"], "enemies left": p[-1]["enemies"]}


def repair(on, k):
    where = "cheat wound core+0,-14 7 30\ncheat wound core-18,0 7 40\ncheat wound core+15,0 8 35\ncheat wound core-5,17 5 80"
    units = ["cheat spawn poly 3 core-15,8 me\ncheat spawn mega 2 core-15,8 me", "cheat spawn mega 4 core+0,-12 me", "cheat spawn mega 5 core+0,8 me", "cheat spawn poly 2 core+10,2 me\ncheat spawn mega 2 core+10,2 me", "cheat spawn mega 6 core-20,0 me"][k % 5]
    p = probe(run(f"load mendbase\n{ON if on else OFF}\n{units}\n{where}\ncheat probe\n" + rounds(240, 2)))
    t0 = p[0]["t"]
    first = lambda ok: next(((x["t"] - t0) / 60 for x in p if ok(x)), 999)
    return {"turrets healed": first(lambda x: x["hurt"] == 0), "half healed": first(lambda x: x["missing"] < p[0]["missing"] / 2), "all at 100%": first(lambda x: x["damaged"] == 0), "left": p[-1]["damaged"], "hurt": p[0]["damaged"]}


def group(on, own, foe):
    #ten units stand before the base, a small wave comes every half minute, eight times
    waves = "\n".join([f"cheat spawn {foe} core-20,38 enemy\nstep 30s !\ncheat probe"] * 8)
    p = probe(run(f"load medbase\n{ON if on else OFF}\ncheat spawn {own} core+0,24 me\nstep 1s !\ncheat probe\n{waves}\nstep 60s !\ncheat probe"))
    units = lambda x: sum(int(u.split("×")[1]) for u in x["units"].split(",") if "×" in u)
    return {"alive after 4 waves": units(p[4]), "alive at the end": units(p[-1]), "health at the end": p[-1]["hp"], "enemies left": p[-1]["enemies"]}


def daggers(on, k):
    return group(on, "dagger 10", "dagger 4")


def zeniths(on, k):
    return group(on, "zenith 10", "zenith 5")


def table(name, f, runs):
    r = {on: [f(on, k) for k in range(1, runs + 1)] for on in (False, True)}
    print(f"\n{name}, {runs} runs each")
    for key in r[True][0]:
        a, b = [x[key] for x in r[False]], [x[key] for x in r[True]]
        print(f"  {key:20} default median {statistics.median(a):7.1f} ({min(a):.0f}..{max(a):.0f})   ours {statistics.median(b):7.1f} ({min(b):.0f}..{max(b):.0f})")
    return r


if __name__ == "__main__":
    f = {"rebuild": rebuild, "fire": fire, "repair": repair, "daggers": daggers, "zeniths": zeniths}[sys.argv[1]]
    table(sys.argv[1], f, int(sys.argv[2]) if len(sys.argv) > 2 else 5)
