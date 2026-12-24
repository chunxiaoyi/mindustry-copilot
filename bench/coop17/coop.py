"""Run the two-sided cooperation checks on a supplied source tree."""
from runtime import *
import argparse, tempfile, time, json, sys
here=P(__file__).resolve().parent
names="拆除归属 处理器重写 带货飞机 手工交货 走线与人工队列 撤单与停机 临时人令 异常熔断 水路验收 炮塔双控 失联与旧许可 急单记账 隔网与空电池 聊天窗口 重复接电 延迟与错投 混料提交".split()
def sources(roots):
    result={}
    for root in roots:
        d=root/"code" if (root/"code").is_dir() else root
        sub=[d,d/"src",d/"src/claudectl",d/"claudectl",d/"mod/src/claudectl",d/"steward",d/"haul/src/claudectl",d/"haul-v2",d/"fire/src",d/"turret/src/claudectl",d/"turret-now"]
        for p in sub:
            for f in sorted(p.glob("*.java")):
                if p in (d/"haul-v2",d/"haul/src/claudectl") and f.stem not in ("Haul","Blast","HaulAuto"):continue
                if p in (d/"turret/src/claudectl",d/"turret-now") and f.stem not in ("Aim","AimCode","Ammo","AmmoWorth"):continue
                result[f.name]=f
    return result
def run(jar,d,i):
    out=launch(jar,d,[i])
    evidence=[]
    for line in out.splitlines():
        if line.startswith("CHECK\t"):
            _,key,kind,ok,value=line.split("\t",4)
            evidence.append(dict(test=key,kind=kind,ok=ok=="true",value=value))
    if {e["kind"] for e in evidence}!={"normal","risk"}:raise RuntimeError("missing paired results: "+out[-300:])
    return evidence
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("jar",type=P);p.add_argument("code",type=P)
    p.add_argument("--overlay",type=P,action="append",default=[])
    p.add_argument("--only",default=",".join(map(str,range(1,18))))
    p.add_argument("--json",type=P);a=p.parse_args()
    try:
        ids=list(dict.fromkeys(map(int,a.only.split(","))))
        if not all(1<=i<=17 for i in ids):raise ValueError
    except ValueError:p.error("--only 1,2,...,17")
    if hasattr(sys.stdout,"reconfigure"):sys.stdout.reconfigure(errors="replace")
    jar=a.jar.resolve();t=time.monotonic();counts={"过":0,"没过":0,"没测":0}
    f=a.json.open("w",encoding="utf8") if a.json else None
    with tempfile.TemporaryDirectory(prefix="coop-") as tmp:
        d=P(tmp);err=None
        try:
            src=sources([a.code.resolve(),*[o.resolve() for o in a.overlay]])
            if "Hold.java" in src and "Board.java" in src:
                raw=src["Board.java"].read_text(encoding="utf8")
                if "HOLD" not in raw and "enum Kind{" in raw:
                    src["Board.java"]=d/"Board.java"
                    src["Board.java"].write_text(raw.replace("enum Kind{","enum Kind{ HOLD,"),encoding="utf8")
            if "HaulAuto.java" in src and "Herd.java" in src:
                raw=src["Herd.java"].read_text(encoding="utf8")
                if "boolean personal(" not in raw and "static boolean idle(" in raw:
                    src["Herd.java"]=d/"Herd.java"
                    compat="public static boolean personal(Unit u){ Hold h=holds.get(u.id); return h!=null&&(h.person>state.tick||h.by!=null); }"
                    src["Herd.java"].write_text(raw[:raw.rindex("}")]+compat+"}",encoding="utf8")
            compile_all(jar,d,[*src.values(),*sorted(here.glob("*/*.java"))])
        except Exception as e:err=str(e);print(err,file=sys.stderr)
        for i in ids:
            row=dict(id=i,name=names[i-1],status="没测")
            if err:row["error"]=err
            else:
                try:
                    ev=run(jar,d,i);row["checks"]=ev
                    row["status"]="过" if all(q["ok"] for q in ev) else "没过"
                except Exception as e:row["error"]=str(e);print(str(e),file=sys.stderr)
            counts[row["status"]]+=1
            issues=" ".join(x["test"]+"="+x["value"] for x in row.get("checks",[]) if not x["ok"])
            print(f"{i:02} {row['status']} {row['name']} {issues}",flush=True)
            if f:print(json.dumps(row,ensure_ascii=False),file=f,flush=True)
    if f:f.close()
    print("  ".join(k+" "+str(v) for k,v in counts.items())+f"  总计 {len(ids)}  {time.monotonic()-t:.1f}s")
    return 2 if counts["没测"] else int(counts["没过"]>0)
if __name__=="__main__":sys.exit(main())
