import sys,re
def load(v):
    d={}
    for l in open(f"/root/bp/ver/{v}.tsv"):
        p=l.rstrip("\n").split("\t"); m={}
        for x in p[1:]:
            if x.startswith("C:"): m.setdefault("C",[]).append(x[2:])
            else:
                k,v2=x.split("=",1); m[k]=v2
        d[p[0]]=m
    return d
KEY="size requirements craftTime outputItems outputLiquids itemCapacity liquidCapacity heatRequirement overheatScale maxEfficiency heatOutput powerProduction speed range transportTime itemsMoved displayedSpeed allowCoreUnload bufferCapacity junctionReplacement reload constructTime itemDuration health unloadable warmupSpeed fogRadius laserRange maxNodes tier drillTime pumpAmount baseEfficiency boostScale maxBoost attribute minEfficiency consumesPower outputsPower capacity speedBoost useTime phaseBoost healPercent rotate conductivePower armored leaks canOverdrive insulated unitCapModifier underBullets results dumpTime squareSprite instantTransfer noUpdateDisabled envEnabled envDisabled baseTime itemUseTime heating coolantPower liquidPressure minDistribute recharge buildType".split()
def norm(c):
    r={}
    for x in c or []:
        n=x.split(",")[0].split(" ")[0]; kv=dict(y.split("=",1) for y in x.split(",")[1:] if "=" in y)
        r[n+("?" if kv.get("optional")=="true" else "")]={k:v for k,v in kv.items() if k in("items","amount","usage","capacity","liquids","buffered","liquid")}
    return r
a,b=load(sys.argv[1]),load(sys.argv[2]); fl=sys.argv[3] if len(sys.argv)>3 else None
print("gone:",[k for k in a if k not in b]); print("new:",[k for k in b if k not in a])
for k in a:
    if k not in b or (fl and not re.search(fl,k)): continue
    o=[]
    for f in KEY:
        x,y=a[k].get(f),b[k].get(f)
        if x!=y and x is not None and y is not None: o.append(f"{f}: {x} -> {y}")
        elif x!=y and f in("allowCoreUnload",) : o.append(f"{f}: {x} -> {y}")
    x,y=norm(a[k].get("C")),norm(b[k].get("C"))
    if x!=y: o.append(f"consumes: {x} -> {y}")
    if o: print(k,"|"," ; ".join(o))
