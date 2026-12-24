#!/usr/bin/env python3
"""idle.py <out> <label> <on|off|all> <seconds> [scene args]: nothing burns; frames, traffic, time per frame, minute by minute"""
import sys, json, time, importlib.util, re
sys.argv_saved=sys.argv[:]
src=open("/home/user/w/mpmod/run.py").read().rsplit("main()",1)[0]
exec(compile(src,"run","exec"))
out,label,var,secs=sys.argv[1:5]; sc=" ".join(sys.argv[5:]) or "seed=1 waves=2 polys=4"
on={"off":[],"on":["crew","fire","hold","lifeline"],"all":["crew","fire","hold","lifeline","fireguard"]}[var]
S,C=Tail("server.jsonl"),Tail("client1.jsonl")
sh("mdt","; ".join("auto %s %s"%(x,"on" if x in on else "off") for x in ("crew","fire","hold","lifeline","fireguard")))
sh("mdt","auto on" if on else "auto off"); sh("lab","scene "+sc); wait(S,lambda l:l["k"]=="scene",40); wait(C,lambda l:l["k"]=="world",30)
time.sleep(60 if var=="all" else 15) #the fireguard builds first
sh("probe","perf"); sh("mdt","auto time reset; auto log 100"); time.sleep(0.5); C.get(); S.get()
R0=[]
for m in range(int(secs)//30):
    time.sleep(30); sh("probe","perf"); time.sleep(0.3); cv=C.get(); sv=S.get()
    p=[l for l in cv if l["k"]=="perf"][-1]
    R0.append(dict(fps=round(1000*p["frames"]/p["sum"],1),med=round(p["median"],1),p99=round(p["p99"],1),max=round(p["max"]),sent={k:v for k,v in p["sent"].items() if k not in("ClientSnapshotCallPacket","PingCallPacket","ClientPlanSnapshotCallPacket")},cmds=[l for l in cv if l["k"]=="sent"],built=[(l["block"],l["x"],l["y"]) for l in sv if l["k"]=="end"]))
t=sh("mdt","auto time; auto; auto log 100")
f=open(out,"a"); f.write("== %s %s %s\n"%(label,var,sc)); [f.write(json.dumps(r)+"\n") for r in R0]; f.write(t+"\n"); f.close()
