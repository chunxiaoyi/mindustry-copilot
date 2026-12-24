# Carrying whole containers by air: worth it?  (Mindustry 160.9, real game code, headless, 2026-12-24)

**Short answer:** it works by itself and heals itself, but it is a niche. For turret ammo use flares carrying by hand; for real bulk use a belt or paired mass drivers.

## Items per minute arriving at the front (one item type: graphite; measured, steady state)
| line | 30 tiles | 80 | 150 | 200 | 300 | first item at 150 / 300 | blocks at 300 | power at 300 |
|---|---|---|---|---|---|---|---|---|
| titanium conveyor, 1 unloader | 660 | 660 | 660 | 660 | 660 | 30 / 60 s | 300 | 0 |
| plastanium, 1 loading head (3 unloaders) | 1200 | 1200 | 1200 | 1200 | 1200 | 37 / 74 s | 302 | 0 |
| plastanium, 2 heads (6 unloaders) | 2250 | 2250 | 2250 | 2250 | 2250 | 37 / 74 s | 319 | 0 |
| mass drivers, single relays | 2160 | 1342 | 1270 | 1269 | 1266 | 15 / 31 s | 15 | 735/s |
| mass drivers, receiver+shooter pairs | 2160 | 2160 | 2160 | 2160 | 2160 | 5 / 10 s | 20 | 1260/s |
| 1 flare by hand (10 per trip) | 165 | 70 | 39 | 29 | 20 | 8 / 15 s | 6 | 0 |
| 10 flares, one micro-processor | 1073 | 570 | 344 | 267 | 184 | 9 / 16 s | 6 | 0 |
| 10 flares, one logic-processor | 1452 | 670 | 377 | 287 | 194 | 8 / 15 s | 6 | 0 |
| 1 mega by hand (60 per trip) | 1032 | 408 | 222 | 168 | 112 | 8 / 16 s | 6 | 0 |
| **1 mega + 3 containers** | 2059 | 1254 | 846 | 670 | 480 | 18 / 26 s | 29 | 0 |
| same, logic-processor | 2392 | 1398 | 885 | 700 | 500 | 18 / 26 s | 29 | 0 |
| same, 3 item types mixed (sum) | 3046 | 2722 | 2310 | 2018 | 1448 | 36 / 44 s | 29 | 0 |
| 1 quad + 3 vaults | 3480 | 2346 | 1467 | 1143 | 800 | 41 / 58 s | 37 | 0 |
| 1 oct + 9 vaults, *ideal loading* | 4570 | 3148 | 2299 | 1893 | 1367 | 39 / 65 s | 46 | 0 |

"First item" for boxes includes filling the first box. "Ideal loading" = item sources instead of unloaders: an upper bound, not a buildable result.
Two independent megas carried exactly double (26.3k + 26.3k in 20 min) and did not steal each other's unit.

## Cost
Blocks, from the requirements in Blocks.java, summed by the harness (150 / 300 tiles). Processor, unloaders and boxes included, turrets not.
| line | copper | lead | titanium | silicon | other | build time at speed 1 |
|---|---|---|---|---|---|---|
| titanium conveyor | 149 / 299 | 149 / 299 | 174 / 324 | 30 | | 6 / 12 s |
| plastanium, 1 head | 2 | 2 | 327 | 236 / 386 | plastanium and graphite 146 / 296 each, thorium 125 | 17 / 24 s |
| driver pairs | 3 | 753 / 1503 | 1103 / 1853 | 570 / 1020 | thorium 425 / 725 | 43 / 75 s |
| hand carriers + container | 90 | 50 | 200 | 170 | | 7 s |
| mega + 3 containers | 104 | 64 | 906 | 470 | thorium 125 | 26 s |
| quad + 3 vaults | 108 | 68 | 1506 | 650 | thorium 500 | 45 s |

Units (computed, Blocks.java:6314-6418, whole upgrade chain): flare 15 silicon, 15 s. Mega 200 silicon, 80 titanium, 40 graphite, 40 metaglass, 15 lead, 75 s.
Quad 1050 silicon, 830 titanium, 650 plastanium + 5400 cryofluid, 165 s. Oct 2050 silicon, 1250 plastanium, 830 titanium, 500 surge, 350 phase + 48600 cryofluid, 405 s.
Usually already owned: air factory, spare flares, a few megas/polys. A quad or oct is worth more in a fight than as a truck (my judgement, not measured).

## What fronts really eat (measured, firing without a pause)
5 ripples graphite **150**/min (240 with water) · 6 fuses thorium 103 · 6 cyclones plastanium 540, metaglass 864 · 6 salvos graphite 596 · 7 spectres thorium **1800** (2160 with water), graphite 1530.
- 5 ripples at 150 tiles: 5 flares kept them firing 100 % of the time (4 flares: 0.4 % empty, 3 flares: 25 % empty). At 300 tiles 9 flares did it. One flare per ripple also works with no container at all (30/min graphite, 15/min blast compound).
- 6 cyclones plastanium: one mega with boxes is enough at 80 tiles, 11 % empty at 300 tiles.
- 7 spectres need more than any single mega; driver pairs or a 2-head plastanium belt are the right tool. A full vault lasts them 33 s (computed: 1000 / 30 per s), so a store at the front only bridges short fights.

