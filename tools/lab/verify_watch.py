"""Offline watch acceptance. The screenshot is a fixture, not a capture of the user's desktop."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import uuid
import zipfile

from feedback import load, listing, scan
import scenario
from runner import DEFAULT, HERE, REPO, runtime, java
from kit import make, WATCH


def wait_for(root, predicate, process):
    for _ in range(120):
        if process.poll() is not None:
            raise RuntimeError("collector exited")
        p=root/"inbox/index.json"
        if p.is_file():
            data=load(p)
            if predicate(data):
                return data["entries"]
        time.sleep(.2)
    raise RuntimeError("inbox timed out")


def verify(server,mod,base,catalog=None,settings=None):
    base=base.resolve()/"checks"/uuid.uuid4().hex
    print("watch evidence",base,flush=True)
    kit=make(server,mod,base,"协作00.1",1,1033,"solo")
    rt=runtime(server,mod,base)
    home=Path(rt["home"])
    subprocess.run(["javac","--release","17","-encoding","UTF-8","-cp","."+os.pathsep+"server.jar","-d",home,
        WATCH/"Watch.java",WATCH/"WatchServer.java",REPO/"server/测试/WatchCheck.java",HERE/"WatchAcceptance.java"],
        cwd=home,check=True,timeout=60)
    match=base/"match"
    bench=match/"config/claude-control/bench"
    bench.mkdir(parents=True)
    (match/"config/mods").mkdir()
    shutil.copyfile(home/"mod.jar",match/"config/mods/claude-control.jar")
    (bench/"state").write_text("round=33\nnext=0\non=true\n",encoding="utf8")
    (bench/"list.txt").write_text("map Fork survival 10 solo win=30\n",encoding="utf8")
    opts=["-Dclaudectl.booth=true","-Dlab.token=test","-Dwatch.instance=test","-Djava.io.tmpdir="+str(match)]
    with (match/"console.log").open("wb") as log:
        p=subprocess.run(java(home,"normal",opts,"WatchAcceptance"),cwd=match,stdout=log,
                         stderr=subprocess.STDOUT,timeout=60)
    console=(match/"console.log").read_text(encoding="utf8",errors="replace")
    if (p.returncode or "Watch controls passed" not in console or "LAB_OFFLINE test" not in console
            or "WATCH_READY test 6567" not in console):
        raise RuntimeError(console[-1400:])
    print("TCP/UDP fallback, spectator chat and speed controls passed")
    for enabled in ("false","true"):
        world=base/("booth-"+enabled)
        world.mkdir()
        opts=["-Djava.io.tmpdir="+str(world),"-Dclaudectl.booth="+enabled,"-Dlab.capture=true"]
        subprocess.run(java(home,"fast",opts,"claudectl.BoothTraceCheck",True),check=True,cwd=world,timeout=60)
    notes=kit/"问题"
    notes.mkdir()
    root=base/"测试系统"
    with (base/"collector.log").open("wb") as out:
        collector=subprocess.Popen([sys.executable,"-B","-X","utf8","feedback.py","watch"],
            cwd=kit,stdout=out,stderr=subprocess.STDOUT)
        try:
            wait_for(root,lambda d:not d["entries"],collector)
            for f in (world/"depot/trace-test").glob("*.zip"):
                tmp=notes/(f.name+".part")
                shutil.copyfile(f,tmp)
                tmp.rename(notes/f.name)
            rows=wait_for(root,lambda d:len(d["entries"])==4 and not d["errors"],collector)
            values=[load(root/e["folder"]/"mark.json")["data"] for e in rows]
            assert [v["note"] for v in values]==["一条反馈","","墙","1"]
            assert [v["note_state"] for v in values]==["text","empty","text","skipped"]
            assert [e["missing"] for e in rows]==[[],["png"],["png"],["png"]]
            with zipfile.ZipFile(sorted(notes.glob("*.zip"))[0]) as z:
                image=z.read(next(n for n in z.namelist() if n.endswith(".png")))
            (notes/(values[1]["mark_id"]+".png")).write_bytes(image)
            amended=wait_for(root,lambda d:len(d["entries"])==4 and not d["entries"][1]["missing"],collector)
            assert rows[1]["evidence_ref"] != amended[1]["evidence_ref"]
            assert rows[0]==amended[0] and rows[2:]==amended[2:]
        finally:
            if collector.poll() is None:
                collector.terminate()
            collector.wait(timeout=8)
    subprocess.run([sys.executable,"-B","-X","utf8","feedback.py","scan"],check=True,cwd=kit)
    assert listing(root)==amended
    print("Four marks, automatic intake, late screenshot association and collector restart passed")
    if catalog:
        planned(base/"planned",home,server,mod,catalog,settings)


def planned(base,home,server,mod,catalog,settings):
    kit=make(server,mod,base,"协作00.2",None,1033,"solo",plan="03",catalog=catalog,settings=settings)
    instance=str(uuid.uuid4())
    match=kit/"运行"/("6567-"+instance)
    match.mkdir(parents=True)
    (kit/"问题").mkdir()
    subprocess.run([sys.executable,"-B","-X","utf8","scenario.py",str(match)],cwd=kit,check=True)
    spec=load(kit/"watch-plan.json")
    assert [j["slot"] for j in spec["jobs"]]==[23,31]
    assert all("旧版" not in row and "新版" not in row for row in (kit/"地图.txt").read_text(encoding="utf8").splitlines())
    shutil.copyfile(kit/"地图.txt",match/"maps.txt")
    (match/"config/mods").mkdir()
    shutil.copyfile(home/"mod.jar",match/"config/mods/claude-control.jar")
    bench=match/"config/claude-control/bench"
    with (bench/"state").open("a",encoding="utf8") as f: f.write("on=true\n")
    opts=["-Dlab.planned=true","-Dclaudectl.booth=true","-Dwatch.edition=协作00.2",
          "-Dwatch.instance="+instance,"-Djava.io.tmpdir="+str(match),"-Dlab.token=test",
          *(match/"jvm.txt").read_text(encoding="utf8").splitlines()]
    with (match/"console.log").open("wb") as log:
        subprocess.run(java(home,"normal",opts,"WatchAcceptance"),cwd=match,stdout=log,
                       stderr=subprocess.STDOUT,check=True,timeout=90)
    log=(match/"console.log").read_text(encoding="utf8")
    assert "Planned watch passed" in log and "LAB_OFFLINE test" in log
    report=scan(base)
    assert not report["errors"], report["errors"]
    rows=report["entries"]
    assert len(rows)==3 and all(e["identity"]=="terminal_linked" for e in rows),rows
    assert len({r["run_id"] for r in rows})==3
    for row,task in zip(rows,[*spec["jobs"],spec["jobs"][1]]):
        with (bench/"receipts"/(row["run_id"]+".jsonl")).open(encoding="utf8") as f:
            import json
            records=[json.loads(s) for s in f]
        a=records[0]["audit"]
        assert a["task"]==task["id"] and a["sha256"]==task["digest"]
        assert records[0]["seed"]==task["seed"] and a["winWave"]==task["win"]
        assert any(r["event"]=="mark-"+row["mark_id"] for r in records)
        assert "power" in records[0]["enabled"].split("+")
    print("Same-map variants, /next, /again, three real mark ZIPs and terminal linkage passed")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server",type=Path,required=True)
    parser.add_argument("--mod",type=Path,required=True)
    parser.add_argument("--out",type=Path,default=DEFAULT)
    parser.add_argument("--catalog",type=Path)
    parser.add_argument("--settings",type=Path)
    a=parser.parse_args()
    verify(a.server.resolve(strict=True),a.mod.resolve(strict=True),a.out,a.catalog,a.settings)
