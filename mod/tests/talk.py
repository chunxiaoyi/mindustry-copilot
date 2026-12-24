#!/usr/bin/env python3
"""The words friends can use in the game chat, on a local server. usage: talk.py <data of A> <data of B> <address> <file that feeds the server console>
A is Claude's client with the mod, B plays the person it listens to, and somebody else after that."""
import os, pathlib, re, subprocess, sys, time

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
A, B, ADDR, CONSOLE = sys.argv[1:5]
ok = bad = 0


def run(who, text, limit=120):
    p = subprocess.run([sys.executable, MDT, "--data", who], input=text, capture_output=True, text=True, timeout=limit)
    return p.stdout + p.stderr


def console(text):
    with open(CONSOLE, "w") as f:
        f.write(text + "\n")
    time.sleep(0.6)


def check(name, got, want, no=None):
    global ok, bad
    good = re.search(want, got, re.S) and not (no and re.search(no, got, re.S))
    ok, bad = ok + bool(good), bad + (not good)
    print(("ok   " if good else "FAIL ") + name + ("" if good else "\n" + "\n".join("       " + l for l in got.splitlines()[-14:])), flush=True)


def talk(words, wait=2.5):
    """B says it, returns what was said since"""
    run(B, "news")
    run(B, "say " + words)
    time.sleep(wait)
    return run(B, "news")


run(A, "leave"), run(B, "leave"), run(A, "quit"), run(B, "quit")
print(run(A, f"join {ADDR} 小亦家的Claude").splitlines()[-1])
print(run(B, f"join {ADDR} 老大").splitlines()[-1])
core = re.search(r"core core-\S+@(\d+),(\d+)", run(A, "status"))
x, y = int(core[1]) * 8, int(core[2]) * 8
console(f"js for(let i = 0; i < 4; i++) UnitTypes.mono.spawn(Team.sharded, {x + 60}, {y + 60}); for(let i = 0; i < 6; i++) UnitTypes.dagger.spawn(Team.sharded, {x + 60}, {y - 60}); for(let i = 0; i < 2; i++) UnitTypes.poly.spawn(Team.sharded, {x}, {y + 60})")
run(A, "auto on\nauto boss 老大\nauto army mode mine\nnews")
time.sleep(4)
check("the algorithms work as a client", run(A, "auto"), r"(?=.*mine, dig [^\n]*mono×\d)(?=.*left alone, commanded by somebody before we came, perhaps: [^\n]*dagger×6)listens to 老大.*role: \w+ \(老大 ")
check("what are you doing", talk("Claude 在干嘛"), r"Claude: .*(挖矿|digging)")
check("anybody may say stop", talk("Claude 停"), r"Claude: .*(都停了|stopped)")
check("and it stands still", run(A, "auto"), r"stopped in the chat by 老大", no=r"mine, dig")
check("go on", talk("Claude 继续"), r"Claude: .*(接着来|going on)")
time.sleep(3)
check("and it works again", run(A, "auto"), r"automatic: on.*mine, dig")
check("defend", talk("claude 防守"), r"Claude: .*(防守|defends)")
check("defending", run(A, "auto army"), r"defend \(老大\)")
check("attack a place without enemies", talk("Claude 进攻 5,5"), r"Claude: .*(没有敌方建筑|no enemy building)")
check("swarm without an enemy core", talk("SWARM IT!!!"), r"Claude: .*(没有敌方核心|no enemy core)")
check("hand it over", talk("Claude 交给你了"), r"Claude: .*(交给我|it's mine)")
check("then it plays alone", run(A, "auto"), r"role: alone.*army: auto")
check("take it back", talk("Claude 我来"), r"Claude: .*(听你们的|all yours)")
check("and it lends a hand", run(A, "auto"), r"role: help.*army: mine")
check("mine again", talk("Claude，挖矿"), r"Claude: .*(发育|digging)")
check("something it doesn't know gets no answer while Claude is here", talk("Claude 你觉得这图怎么样"), r"怎么样|nothing|^", no=r"家的Claude: ")
run(B, "leave")
print(run(B, f"join {ADDR} 队友乙").splitlines()[-1])
time.sleep(4)
check("others can't send the units about", talk("Claude 进攻"), r"Claude: .*(只听 老大|only take that from 老大)")
time.sleep(1)
check("nor swarm", talk("swarm it"), r"Claude: .*(只听 老大|only take that from 老大)|^(?!.*家的Claude: )")
check("but stop it", talk("Claude 停一下"), r"Claude: .*(都停了|stopped)")
check("and not start it again", talk("Claude 继续"), r"Claude: .*(只听 老大|only take that from 老大)")
run(A, "auto on")
print("     waiting until Claude counts as away")
time.sleep(62)
run(B, "news")
run(B, "say Claude 帮我看看这个")
time.sleep(18)
check("told once that nobody is there", run(B, "news"), r"Claude: .*(不在线|I'm away)")
run(B, "say Claude 你在哪")
time.sleep(18)
check("not told again and again", run(B, "news"), r"^", no=r"不在线|I'm away")
check("the diary knows who said what", run(A, "auto log 40"), r"老大 said stop.*队友乙 said stop")
run(A, "auto off")
print(f"\n{ok} ok, {bad} failed")
sys.exit(bad > 0)
