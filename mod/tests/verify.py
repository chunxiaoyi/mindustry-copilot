#!/usr/bin/env python3
"""Checks every command against a real running match. usage: verify.py  (game already running, MDT_DATA set)"""
import json, os, pathlib, re, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
ok = bad = 0


def run(text):
    p = subprocess.run([sys.executable, MDT], input=text, capture_output=True, text=True, timeout=900)
    return p.stdout + p.stderr


def check(name, text, *want, no=()):
    """want: regexes that must all occur in the output of the commands"""
    global ok, bad
    out = run(text)
    miss = [w for w in want if not re.search(w, out, re.S)] + ["NOT " + w for w in ([no] if isinstance(no, str) else no) if re.search(w, out, re.S)]
    if miss:
        bad += 1
        print(f"FAIL {name}\n     missing {miss}\n     got:\n" + "\n".join("       " + l for l in out.splitlines()[:30]))
    else:
        ok += 1
        print(f"ok   {name}")
    return out


def group(t):
    print(f"\n== {t}")


only = set(sys.argv[1:])


def want(g):
    if only and g not in only:
        return False
    group(g)
    return True


def fresh(mode="survival", name="Fork", fill=True):
    out = run(f"auto off\nstart {name} {mode}\nstep 1s\n" + ("cheat fill" if fill else ""))
    assert "started" in out, out


if want("look"):
    fresh(fill=False)
    check("status", "status", r"map Fork", r"core core-\w+@\d+,\d+", r"copper \d+", r"you: \w+@")
    check("map", "map core 30x20 path", r"top = larger y", r"C core-", r"@ you")
    check("map all", "map all", r"@ your core", r"\$")
    check("ores", "ores\nores sand", r"copper: \d+ tiles", r"sand: \d+ tiles")
    check("waves", "waves 3", r"leaves 1: ", r"leaves 3: ", r"2 ground spawns")
    check("path", "step 2s\nresume\npause\nstep 10s\npath", r"every 6th tile: \d+,\d+", r"\((\d{3}) tiles\)")
    check("blocks", "blocks turret", r"duo \(cu35\)")
    check("info", "info duo\ninfo dagger\ninfo copper\ninfo ground-factory", r"range [\d.]+ tiles", r"speed", r"hardness 1", r"silicon 10 lead 10")
    check("name guessing", "info silicon-sm\ninfo wall", r"silicon-smelter 2x2|silicon-smelter 3x3", r"could be:")
    check("menu text", "maps\nhelp", r"Glacier 150x250 · attack", r"until <cond>")
    check("unknown command", "fly me to the moon", r"unknown command fly")

if want("time"):
    fresh(fill=False)
    o = check("step is exact", "step 600\nstep 10s", r"▶ t\d+→\d+ \(10s\).*▶ t\d+→\d+ \(10s\)")
    n = [int(x) for pair in re.findall(r"t(\d+)→(\d+)", o)[:2] for x in pair]
    print("     ticks", n, "→", "exact" if n[1] - n[0] == 600 and n[3] - n[2] == 600 else "WRONG")
    a, b = run("status"), run("status")
    check("stays paused between calls", "status", re.search(r"t\d+ \(", a).group(0).replace("(", r"\("), r"paused")
    check("until item count", "dig copper\nuntil copper>=210 max=3m", r"digging copper", r"reached: copper>=210")
    check("until time limit", "until copper>=9999 max=2s", r"gave up waiting", r"\(2s\)")
    check("until wave", "until wave max=5m", r"reached: wave", r"wave 2")
    check("wave now", "wave\nstep 3s\nunits enemy", r"wave 3", r"enemies: [1-9]", r"dagger|flare")
    check("resume and pause", "resume", r"real time")
    import time as _t
    t0 = int(re.search(r"· t(\d+)", run("status")).group(1)); _t.sleep(2)
    t1 = int(re.search(r"· t(\d+)", run("pause\nstatus")).group(1))
    print(f"     2 s of real time moved the clock by {t1 - t0} ticks")
    check("speed limit", "speed 4\nstep 4s\nspeed max", r"\(4s\)")
    check("bad order holds the clock", "build duo 1,1\nstep 10s\nstatus", r"in the way|outside", r"time not advanced", no=r"map Fork")
    check("! goes on anyway", "build duo 1,1\nstep 1s !", r"▶ t")

