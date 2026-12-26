"""Local JDK build using the repository's own server/assemble.sh source preparation and call.py."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

from runner import DEFAULT, REPO
from feedback import publish


def build(server,folder):
    server=server.resolve(strict=True)
    folder.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=folder) as tmp:
        work=Path(tmp).resolve()
        src,out=work/"src",work/"out"
        src.mkdir()
        out.mkdir()
        for base in (REPO/"mod/src/claudectl", REPO/"server/server/claudectl"):
            for f in base.glob("*.java"):
                shutil.copyfile(f,src/f.name)
        # Execute the same trusted repository code as the Linux build, never a script from a save/ZIP.
        script=(REPO/"server/assemble.sh").read_text(encoding="utf8")
        start=script.index("python3 - $T/src <<'P'\n")+len("python3 - $T/src <<'P'\n")
        prep=script[start:script.index("\nP\n",start)]
        subprocess.run([sys.executable,"-B","-X","utf8","-",src],input=prep,encoding="utf8",check=True,cwd=work)
        files=sorted(src.glob("*.java"))
        (work/"javac.args").write_text("\n".join("src/"+f.name for f in files),encoding="utf8")
        subprocess.run(["javac","-J-Dfile.encoding=UTF-8","--release","17","-encoding","UTF-8",
                        "-nowarn","-cp",server,"-d",out,"@javac.args"],cwd=work,check=True)
        subprocess.run([sys.executable,"-B",REPO/"server/call.py",out],stdout=subprocess.DEVNULL,check=True)
        for f in (REPO/"mod/mod.json",REPO/"server/bench.html"):
            shutil.copyfile(f,out/f.name)
        shelf=out/"shelf"
        shelf.mkdir()
        stock=REPO/"data/blueprints/library"
        for f in [stock/"blueprints.json",*stock.glob("*.msch")]:
            shutil.copyfile(f,shelf/f.name)
        (shelf/"list.txt").write_bytes("".join(s+"\n" for s in sorted(p.name for p in shelf.glob("*.msch"))).encode())
        h=hashlib.sha256()
        for f in sorted([*shelf.glob("*"),*files],key=lambda p:p.as_posix().encode()):
            h.update(f.read_bytes())
        tag=h.hexdigest()[:8]
        (out/"build.txt").write_bytes((tag+"\n").encode())
        archive=work/"candidate.jar"
        with zipfile.ZipFile(archive,"w",zipfile.ZIP_DEFLATED) as jar:
            for f in sorted(out.rglob("*")):
                if f.is_file():
                    entry=zipfile.ZipInfo(f.relative_to(out).as_posix(), (2026,1,1,0,0,0))
                    jar.writestr(entry,f.read_bytes(),compress_type=zipfile.ZIP_DEFLATED)
        destination=folder/("claude-control-"+tag+".jar")
        publish(destination,archive.read_bytes())
        return destination


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server",type=Path,required=True)
    p.add_argument("--out",type=Path,default=DEFAULT/"builds")
    args=p.parse_args()
    print(build(args.server,args.out.resolve()))
