import json,sys
for l in open(sys.argv[1]):
    r=json.loads(l)
    if len(sys.argv)>2 and not r["name"].startswith(sys.argv[2]): continue
    print(r["name"],r["var"],r["seed"],"lost",r.get("lost"),"out",r.get("out"),"tps",r.get("tps"),"ms",r.get("fms"),r.get("fmax"),[(a,b.split(":")[-1],c) for a,b,c in r.get("cmds",[])],"w",r.get("waves"),r.get("pcount") or "",r.get("err") or "")