if want("build"):
    fresh(fill=False)
    check("dry run places nothing", "?build duo core+6,6\nqueue", r"would place duo×1", r"nothing queued")
    check("build costs items", "build duo core+6,6\nuntil built", r"costs copper 35", r"copper \d+ \(−35\)", r"built duo×1")
    check("a question mark at the end is a dry run too", "build duo core+8,6 ?\nqueue", r"would place duo×1", r"nothing queued")
    check("words it doesn't know stop the order", "build duo core+8,6 please\nmine copper 4 drills=3\nqueue", r"don't know what to do with|not a position", r"no option called drills=", r"nothing queued")
    check("same spot twice", "build duo core+6,6", r"already a duo")
    check("overlap in one order", "build silicon-smelter core+6,8 core+7,8", r"1 of 2 pieces refused", r"overlaps silicon-smelter")
    check("cancel", "cancel\nqueue", r"dropped", r"nothing queued")
    check("not enough material", "build ripple core+8,8\nstep 5s", r"have 0", r"still short of")
    check("until built notices it is stuck", "until built max=2m", r"stuck", r"short of")
    run("cancel\ncheat fill")
    check("out of builder range: flies there", "build duo core-10,34\nuntil built\nstatus", r"built duo×1", r"you: \w+@")
    check("wall in the way", "build duo 1,1", r"in the way")
    check("outside", "build duo 900,900", r"outside the map")
    check("no ore", "?build mechanical-drill core+4,4 core-6,5 core+9,-3 core-9,-6 core+5,-9 core-5,-9 core+3,9 core+12,3", r"no ore under it")
    check("line", "line conveyor core-8,12 core+8,12\nuntil built\nat core,12", r"conveyor×17", r"facing >")
    check("crossing gets a junction", "line conveyor core+2,16 core+2,8\nuntil built\nat core+2,12", r"junction×1", r"junction@")
    check("crossing a belt that is only queued", "line conveyor core-20,20 core-10,20\nline conveyor core-15,24 core-15,16\nuntil built\nat core-15,20", r"junction@")
    check("diagonal line", "line conveyor core-8,14 core+8,18", r"is diagonal")
    check("remove", "remove core-8,12 core+8,12\nuntil built\nbuilds conveyor core-8,12 0\nbuilds conveyor core+8,12 0", r"removal: 17", r"removed 17", r"none.*none")
    check("rect", "rect copper-wall core-6,18 core-3,20\nuntil built", r"built copper-wall×12")
    check("rotate", "build conveyor core-4,8 >\nuntil built\nrotate core-4,8 ^\nuntil built\nat core-4,8", r"facing \^")
    check("replace by a better belt", "build titanium-conveyor core-4,8 ^\nuntil built\nat core-4,8", r"titanium-conveyor@")
    check("says what it replaces", "?build router core-4,8", r"replaces your titanium-conveyor×1")
    check("copy", "copy core-6,18 core-3,20 core-18,15\nuntil built", r"built copper-wall×12")
    check("schematic", "schem save probe core-6,18 core-3,20\nschem list\nschem place probe core-12,24\nuntil built", r"saved schematic", r"probe 4x3", r"built copper-wall×12")
    check("schematic with spaces in its name", "schem save 我的 蓝图 2 core-6,18 core-3,20\nschem reload\nschem list\n?schem place 我的 蓝图 2 core-12,30", r"saved schematic 我的 蓝图 2", r"read the schematics folder again: [1-9]", r"我的 蓝图 2 4x3", r"would place copper-wall×12")
    check("first", "build duo core+10,-8 core+12,-8 core+14,-8\nfirst 1,1", r"nothing queued at 1,1")
    run("until built")

