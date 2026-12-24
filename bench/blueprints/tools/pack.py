"""picks.tsv + res/pick.jsonl → 新库/*.msch（改名，方块不动）、blueprints.json、对比表用的行"""
import sys; sys.path.insert(0,"/root/bp/tools"); from check import *; from spec import spec; import msch,cores,shutil
CODE=[("Gr","石墨","Graphite","graphite"),("Si","硅","Silicon","silicon"),("Gl","玻璃","Metaglass","metaglass"),("Pl","塑钢","Plastanium","plastanium"),("Ph","相织布","Phase","phase-fabric"),("Su","合金","Surge","surge-alloy"),("Cr","冷冻液","Cryofluid","cryofluid"),("Py","硫化物","Pyratite","pyratite"),("Bl","爆炸混合物","Blast","blast-compound"),("Pw","发电","Power","power"),("Un","兵","Units","units"),("Tu","炮塔","Turret","turret")]
C={c[0]:c for c in CODE}; ST={1:"前期",2:"中期",3:"后期"}; EN={1:"early",2:"mid",3:"late"}
FROM={"qq":"Mindustry 蓝图档案馆","old":"小亦老图","web":"mindustry-tool.com"}
def main(out):
    M=meta(); N={json.loads(l)["file"]:json.loads(l) for l in open(R+"res/pick.jsonl")}; items=[]; rows=[]
    os.makedirs(out,exist_ok=True)
    for p in csv.DictReader(open(R+"picks.tsv"),delimiter="\t"):
        d=N[p["file"]]; c=C[p["code"]]; m=d["main"]; v=d["main_per_min"]; st=int(p["stage"]); src=p["file"].split("/")[0]
        rate=f"{round(v)}/秒" if m=="power" or m.startswith("liquid:") else f"{round(v)}/分"
        name=f'[{c[0]}/{c[1]}/{c[2]}] {ST[st]} {p["label"]} {rate} {d["w"]}x{d["h"]} {p["inputs"]} {p["feature"]}'.strip()
        x=info(M[p["id"]]) if src=="qq" else {}; author=x.get("作者","") if src=="qq" else ""
        if author in("未知","?"): author=""
        bad={k:v2 for k,v2 in d.get("tests",{}).items() if k!="lost_blocks" and v2<0.9}
        late=[k for k in("phase-fabric","surge-alloy","plastanium","thorium") if k in d["cost"]]
        desc=f'{c[2]} {EN[st]} {d["w"]}x{d["h"]}. 原作者 author: {author or "不详 unknown"}. 来源 from: {FROM[src]} {p["id"]}. 160.9 实测 tested: {rate}, 耗电 power {round(d["power_use"])}/s, 供料充足 full supply. {p["good_at"]}.'+(f' 注意: {p["warn"]}.' if p["warn"] else "")
        fn=f'{p["code"]}-{ST and EN[st]}-{p["id"]}-{round(v)}.msch'
        msch.rename(R+p["file"],os.path.join(out,fn),name,desc,[f"{c[1]} {c[2]}",ST[st]])
        kw=dict(id=p["id"],file=fn,author=author,**{"from":FROM[src]},stage=st,stage_why=p["why"])
        s=spec(d,name,**kw); s["cost"]=d["cost"]; s["late_materials"]=late
        if s["core"]["touch"]:
            pl=cores.places(p["file"],d,[o for o in (p["opts"] or "").split(" ") if o and not o.startswith("core=")]); s["core"]["places"]=pl or s["core"]["places"]
        s["good_at"]=p["good_at"]; s["warn"]=p["warn"]; items.append(s); a=d["w"]*d["h"]
        rows.append([name,p["id"],author,f'{d["w"]}x{d["h"]}',a,f'{round(100*d["cells"]/a)}%',round(v),round(v/a,1),round(d["power_use"]),"、".join(late),"、".join(f"{k}{round(100*z)}%" for k,z in bad.items())])
    json.dump({"version":1,"game":"160.9","made":"实测来自 蓝图库/测试台","items":items},open(os.path.join(out,"blueprints.json"),"w"),ensure_ascii=False,indent=1)
    for r in rows: print("\t".join(map(str,r)))
main(sys.argv[1])
