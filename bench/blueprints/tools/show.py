import sys; sys.path.insert(0,"/root/bp/tools"); from check import *
M=meta(); N=load(R+"res/qq.jsonl"); thr=float(sys.argv[1]) if len(sys.argv)>1 else 0.9
ok=0
for k,d in N.items():
    x=info(M[k]); 
    if "error" in d: print(k,M[k][0]["分页"],M[k][0]["蓝图名"],"ERR",d["error"][:60]); continue
    m=d["main"] or ""; c=claim(x,m); t=theory(d["blocks"],m); v=d.get("main_per_min") or 0; ref=c or t
    bad=tab.tests(d); inv=set(d.get("invalid")or{})-{"item-source","item-void","liquid-source","liquid-void","power-source","power-void"}
    if ref and v>=thr*ref and not inv: ok+=1; continue
    print(k,M[k][0]["分页"],M[k][0]["蓝图名"],f'{d["w"]}x{d["h"]}',m,round(v),"claim",c and round(c),"th",t and round(t),"v",ver(x),"core",(d.get("core")or"-")[:14],bad,d["notes"],"INV"+str(inv) if inv else "",x.get("作者备注","")[:40])
print("ok",ok,"of",len(N))
