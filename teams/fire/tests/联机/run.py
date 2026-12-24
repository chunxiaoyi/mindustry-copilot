#!/usr/bin/env python3
"""run.py <out file> <name> <variant> <seeds a-b> [key=value ...]
keys: waves polys near full settle (scene) | k (tiles lit) | cut=1 | guard=<s> seconds of fireguard before | cap=<s> | p2=x,y second player stands there | order=1 a person's own build order | hand=<s> second player commands polys by hand after s
variant: off, on (fire hold lifeline crew), all (on + fireguard)"""
import sys, json, time, subprocess, os
R="/home/user/w/mpmod/run/"; M="/home/user/w/mp/mp.sh"
E=dict(os.environ, MP_RUN=R[:-1], MP_MOD="/home/user/w/mpmod")
def sh(*a, t=40): return subprocess.run([M,*a],env=E,capture_output=True,text=True,timeout=t).stdout
class Tail:
    def __init__(s,f): s.f=open(R+f); s.f.seek(0,2); s.rest=""
    def get(s):
        d=s.rest+s.f.read(); k=d.rfind("\n"); s.rest=d[k+1:]; out=[]
        for l in d[:k+1].splitlines():
            try: out.append(json.loads(l))
            except Exception: pass
        return out
def wait(tail,pred,t):
    end=time.time()+t
    while time.time()<end:
        for l in tail.get():
            if pred(l): return l
        time.sleep(0.05)
    raise RuntimeError("timeout")
def main():
    out,name,var,seeds=sys.argv[1:5]; o=dict(a.split("=",1) for a in sys.argv[5:])
    a,b=(seeds.split("-")+[seeds])[:2]
    on={"off":[],"on":["crew","fire","hold","lifeline"],"all":["crew","fire","hold","lifeline","fireguard"]}[var]
    extra=o.get("algos"); on=extra.split(",") if extra else on
    for seed in range(int(a),int(b)+1):
        try: one(out,name,var,on,seed,o)
        except Exception as e: open(out,"a").write(json.dumps({"name":name,"var":var,"seed":seed,"err":repr(e)})+"\n"); time.sleep(3)
