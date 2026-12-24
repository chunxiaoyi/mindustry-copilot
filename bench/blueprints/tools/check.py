"""体检：合并 160.9 实测、作者标称、同一台子在旧版本里的实测，出 体检.tsv"""
import json,csv,re,sys,os,collections
sys.path.insert(0,"/root/bp/tools"); import tab
R="/root/bp/"
def meta():
    m=collections.OrderedDict()
    for r in csv.DictReader(open(R+"qq/清单.tsv"),delimiter="\t"): m.setdefault(r["文件"][:-5],[]).append(r)
    return m
def num(s):
    m=re.match(r"\s*(?:约|≈)?([\d.]+)\s*([kK万])?(\*n)?",s or "")
    return float(m[1])*(1000 if m[2] in("k","K") else 10000 if m[2]=="万" else 1) if m else None
V={}
for l in open(R+"ver/v160.9.tsv"):
    p=l.rstrip("\n").split("\t"); V[p[0]]=dict(x.split("=",1) for x in p[1:] if "=" in x and not x.startswith("C:"))
def theory(b,main):
    t=0
    for k,n in b.items():
        v=V.get(k,{}); o=v.get("outputItems","null")
        m=re.findall(r"([a-z-]+):(\d+)",o)
        for it,a in m:
            if it==main and float(v.get("craftTime","0"))>0: t+=n*int(a)*3600/float(v["craftTime"])
        if main.startswith("liquid:"):
            for it,a in re.findall(r"([a-z-]+):([\d.]+)",v.get("outputLiquids","null")):
                if it==main[7:]: t+=n*float(a)*60
    if main=="phase-fabric": t-=7.5*b.get("phase-heater",0)
    return t or None
def info(rs):
    x={}
    for r in rs:
        for kv in r["其他列"].split("; "):
            if "=" in kv: k,v=kv.split("=",1); x.setdefault(k.strip(),v)
    return x
def claim(x,main):
    if main=="power":
        for k in("平均发电/s(无外置超速)","平均发电/s(无超速)"):
            if k in x: return num(x[k])
        return None
    if main and not main.startswith("liquid:") and main!="units" and "产出(物品/s)" in x and num(x["产出(物品/s)"]) : return num(x["产出(物品/s)"])*60
    return None
def ver(x):
    m=re.search(r"(\d{3})",x.get("版本","") ) or re.search(r"v(\d{3})"," ".join(x.values())); return int(m[1]) if m else None
def jar(v):
    if v is None: return "v145"
    return "v139" if v<141 else "v141" if v<143 else "v145" if v<=145 else "v146" if v<=148 else "v149"
def load(f):
    d={}
    if os.path.exists(f):
        for l in open(f):
            x=json.loads(l); d[os.path.basename(x["file"]).split(".")[0]]=x
    return d
