"""Freeze before drawing. Only edit the delivery selector if the model misses the gate."""
from runtime import *
import argparse,json,secrets,tempfile,statistics,math
here=P(__file__).resolve().parent
def stamp():
    files=[here/"Waves.java",here/"runtime.py",here/"bench.py",*sorted(here.glob("test/*.java"))]
    return {f.relative_to(here).as_posix():hashlib.sha256(f.read_bytes().replace(b"\r\n",b"\n").replace(b"cheapOnly=true;",b"cheapOnly=false;")).hexdigest() for f in files}
keys={"spawn":"map seed attack wave expected actual errors groups","battle":"map seed unit level variant added cheap model used held ticks expectedLoss lost remaining lanes","speed":"map seed calls medianMs maxMs"}
def parse(line):
    t,*v=line[4:].split("\t")
    assert len(v)==len(keys[t].split()),line
    def atom(x):
        try:return json.loads(x)
        except ValueError:return x
    return dict(kind=t,**dict(zip(keys[t].split(),map(atom,v))))
def mean(a):return statistics.mean(a) if a else None
def score(rows):
    fights=[r for r in rows if r["kind"]=="battle"]
    start=[r for r in fights if r["variant"]=="start"]
    def bs(v,key):return mean([(x[key]-x["held"])**2 for x in v])
    results=[]
    for k in range(8):
        v=[x for x in start if x["map"]==k]
        assert len(v)==5 and all(math.isfinite(x["model"]) and math.isfinite(x["cheap"]) for x in v)
        results.append(dict(map=k,type=v[0]["unit"],held=sum(x["held"] for x in v),cheap=bs(v,"cheap"),model=bs(v,"model")))
    spawn=[r for r in rows if r["kind"]=="spawn"]
    assert len(spawn)==45
    speed=[r for r in rows if r["kind"]=="speed"]
    assert len(speed)==3
    fixes={t:[x for x in fights if x["variant"]==t] for t in ["full","half"]}
    wins=sum(x["model"]<x["cheap"] for x in results)
    return dict(maps=results,wins=wins,select="model" if wins>=7 else "cheap",cheap=bs(start,"cheap"),model=bs(start,"model"),
        spawnChecks=len(spawn),units=sum(x["actual"] for x in spawn),errors=sum(x["errors"] for x in spawn),
        lostMAE=mean([abs(x["expectedLoss"]-x["lost"]) for x in start]),baseLosses=sum(1-x["held"] for x in start),
        attempted=len(fixes["full"]),fullHeld=sum(x["held"] for x in fixes["full"]),
        halfLost=sum(1-x["held"] for x in fixes["half"]),halfNonzero=sum(x["added"]>0 for x in fixes["half"]),
        halfNonzeroLost=sum(1-x["held"] for x in fixes["half"] if x["added"]>0),
        censored=sum(x["held"] and x["remaining"]>0 for x in fights),speed=speed)
def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("jar",type=P);ap.add_argument("--draw",action="store_true");ap.add_argument("--out",type=P,default=P("rerun"))
    a=ap.parse_args();jar=a.jar.resolve();check(jar);d=a.out;d.mkdir(exist_ok=True,parents=True)
    if a.draw:
        lock=d/"freeze.json"
        with lock.open("x",encoding="utf8") as f:json.dump(stamp(),f,indent=2)
        seeds=[secrets.randbelow(900000000)+10000 for _ in range(9)]
        (d/"seeds.json").write_text(json.dumps(seeds),encoding="utf8")
    else:
        lock=here/"results/freeze.json"
        seeds=json.loads((here/"results/seeds.json").read_text(encoding="utf8"))
    assert json.loads(lock.read_text(encoding="utf8"))==stamp(),"frozen files changed"
    allrows=[]
    with tempfile.TemporaryDirectory() as box,(d/"raw.jsonl").open("w",encoding="utf8") as stream:
        t=P(box)
        compile_all(jar,t,[here/"Waves.java",*sorted(here.glob("test/*.java"))])
        for k,s in enumerate(seeds):
            out=launch(jar,t,[k if k<8 else 5,s,"test" if k<8 else "speed"],160,False)
            rows=[parse(x) for x in out.splitlines() if x.startswith("ROW ")]
            for x in rows:print(json.dumps(x,ensure_ascii=False),file=stream,flush=True)
            allrows.extend(rows);print(k,len(rows),flush=True)
    result=score(allrows)
    (d/"score.json").write_text(json.dumps(result,indent=2),encoding="utf8")
    print(json.dumps(result))
if __name__=="__main__":main()
