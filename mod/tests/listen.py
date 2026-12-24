#!/usr/bin/env python3
"""Two clients on a local server: listening beside other commands. usage: listen.py <data of A> <data of B>   (both connected; A listens, B speaks)"""
import os, pathlib, re, subprocess, sys, time

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))
A, B = sys.argv[1:3]
ok = bad = 0


def start(who, text):
    p = subprocess.Popen([sys.executable, MDT, "--data", who] + (["--stop"] if text == "--stop" else []), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    p.stdin.write("" if text == "--stop" else text)
    p.stdin.close()
    p.t0 = time.time()
    return p


def end(p, limit=30):
    try:
        p.wait(limit)
    except subprocess.TimeoutExpired:
        return "STILL RUNNING", time.time() - p.t0
    return p.stdout.read(), time.time() - p.t0


def run(who, text):
    return end(start(who, text))


def check(name, got, want, took=None, under=None, no=None):
    global ok, bad
    good = re.search(want, got, re.S) and not (no and re.search(no, got, re.S)) and (under is None or took < under)
    ok, bad = ok + bool(good), bad + (not good)
    print(("ok   " if good else "FAIL ") + name + (f" ({took:.1f}s)" if took is not None else "") + ("" if good else "\n" + "\n".join("       " + l for l in got.splitlines()[:12])))


run(A, "news"), run(B, "news")
l = start(A, "listen 1m")
time.sleep(1)
o, t = run(A, "status\nplayers\nbuild duo core+7,7 ?")
check("orders go on beside a listener", o, r"RUNNING.*would place|already", t, 2)
o, t = run(A, "wait 2s")
check("a wait beside a listener keeps its time", o, r"▶ last", t, 4)
check("the listener is still there", "yes" if l.poll() is None else "no", "yes")
said = time.time()
run(B, "say 在吗")
o, _ = end(l)
check("wakes when somebody speaks", o, r"💬 .*在吗.*said something", time.time() - said, 4)

run(B, "say 你走开的时候说的")
o, t = run(A, "listen 20s")
check("what was said in between is not missed", o, r"你走开的时候说的.*said something", t, 4, no="在吗")
o, t = run(A, "listen 3s")
check("not told twice, ends in time", o, r"nobody said anything", t, 5, no="你走开")
o, _ = run(A, "say 我自己说的\n")
o, t = run(A, "listen 2s")
check("own words don't wake it", o, r"nobody said anything", t, 4)

l = start(A, "listen 25s")
time.sleep(1)
addr = re.search(r"\S+:\d+|localhost\S*", run(B, "status")[0])
run(B, "leave")
time.sleep(1)
o, t = run(B, f"join {addr.group() if addr else 'localhost'} friend2")
check("the other one is back", o, r"joined")
time.sleep(1)
check("coming and going wakes nobody", "yes" if l.poll() is None else "woken: " + l.stdout.read(), "yes")
run(B, "say 我回来了")
check("but words after it do", end(l)[0], r"我回来了.*said something")

w = start(A, "wait 1m")
time.sleep(1)
o, t = run(A, "status")
check("a bare wait makes way", o, r"RUNNING", t, 2)
check("and says why it ended", end(w)[0], r"another command came in")

w = start(A, "wait 40s\nstatus")
time.sleep(1)
o, t = run(A, "build duo core+9,9")
check("behind a wait with more to do: told at once", o, r"nothing of this was run.*wait 40s.*1 more lines.*--stop", t, 2)
o, t = run(A, "--stop")
check("--stop says what it ends", o, r"stopping `wait 40s`")
check("and the rest goes on", end(w)[0], r"stopped by request.*RUNNING")
check("--stop with nothing running", run(A, "--stop")[0], r"nothing is running")

w = start(A, "wait 40s\nsay THIS MUST NOT BE SAID")
time.sleep(1)
w.kill()
time.sleep(1.5)
o, t = run(A, "status")
check("a killed client's batch ends", o, r"RUNNING", t, 2)
time.sleep(1)
check("and its later lines are not run", run(B, "chat 30")[0], r"在吗", no="MUST NOT")

l = start(A, "listen 1m")
time.sleep(1)
l.kill()
time.sleep(1)
run(B, "say 听的人刚被关掉")
time.sleep(1)
o, t = run(A, "listen 10s")
check("words said to a killed listener reach the next one", o, r"听的人刚被关掉", t, 4)

l = start(A, "listen 1m")
time.sleep(1)
m = start(A, "listen 1m")
check("a newer listener takes over", end(l)[0], r"newer listen took over")
o, _ = run(A, "leave")
check("ends when disconnected", end(m)[0], r"not connected any more: left")
check("no listening alone", run(A, "listen")[0], r"✗ listen.*nobody to listen to")
check("only alone", run(A, "status\nlisten 5s")[0], r"listen is sent alone")
print(f"\n{ok} ok, {bad} failed")
sys.exit(bad > 0)
