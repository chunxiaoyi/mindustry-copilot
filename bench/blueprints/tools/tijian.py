"""合并 160.9 实测(res/qq.jsonl)、当年版本实测(res/qq_old.jsonl)、作者标称、理论值、人工病历(res/病历.tsv)，出 体检.tsv"""
import sys; sys.path.insert(0,"/root/bp/tools"); from check import *
CN={"graphite":"石墨","silicon":"硅","metaglass":"钢化玻璃","plastanium":"塑钢","phase-fabric":"相织布","surge-alloy":"合金","pyratite":"硫化物","blast-compound":"爆炸混合物","spore-pod":"孢子荚","coal":"煤","sand":"沙","carbide":"碳化钨","oxide":"氧化物","copper":"铜","lead":"铅","titanium":"钛","thorium":"钍","scrap":"废料","beryllium":"铍","tungsten":"钨","fissile-matter":"裂变产物","power":"电","units":"兵","dormant-cyst":"休眠囊"}
LQ={"water":"水","cryofluid":"冷冻液","oil":"石油","slag":"矿渣","hydrogen":"氢气","ozone":"臭氧","nitrogen":"氮气","cyanogen":"氰气","arkycite":"芳油","gallium":"镓","neoplasm":"瘤液"}
cn=lambda k:LQ.get(k[7:],k[7:]) if k and k.startswith("liquid:") else CN.get(k,LQ.get(k,k or ""))
SAND={"item-source","item-void","liquid-source","liquid-void","power-source","power-void","heat-source","payload-source","payload-void"}
SKIP={"防御","逻辑-单位控制","逻辑-小游戏","逻辑-建筑控制","世界处理器","特殊蓝图页"}
def unit(m): return "/秒" if m=="power" or (m or "").startswith("liquid:") else "/分"
def ports(d):
    o=[]
    side=lambda a:"左" if a[0]<0 else "下" if a[1]<0 else "右" if a[0]>=d["w"] else "上" if a[1]>=d["h"] else "内"
    for p in d.get("ports",[]):
        k=p["kind"].split(":")[0]; how={"driver":"质驱","ext":"外接","bridge":"桥","belt":"带","direct":"贴机器","router":"路由/闸门","junction":"连接器","tank":"液罐/路由","pipe":"导管","store":"仓库"}.get(k,k)
        w="+".join(cn(i) for i,v in (p.get("in")or{}).items() if v>0.5); u="+".join(cn(i) for i,v in (p.get("out")or{}).items() if v>0.5)
        if "liquid" in p: w=cn(p["liquid"])
        if p.get("liquid_out"): u="+".join(cn(i) for i in p["liquid_out"])
        s="" if k=="driver" else side(p["at"])+f'({p["at"][0]},{p["at"][1]})'
        if w: o.append(f"{how}{s}进{w}")
        if u: o.append(f"{how}{s}出{u}")
    return "；".join(o)
