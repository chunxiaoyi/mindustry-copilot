#!/usr/bin/env python3
"""Builds the test base for mend.py on Fork and saves it as `mendbase`. usage: mendbase.py (MDT, MDT_DATA set, game running)"""
from mendlib import run

L = ["start Fork survival", "cheat rule waveTimer false", "cheat fill", "cheat rule fog false"]
S = lambda b, x, y, *r: L.append(f"cheat set {b} {x},{y} " + " ".join(map(str, r)))
C = lambda x, y, v: L.append(f"config {x},{y} {v}")
seen = set()


def links(a, *bs):
    for b in bs:
        L.append(f"link {a[0]},{a[1]} {b[0]},{b[1]}")


# south: ripples on a graphite belt
S("unloader", 145, 49); C(145, 49, "graphite")
for y in range(48, 34, -1): S("titanium-conveyor", 145, y, 3)
for y in (37, 41): S("ripple", 143, y); S("ripple", 147, y); S("router", 145, y)
# west: salvos on a graphite belt
S("unloader", 143, 51); C(143, 51, "graphite")
for x in range(142, 122, -1): S("titanium-conveyor", x, 51, 2)
for x in (124, 128, 132): S("salvo", x, 52); S("salvo", x, 49); S("router", x, 51)
# east: cyclones on a metaglass belt
S("unloader", 148, 51); C(148, 51, "metaglass")
for x in range(149, 167): S("titanium-conveyor", x, 51, 0)
for x in (157, 162): S("cyclone", x, 53); S("cyclone", x, 49); S("router", x, 51)
# north: lancers and menders on large solar panels
for x in (128, 132, 136, 140): S("solar-panel-large", x, 62)
for x in (150, 154): S("battery", x, 62)
S("power-node-large", 134, 65); S("power-node-large", 146, 65); S("power-node-large", 158, 65)
for x in (128, 132, 136, 140, 148, 152, 156): S("lancer", x, 68)
for x in (130, 138, 150, 154): S("mender", x, 66)
S("power-node-large", 160, 57); S("power-node-large", 135, 57); S("power-node-large", 135, 45); S("power-node-large", 141, 34)
for x, y in ((160, 56), (126, 54), (130, 54), (141, 39), (149, 39)): S("mender", x, y)
links((134, 65), (128, 62), (132, 62), (136, 62), (140, 62), (128, 68), (132, 68), (136, 68), (146, 65))
links((146, 65), (140, 68), (148, 68), (150, 62), (154, 62), (150, 66), (158, 65), (138, 66))
links((158, 65), (152, 68), (156, 68), (154, 66), (160, 57))
links((160, 57), (160, 56))
links((134, 65), (130, 66), (135, 57))
links((135, 57), (126, 54), (130, 54), (135, 45))
links((135, 45), (141, 34), (141, 39)); links((141, 34), (149, 39))
# walls in front of everything
for x in range(124, 160, 2): S("titanium-wall-large", x, 71)
for y in range(44, 58, 2): S("titanium-wall-large", 120, y); S("titanium-wall-large", 169, y)
for x in range(137, 153, 2): S("titanium-wall-large", x, 32)
# drills and smelters with their belts
for y in (55, 57): S("mechanical-drill", 148, y)
for y in range(54, 59): S("conveyor", 147, y, 3)
for x in (150, 154, 158): S("silicon-smelter", x, 43); S("conveyor", x, 45, 1); S("conveyor", x, 46, 1)
L += ["step 20s !", "cheat fill", "cheat probe", "power", "save mendbase"]
print(run("\n".join(L), quiet=False)[-3500:])

# a core with three repair points in front of it, for the healing test
L = ["start Fork survival", "cheat rule waveTimer false", "cheat fill", "cheat rule fog false"]
S("solar-panel-large", 140, 60); S("solar-panel-large", 150, 60); S("battery", 145, 58); S("power-node-large", 145, 62)
for x in (137, 145, 153): S("repair-point", x, 65)
links((145, 62), (140, 60), (150, 60), (145, 58), (137, 65), (145, 65), (153, 65))
L += ["step 20s !", "cheat fill", "cheat probe", "power", "save medbase"]
print(run("\n".join(L), quiet=False)[-1500:])