if want("belts"):
    fresh()
    check("route into the core", "belt conveyor core-12,12 core\nuntil built", r"route .*→", r"built conveyor")
    run("rect copper-wall core-14,7 core+14,7\nuntil built")
    check("route has to jump a wall", "?belt conveyor core+0,12 core", r"bridges")
    check("bridge really carries", "belt conveyor core+6,12 core\nuntil built\nbuilds bridge", r"bridge-conveyor×2")
    o = check("coordinates of the start", "at core+6,12", r"conveyor@|bridge-conveyor@")
    # an item source is a sandbox block, so it is set by cheat; the belt then has to deliver
    check("items arrive over the bridge", "cheat set item-source core+6,13\nconfig core+6,13 thorium\ncheat give thorium -5000\nstep 20s", r"set to thorium", r"thorium \d+ \(\+\d+\)")
    check("bridge by hand", "line bridge-conveyor core-10,-10 core-4,-10\nuntil built\nat core-10,-10", r"bridge to")
    check("pipes", "build mechanical-pump 1,1\nbelt conduit core+10,-10 core+16,-4", r"route")

if want("mix"):
    fresh()
    # the two real accidents of 24 December: an unset unloader beside a coal belt, and a bridge end beside a lead belt
    run("cheat set item-source 149,60\nconfig 149,60 coal\nline conveyor 150,60 160,60\nbuild graphite-press 161,60\nbuild overdrive-dome 155,63\nline conveyor 163,60 163,56 v\nuntil built max=60s !\n"
        "take silicon 30\nput 155,63\nuntil jobs\ntake phase-fabric 20\nput 155,63\nuntil jobs")
    check("clean belts are called clean", "mix", r"every belt carries one kind")
    check("unset unloader: said before it stands", "?build unloader 155,61", r"will jam: conveyor@155,60 carries coal, unloader@155,61 \(no item set\) adds silicon\+phase-fabric.*stops at conveyor@160,60.*graphite-press@161,60 only takes coal")
    check("one tile further is fine", "?build unloader 155,65", r"would place", no=r"jam|mixes")
    check("what would jam is taken back before it goes out", "build unloader 155,61\nstep 1s", r"will jam: conveyor@155,60.*taken back, 1 pieces are not placed", r"time not advanced|not run")
    check("nothing of it was built", "step 3s\nat 155,61", r"155,61: floor")
    check("placed when told to", "build unloader 155,61 anyway\nuntil built", r"will jam: conveyor@155,60", r"built unloader", no=r"taken back")
    check("an unloader tells whom it feeds", "at 155,61", r"gives silicon\+phase-fabric to .*conveyor@155,60")
    check("found on the belt, with the place it comes from", "config 149,60 none\nstep 40s\nmix", r"mixed now, and it jams: line of 6, conveyor@155,60 → 160,60: .*silicon begins at conveyor@155,60, comes from unloader@155,61 \(no item set\).*graphite-press@161,60 at the end only takes coal")
    run("cheat set item-source 149,58\nconfig 149,58 lead\nline conveyor 150,58 160,58\nbuild scatter 161,58\ncheat set item-source 154,53\nconfig 154,53 sand\nbuild bridge-conveyor 154,54 set=154,57\nline conveyor 155,57 157,57 >\nuntil built max=30s !")
    check("bridge end: said before it stands", "?build bridge-conveyor 154,57", r"will jam: conveyor@154,58 carries lead, bridge-conveyor@154,57 \(bridge end, gives to all sides\) adds sand.*scatter@161,58 only takes lead", r"gives to several sides: bridge-conveyor@154,57")
    check("armored belt keeps it out", "build armored-conveyor 154,58 >\nuntil built\n?build bridge-conveyor 154,57", r"would place", no=r"jam|mixes")
    run("start Fork survival\nstep 1s\ncheat fill\ncheat set item-source 151,65\nconfig 151,65 sand\nline conveyor 151,64 151,54 v\nline conveyor 151,53 148,53 <\nuntil built max=30s !")
    check("a mixed belt into the core is not an alarm", "cheat set item-source 155,62\nconfig 155,62 coal\n?line conveyor 154,62 152,62 <", r"mixes, but all of it is taken at the end", no=r"will jam")

    run("cancel")
    check("loose ends are named", "?build unloader core+7,7 set=coal\n?build silicon-smelter core-11,9", r"unloader@\d+,\d+ has nothing to take coal from.*no belt brings anything yet to silicon-smelter \(\S*coal\S*\).*nothing takes silicon out of silicon-smelter")
    check("no loose end beside the core", "?build unloader core+3,0 set=coal", r"would place", no=r"nothing to take")

