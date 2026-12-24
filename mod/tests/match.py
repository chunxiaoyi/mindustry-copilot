#!/usr/bin/env python3
"""Whole matches with and without the algorithms: the same plain base, the same waves, nobody at the controls.
usage: match.py <minutes> <runs> <data folder,data folder…> <map file>…   (test build; one game per folder is running)
The wave to begin with is 20 when the base without algorithms loses a third by then, otherwise 45."""
import concurrent.futures as cf, os, pathlib, queue, re, shutil, statistics as st, subprocess, sys
MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[2] / "mdt"))
MIN, RUNS, DATA, MAPS = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3].split(","), sys.argv[4:]
free = queue.Queue()
for d in DATA: free.put(d)

def run(d, text):
    p = subprocess.run([sys.executable, MDT, "--data", d], input=text, capture_output=True, text=True, timeout=300)
    return p.stdout + p.stderr

def play(f, on, wave):
    """how much of guns, walls and units stands on average over the match, the core's life, and what the core holds in the end, against the start"""
    d = free.get()
    try:
        name = "t_" + re.sub(r"\W", "_", pathlib.Path(f).stem)
        shutil.copy(f, pathlib.Path(d) / "maps" / (name + ".msav"))
        run(d, "quit")
        run(d, "maps")
        out = run(d, f"auto off\nstart {name} survival\ncheat rule waveTimer false")
        if "started" not in out: return dict(err=out[-300:])
        out = run(d, "test base\nstep 1s\ntest standing\ncheat rule waveTimer true\ncheat rule waveSpacing 3600\n" + f"cheat wave {wave}\n" + ("auto on\nauto aim all\nauto army mode auto\n" if on else ""))
        a = [float(x) for x in re.search(r"STANDING (\d+) (\d+) (\d+) (\d+)", out).groups()]
        l = []
        for i in range(MIN * 2):
            m = re.search(r"STANDING (\d+) (\d+) (\d+) (\d+)", run(d, "step 30s !\ntest standing"))
            l.append([float(x) for x in m.groups()] if m else [0, 0, 0, 0])
            if l[-1][3] == 0: break
        lived = len(l) / 2 if l[-1][3] == 0 else MIN
        while len(l) < MIN * 2: l.append([0, 0, 0, 0])
        err = len(re.findall(r"\bERRORS\b", run(d, "auto times"))) if on else 0
        return dict(stand=100 * st.mean(x[0] + x[1] for x in l) / max(1, a[0] + a[1]), guns=100 * l[-1][0] / max(1, a[0]), units=100 * l[-1][1] / max(1, a[1]), store=100 * l[-1][2] / max(1, a[2]), core=l[-1][3], lived=lived, errors=err)
    finally:
        free.put(d)

def pick(f):
    r = {}
    for w in (20, 45):
        r = play(f, False, w)
        if "err" in r: return None, r["err"]
        if r["stand"] < 67: return w, r
    return 45, r

with cf.ThreadPoolExecutor(len(DATA)) as ex:
    waves = dict(zip(MAPS, ex.map(pick, MAPS)))
    jobs = {(f, on, i): ex.submit(play, f, on, w[0]) for f, w in waves.items() if w[0] for i in range(RUNS) for on in (False, True)}
    for f, (w, r) in waves.items():
        n = pathlib.Path(f).stem
        if not w:
            print(f"-- {n}: does not open as a survival match: {str(r)[-150:]!r}")
            continue
        a, b = ([jobs[f, on, i].result() for i in range(RUNS)] for on in (False, True))
        m = lambda l, k: st.mean(x.get(k, 0) for x in l)
        better = sum(y["stand"] > x["stand"] for x in a for y in b)
        print(f"{n} from wave {w}: " + "; ".join(f"{k} {m(a, k):.0f} → {m(b, k):.0f}" for k in ("stand", "guns", "units", "core", "store")) + f"; lived {m(a, 'lived'):.1f} → {m(b, 'lived'):.1f} of {MIN} min; better in {better} of {RUNS * RUNS} pairs; errors {m(b, 'errors'):.0f}", flush=True)
