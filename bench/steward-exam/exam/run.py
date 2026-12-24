"""Reproduce all open questions in an isolated temporary directory using JDK 17+."""
import argparse, concurrent.futures, hashlib, itertools, json, os, pathlib, shutil, subprocess, tempfile
P=pathlib.Path
ROOT=P(__file__).resolve().parent
SCENES="LastBelt LastCrate Buffer Island Return DryStart".split()
SHA="426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d"
def jtool(name):
    home=os.environ.get("JAVA_HOME","")
    if home:
        f=P(home)/"bin"/(name+(".exe" if os.name=="nt" else ""))
        if f.is_file(): return str(f)
    return shutil.which(name) or name
def batch(scenes,extra=(),answers=("First","Second","Idle")):
    p=argparse.ArgumentParser()
    p.add_argument("jar",type=P)
    p.add_argument("--seeds",type=int,default=5)
    p.add_argument("--jobs",type=int,default=2)
    p.add_argument("--answer",help="One qualified class name. Put the .java in src first.")
    p.add_argument("--out",type=P,default=P("rerun.jsonl"))
    args=p.parse_args()
    jar=args.jar.resolve()
    if hashlib.sha256(jar.read_bytes()).hexdigest()!=SHA: raise SystemExit("Expected the official v160.9 server-release.jar")
    if args.seeds<1: raise SystemExit("seeds must be positive")
    with tempfile.TemporaryDirectory(prefix="exam-") as d:
        base=P(d);build=base/"classes"
        files=list((ROOT/"src").rglob("*.java"))+list(extra)
        subprocess.run([jtool("javac"),"-proc:none","-encoding","UTF-8","-cp",str(jar),"-d",str(build),*map(str,files)],check=True,cwd=base)
        def one(task):
            scene,v,a=task
            with tempfile.TemporaryDirectory(dir=base) as t:
                cmd=[jtool("java"),"-Xmx384m","-Duser.home="+t,"-Djava.io.tmpdir="+t,"-Dfile.encoding=UTF-8","-cp",os.pathsep.join((str(jar),str(build))),"exam.Main","scene=exam.scenes."+scene,"answer="+a,"v="+str(v),"seeds="+str(args.seeds)]
                r=subprocess.run(cmd,cwd=t,capture_output=True,timeout=160,encoding="utf-8",errors="replace")
                if r.returncode: raise RuntimeError(r.stderr[-2500:])
                data=[json.loads(x) for x in r.stdout.splitlines() if x.startswith('{"scene":')]
                if [j["seed"] for j in data]!=list(range(1,args.seeds+1)): raise RuntimeError("incomplete run "+str(task))
                return data
        ans=[args.answer] if args.answer else ["exam.answers."+x for x in answers]
        with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as ex:
            runs=list(ex.map(one,itertools.product(scenes,(0,1),ans)))
        with args.out.open("w",encoding="utf8") as f:
            for data in runs:
                first=data[0]
                print(first['scene'].split('.')[-1],first["v"],first["answer"].split('.')[-1],sum(q["pass"] for q in data),"/",len(data))
                for r in data: print(json.dumps(r,ensure_ascii=False),file=f)
if __name__=="__main__":batch(SCENES)