if want("watch"):
    fresh()
    # shortages that last against pauses, causes of losses, ammunition, power
    run("build duo core+10,0 core+12,0\nuntil built\ntake graphite 20\nput core+10,0\nput core+12,0\nuntil jobs")
    check("nothing wrong, nothing listed", "step 12s\nstatus", r"you: ", no=r"look at first|low on ammo|not working")
    check("no generator on the grid", "build silicon-smelter core+10,8\nbuild power-node core+10,5\nuntil built\nstep 12s\nstatus", r"look at first:.*no power at all: silicon-smelter×1 @ .*hang on no generator")
    check("too little power", "build combustion-generator core+13,6\nuntil built\nlink core+10,5 core+13,6\nlink core+10,5 core+10,8\nstep 15s\nstatus", r"no power at all|too little power|combustion-generator.*(no|missing|needs)")
    check("machines that stand still are listed with the time", "at core+10,8", r"stood still (9\d|100)% of the last half minute")
    check("low ammo is called out once", "cheat empty\nstep 5s\nstatus", r"AMMO LOW .*duo@.*look at first:.*duo×2 without ammo @ .*takes .*graphite \(core \d+\)")
    check("fire is named as the cause", "build container core+20,0\nuntil built\ntake spore-pod 50\nput core+20,0\nuntil jobs\ncheat fire core+20,0\nstep 2s\nstatus", r"fire at \d+ buildings around .*container.*fed by spore-pod")
    check("a loss tells its cause", "cheat hurt core+20,0\ncheat fire core+20,0\nstep 2m", r"LOST 1: container@.*\(by fire, it held spore-pod")
    check("enemy as the cause", "build copper-wall core+18,0 core+18,1\nuntil built\ncheat hurt core+18,0\ncheat spawn horizon core+28,0 6\nstep 40s !", r"LOST .*\(by .*horizon")

if want("plan"):
    fresh()
    # a blueprint: what it costs, eats and makes, against the core; and laying it where something is being torn down
    run("rect copper-wall core+10,-2 core+13,1\nbuild silicon-smelter core+20,0\nbuild combustion-generator core+23,0\nbuild mechanical-drill core+20,4\nuntil built max=40s !\nschem save 小 硅厂 core+19,-1 core+23,5")
    check("blueprint: what it is made of and needs", "schem info 小 硅厂", r"silicon-smelter.*costs copper \d+.*needs from outside per minute: .*sand 90.*coal 45.*gives per minute: silicon 90|gives per minute: silicon")
    check("found by a part of its name", "schem info 硅厂", r"silicon-smelter")
    check("the core is too poor for it", "cheat give copper -100000\ncheat give copper 20\n?schem place 硅厂 core-12,24", r"not enough in the core: copper \d+ more \(none coming in\)")
    check("lays the rest once the old ones are gone", "cheat fill\nremove core+10,-2 core+13,1\nrect titanium-conveyor core+10,-2 core+13,1\nuntil built max=60s\nbuilds titanium-conveyor", r"titanium-conveyor×16", no=r"✗")
    run("schem save 十六 core+10,-2 core+13,1\nremove core+10,-2 core+13,1")
    check("a blueprint over a place being cleared", "schem place 十六 core+11,-1\nuntil built max=60s\nbuilds titanium-conveyor", r"titanium-conveyor×16", no=r"✗")
    a = [int(x) for x in re.search(r"copper: \d+ tiles.*? x(\d+)\.\.(\d+) y(\d+)\.\.(\d+)", run("ores copper core-20,20")).groups()]
    check("what the drills stand on is counted", f"?rect mechanical-drill {a[0]},{a[2]} {a[1] + 1},{a[3] + 1}", r"drills: \d+ on copper")
    out = check("a big refusal stays short", "?rect conveyor core-60,-40 core+40,40", r"pieces refused", r"wall in the way")
    check("(it was %d lines)" % len(out.splitlines()), "status" if len(out.splitlines()) < 20 else "nonsense", r"map Fork")
    check("nothing builds twice", "queue", r"nothing|empty")

