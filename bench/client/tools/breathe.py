#!/usr/bin/env python3
"""Puts Slice.breathe() at the start of the loops over buildings, units and the like, so that a long round never halts the game.
usage: breathe.py <file.java>…   (safe to run again)"""
import re, sys
KIND = r"Building|Unit|Want|Vein|Ghost|Wreck|Board\.Need|Post|CoreBuild|BlockPlan|BuildPlan|Player|UnitType|Weapon"
for f in sys.argv[1:]:
    out, n = [], 0
    lines = open(f).read().split("\n")
    static = 0
    for i, l in enumerate(lines):
        out.append(l)
        m = re.search(r"for\((?:final )?(?:%s) \w+ : (.*)\)\{$" % KIND, l) or re.search(r"for\(int \w+ = 0; \w+ < (?:Math\.min\()?\w+(?:\.\w+)?\.size.*\)\{$", l)
        if m and ".values()" not in l and ".entries()" not in l and "Slice.breathe()" not in (lines[i + 1] if i + 1 < len(lines) else ""):
            #not where the game itself waits for the answer
            pad = re.match(r"\s*", l)[0]
            out.append(pad + "    Slice.breathe();")
            n += 1
    open(f, "w").write("\n".join(out))
    print(f, n)
