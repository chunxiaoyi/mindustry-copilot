#!/usr/bin/env python3
"""guard.py <out> <name> <var> <seeds> [guard=180 ...]: fireguard on first, then 2 burning tiles, then 40 in the same world"""
import sys
src=open("/home/user/w/mpmod/run.py").read().rsplit("main()",1)[0]
exec(compile(src,"run","exec"))
out,name,var,seeds=sys.argv[1:5]; o=dict(a.split("=",1) for a in sys.argv[5:])
a,b=(seeds.split("-")+[seeds])[:2]
on={"off":[],"all":["crew","fire","hold","lifeline","fireguard"],"guardonly":["crew","fireguard"]}[var]
def fire(S,C,x,y,k,cap,seed,part,pre):
    sh("probe","perf"); sh("mdt","auto time reset"); S.get(); C.get()
    sh("lab","ignite %d %d %d %d"%(x,y,x+1,y) if k==2 else "spread %d %d %d"%(x,y,k))
    ev=[]; cv=[]; fires=set(); t0=None; last=0; peak=0
    while True:
        time.sleep(0.25); new=S.get(); ev+=new; cv+=C.get(); now=time.time()*1000
        for l in new:
            if l["k"]=="fire+":
                t0=t0 or l["ms"]; fires.add(l["id"])
            if l["k"]=="fire-": fires.discard(l["id"]); last=l["ms"]
        peak=max(peak,len(fires))
        if fires: last=now
        if t0 and (now-t0>cap*1000 or not fires and now-last>10000): break
    sh("lab","stand"); sh("lab","truth"); sh("probe","perf"); time.sleep(0.5); ev+=S.get(); cv+=C.get()
    lost=[l for l in ev if l["k"]=="destroy" and l["ms"]>=t0]; st=[l for l in ev if l["k"]=="stand"][-1]
    shot=[round((l["ms"]-t0)/1000,1) for l in ev if l["k"]=="wave~" and l.get("wasShooting")]
    r={"name":name+"-"+part,"var":var,"seed":seed,"spot":[x,y],"lost":len(lost),"out":None if fires else round((last-t0)/1000,1),"peak":peak,"up":st["up"],"of":st["of"],"ghosts":st["ghosts"],"waves":[round((l["ms"]-t0)/1000,1) for l in ev if l["k"]=="end" and not l["breaking"] and l["block"] in("wave","tsunami")],"shot":shot[:1],"t0":t0,"t1":int(time.time()*1000),"pre":pre}
    open(out,"a").write(json.dumps(r)+"\n")
for seed in range(int(a),int(b)+1):
    S,C=Tail("server.jsonl"),Tail("client1.jsonl")
    sh("mdt","; ".join("auto %s %s"%(x,"on" if x in on else "off") for x in ("crew","fire","hold","lifeline","fireguard")))
    sh("mdt","auto on" if on else "auto off"); sh("lab","scene seed=%d waves=0 polys=%s"%(seed,o.get("polys","4"))); scene=wait(S,lambda l:l["k"]=="scene",40); wait(C,lambda l:l["k"]=="world",30)
    g=float(o.get("guard",180)) if on else 6; pre=[]; t=time.time()
    while time.time()-t<g: time.sleep(1); pre+=S.get()
    sh("lab","truth"); time.sleep(0.5); new=S.get()
    built=[[round((l["ms"]-scene["ms"])/1000,1),l["block"],l["x"],l["y"]] for l in pre if l["k"]=="end" and not l["breaking"]]
    wet=[[l["x"],l["y"],l["water"],l["hasAmmo"]] for l in new if l["k"]=="wave"]
    x,y=scene["spot"]; p=dict(built=built,wet=wet)
    os.makedirs(out+".d",exist_ok=True)
    if o.get("skip2")!="1": fire(S,C,x,y,2,float(o.get("cap",120)),seed,"2",p); time.sleep(3)
    if on or o.get("skip2")=="1": fire(S,C,x,y,40,float(o.get("cap",120)),seed,"40",p)
    open("%s.d/%s-%s-%d.txt"%(out,name,var,seed),"w").write(json.dumps(p)+"\n"+sh("mdt","auto; auto log 60; auto time"))