if want("mining"):
    fresh()
    check("mine copper", "mine copper 6\nuntil built\nstep 60s\nstatus", r"mechanical-drill|pneumatic-drill", r"copper \d+ \(\+\d+", r"\+\d+/min")
    check("mine lead with a named drill", "mine lead 4 drill=mechanical-drill\nuntil built\nbuilds idle", r"mechanical-drill on lead")
    check("mine sand", "?mine sand 4", r"on sand")
    check("drill too weak", "?mine titanium 4 drill=mechanical-drill", r"too weak")

if want("self"):
    fresh()
    check("go", "go core+20,5\nuntil idle\nstatus", r"reached: idle", r"you: \w+@")
    check("take and put", "build duo core+6,6\nuntil built\ntake graphite 20\nput core+6,6\nuntil jobs\nat core+6,6", r"ammo [1-9]\d*/", r"graphite")
    check("feed", "build duo core+8,6 core+10,6 core+12,6\nuntil built\nfeed graphite\nuntil jobs\nbuilds duo", r"to 4 turrets", r"duo×4", no=r"no ammo")
    check("put refuses politely", "take thorium 5\nput core+6,6\nuntil jobs\nlog 3\nstatus", r"doesn't accept thorium")
    check("supply", "build graphite-press core+14,6\nuntil built\nsupply core+14,6 coal\nstep 6s\nat core+14,6\nsupply off", r"stocked by hand with coal", r"holds .*coal", r"no longer supplying")
    check("dig", "drop\ndig sand\ndig copper\nstep 30s\nstatus", r"digging copper", r"copper")
    check("dig what it can't", "dig thorium", r"can't dig")
    check("shoot", "dig stop\ncheat spawn dagger 1 core+14,14\nshoot auto\nuntil clear max=1m !", r"killed dagger×1")

if want("power"):
    fresh()
    run("build combustion-generator core+7,-7\nbuild silicon-smelter core+14,-7\nuntil built")
    check("why idle: power and items", "builds idle", r"needs .*power", r"silicon-smelter")
    check("node links by itself and by command", "build power-node core+10,-7\nuntil built\npower\nlink core+10,-7 core+7,-7 core+14,-7\nat core+10,-7", r"linked to \d+")
    check("power reads the same while paused", "power\npower", r"makes 0/s")
    check("power flows", "take coal 20\nput core+7,-7\nuntil jobs\nstep 5s\npower", r"makes 60/s", r"satisfied (?:100|\d\d)%")
    check("unlink", "unlink core+10,-7 core+14,-7\npower", r"unlinked")
    check("too far", "build power-node core-20,-7\nuntil built\nlink core-20,-7 core+7,-7", r"too far")

if want("units"):
    fresh()
    run("build ground-factory core+12,10\nuntil built")
    check("factory without plan", "builds idle", r"no unit chosen|needs")
    check("factory config", "config core+12,10 dagger\nat core+12,10", r"set to dagger", r"needs silicon 10 lead 10")
    check("factory off", "config core+12,10 none\nconfig core+12,10 dagger", r"set to none", r"set to dagger")
    check("factory refuses", "config core+12,10 flare", r"makes dagger")
    run("cheat spawn dagger 4 core+10,-10 me\ncheat spawn mono 1 core me\ncheat spawn poly 1 core me\nstep 10")
    check("units list", "units mine", r"dagger×\d", r"mono×\d")
    check("move", "cmd dagger move core-15,-8\nstep 12s\nunits mine", r"4 units →", r"dagger×4")
    check("list one type", "units mono", r"mono×1", no=r"dagger")
    check("a way with several stops", "cmd mono move core-10,10 core+10,10\nunits mono\nuntil arrived=mono max=40s !\nunits mono", r"→ \d+,\d+ → \d+,\d+", r"more stops", r"reached: arrived=mono", r"no orders")
    check("attack a building", "cheat set scrap-wall core-20,-8 enemy\ncmd dagger attack core-20,-8\nuntil copper<1 max=15s\nlog 3", r"attack scrap-wall", r"destroyed enemy scrap-wall")
    check("until units are lost", "cheat spawn dagger 1 core+10,-10 me\nstep 1s\nuntil lost=1 max=2s !", r"gave up waiting")
    check("command by name", "cmd mono mine\ncmd poly rebuild\ncmd dagger mine", r"1 units now mine", r"1 units now rebuild", r"can't mine")
    # the game's path finder works in real time beside the match; units must keep walking while the clock runs fast and the map changes
    run("start Glacier attack\nstep 1s\ncheat fill\ncheat spawn atrax 12 core+0,8 me\nstep 1s\ncmd atrax move 84,110")
    walls = "\n".join(f"build copper-wall core+{6 + k},12\nstep 2s !" for k in range(6))
    o = run(walls + "\nunits atrax")
    y = sorted(int(v) for v in re.findall(r"#\d+@\d+,(\d+)", o))
    check("nobody is left standing on a long march", "units atrax", r"atrax×1[012]" if y and y[-1] - y[0] < 25 and y[0] > 55 else rf"NOT TOGETHER {y}")
    check("enemy turrets", "cheat set duo 90,200 enemy\nbuilds enemy turrets\nthreat 88,196\nthreat 100,40 enemy ground", r"duo×\d+ \(range \d+, air\+ground\) @ \d+,\d+", r"\d+ reach air units at", r"nothing until")
    fresh()
    run("cheat spawn dagger 4 core+10,-10 me\nstep 10")
    check("stance", "cmd dagger stance holdfire", r"4 of 4 units")
    check("stop", "cmd all stop", r"units stopped")

