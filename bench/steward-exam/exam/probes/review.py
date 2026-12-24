"""Offline regression probes. args: server-release.jar  path/to/mindustry-for-astra/code"""
import json, subprocess, os, sys, tempfile, hashlib
from pathlib import Path as P
here=P(__file__).resolve().parent
sys.path.insert(0,str(here.parent))
from run import SHA,jtool
jar=P(sys.argv[1]).resolve()
code=P(sys.argv[2]).resolve()
assert hashlib.sha256(jar.read_bytes()).hexdigest()==SHA
with tempfile.TemporaryDirectory(prefix="review-") as d:
    root=P(d);a=root/"main";b=root/"steward"
    def compile_into(dest,path,src):
        subprocess.run([jtool("javac"),"-proc:none","-encoding","UTF-8","-cp",path,"-d",str(dest),*map(str,src)],check=True,cwd=d)
    def go(cp,scene,*extra):
        p=subprocess.run([jtool("java"),"-Duser.home="+d,"-Djava.io.tmpdir="+d,"-Dfile.encoding=UTF-8","-cp",cp,"exam.Main","scene=claudectl."+scene,"answer=exam.answers.Idle",*extra],capture_output=True,encoding="utf-8",errors="replace",cwd=d,timeout=50)
        if p.returncode: raise RuntimeError(p.stdout[-900:]+p.stderr[-900:])
        row=[json.loads(line) for line in p.stdout.splitlines() if line.startswith('{"scene":')]
        assert len(row)==1
        print(json.dumps(row[0],sort_keys=True))
    source=list((here.parent/"src").rglob("*.java"))+list((code/"mod/src").rglob("*.java"))
    compile_into(a,str(jar),source+[code/"haul/src/claudectl/Haul.java",here/"ReviewProbe.java",here/"CargoProbe.java"])
    cp=os.pathsep.join(map(str,[jar,a]))
    go(cp,"ReviewProbe")
    for burn in (0,1):
        for flag in (0,1): go(cp,"CargoProbe",f"flag={flag}",f"burn={burn}")
    compile_into(b,cp,list((code/"steward").glob("*.java"))+[here/"StewardProbe.java"])
    go(os.pathsep.join(map(str,[jar,b,a])),"StewardProbe")