def one(out,name,var,on,seed,o):
    S,C=Tail("server.jsonl"),Tail("client1.jsonl")
    sw=sh("mdt","; ".join("auto %s %s"%(x,"on" if x in on else "off") for x in ("crew","fire","hold","lifeline","fireguard")))
    assert "\u2717" not in sw, sw
    sh("mdt","auto on" if on else "auto off")
    sc="scene seed=%d "%seed+" ".join("%s=%s"%(k,o[k]) for k in ("waves","polys","near","full","settle","polyat","dry") if k in o)
    sh("lab",sc); scene=wait(S,lambda l:l["k"]=="scene",40); wait(C,lambda l:l["k"]=="world",30)
    for i in range(40):
        time.sleep(0.5); sh("probe","where"); time.sleep(0.2)
        if any(l["k"]=="me" and l["type"]!="dead" for l in C.get()): break
    if "p2" in o:
        time.sleep(2); x,y=o["p2"].split(","); sh("lab","at %s %s probe2"%(x,y))
    if "p1" in o: x,y=o["p1"].split(","); sh("lab","at %s %s probe1"%(x,y))
    time.sleep(float(o.get("settle_s",4)))
    pre=[]
    if "setup" in o: sh("mdt",o["setup"]); time.sleep(float(o.get("setup_s",10)))
    if "guard" in o:
        t0=time.time(); 
        while time.time()-t0<float(o["guard"]): time.sleep(1); pre+=S.get()
    sh("probe","perf"); sh("mdt","auto time reset"); S.get(); C.get()
    x,y=scene["spot"]; k=int(o.get("k",2))
    if o.get("cut"): sh("lab","kill 58 55 66 55")
    sh("lab","ignite %d %d %d %d"%(x,y,x+1,y) if k==2 else "spread %d %d %d"%(x,y,k))
    t0=wait(S,lambda l:l["k"]=="fire+",5)["ms"]
    if o.get("order"): sh("mdt",o["order"])
    alive={0:1}; last=t0; ev=[]; cv=[]; cap=float(o.get("cap",150)); hand=float(o["hand"]) if "hand" in o else None
    alive={}; first=True; peak=0; tick0=None
    S2=[]; 
    # the first fire event was eaten by wait: count tiles by events from now on, plus the truth of the server
    fires={}
    for l in [json.loads(z) for z in open(R+"server.jsonl").read().splitlines()[-400:]]:
        if l["ms"]>=t0 and l["k"]=="fire+": fires[l["id"]]=l["ms"]
    todo=[(float(x.split("|")[0]),*x.split("|")[1:]) for x in o.get("do","").split(";") if x]
    while True:
        while todo and time.time()*1000-t0>todo[0][0]*1000: d=todo.pop(0); sh(d[1],d[2]) if d[1]!="lab" else sh("lab",d[2])
        time.sleep(0.25 if not todo else 0.05); new=S.get(); ev+=new; cv+=C.get(); now=time.time()*1000
        for l in new:
            if l["k"]=="fire+": fires[l["id"]]=l["ms"]
            if l["k"]=="fire-": fires.pop(l["id"],None); last=l["ms"]
        peak=max(peak,len(fires))
        if fires: last=now
        if hand is not None and now-t0>hand*1000: hand=None; sh("probe2","cmd "+o.get("handcmd","rebuild"))
        if now-t0>cap*1000 or (not fires and now-last>float(o.get("after",12))*1000): break
    burning=len(fires)
    sh("lab","stand"); sh("lab","truth"); sh("probe","perf"); sh("probe","where"); time.sleep(0.5); ev+=S.get(); cv+=C.get()
    lost=[l for l in ev if l["k"]=="destroy" and l["ms"]>=t0]
    if o.get("cut"): lost=[l for l in lost if not (l["y"]==55 and l["x"] in (58,66) and l["ms"]-t0<300)]
    waves=[round((l["ms"]-t0)/1000,1) for l in ev if l["k"]=="end" and not l["breaking"] and l["block"]=="wave"]
    shot=[round((l["ms"]-t0)/1000,1) for l in ev if l["k"]=="wave~" and l.get("wasShooting")]
    st=[l for l in ev if l["k"]=="stand"][-1]; perf=[l for l in cv if l["k"]=="perf"][-1]
    sent=[l for l in cv if l["k"]=="sent"]
    kinds={}
    for l in lost: kinds[l["block"]]=kinds.get(l["block"],0)+1
    r={"name":name,"var":var,"seed":seed,"spot":scene["spot"],"lost":len(lost),"out":None if burning else round((last-t0)/1000,1),"burning":burning,"peak":peak,"up":st["up"],"of":st["of"],"ghosts":st["ghosts"],"waves":waves,"shot":shot[:1],"lost6":sum(l["ms"]-t0<6000 for l in lost),"kinds":kinds,"cmds":[[round((l["ms"]-t0)/1000,1),l.get("to",l["what"]),l["ids"].count(",")+1] for l in sent],"fms":round(perf["median"],1),"fmax":round(perf["max"]),"pcount":o.get("track") and [[l["block"],round((l["ms"]-t0)/1000,1)] for l in ev if l["k"]=="end" and l["block"]==o["track"]],"tps":st.get("tps"),"t0":t0,"t1":int(time.time()*1000)}
    r["pre"]=[[l["block"],l["x"],l["y"]] for l in pre if l["k"]=="end" and not l["breaking"]] if pre else None
    open(out,"a").write(json.dumps(r)+"\n")
    d=out+".d"; os.makedirs(d,exist_ok=True)
    f=open("%s/%s-%s-%d.txt"%(d,name,var,seed),"w")
    f.write(json.dumps(r)+"\n\n"+sh("mdt","auto; auto log 80; auto time")+"\n")
    keep=("destroy","begin","end","unit","wave~","lab","sent","err","blocksnap")
    for l in sorted([l for l in ev+cv if l["k"] in keep and not (l["side"]=="C" and l["k"] in("destroy","begin","end","unit"))],key=lambda l:l["ms"]):
        f.write("%8.2f %s %-7s %s\n"%((l["ms"]-t0)/1000,l["side"],l["k"],json.dumps({a:b for a,b in l.items() if a not in("ms","side","tick","k")})[:230]))
    f.close()
main()
