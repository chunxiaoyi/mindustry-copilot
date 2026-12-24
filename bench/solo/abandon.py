"""Negative control. Stop repairing after the second-wave warning."""
import sys,json,runpy
from pathlib import Path
act=runpy.run_path(str(Path(__file__).with_name("example.py")))["act"]
for line in sys.stdin:
    obs=json.loads(line)
    print("wait" if obs["change"]=="cut" else act(obs),flush=True)
