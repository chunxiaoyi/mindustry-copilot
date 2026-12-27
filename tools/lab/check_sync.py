"""Compare the current checkout's reproducible build with a local watch kit, without starting it."""
import argparse
from pathlib import Path
from tempfile import TemporaryDirectory
import zipfile

from build import build
from feedback import load, local
from runner import sha, HERE, DEFAULT
from scenario import library_hashes


def verify(kit,server,candidate):
    spec=load(kit/"kit.json")
    mod="claude-control-"+spec["build"]+".jar"
    with zipfile.ZipFile(candidate) as z:
        if z.read("build.txt").decode().strip()!=spec["build"]:
            raise ValueError("game build mismatch")
    for name,expected in spec["files"].items():
        if sha(local(kit,name))!=expected:
            raise ValueError("kit file mismatch: "+name)
    for src,name in ((candidate,mod),(server,"server-release.jar"),(HERE/"feedback.py","feedback.py"),
                     (HERE.parent/"watch/Watch.java","Watch.java"),(HERE.parent/"watch/WatchServer.java","WatchServer.java"),
                     (HERE.parent/"watch/截图.ps1","shot.ps1"),(HERE.parent/"watch/开看.bat","开看.bat")):
        if sha(src)!=spec["files"][name]:
            raise ValueError("checkout mismatch: "+name)
    if "watch-plan.json" in spec["files"]:
        plan=load(kit/"watch-plan.json")
        if sha(HERE/"scenario.py")!=spec["files"]["scenario.py"] or library_hashes(plan["props"])!=plan["libraries"]:
            raise ValueError("scenario adapter or local library mismatch")
    matches=0
    for deployed in kit.glob("运行/*/config/mods/claude-control.jar"):
        if sha(deployed)!=spec["files"][mod]:
            raise ValueError("deployed mod differs: "+deployed.parent.parent.parent.name)
        matches+=1
    print(spec["edition"],spec["build"],sha(candidate),"verified deployed copies",matches)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--kit",required=True,type=Path)
    p.add_argument("--server",required=True,type=Path)
    p.add_argument("--out",type=Path,default=DEFAULT)
    args=p.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    with TemporaryDirectory(dir=args.out) as folder:
        verify(args.kit,args.server,build(args.server,Path(folder)))