def val(d): return d.get("main_per_min") or 0
def main():
    M=meta(); N=load(R+"res/qq.jsonl"); O=load(R+"res/qq_old.jsonl"); INFO={os.path.basename(json.loads(l)["file"])[:-5]:json.loads(l) for l in open(R+"qq/info.jsonl")}
    H={}
    if os.path.exists(R+"res/病历.tsv"):
        for r in csv.DictReader(open(R+"res/病历.tsv"),delimiter="\t",quoting=csv.QUOTE_NONE): H[r["文件"]]=r
    rows=[]
    for k,rs in M.items():
        if ":" in k: continue
        x=info(rs); r0=next((r for r in rs if r["分页"] not in("最近更新","待归纳")),rs[0]); nm=next((r["蓝图名"] for r in rs if r["蓝图名"] not in("","?")),r0["蓝图名"]); d=N.get(k); o=O.get(k); i=INFO.get(k,{})
        row=collections.OrderedDict([("文件",k+".msch"),("分页",r0["分页"]),("蓝图名",nm),("当年版本",x.get("版本","")),("作者",x.get("作者",""))])
        if d is None or "error" in d:
            if d is None and k not in H: row.update(结论="还没测"); rows.append((row,None)); continue
            d=d or {}
            row.update(结论="测不了",毛病="测试台报错："+(d.get("error") or "")[:60])
            if k in H: row.update({a:b for a,b in H[k].items() if a in("结论","版本影响","原因组","毛病","实测") and b})
            rows.append((row,None)); continue
        m=d.get("main") or ""; c=claim(x,m); t=theory(d["blocks"],m); ref=c or t; v=val(d); ov=val(o) if o and "error" not in o and o.get("main")==d.get("main") else None
        if o and "error" not in o and o.get("main")!=d.get("main") and val(o)>1: ov=None; other=f'老版本主产物是{cn(o.get("main"))}{round(val(o))}'
        else: other=""
        inv=set(d.get("invalid")or{})-SAND; bad={a:b for a,b in (d.get("tests")or{}).items() if (a!="lost_blocks" and b<0.9)}; obad={a:b for a,b in ((o or {}).get("tests")or{}).items() if a!="lost_blocks" and b<0.9}
        rr=v/ref if ref else None; vo=v/ov if ov else None
        lim=x.get("地形要求",""); al=[]; 
        nonprod=r0["分页"] in SKIP
        jam="after_10min" in bad
        if inv: verdict="测不了"; al.append("这些方块放不下（要特殊地形）："+"、".join(sorted(inv)))
        elif nonprod: verdict="测不了"; al.append("不是产东西的图，只验了放得下")
        elif v<=1e-6: verdict="测不了"; al.append("测试台没让它转起来")
        elif jam and not("after_10min" in obad): verdict="不转" if o else "测不了"; al.append("开头正常，十分钟后只剩%d%%"%(100*bad["after_10min"]))
        elif rr is not None and rr>=0.9 or (vo is not None and vo>=0.95 and rr is None): verdict="能用"
        elif vo is not None and vo<0.9: verdict="不转" if vo<0.1 else "掉产量"; al.append("同一套接法，当年版本 %d，现在 %d"%(ov,v))
        elif vo is not None: verdict="测不了"; al.append("新老版本量出来一样，没掉；没到满产是测试台没接好")
        else: verdict="测不了"; al.append("还没和当年版本对照")
        ver_="没有" if (vo is not None and 0.95<=vo) or verdict=="能用" else "有" if verdict in("掉产量","不转","装不进") else "未知"
        if "after_10min" in bad and "after_10min" in obad: al.append("跑久了会堵，老版本也一样")
        for a,b in bad.items():
            if a.startswith("no_") and a!="no_power" : al.append(f"断一次{cn(a[3:])}后只恢复到{round(100*b)}%")
            if a=="out_blocked": al.append(f"出口堵一次后只恢复到{round(100*b)}%")
            if a=="no_power": al.append(f"断一次电后只恢复到{round(100*b)}%")
        if d.get("notes"): al+= [{"raw items leave through the outlets":"原料会从出口流走","needs outside power":"要外接电","needs wall ore":"要贴矿墙"}.get(z,z.replace("no way in for ","没找到入口：")) for z in d["notes"]]
        if d.get("planet")=="mix": al.append("两边科技都用，要开混合科技的规则")
        if other: al.append(other)
        pu,pm=d.get("power_use") or 0,d.get("power_made") or 0
        row.update(结论=verdict,版本影响=ver_,主产物=cn(m),实测=round(v,1) if v<100 else round(v),单位=unit(m) if m!="units" else "/分",作者标称=round(c) if c else "",理论满产=round(t) if t else "",达到=f"{round(100*rr)}%" if rr else "",当年版本实测=round(ov) if ov else "",尺寸=f'{d["w"]}x{d["h"]}',填满=f'{round(100*d["cells"]/(d["w"]*d["h"]))}%',耗电每秒=round(pu),发电每秒=round(pm),放下=d["placed"],
            吃="、".join(f"{cn(a)}{round(b)}/分" for a,b in (d.get("in_per_min")or{}).items())+("、" if d.get("in_per_min") and d.get("liquid_in_per_s") else "")+"、".join(f"{cn(a)}{b:.3g}/秒" for a,b in (d.get("liquid_in_per_s")or{}).items()),
            另产="、".join(f"{cn(a)}{round(b)}/分" for a,b in (d.get("out_per_min")or{}).items() if a!=m)+"、".join(f"{cn(a)}{b:.3g}/秒" for a,b in (d.get("liquid_out_per_s")or{}).items() if "liquid:"+a!=m),
            兵="、".join(f"{a} {b:.2g}/分" for a,b in (d.get("units_per_min")or{}).items()),
            核心="" if not d.get("core") else "自带核心" if d["core"].startswith("in sch") else "贴核心",地面=d.get("floor","")+(" "+d["pump"] if d.get("pump") else ""),接法=ports(d),地形要求=lim,作者备注=x.get("作者备注","").replace("\n"," ")[:80])
        h=H.get(k)
        if h:
            if h.get("结论"): row["结论"]=h["结论"]
            if h.get("版本影响"): row["版本影响"]=h["版本影响"]
            if h.get("毛病"): al=[h["毛病"]]
            if h.get("原因组"): row["原因组"]=h["原因组"]
            if h.get("实测"):
                row["实测"]=h["实测"]
                try: row["达到"]=f"{round(100*float(h['实测'])/ref)}%" if ref else ""
                except ValueError: row["单位"]=""; row["达到"]=""
        row["毛病"]="；".join(dict.fromkeys(al)); rows.append((row,d))
    cols=["文件","分页","蓝图名","当年版本","作者","结论","版本影响","原因组","毛病","主产物","实测","单位","作者标称","理论满产","达到","当年版本实测","尺寸","填满","耗电每秒","发电每秒","吃","另产","兵","核心","地面","接法","放下","地形要求","作者备注"]
    out=sys.argv[1] if len(sys.argv)>1 else R+"res/体检.tsv"
    with open(out,"w") as f:
        f.write("\t".join(cols)+"\n")
        for row,_ in rows: f.write("\t".join(str(row.get(c,"")).replace("\t"," ").replace("\n"," ") for c in cols)+"\n")
    c=collections.Counter(r["结论"] for r,_ in rows); print(len(rows),dict(c)); g=collections.defaultdict(collections.Counter)
    for r,_ in rows: g[r["分页"]][r["结论"]]+=1
    for a,b in g.items(): print(" ",a,dict(b))
if __name__=="__main__": main()
