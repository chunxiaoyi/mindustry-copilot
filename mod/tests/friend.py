#!/usr/bin/env python3
"""Two real clients on a local server: what one of them owns stays as it is when the other one works beside it.
usage: friend.py <data of A> <data of B> <address> <file that feeds the server console>   A is Claude's client, B a friend."""
import os, pathlib, re, subprocess, sys, threading, time

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
A, B, ADDR, CONSOLE = sys.argv[1:5]
ok = bad = 0


def run(who, text, limit=100):
    p = subprocess.run([sys.executable, MDT, "--data", who], input=text, capture_output=True, text=True, timeout=limit)
    return p.stdout + p.stderr


def console(text):
    with open(CONSOLE, "w") as f:
        f.write(text + "\n")
    time.sleep(0.6)


def check(name, out, *want, no=()):
    global ok, bad
    miss = [w for w in want if not re.search(w, out, re.S)] + ["NOT " + w for w in ([no] if isinstance(no, str) else no) if re.search(w, out, re.S)]
    if miss:
        bad += 1
        print(f"FAIL {name}\n     missing {miss}\n" + "\n".join("       " + l for l in out.splitlines()[:16]))
    else:
        ok += 1
        print(f"ok   {name}")


run(A, "auto off\nleave")
run(B, "auto off\nleave")
console("stop")
console("host Fork sandbox")
time.sleep(3)
print(run(A, f"join {ADDR} Claude").splitlines()[1][:60], "|", run(B, f"join {ADDR} mate").splitlines()[1][:60])
time.sleep(2)
core = [int(v) for v in re.search(r"core core-\w+@(\d+),(\d+)", run(A, "status")).groups()]
P = lambda dx, dy: f"{core[0] + dx},{core[1] + dy}"

# one row of ours, the friend puts something else into it, turns one piece, and builds a row of his own
check("a row of belts", run(A, f"line conveyor {P(-6, 10)} {P(6, 10)} >\nuntil built max=30s"), r"built conveyor×13")
run(B, f"remove {P(-6, 10)} over\nuntil built max=10s\nbuild copper-wall {P(-6, 10)}\nrotate {P(-3, 10)} ^ over\nline conveyor {P(0, 13)} {P(0, 17)} ^\nuntil built max=20s")
time.sleep(0.5)
o = run(A, f"remove {P(-6, 10)} {P(0, 17)}\nuntil built max=30s\nmap {P(0, 13)} 16x12")
check("only ours comes down", o, r"queued for removal: \d+ \([^)]*conveyor×5\D", r"left alone, not known to be ours: .*conveyor×6.*copper-wall|left alone, not known to be ours: .*copper-wall.*conveyor×6")
check("no crossing in a friend's belt, a bridge instead", run(A, f"?belt conveyor {P(-3, 15)} {P(3, 15)}"), r"[1-9] bridges", no=r"crossings")
check("not built over either", run(A, f"?build titanium-conveyor {P(0, 15)} ^"), r"would replace a conveyor that isn't known to be ours")
check("his own row he may change", run(B, f"?build titanium-conveyor {P(0, 15)} ^"), r"would place titanium-conveyor")
check("with a word it goes", run(A, f"?remove {P(0, 13)} {P(0, 17)} over"), r"would remove 5 \(conveyor×5\)")
check("he took ours away: written down", run(A, "auto lessons"), r"conveyor: (put copper-wall there instead|removed it|turned it)")

# wires: asked for twice at once
run(A, f"build power-node {P(-10, 6)} {P(-6, 6)}\nuntil built max=20s\nunlink {P(-10, 6)} {P(-6, 6)}\nwait 1s")
two = f"link {P(-10, 6)} {P(-6, 6)}"
o = run(A, f"{two}\n{two}\nwait 1s\nat {P(-10, 6)}")
check("a link asked for twice stays", o + run(B, f"at {P(-10, 6)}"), r"linked power-node", r"already", no=r"links 0")
print("     ", re.findall(r"[^\n]*link[^\n]*", o)[-1][:110])

# more settings than the server takes at once
sort = "\n".join(f"build sorter {P(-8 + i, -8)}\nbuild sorter {P(-8 + i, -10)}" for i in range(17))
run(A, sort + "\nuntil built max=40s")
t0 = time.time()
run(A, "\n".join(f"config {P(-8 + i, y)} copper" for i in range(17) for y in (-8, -10)))
time.sleep(9)
o = run(B, "\n".join(f"at {P(-8 + i, y)}" for i in range(17) for y in (-8, -10)))
n = len(re.findall(r"set to copper", o))
check(f"34 settings in a row, none lost, not thrown out ({n} arrived)", f"{n} " + run(A, "players"), r"^34 ", r"Claude \(you\)")

# chat
run(B, "chat 50")
long = " ".join(f"word{i}" for i in range(50))
check("a long message goes in parts", run(A, f"say {long}"), r"saying|said")
time.sleep(3)
o = run(B, "chat 10")
check("and arrives whole", o, r"word0 word1", r"word49")
check("too long: nothing is said, and we are told", run(A, "say " + "x" * 500), r"too long for the chat: 500 characters.*Nothing was said")
o = run(A, "\n".join(f"say line {i}" for i in range(9)))
check("nine in a row: the rest is refused, not swallowed", o, r"still saying the last", r"said: line 0")
time.sleep(6)
check("nobody was thrown out", run(A, "players"), r"Claude \(you\)", r"mate")

# units
console("js for(let i=0;i<4;i++){UnitTypes.mono.spawn(Team.sharded, %d, %d); UnitTypes.flare.spawn(Team.sharded, %d, %d)}" % (core[0] * 8 + 60, core[1] * 8, core[0] * 8, core[1] * 8 + 60))
time.sleep(1)
run(B, f"cmd flare move {P(18, 18)}")
o = run(A, "auto on\nauto army mode defend\nwait 6s\nauto\nunits mine")
check("units a friend sent stay his, the others work", o, r"left alone, commanded by mate: flare×4", r"mine, dig \w+: mono×\d", no=r"army[^\n]*flare×")
check("leaving gives the units back", run(A, "leave"), r"left ")
time.sleep(1)
o = run(B, "units mine")
check("they mine on by themselves", o, r"mono×4 mine")
run(A, f"auto off\njoin {ADDR} Claude")
check("after coming back nothing is known to be ours", run(A, f"?remove {P(-8, -8)} {P(8, -8)}"), r"left alone, not known to be ours|not known to be ours: sorter")
print(f"\n{ok} ok, {bad} failed")
sys.exit(bad > 0)
