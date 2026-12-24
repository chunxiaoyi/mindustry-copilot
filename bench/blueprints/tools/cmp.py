import json,csv,re,sys
sys.path.insert(0,"/root/bp/tools"); import tab
R="/root/bp/"; meta={}
for r in csv.DictReader(open(R+"qq/清单.tsv"),delimiter="\t"): meta.setdefault(r["文件"][:-5],[]).append(r)
ds=tab.load([R+"res/qq.jsonl"])
for d in sorted(ds,key=lambda d:d["file"]):
    rs=meta.get(d["id"],[{}]); o=" ".join(r.get("其他列","") for r in rs); m=re.search(r"产出\(物品/s\)=([\d.]+)",o); cl=float(m[1])*60 if m else None
    if "error" in d: print(d["id"],rs[0].get("分页"),rs[0].get("蓝图名"),"ERR",d["error"][:50]); continue
    v=d.get("main_per_min") or 0; r=v/cl if cl else None
    print(d["id"],rs[0]["分页"],rs[0]["蓝图名"],f'{d["w"]}x{d["h"]}',d["main"],round(v),"claim",cl and round(cl),"" if r is None else f"{r:.2f}","P",round((d.get("power_use")or 0)-(d.get("power_made")or 0)),"core",d.get("core"),"in",{k:round(x) for k,x in (d.get("in_per_min")or{}).items()},{k:round(x) for k,x in (d.get("liquid_in_per_s")or{}).items()},"bad",tab.tests(d),d.get("notes"),d.get("invalid")or"",d.get("floor"))
