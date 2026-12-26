"""Assemble a new local watch directory. Never modify an installed release or copy private data."""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile
from runner import HERE, REPO, sha
from feedback import encoded

WATCH = HERE.parent / "watch"


def make(server, mod, outbox, edition, first, seed, plays, auto_swarm=False):
    if not re.fullmatch(r"(协作|守波)\d{2,6}(?:\.\d{1,3})?",edition):
        raise ValueError("name the release explicitly, e.g. 协作09")
    if not re.fullmatch(r"[\w+-]+",plays) or not 0 < seed < 2**31:
        raise ValueError("check seed or algorithm list")
    with zipfile.ZipFile(server) as game:
        if b"build=160.9" not in game.read("version.properties").splitlines():
            raise ValueError("wrong game version")
        rows=[s.split("|") for s in (WATCH/"地图.txt").read_text(encoding="utf-8-sig").splitlines()
              if s.strip() and not s.lstrip().startswith("#")]
        if not any(int(r[0])==first for r in rows):
            raise ValueError("map number not in watch catalog")
        for r in rows:
            if r[3].strip()!="-":
                game.getinfo("maps/serpulo/"+r[3].strip()+".msav")
    with zipfile.ZipFile(mod) as z:
        build=z.read("build.txt").decode().strip()
        if not re.fullmatch("[0-9a-f]{8}",build):
            raise ValueError("missing source build ID")
        z.getinfo("claudectl/SeatAudit.class")
        z.getinfo("claudectl/WatchMark.class")
        assets={p for p in z.namelist() if p.lower().endswith((".msav",".msch"))}
        allowed={"shelf/"+p.name:p for p in (REPO/"data/blueprints/library").glob("*.msch")}
        if assets != set(allowed) or any(z.read(k)!=p.read_bytes() for k,p in allowed.items()):
            raise ValueError("only the public shelf may be packaged")
    outbox.mkdir(parents=True,exist_ok=True)
    dest=outbox/("观战-GPT-"+edition)
    if dest.exists():
        raise FileExistsError(dest)
    with tempfile.TemporaryDirectory(dir=outbox) as tmp:
        stage=Path(tmp)/"kit"
        stage.mkdir()
        for src,name in [(server,"server-release.jar"),(mod,"claude-control-"+build+".jar"),
                         (WATCH/"WatchServer.java","WatchServer.java"),(WATCH/"Watch.java","Watch.java"),
                         (WATCH/"开看.bat","开看.bat"),(WATCH/"截图.ps1","shot.ps1"),
                         (WATCH/"地图.txt","地图.txt"),(HERE/"feedback.py","feedback.py")]:
            shutil.copyfile(src,stage/name)
        swarm=" swarm=it" if auto_swarm else ""
        (stage/"对局.txt").write_text(f"6567 {first} {seed-1000} {plays} {edition}{swarm}\n",encoding="utf8")
        subprocess.run(["javac","--release","17","-encoding","UTF-8","-cp","server-release.jar",
                        "WatchServer.java"],check=True,cwd=stage,timeout=60)
        # Also compile the source-launcher at packaging time without putting test classes in the kit.
        subprocess.run(["javac","--release","17","-encoding","UTF-8","-d",tmp,"Watch.java"],
                       cwd=stage,check=True,timeout=60)
        files={p.name:sha(p) for p in stage.iterdir()}
        (stage/"kit.json").write_bytes(encoded(dict(edition=edition,build=build,files=files)))
        stage.rename(dest)
    return dest


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server",type=Path,required=True)
    p.add_argument("--mod",type=Path,required=True)
    p.add_argument("--outbox",type=Path,default=REPO.parent/"outbox")
    p.add_argument("--edition",required=True)
    p.add_argument("--first",type=int,default=1)
    p.add_argument("--seed",type=int,default=27001)
    p.add_argument("--plays",default="solo")
    p.add_argument("--auto-swarm",action="store_true",help="Start each listed match in automatic staffing mode")
    a=p.parse_args()
    print(make(a.server,a.mod,a.outbox.resolve(),a.edition,a.first,a.seed,a.plays,a.auto_swarm))