if want("losses"):
    fresh()
    run("build duo core-10,34\nuntil built")
    check("a loss interrupts and drops the rest", "cheat spawn dagger 30 core-10,31\nstep 60s\nbuild duo core+6,6", r"interrupted, building lost: duo", r"later lines not run")
    check("rebuild", "cheat kill\nstep 3s !\nrebuild\nuntil built !", r"built duo×1")
    check("log", "log 10", r"lost duo@")
    check("losing the match", "cheat spawn reign 3 core+15,0\nuntil copper<0 max=5m !\nstatus", r"GAME OVER: you lost", r"CHEATS USED")
    check("no time after the end", "step 1s", r"match is over")

if want("saves"):
    fresh()
    run("build duo core+6,6\nuntil built")
    check("save", "save probe-save\nsaves", r"saved as probe-save", r"probe-save")
    check("standing orders come back with the save", "supply core+6,6 graphite\ndig copper\nsave probe-save\nload probe-save\nsupply", r"taken up again: dig copper, supply \d+,\d+ graphite", r"duo@\d+,\d+: graphite")
    check("load brings it back", "remove core+6,6\nuntil built\nload probe-save\nat core+6,6", r"loaded probe-save", r"duo@", r"CHEATS USED")
    check("missing save", "load nothing-like-this", r"no save called")
    check("quit", "quit\nstatus", r"back in the menu", r"in the menu")
    check("orders in the menu", "build duo 5,5\nstep 5", r"no match is running")

if want("modes"):
    check("attack map", "start Glacier attack\nstatus", r"enemy \w+ cores: core-")
    check("wrong mode", "start Fork attack", r"can't be played as attack")
    check("win", "cheat fill\ncheat spawn reign 6 enemy+12,0 me\nstep 1s\ncmd reign move enemy\nuntil copper<0 max=6m !\nstatus", r"GAME OVER: YOU WON", r"CHEATS USED")
    check("sandbox is labelled", "start Fork sandbox\nstep 1s\nbuild ripple core+8,8\nuntil built", r"infinite resources", r"free", r"built ripple×1")
    check("win wave", "start Fork survival winwave=2\nuntil wave=2 max=10m !\nstep 1m !", r"surviving to wave 2")

if want("campaign"):
    check("ground zero", "sector groundZero\nstep 2s", r"campaign sector", r"core core-shard")
    check("research list", "research", r"conveyor|junction|mechanical-drill|duo")
    check("other sectors aren't free", "sector frozenForest", r"has to be launched")
    check("locked blocks", "blocks turret\nbuild ripple core+8,8", r"locked", r"isn't researched")

if want("see"):
    fresh()
    o = check("screenshot", "shot probe core zoom=16 grid", r"screenshot .*probe\.png")
    f = re.search(r"screenshot (\S+\.png)", o)
    print("     size on disk", os.path.getsize(f.group(1)) if f and os.path.exists(f.group(1)) else "MISSING")

