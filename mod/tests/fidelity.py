#!/usr/bin/env python3
"""Does running as fast as possible change the game? The same units travel the same way at several speeds.
usage: fidelity.py <unit> <speed>...   prints the ticks until they are 25 tiles from the core"""
import re, subprocess, sys, pathlib, time
MDT = str(pathlib.Path(__file__).resolve().parents[1] / "mdt")
def run(t):
    p = subprocess.run([sys.executable, MDT], input=t, capture_output=True, text=True, timeout=600); return p.stdout + p.stderr
unit = sys.argv[1]
run("speed max\nstart Fork survival\nstep 1s\nretreat off\nshoot off\nsave fid")
for speed in sys.argv[2:]:
    a = time.time()
    o = run(f"load fid\nretreat off\nshoot off\nspeed {speed}\ncheat spawn {unit} 1 145,128\nuntil near=core:25 max=3m !\nspeed max")
    t = [int(x) for pair in re.findall(r"t(\d+)→(\d+)", o) for x in pair]
    print(f"{unit} speed {speed:>4}: {t[1]-t[0]} ticks, real {time.time()-a:.1f} s" + ("" if "reached" in o else "  NOT REACHED"), flush=True)
