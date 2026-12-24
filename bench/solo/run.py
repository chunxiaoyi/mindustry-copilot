from runtime import *
import argparse, tempfile, json, sys
here=P(__file__).resolve().parent
def main():
    p=argparse.ArgumentParser()
    p.add_argument("jar",type=P);p.add_argument("answer",type=P)
    p.add_argument("--map",type=P,action="append");p.add_argument("--seed",type=int,default=137)
    p.add_argument("--both",action="store_true");p.add_argument("--json",type=P)
    a=p.parse_args();jar=a.jar.resolve();success=True;data=[]
    with tempfile.TemporaryDirectory(prefix="solo-") as tmp:
        d=P(tmp);compile_all(jar,d,sorted(here.glob("test/*.java")))
        for layout in a.map or sorted(here.glob("maps/*.txt")):
            for mode in ([0,1] if a.both else [-1]):
                s=layout.read_text(encoding="utf8").strip()
                result=launch(jar,d,[s,a.seed,mode,sys.executable,a.answer.resolve()],60,False)
                row=json.loads(next(x[7:] for x in result.splitlines() if x.startswith("RESULT ")))
                row.update(layout=layout.stem,seed=a.seed,mode=mode)
                success &= row["pass"]
                data.append(json.dumps(row,ensure_ascii=False));print(data[-1],flush=True)
    if a.json:a.json.write_text("\n".join(data)+"\n",encoding="utf8")
    return int(not success)
if __name__=="__main__":sys.exit(main())
