"""Assemble a new local watch directory. Never modify an installed release or copy private data."""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile
from runner import HERE, REPO, sha, task_spec
import scenario
import os
from feedback import encoded, digest

WATCH = HERE.parent / "watch"


def make(server, mod, outbox, edition, first, seed, plays, auto_swarm=False, *,
         plan=None, catalog=None, only=None, maps=None, settings=None):
    spec=None
    if plan:
        raw,sources=scenario.read_plan(plan,catalog,only,watch=True)
        if maps: sources["maps"]=str(Path(maps).resolve(strict=True))
        sources["watch"]=True
        jobs=[task_spec(t) for t in raw]
        props=scenario.settings(settings)
        libs=scenario.library_hashes(props)
        binaries=(sha(mod),sha(server))
        options=scenario.options(jobs[0],props,libs,*binaries)
        for t in jobs:
            if t["inject"] or scenario.options(t,props,libs,*binaries)!=options:
                raise ValueError("watch tasks must share startup flags and cannot inject faults")
            t["digest"]=digest(scenario.material(t,server,sources))
        spec=dict(jobs=jobs,sources=sources,props=props,libraries=libs,options=options)
        seed,plays=jobs[0]["seed"],jobs[0]["plays"]
        if auto_swarm:
            raise ValueError("set swarm on the task, not on a frozen watch kit")

    if not re.fullmatch(r"(协作|守波)\d{2,6}(?:\.\d{1,3})?",edition):
        raise ValueError("name the release explicitly, e.g. 协作09")
    if not re.fullmatch(r"[\w+-]+",plays) or not 0 < seed < 2**31:
        raise ValueError("check seed or algorithm list")
    with zipfile.ZipFile(server) as game:
        if b"build=160.9" not in game.read("version.properties").splitlines():
            raise ValueError("wrong game version")
        rows=[s.split("|") for s in (WATCH/"地图.txt").read_text(encoding="utf-8-sig").splitlines()
              if s.strip() and not s.lstrip().startswith("#")]
        if spec:
            # Keep existing /map numbers when possible. Additional variants get independent slots.
            old={r[3].strip():int(r[0]) for r in rows if r[3].strip()!="-"}
            high=max(int(r[0]) for r in rows)
            assigned=set()
            labels=[]
            for t in jobs:
                i=t.get("identity",{}).get("map_id",t["id"])
                slot=old.get(i)
                if not slot or slot in assigned:
                    high+=1
                    slot=high
                assigned.add(slot)
                t["slot"]=slot
                labels.append(f"{slot} | 地图 | {t['map']} | {t.get('file',t['map'])} | 观战 | {t['id']}")
            if first is None: first=jobs[0]["slot"]
            if first not in assigned: raise ValueError("first map not in plan")
            spec["first"]=next(j for j,t in enumerate(jobs) if t["slot"]==first)
        else:
            if first is None: first=1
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
        if spec: z.getinfo("claudectl/MatchAudit.class")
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
        if spec:
            if (sha(stage/("claude-control-"+build+".jar")),sha(stage/"server-release.jar"))!=binaries:
                raise ValueError("binaries changed during packaging")
            shutil.copyfile(HERE/"scenario.py",stage/"scenario.py")
            (stage/"地图.txt").write_text("\n".join(labels)+"\n",encoding="utf8")
            (stage/"watch-plan.json").write_bytes(encoded(spec))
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
    p.add_argument("--first",type=int)
    p.add_argument("--catalog",type=Path)
    p.add_argument("--plan",type=Path)
    p.add_argument("--maps",type=Path,default=os.environ.get("COPILOT_MAPS"))
    p.add_argument("--only",nargs="+")
    p.add_argument("--settings",type=Path)
    p.add_argument("--seed",type=int,default=27001)
    p.add_argument("--plays",default="solo")
    p.add_argument("--auto-swarm",action="store_true",help="Start each listed match in automatic staffing mode")
    a=p.parse_args()
    print(make(a.server,a.mod,a.outbox.resolve(),a.edition,a.first,a.seed,a.plays,a.auto_swarm,
               plan=a.plan,catalog=a.catalog,maps=a.maps,only=a.only,settings=a.settings))
