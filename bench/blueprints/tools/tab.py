import json,sys,os,collections
R="/root/bp/"; it=json.load(open(R+"web/items.json")) if os.path.exists(R+"web/items.json") else {}
MACH={"graphite":["multi-press","graphite-press"],"silicon":["silicon-crucible","silicon-smelter"],"metaglass":["kiln"],"plastanium":["plastanium-compressor"],"phase-fabric":["phase-weaver"],"surge-alloy":["surge-smelter"],"pyratite":["pyratite-mixer"],"blast-compound":["blast-mixer"],"spore-pod":["cultivator"],"coal":["coal-centrifuge"],"sand":["pulverizer"]}
def load(fs):
    o=[]
    for f in fs:
        for l in open(f):
            d=json.loads(l); d["src"]="old" if "/old" in d["file"] or d["file"].startswith("old") else "qq" if "qq/" in d["file"] else "web" if "web/" in d["file"] else "new"
            k=os.path.basename(d["file"])[:-5]; d["dl"]=it.get(k,{}).get("dl",0); d["id"]=k; o.append(d)
    return o
def fam(d):
    b=d.get("blocks",{}); m=d.get("main")
    if m in MACH:
        for x in MACH[m]:
            if x in b: return f"{m}/{x}",b[x]
        return m,0
    if m=="power":
        for x in ["impact-reactor","thorium-reactor","differential-generator","rtg-generator","steam-generator","combustion-generator","solar-panel-large","solar-panel","thermal-generator"]:
            if x in b: return "power/"+x,b[x]
    if m and m.startswith("liquid:"): return m,b.get("cryofluid-mixer",0)
    if m=="units": return "units",0
    return str(m),0
def tests(d): return {k:round(v,2) for k,v in (d.get("tests")or{}).items() if (v<0.95 if k!="lost_blocks" else v>0)}
def row(d):
    a=d["w"]*d["h"]; v=d.get("main_per_min") or 0
    ins="+".join(f"{k}{round(x)}" for k,x in (d.get("in_per_min")or{}).items()); lq="+".join(f"{k}{round(x)}/s" for k,x in (d.get("liquid_in_per_s")or{}).items())
    np=sum(1 for p in d.get("ports",[]) if "in" in p or "liquid" in p); no=sum(1 for p in d.get("ports",[]) if "out" in p or "liquid_out" in p)
    lm=[x for x in("phase-fabric","surge-alloy","plastanium","thorium") if x in d.get("cost",{})]
    return f'{d["src"]:3} {d["w"]}x{d["h"]}={a:4} fill{100*d["cells"]//a:3}% {v:7.0f} /cell{v/a:6.1f} P{round((d.get("power_use")or 0)-(d.get("power_made")or 0)):6} in[{ins} {lq}] ports{np}/{no} core={(d.get("core")or"-").split("@")[0][:10]} cost{round(d["costv"])} late={",".join(lm)} bad={tests(d)} inv={sum((d.get("invalid")or{}).values())} dl{d["dl"]} {d["id"][-12:]} | {d["name"][:30]} {"; ".join(d.get("notes")or[])[:60]}'
if __name__=="__main__":
    ds=[d for d in load(sys.argv[1].split(",")) if "error" not in d]; want=sys.argv[2] if len(sys.argv)>2 else ""
    g=collections.defaultdict(list)
    for d in ds: f,n=fam(d); g[f].append((n,d))
    if not want:
        for f in sorted(g): print(f,len(g[f]),sorted(collections.Counter(n for n,_ in g[f]).items()))
    else:
        for n,d in sorted(g[want],key=lambda x:(x[0],-(x[1].get("main_per_min")or 0)/(x[1]["w"]*x[1]["h"]))): print(n,row(d))
