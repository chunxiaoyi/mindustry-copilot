#!/usr/bin/env python3
"""What belongs to others stays as it is, and what is ours still works. Needs a test build (TEST=1 build.sh).
usage: guard.py <data folder>   (game running)"""
import os, pathlib, re, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
D = sys.argv[1]
ok = bad = 0


def run(text):
    p = subprocess.run([sys.executable, MDT, "--data", D], input=text, capture_output=True, text=True, timeout=600)
    return p.stdout + p.stderr


def check(name, text, *want):
    global ok, bad
    out = run(text)
    miss = [w for w in want if not re.search(w, out, re.S)]
    if miss:
        bad += 1
        print(f"FAIL {name}\n     missing {miss}\n" + "\n".join("       " + l for l in out.splitlines()[:25]))
    else:
        ok += 1
        print(f"ok   {name}")


run("quit\nauto off")
run("start Fork survival\nstep 1s\ncheat fill\nauto on\nauto army off\nauto fix off\nauto mine off\nauto haul off\nauto heal off\nauto crew on\ntest place")
check("an algorithm builds its line", "test order\nuntil built max=1m\ntest owned", r"order: null", r"6 held, other name: false, empty place: false")
check("only what is still ours is taken down", "test remove\nstep 20s\ntest stands\nauto log 12", r"row: - copper-wall conveyor0 conveyor0 conveyor0 conveyor0", r"left alone")
check("changed while it was queued", "test race\nstep 10s\ntest stands", r"queued: null null", r"conveyor0 -\n")
check("a plan put there by hand stays", "test hand", r"refused: true, still there: true")
check("taking back orders hits only its own", "test retract", r"1 1, 2 left")
check("no crossing in a friend's belt", "test cross", r"over a friend's: 0 crossings, \d bridges, touches it: false")
check("a crossing in our own belt", "test crossown", r"over ours: 1 crossings")
check("one delivery, and the standing supply stays", "test supply\nstep 25s\ntest supplied\nauto log 5", r"ammo [1-9]\d*, need gone: true, not a standing supply: true, the standing one is still there: true")
run("start Fork survival\nstep 1s\ncheat fill\nauto off\ntest place")
check("called off on the way: the goods go home", "test bring\nstep 40\ntest calloff\nstep 10s\ntest hands", r"called off with [1-9]\d* graphite", r"over: true \(called off\), hands 0, delivered 0, lost 0")
check("a delivery that arrives", "test bring\nstep 15s\ntest hands", r"over: true \(done\), hands 0, delivered [1-9]\d*, lost 0")
check("the piece that joins comes last", "test feedline\nstep 15s\ntest joined", r"order: null, held back: 1", r"joined: true, others: true, waiting: 0")
run("start Fork survival\nstep 1s\ncheat fill\nauto off\ntest place")
check("a piece is missing: not joined", "test feedline\ntest occupy\nstep 15s\ntest joined\nauto log 3", r"held back: 1", r"joined: false, others: true, waiting: 0", r"isn't joined")
check("a piece doesn't fit: nothing is placed", "test missing", r"order: without all pieces it would spill.*queued: 0")
check("orders of others count at once", "test herd", r"claims true false true, a goes: true, c goes on for the friend: true")
check("and still when the unit has arrived", "step 20s\ntest arrived", r"arrived: true, still his: true true")
check("a link asked for twice stays", "test wire", r"asked true, linked: true, again \w+, linked: true")
g = run("start Fork survival\nstep 1s\ncheat fill\ncheat set graphite 1000\ntake graphite 10\nstep 5s\nstatus")
check("other goods in the hands go home before digging", "dig copper\nstep 25s\nstatus", r"graphite 9000 \(\+10 −10\)", r"digging copper")
print(f"\n{ok} ok, {bad} failed")
sys.exit(bad > 0)
