import json,collections,os
R="/root/bp/"; it=json.load(open(R+"web/items.json"))
done={json.loads(l)["file"] for l in open(R+"res/all.jsonl")}
run=[x for x in open(R+"all_run.txt").read().split("\n") if x]
info={}
for f in("old_info.jsonl","web/info.jsonl"):
    for l in open(R+f):
        d=json.loads(l)
        if "error" not in d: info[d["file"]]=d
order=["impact-reactor","thorium-reactor","tetrative-reconstructor","exponential-reconstructor","multiplicative-reconstructor","additive-reconstructor","surge-smelter","phase-weaver","plastanium-compressor","blast-mixer","pyratite-mixer","silicon-crucible","silicon-smelter","multi-press","graphite-press","kiln","cryofluid-mixer","differential-generator","steam-generator","rtg-generator","combustion-generator","solar-panel-large","solar-panel","coal-centrifuge","spore-press","cultivator","separator","disassembler","pulverizer","oil-extractor","laser-drill","blast-drill","pneumatic-drill"]
g=collections.defaultdict(list)
for f in run:
    d=info[f]; b=d["blocks"]; k=next((x for x in order if x in b),"other"); n=b.get(k,0); g[k].append((n,n/(d["w"]*d["h"]),f,d))
pick=[]; tot=0
def band(n):
    for lo,hi in((1,1),(2,2),(3,3),(4,4),(5,5),(6,6),(7,8),(9,10),(11,12),(13,16),(17,24),(25,40),(41,999)):
        if lo<=n<=hi: return lo
    return 0
for k,l in g.items():
    bb=collections.defaultdict(list)
    for x in l: bb[band(x[0])].append(x)
    s=0
    for b,xs in bb.items():
        olds=[x for x in xs if "/old/" in "/"+x[2]]; web=[x for x in xs if x not in olds]
        web.sort(key=lambda x:-x[1]); a=web[:10]; rest=sorted(web[10:],key=lambda x:-it.get(os.path.basename(x[2])[:-5],{}).get("dl",0))[:4]
        for x in olds+a+rest: pick.append(x); s+=1
    print(k,len(l),"->",s); tot+=s
pick=[x for x in pick if x[2] not in done]
heavy=lambda x:any("reconstructor" in q or "-factory" in q for q in x[3]["blocks"])
pick.sort(key=lambda x:(heavy(x),x[3]["w"]*x[3]["h"]))
open(R+"run2.txt","w").write("\n".join(x[2] for x in pick)+"\n"); print(tot,len(pick),sum(heavy(x) for x in pick))
