import os, pathlib, re, subprocess, sys

MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[1] / "mdt"))


def run(text, quiet=True):
    p = subprocess.run([sys.executable, MDT], input=text, capture_output=True, text=True, timeout=540)
    out = p.stdout + p.stderr
    if not quiet:
        out = "\n".join(l for l in out.splitlines() if not l.startswith("[CHEAT]"))
    return out


def probe(out):
    """every PROBE line as a dictionary"""
    r = []
    for l in re.findall(r"^PROBE (.*)$", out, re.M):
        d = dict(p.split("=", 1) for p in l.split(" ") if "=" in p)
        r.append({k: int(v) if re.fullmatch(r"-?\d+", v) else v for k, v in d.items()})
    return r
