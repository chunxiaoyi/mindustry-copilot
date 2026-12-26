"""Reproducible local tests from the repository root. No downloads, ports, or player profiles."""
import argparse
import csv
import hashlib
import os
from pathlib import Path
import statistics
import subprocess
import sys
import zipfile

import snapshots

ROOT = Path(__file__).resolve().parents[1]
BUILD = Path("build/planner")
TMP = BUILD / "tmp"
CLASSES = BUILD / "classes"
JAR = Path("vendor/server-release.jar")
EXPECTED = "426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d"


def compile_java(game):
    sources = sorted(Path("planner/src").rglob("*.java")) + sorted(Path("planner/test").glob("*.java"))
    command = ["javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-d", CLASSES]
    if game:
        if not JAR.exists() or hashlib.sha256(JAR.read_bytes()).hexdigest() != EXPECTED:
            sys.exit("Missing or unexpected v160.9 server jar. See tools/fetch-game.sh")
        # The upstream rig uses a Unix absolute directory. Isolate its settings under ignored build/.
        rig = Path("teams/steward/tests/Rig.java").read_text(encoding="utf8")
        old = '"/tmp/steward-data-" + ProcessHandle.current().pid()'
        if rig.count(old) != 1:
            sys.exit("Rig data path changed, review isolation")
        local = BUILD / "Rig.java"
        local.write_text(rig.replace(old, '"build/planner/tmp/rig-" + java.util.UUID.randomUUID()'), encoding="utf8")
        command.extend(["-cp", JAR])
        sources += [local, "tools/java/MapDump.java", "teams/steward/tests/Prof.java",
                    "teams/steward/tests/Want.java", *sorted(Path("mod/src/claudectl").glob("*.java")),
                    *sorted(Path("planner/bench").glob("*.java"))]
    subprocess.run(command + sources, check=True, timeout=120)


def java(main, *args):
    settings = ["-Xmx1500m", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                f"-Djava.io.tmpdir={TMP.resolve()}", f"-Duser.home={TMP.resolve()}"]
    cp = os.pathsep.join(map(str, [CLASSES, JAR])) if main != "PlannerTest" else str(CLASSES)
    r = subprocess.run(["java", *settings, "-cp", cp, main, *args],
                       capture_output=True, encoding="utf8", errors="replace", timeout=180)
    if r.returncode or "FAILED " in r.stdout:
        raise RuntimeError(r.stdout[-1500:] + r.stderr[-1500:])
    return r.stdout.splitlines()


def maps():
    with zipfile.ZipFile(JAR) as jar:
        for entry in jar.namelist():
            if entry.startswith("maps/") and entry.endswith(".msav"):
                jar.extract(entry, BUILD)
    with open("data/maps/maps.tsv", encoding="utf-8-sig") as f:
        for row in list(csv.reader(f, delimiter="\t"))[1:]:
            builtin = row[0] == "自带"
            name = Path(row[1])
            path = BUILD / name if builtin else Path("build/maps/community") / name.name
            if path.is_file():
                yield ("builtin" if builtin else "community"), path, row
            elif builtin:
                raise ValueError("map manifest mismatch")


def dump():
    files = []
    groups = list(maps())
    for group in ("builtin", "community"):
        paths = [p for g, p, _ in groups if g == group]
        if not paths:
            continue
        out = BUILD / "json" / group
        expected = [out / (p.stem + ".json") for p in paths]
        if len(set(expected)) != len(paths):
            raise ValueError("duplicate MapDump output names")
        printed = java("MapDump", out, *paths)
        if len(printed) != len(paths):
            raise ValueError("incomplete MapDump")
        files.extend(expected)
    print("Entries", len(files), "distinct archives", len({hashlib.sha256(p.read_bytes()).digest()
                                                            for _, p, _ in groups}))
    snapshots.inspect(files)


def pool(holdout, fresh=False):
    groups = list(maps())
    for group in ("builtin", "community"):
        choices = [p for g, p, r in groups if g == group and r[5] == "塞普罗" and int(r[16]) == 1
                   and {"lead", "sand"} <= set(r[19].split()) and r[6] != "攻基地"
                   and int(r[3]) * int(r[4]) <= 350000]
        choices.sort(key=lambda p: hashlib.sha256(("industry-1/" + p.name).encode()).digest())
        if group == "community" and not any(g == group for g, _, _ in groups):
            print("Community maps unavailable, built-in only")
            continue
        if group == "community" and len([1 for g, _, _ in groups if g == group]) != 51:
            raise ValueError("incomplete map pool")
        indices = range(2, 5) if holdout else range(2)
        if fresh:
            indices = range(5, 8 if group == "builtin" else 6)
        for index in indices:
            yield group + str(index), choices[index]


def compare(step):
    rows = []
    holdout = step != "dev"
    cases = list(pool(holdout, step == "fresh"))
    arms = ("spot", "compare" if step == "fresh" else "regions")
    for case, path in cases:
        for seed in ([1, 2, 3] if holdout else [1]):
            for arm in arms:
                opts = f"map={path.as_posix()} clear=0 case={case} seed={seed} arm={arm}"
                lines = java("claudectl.RegionBench", opts)
                result, = [line.split() for line in lines if line.startswith("RESULT ")]
                print(" ".join(result), flush=True)
                rows.append(result[1:])
    output = BUILD / (step + ".csv")
    with output.open("w", newline="", encoding="utf8") as out:
        writer = csv.writer(out)
        writer.writerow("case seed arm first_tick stock_300s jams proposals site planner_ms substitutions".split())
        writer.writerows(rows)
    for arm in arms:
        runs = [row for row in rows if row[2] == arm]
        ok = [row for row in runs if int(row[3]) > 0 and int(row[4]) > 0 and int(row[5]) == 0]
        first = statistics.median(int(row[3]) for row in ok) / 60 if ok else None
        print(arm, len(ok), "/", len(runs), "first seconds (success median)", first,
              "total stock", sum(int(row[4]) for row in runs))


if __name__ == "__main__":
    os.chdir(ROOT)
    parser = argparse.ArgumentParser()
    parser.add_argument("steps", nargs="+", choices=["test", "motion", "dump", "audit", "dev", "holdout", "fresh", "oil", "belts", "grid"])
    steps = parser.parse_args().steps
    TMP.mkdir(parents=True, exist_ok=True)
    compile_java(any(step != "test" for step in steps))
    if set(steps) & {"motion", "dev", "holdout", "fresh", "grid"}:
        path = next(p for _, p, _ in maps() if p.name == "fork.msav")
        lines = java("claudectl.RigMotion", f"map={path.as_posix()} clear=0 seed=1002")
        if not any(line.startswith("MOTION pass=true ") for line in lines):
            sys.exit("Missing industrial rig mobility proof")
        print(*lines, sep="\n")
    for step in steps:
        if step == "test":
            subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "planner"], check=True)
            print(*java("PlannerTest"), sep="\n")
        elif step == "motion":
            continue
        elif step == "dump":
            dump()
        elif step == "audit":
            _, first = next(pool(False))
            print(*java("claudectl.RegionBench", f"map={first.as_posix()} audit=1"), sep="\n")
        elif step == "oil":
            print(*java("OilBench"), sep="\n")
        elif step == "belts":
            print(*java("BeltBench"), sep="\n")
        elif step == "grid":
            path = next(p for _, p, _ in maps() if p.name == "taintedWoods.msav")
            for arm in ("spot", "regions"):
                job = f"map={path.as_posix()} case=grid seed=1 clear=0 arm={arm} debug=1"
                print(*java("claudectl.RegionBench", job), sep="\n")
        else:
            compare(step)
