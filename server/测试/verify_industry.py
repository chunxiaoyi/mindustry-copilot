"""Validate an assembled arena mod in a fresh, offline v160.9 world."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[2]


def check_shelf(mod):
    public = ROOT / "data/blueprints/library"
    expected = {"shelf/" + p.name: p.read_bytes() for p in public.glob("*.msch")}
    with zipfile.ZipFile(mod) as archive:
        names = archive.namelist()
        assets = [name for name in names if name.lower().endswith((".msch", ".msav"))]
        if sorted(assets) != sorted(expected) or any(archive.read(k) != v for k, v in expected.items()):
            raise ValueError("Map or blueprint inventory differs from the public shelf")
        print("Build", archive.read("build.txt").decode().strip(), "public designs", len(assets), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server", type=Path, default=ROOT / "vendor/server-release.jar")
    parser.add_argument("--mod", type=Path, default=ROOT / "build/server/claude-control.jar")
    parser.add_argument("--catalog", type=Path, help="Optional local directory of private schematics")
    args = parser.parse_args()
    check_shelf(args.mod)
    if args.catalog and not args.catalog.is_dir():
        parser.error("Catalog directory not found")
    with tempfile.TemporaryDirectory(prefix="copilot-check-") as folder:
        cp = os.pathsep.join([str(args.server.resolve(strict=True)), str(args.mod.resolve(strict=True)), folder])
        checks = ("DefenseCheck", "GuardUpgradeCheck")
        sources = [str(Path(__file__).resolve().with_name(name + ".java")) for name in checks]
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-cp", cp,
                        "-d", folder, *sources], check=True, cwd=folder)
        args_java = ["java", "-Djava.io.tmpdir=" + folder, "-Duser.home=" + folder,
                     "-Dfile.encoding=UTF-8", "-Dclaudectl.localPlanning=true"]
        if args.catalog:
            args_java.append("-Dclaudectl.catalog=" + str(args.catalog.resolve()))
        for name in checks:
            subprocess.run([*args_java, "-cp", cp, "claudectl." + name], cwd=folder,
                           timeout=120, check=True)


if __name__ == "__main__":
    main()
