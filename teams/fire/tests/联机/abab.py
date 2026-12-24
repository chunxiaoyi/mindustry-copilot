#!/usr/bin/env python3
"""abab.py <out> <rounds>: same world, nothing burns, drawing on; automatic on / off in turns of 20 s, frames and time taken"""
import sys
src=open("/home/user/w/mpmod/run.py").read().rsplit("main()",1)[0]
exec(compile(src,"run","exec"))
out,n=sys.argv[1],int(sys.argv[2]); S,C=Tail("server.jsonl"),Tail("client1.jsonl")
sh("mdt","auto crew on; auto fire on; auto hold on; auto lifeline on; auto fireguard on; auto on; background off")
sh("lab","scene seed=1 waves=2 polys=4"); wait(S,lambda l:l["k"]=="scene",40); wait(C,lambda l:l["k"]=="world",30); time.sleep(60)
f=open(out,"a")
for i in range(n):
    for var in ("on","off"):
        sh("mdt","auto "+var); time.sleep(2); sh("probe","perf"); sh("mdt","auto time reset"); time.sleep(20); sh("probe","perf"); time.sleep(0.3)
        p=[l for l in C.get() if l["k"]=="perf"][-1]
        f.write("%s fps %.1f median ms %.1f p99 %.1f max %.0f load %s | %s\n"%(var,1000*p["frames"]/p["sum"],p["median"],p["p99"],p["max"],open("/proc/loadavg").read().split()[0],sh("mdt","auto time").replace("\n"," ; ") if var=="on" else "")); f.flush()
sh("mdt","background blind; auto on")