if want("auto"):
    fresh(fill=False)
    run("auto off\n" + "\n".join(f"auto {k} on" for k in ("crew", "heal", "fix", "army", "mine")) + "\nauto army mode mine")
    check("one switch at a time", "auto mine off\nauto\nauto mine on\nauto mine", r"mine off:", no=r"doesn't know")
    check("its own setting", "auto army mode defend\nauto army\nauto army mode mine", r"defend")
    check("a wrong word is refused", "auto mine sideways", r"✗|doesn't know")
    check("all on: jobs, board and units are shown", "cheat spawn mono core+4,8 3 me\nauto on\nstep 8s\nauto", r"automatic: on", r"mine: [^\n]*mono×\d", r"mine, dig \w+: mono×\d")
    o = check("a unit told by hand is left alone", "cmd mono move core+0,20\nstep 5s\nauto\nunits mine", r"left alone, commanded by cmd: mono×3")
    check("costs are shown", "auto times", r"crew: [\d.]+, [\d.]+, every 20 ticks", r"units: \d+ orders")
    check("the diary says why", "auto log 5", r"mine: .* → ")
    check("off gives everything back", "auto off\nstep 1s\nauto", r"automatic: off")

if want("queue"):
    import time as _t
    fresh(fill=False)

    def begin(text):
        p = subprocess.Popen([sys.executable, MDT], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        p.stdin.write(text)
        p.stdin.close()
        _t.sleep(1)
        return p

    a = begin("speed 1\nstep 4s")
    check("a short wait in line is fine", "status", r"map Fork", no="busy")
    a = begin("speed 1\nstep 25s\nbuild duo core+6,6")
    t0 = _t.time()
    check("no silent hang behind a long step", "build duo core+9,9", r"nothing of this was run.*`step 25s`.*1 more lines.*--stop")
    print(f"     told after {_t.time() - t0:.1f}s")
    a.wait()
    check("the long one was not disturbed", "queue\nbuilds duo", r"duo", no=r"\+9|154,60")
    a = begin("cancel\nstep 60s\nbuild router core+12,12")
    a.kill()
    _t.sleep(1)
    check("a killed client stops the clock and its later orders", "status\nqueue\nspeed max", r"paused", no=r"router")
    b0 = re.search(r"· t(\d+)", run("status")).group(1); _t.sleep(1)
    check("and it stays stopped", "status", rf"· t{b0} ")

if want("safety"):
    d = pathlib.Path(os.environ["MDT_DATA"]) / "claude-control" / "connection.json"
    c = json.loads(d.read_text())
    import http.client, socket

    def raw(headers, path="/run", method="POST"):
        k = http.client.HTTPConnection("127.0.0.1", c["port"], timeout=20)
        k.request(method, path, b"status", headers)
        return k.getresponse().status

    def expect(name, got, exp):
        global ok, bad
        if got == exp:
            ok += 1
        else:
            bad += 1
        print(("ok   " if got == exp else "FAIL ") + f"{name}: {got}")

    expect("no token", raw({}), 401)
    expect("wrong token", raw({"X-Token": "0" * 48}), 401)
    expect("from a web page", raw({"X-Token": c["token"], "Origin": "https://example.com"}), 403)
    expect("other host name", raw({"X-Token": c["token"], "Host": "evil.example:%d" % c["port"]}), 403)
    expect("right token", raw({"X-Token": c["token"]}), 200)
    ip = [i[4][0] for i in socket.getaddrinfo(socket.gethostname(), None) if not i[4][0].startswith("127.") and ":" not in i[4][0]]
    if ip:
        try:
            socket.create_connection((ip[0], c["port"]), 2)
            expect("reachable from the network", "yes", "no")
        except OSError:
            expect("not reachable on " + "the network address", "refused", "refused")
    print("     file mode", oct(d.stat().st_mode & 0o777))
    check("scripts are off", "js 1+1", r"running scripts is off")
    check("odd screenshot names stay in the folder", "shot ../../evil", r"shots/[^/ ]+\.png")

print(f"\n{ok} ok, {bad} failed")
sys.exit(bad > 0)