## Rule of thumb
1. Need <= ~40/min per spare flare at 150 tiles (~70 at 80, ~20 at 300): hand carriers. From 80 tiles on, items/min per flare is roughly 5900 / distance in tiles.
2. Up to 660/min and a belt can be built: titanium conveyor, always. It is cheaper and simpler than boxes.
3. More than that: driver pairs (2160/min) beat one mega with one item type at every distance from 80 tiles on, and at 30 tiles they are level.
4. Boxes (mega + container) make sense only when a belt cannot be built or would be shot, AND the need is ~200 to 800/min, or several item types must go together. One mega equals a titanium belt at ~200 tiles, one plastanium head at ~80. Quad + vault equals one plastanium head at ~190 tiles.

## The working box line (mlog/carrier.mlog, LAYOUT.csv)
- **An unloader does not load a container** (0 items in 5 s; Unloader.java `canLoad = !StorageBuild`). An inverted sorter with no filter between unloader and box passes items with no delay.
- Filling a container: 27 / 14 / 9 s with 1 / 2 / 3 lanes. Vault: 91 / 46 / 30 / 23 s with 1 / 2 / 3 / 4 lanes. Three item types on 3 lanes: 28 s. A container touching the core shares its stock and cannot be picked up.
- The carrier swaps: drop the full box on the free pad, take the emptier one home. The drop must be within 4 px of the pad centre (fails from 4.0 px on). A box keeps its items in the air, and the unloaders deliver again 1 tick after the drop.
- Every turret must be fed from BOTH pads, because each pad is empty for a whole round trip. An earlier layout with some turrets on one pad only left ripples empty 1.7 % (150 tiles) and 3.5 % (300) of the time (layout not kept). With the unloaders between the pads plus bridges: 0 % at 150 and 300 tiles.
- For low demand set `low` to about half a box, else both boxes run dry together.

### Accidents tried (80 tiles, normal rate about 1250/min)
Back to the full rate after: front box(es) destroyed, home boxes destroyed, carrier shot down with a box (once, twice, three times; needs a spare mega), processor destroyed and rebuilt, another controller takes the unit, core empty for 60 s. Lost boxes are rebuilt by the mega itself (needs 100 titanium in the core and the `logicUnitBuild` rule, which is on by default).
90 runs with 3-6 random accidents each (30/80/150 tiles): all back to >= 97 % of the undisturbed rate, always exactly 3 boxes.
Two deadlocks were found and fixed on the way (processor lost with two boxes at the front; surplus box at the front).

### Known problems
- **Boxes with blast compound or pyratite are bombs:** one box with 230 items destroyed at the front killed 4 of 5 ripples and the mega. Graphite: no damage. Carry explosives by hand straight into the turret.
- A free front pad blocked (building, or a ground unit standing on it) stops delivery until it is clear. A third front pad (`NF 3`) removes this.
- **Unfixed:** a rebuilding poly near the front can add a 4th box; with 2+2 pads everything then jams (0/min). `NF 3` avoids it, or keep rebuilders away.
- Zeniths target containers that hold items (UnitTypes.java:1152), so a box depot attracts them.
- Units flown by a processor cannot be ordered by players (they have no CommandAI). They come back 10 s after the processor stops. Both programs take every idle unit of their type that has no order.
- Mixed loads: a box counts as empty by its total, so an item nobody uses at the front blocks the swap. Send only items that are used there, or raise `low`.
- Not tested: a real server with clients, enemy fire on the way, a busy base, unit cap. Test map: flat, core always full.

## Rerun
```
cd /tmp/work/payload && ./mk.sh                       # needs /tmp/work/server.jar or SERVER_JAR=...
./run.sh @cases/main_a.txt | python3 show.py          # belts, drivers, hand carriers (about 2 min)
./run.sh @cases/main_b.txt | python3 show.py          # box carriers (about 2 min)
./run.sh @cases/demand.txt | python3 show.py          # what turrets eat;  also depot.txt, facts.txt, accidents.txt
./run.sh @cases/fuzz.txt > out/fuzz.jsonl; python3 fuzzcheck.py
./run.sh "kind=carrier unit=mega d=150 trace=5 min=5"  # one line of state every 5 s
```
Raw results: out/*.jsonl. Rates count items that reached the sink vaults at the front (or shots fired, in the depot cases), never items sent.
`mlog/example-box.mlog` and `example-hand.mlog` are the programs with settings filled in for the test map (core centre at 20,40).
