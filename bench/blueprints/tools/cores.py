"""贴核心的图：三种核心各能贴在哪些位置，逐个实跑，留下产量不掉的"""
import sys; sys.path.insert(0,"/root/bp/tools"); from check import *
import subprocess
SZ={"shard":3,"foundation":4,"nucleus":5}
def tiles(f):
    o=[]
    for l in subprocess.run([R+"bench/b.sh","text",f],capture_output=True,text=True).stdout.splitlines():
        p=l.split()
        if len(p)>=4 and p[0] not in("size","tag") and p[1].lstrip("-").isdigit(): o.append((p[0],int(p[1]),int(p[2]),l))
    return o
def cells(t):
    n=int(float(V.get(t[0],{}).get("size","1"))); a=(n-1)//2; return [(t[1]-a+i,t[2]-a+j) for i in range(n) for j in range(n)]
def places(f,d,opts=()):
    if not d.get("core") or "@" not in d["core"]: return []
    ty,a=d["core"].split("@"); cx,cy=map(int,a.split(",")); T=[(t,set(cells(t))) for t in tiles(f)]; occ=set().union(*[c for _,c in T])
    ring=lambda x,y,z:{(x+i,y-1) for i in range(z)}|{(x+i,y+z) for i in range(z)}|{(x-1,y+i) for i in range(z)}|{(x+z,y+i) for i in range(z)}
    r=ring(cx,cy,SZ[ty]); touch=[c for t,c in T if c&r and ("unloader" in t[0] or "conveyor" in t[0] or "sorter" in t[0] or "gate" in t[0] or "junction" in t[0] or "router" in t[0])]
    if not touch: touch=[c for t,c in T if c&r]
    cand=[]
    for ty2,z in SZ.items():
        for x in range(-z,d["w"]+1):
            for y in range(-z,d["h"]+1):
                sq={(x+i,y+j) for i in range(z) for j in range(z)}
                if sq&occ: continue
                q=ring(x,y,z)
                if all(c&q for c in touch): cand.append((ty2,x,y))
    s="".join("\t".join([f"core={t}@{x},{y}","tests=0",*opts,f])+"\n" for t,x,y in cand)
    out=subprocess.run([R+"bench/b.sh","serve"],input=s,capture_output=True,text=True).stdout.splitlines(); ok=[]
    res=[json.loads(l) for l in out if l.startswith("{")]
    for (t,x,y),q in zip(cand,res):
        if (q.get("main_per_min") or 0)>=0.95*d["main_per_min"]: ok.append({"type":t,"at":[x,y]})
    return ok
if __name__=="__main__":
    N=load(R+"res/pick.jsonl")
    for k in sys.argv[1:]: print(k,places(N[k]["file"],N[k]))
