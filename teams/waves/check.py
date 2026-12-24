"""Unscored offline supply and mutation tests, independent of the sealed draw."""
from runtime import *
import sys, tempfile
here=P(__file__).resolve().parent
with tempfile.TemporaryDirectory() as root:
    path=P(root);jar=P(sys.argv[1]).resolve()
    compile_all(jar,path,[here/"Waves.java",here/"test/Lab.java",here/"smoke/Probe.java"])
    output=launch(jar,path,[])
    for line in output.splitlines():
        if line.startswith("TEST "):print(line)
