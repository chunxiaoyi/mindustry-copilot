"""Isolated v160.9 survival comparisons. Runs one offline game per JVM."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

from run import EXPECTED, JAR, ROOT, BUILD


def compile_server(work):
    """Use the same seat substitutions and class rewrites as the server jar."""
    if hashlib.sha256(JAR.read_bytes()).hexdigest() != EXPECTED:
        sys.exit("Unexpected v160.9 server jar")
    src = work / "src"
    classes = work / "classes"
    src.mkdir()
    classes.mkdir()
    for folder in ("mod/src/claudectl", "server/server/claudectl"):
        for path in Path(folder).glob("*.java"):
            shutil.copyfile(path, src / path.name)
    script = Path("server/assemble.sh").read_text(encoding="utf8")
    marker = """python3 - $T/src <<'P'\n"""
    if script.count(marker) != 1 or "\nP\n" not in script:
        sys.exit("Review server assembly changes")
    adapt = script.split(marker)[1].split("\nP\n")[0]
    subprocess.run([sys.executable, "-X", "utf8", "-", src], input=adapt.encode(), check=True)
    subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                    "-cp", JAR, "-d", classes, *sorted(src.glob("*.java")),
                    "planner/bench/MotionCheck.java", "planner/waves/WaveProbe.java"], check=True, timeout=120)
    subprocess.run([sys.executable, "server/call.py", classes], stdout=subprocess.DEVNULL, check=True)
    return classes


def compare(args):
    BUILD.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD.resolve(), prefix="waves-") as directory:
        work = Path(directory)
        classes = compile_server(work)

        def play(name, seed, mode, timing, seat):
            with tempfile.TemporaryDirectory(dir=work) as here:
                command = ["java", "-Xmx1200m", "-Dfile.encoding=UTF-8",
                           f"-Djava.io.tmpdir={here}", f"-Duser.home={here}",
                           "-cp", os.pathsep.join([str(classes), str(JAR.resolve())]),
                           "claudectl.WaveProbe", name, str(seed), mode, timing,
                           ROOT / "data/blueprints/library", seat, str(args.minutes)]
                result = subprocess.run(command, cwd=here, timeout=420)
                if mode == "motion" and seat == "stock" and result.returncode == 3:
                    return False
                result.check_returncode()
                return True

        seat = "stock"
        if not play("Fork", 1002, "motion", "normal", seat):
            if not args.offline_fix:
                sys.exit("Stock worker failed the paid construction and resupply check")
            seat = "offline"
            print("Stock worker failed. Testing isolated interpolation override.", flush=True)
            play("Fork", 1002, "motion", "normal", seat)
        for name in args.maps:
            for mode in args.modes:
                for timing in args.timing:
                    play(name, args.seed, mode, timing, seat)


if __name__ == "__main__":
    os.chdir(ROOT)
    parser = argparse.ArgumentParser()
    parser.add_argument("maps", nargs="*")
    parser.add_argument("--offline-fix", action="store_true",
                        help="allow a labelled offline interpolation fix only if the stock worker fails")
    parser.add_argument("--seed", type=int, default=1002)
    parser.add_argument("--minutes", type=int, default=70, help="game minutes, 40 for the old arena cutoff")
    parser.add_argument("--modes", nargs="+", choices=["solo", "all"], default=["solo"])
    parser.add_argument("--timing", nargs="+", choices=["normal", "clear", "rush"],
                        default=["normal", "clear", "rush"])
    opts = parser.parse_args()
    if not 1 <= opts.minutes <= 600:
        parser.error("minutes must be between 1 and 600")
    compare(opts)
