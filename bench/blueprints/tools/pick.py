"""选图：同一类（机器×数量×场景）里比谁更小更规整。python3 -I tools/pick.py 产物 [每组几张]"""
import sys; sys.path.insert(0,"/root/bp/tools"); from check import *
F={"graphite":["multi-press","graphite-press"],"silicon":["silicon-crucible","silicon-smelter","silicon-arc-furnace"],"metaglass":["kiln"],"plastanium":["plastanium-compressor"],"phase-fabric":["phase-weaver","phase-synthesizer"],"surge-alloy":["surge-smelter","surge-crucible"],"pyratite":["pyratite-mixer"],"blast-compound":["blast-mixer"],"liquid:cryofluid":["cryofluid-mixer"]}
def scene(d):
    s=[]; P=d["ports"]; b=d["blocks"]
    if d.get("core"): s.append("核心")
    if any(p["kind"].startswith("driver") and "in" in p for p in P): s.append("质驱")
    if any(x in b for x in("blast-drill","laser-drill","pneumatic-drill","mechanical-drill")): s.append({"sand-floor":"沙地","darksand":"黑沙"}.get(d["floor"].split("+")[0],"钻"))
    if "coal-centrifuge" in b: s.append("油")
    if not s: s.append("带子")
    if any(len([1 for v in p.get("in",{}).values() if v>1])>1 for p in P) and s==["带子"]: s=["带子混料"]
    return "+".join(s)
def load_all(fs=("res/qq.jsonl","res/b.jsonl","res/pick.jsonl")):
    N={}
    for f in fs:
        if os.path.exists(R+f):
            for l in open(R+f):
                d=json.loads(l)
                if "error" in d or not d.get("main"): continue
                o=N.get(d["file"])
                if o is None or (d["main_per_min"] or 0)>(o["main_per_min"] or 0): N[d["file"]]=d
    return N
def rows(m,N):
    o=[]
    for f,d in N.items():
        if d["main"]!=m: continue
        mc=next((x for x in F.get(m,[]) if x in d["blocks"]),None)
        if not mc: continue
        t=theory(d["blocks"],m) or 1; v=d["main_per_min"]; a=d["w"]*d["h"]; T=d.get("tests",{})
        if v<0.88*t or T.get("after_10min",1)<0.9 or set(d.get("invalid")or{})-{"item-source","item-void","liquid-source","liquid-void","power-source","power-void"}: continue
        late=[x for x in("phase-fabric","surge-alloy","plastanium","thorium") if x in d["cost"]]
        o.append(dict(f=f,n=d["blocks"][mc],mc=mc,sc=scene(d),v=v,a=a,w=d["w"],h=d["h"],fill=d["cells"]/a,eff=v/a,P=(d["power_use"]or 0)-(d["power_made"]or 0),late=late,cost=d["costv"],bad={k:round(z,2) for k,z in T.items() if k!="lost_blocks" and z<0.9},np=sum(1 for p in d["ports"] if "in" in p or "liquid" in p),name=d["name"]))
    return o
if __name__=="__main__":
    m=sys.argv[1]; top=int(sys.argv[2]) if len(sys.argv)>2 else 3; N=load_all(); g=collections.defaultdict(list)
    for r in rows(m,N): g[(r["mc"],r["sc"],r["n"])].append(r)
    for k in sorted(g): 
        L=sorted(g[k],key=lambda r:(r["a"]/min(1,r["v"]/max(x["v"] for x in g[k])),r["w"]+r["h"]))
        for r in L[:top]: print(k[0][:12],k[1],k[2],f'{r["w"]}x{r["h"]}={r["a"]}',f'fill{r["fill"]:.0%}',round(r["v"]),f'{r["eff"]:.1f}/格',"P",round(r["P"]),"口",r["np"],"late",",".join(x[:5] for x in r["late"]),r["bad"],r["f"],r["name"][:24],f'({len(g[k])})')
