import json,sys,statistics as st
from collections import OrderedDict
G=OrderedDict()
for f in sys.argv[1:]:
    for l in open(f): r=json.loads(l); G.setdefault((r["name"],r["var"]),[]).append(r)
for k,v in G.items():
    e=[r for r in v if "err" in r]; v=[r for r in v if "err" not in r]
    if not v: print(k,"errors",len(e)); continue
    L=[r["lost"] for r in v]; O=[r["out"] if r["out"] is not None else 999 for r in v]
    f=lambda x:">cap" if x==999 else x
    print("%-14s %-4s n=%d lost med %s worst %s %s | out med %s worst %s %s | peak %s | up%% %s | waves1 %s err %d"%(*k,len(v),st.median(L),max(L),L,f(st.median(O)),f(max(O)),[f(x) for x in O],[r["peak"] for r in v],[round(100*r["up"]/r["of"]) for r in v],[r["waves"][:1] for r in v],len(e)))
