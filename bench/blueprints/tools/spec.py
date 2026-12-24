"""把测试台结果转成 蓝图说明书 blueprints.json 的一条记录。spec(d, name, 其他字段…)"""
import sys; sys.path.insert(0,"/root/bp/tools"); from check import *
MACH=["impact-reactor","thorium-reactor","differential-generator","steam-generator","combustion-generator","thermal-generator","solar-panel-large","solar-panel","rtg-generator","multi-press","graphite-press","silicon-crucible","silicon-smelter","kiln","plastanium-compressor","phase-weaver","surge-smelter","cryofluid-mixer","pyratite-mixer","blast-mixer","melter","separator","disassembler","spore-press","pulverizer","coal-centrifuge","cultivator","laser-drill","blast-drill","pneumatic-drill","mechanical-drill","oil-extractor","water-extractor"]
def side(p,w,h): return "left" if p[0]<0 else "right" if p[0]>=w else "down" if p[1]<0 else "up" if p[1]>=h else "inside"
def r1(v): return round(v) if v>=20 else round(v,2)
def how(p):
    k,b=(p["kind"].split(":")+[""])[:2]
    if k=="driver": return "driver"
    if k=="direct": return "direct"
    if "liquid" in p or p.get("liquid_out"): return "conduit"
    if "bridge" in b: return "bridge"
    return "belt"
def spec(d,name,**kw):
    w,h=d["w"],d["h"]; b=d["blocks"]; m=d["main"]; mk=m[7:] if m.startswith("liquid:") else m
    x=collections.OrderedDict(name=name); x.update(kw); x["makes"]=mk
    x["size"]=[w,h]; x["machines"]={k:b[k] for k in MACH if k in b}
    x["out"]={k:r1(v) for k,v in d["out_per_min"].items()}; x["in"]={k:r1(v) for k,v in d["in_per_min"].items()}
    x["liquid_in"]={k:r1(v) for k,v in d.get("liquid_in_per_s",{}).items()}; x["liquid_out"]={k:r1(v) for k,v in d.get("liquid_out_per_s",{}).items()}
    x["power_use"]=r1(d["power_use"]); x["power_made"]=r1(d["power_made"])
    ps=[]
    for p in d["ports"]:
        q=collections.OrderedDict(); H=how(p); q["at"]=p["at"] if H!="driver" else p["to"]
        if H=="driver" and "to" not in p: q["at"]=None
        if H!="driver": q["side"]=side(p["at"],w,h)
        q["how"]=H; i={k:v for k,v in p.get("in",{}).items() if v>0.5}; o={k:v for k,v in p.get("out",{}).items() if v>0.5}
        if i: q["in"]=list(i); q["rate"]=r1(sum(i.values()))
        if o: q["out"]=list(o); q["rate"]=r1(sum(o.values()))
        if "liquid" in p:
            if p.get("per_s",0)<0.05: continue
            q["liquid"]=p["liquid"]; q["rate"]=r1(p["per_s"])
        elif p.get("liquid_out"): q["liquid_out"]=list(p["liquid_out"]); q["rate"]=r1(sum(p["liquid_out"].values()))
        elif not i and not o: continue
        if "to" in p and H!="driver": q["to"]=p["to"]
        q["block"]=p["kind"].split(":")[1]; ps.append(q)
    for p in d.get("power_at",[]): ps.append(collections.OrderedDict(at=p["at"],how="power",block=p["block"],rate=r1(p["use"])))
    x["ports"]=ps
    c=d.get("core"); 
    if c and "@" in c: t,a=c.split("@"); x["core"]={"touch":True,"places":[{"type":t,"at":[int(z) for z in a.split(",")]}]}
    else: x["core"]={"touch":False}
    x["floor"]=None if d["floor"]=="stone" else d["floor"].split("+")[0]
    if "+" in d["floor"]: x["ore"]=d["floor"].split("+")[1]
    t=d.get("tests",{}); mixed=any(len(p.get("in",[]))>1 for p in ps)
    x["tests"]={"after_10min":round(t.get("after_10min",1),2),"no_power_recover":round(t["no_power"],2) if "no_power" in t else None,"out_blocked_recover":round(t["out_blocked"],2) if "out_blocked" in t else None,"cut_recover":{k[3:]:round(v,2) for k,v in t.items() if k.startswith("no_") and k!="no_power"},"mixes":mixed}
    return x
