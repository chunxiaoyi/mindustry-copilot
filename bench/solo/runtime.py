"""Shared offline v160.9 runner. Use only trusted local Java sources."""
import os, shutil, subprocess, hashlib
from pathlib import Path as P
SHA="426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d"
def tool(name):
    home=os.getenv("JAVA_HOME")
    exe=name+(".exe" if os.name=="nt" else "")
    if home and (P(home)/"bin"/exe).is_file():return str(P(home)/"bin"/exe)
    if not shutil.which(name):raise RuntimeError("JDK 17+ required: "+name)
    return shutil.which(name)
def check(jar):
    if hashlib.sha256(jar.read_bytes()).hexdigest()!=SHA:raise ValueError("Need official server-release.jar v160.9 SHA256 "+SHA)
def execute(argv,d,limit):
    proc=subprocess.run(argv,cwd=d,encoding="utf8",errors="replace",capture_output=True,timeout=limit)
    if proc.returncode:raise RuntimeError((proc.stdout+"\n"+proc.stderr)[-3500:])
    return proc.stdout
def compile_all(jar,d,sources):
    check(jar)
    (d/"classes").mkdir(exist_ok=True)
    execute([tool("javac"),"-J-XX:TieredStopAtLevel=1","-proc:none","-encoding","UTF-8","-cp",str(jar),"-d","classes",*map(str,sources)],d,60)
def launch(jar,d,args,limit=35,fast=True,main="claudectl.Lab"):
    args=list(map(str,args))
    box=d/("job"+str(len(list(d.glob("job*")))))
    box.mkdir()
    return execute([tool("java"),"-XX:ActiveProcessorCount=4",*(["-XX:TieredStopAtLevel=1"] if fast else []),"-Xmx1024m","-Duser.home="+str(box),"-Djava.io.tmpdir="+str(box),"-Dfile.encoding=UTF-8","-cp",os.pathsep.join(map(str,[jar,d/"classes"])),main,*args],box,limit)
