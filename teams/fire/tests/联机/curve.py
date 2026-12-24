"""curve.py <results.jsonl> name var : fires on the server and buildings lost, every 5 s, from server.jsonl"""
import json,sys
R="/home/user/w/mpmod/run/"
rs=[r for r in map(json.loads,open(sys.argv[1])) if r.get("name")==sys.argv[2] and r["var"]==sys.argv[3] and "t0" in r]
E=[]
for l in open(R+"server.jsonl"):
    if '"fire+"' in l or '"fire-"' in l or '"destroy"' in l: E.append(json.loads(l))
for r in rs:
    ev=[l for l in E if r["t0"]<=l["ms"]<=r["t1"]]; n=0; lost=0; out=[]; k=0; ids=set()
    for s in range(0,int((r["t1"]-r["t0"])/1000)+1,5):
        while k<len(ev) and ev[k]["ms"]<=r["t0"]+s*1000:
            e=ev[k]; k+=1
            if e["k"]=="fire+": ids.add(e["id"])
            elif e["k"]=="fire-": ids.discard(e["id"])
            else: lost+=1
        out.append("%d:%d/%d"%(s,len(ids),lost))
    print(r["seed"]," ".join(out))
