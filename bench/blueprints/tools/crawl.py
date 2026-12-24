import json,subprocess,time,sys,os,urllib.parse
B="https://api.mindustry-tool.com/api/v4/schematics"
def get(u,out=None):
    for i in range(4):
        r=subprocess.run(["curl","-s","-m","40","-w","%{http_code}","-o",out or "/tmp/o",u],capture_output=True,text=True)
        if r.stdout.strip()=="200": return open(out or "/tmp/o","rb").read()
        time.sleep(1.5*(i+1))
    return None
items={}
def add(src,arr):
    for x in arr:
        e=items.setdefault(x["itemId"],dict(name=x["name"],likes=x["likes"],dl=x["downloads"],src=[])); e["src"].append(src)
for s in ["download-count_desc","like_desc"]:
    for p in range(6 if s[0]=="d" else 3):
        d=get(f"{B}?page={p}&size=100&sort={s}"); time.sleep(.3)
        if d: add(f"{s}{p}",json.loads(d))
q="silicon,sili,graphite,metaglass,glass,kiln,plast,plastanium,phase,phase fabric,surge,alloy,blast,pyratite,pyra,cryo,cryofluid,spore,oil,scrap,separator,disassembler,sand,pulverizer,impact,reactor,thorium,solar,steam,differential,combustion,rtg,power,battery,overdrive,dome,mender,ripple,cyclone,spectre,meltdown,foreshadow,fuse,salvo,lancer,defense,wall,turret,force projector,mass driver,driver,unloader,launch pad,conveyor,unit,factory,t2,t3,t4,t5,poly,mega,quad,oct,zenith,horizon,flare,fortress,scepter,reign,corvus,vela,quasar,nova,toxopid,arkyid,bryde,sei,omura,risso,navanax,aegires,mono,multi press,smelter,crucible,core,coal,centrifuge,cultivator,water,laser drill,drill,airblast,tungsten,carbide,oxide,beryllium,erekir,cyanogen,hydrogen,ozone,nitrogen,electrolyzer,arc furnace,neoplasia,flux,ammonia,titan,disperse,afflict,lustre,scathe,smite,malign,tank,ship,mech,sg,塑钢,硅,石墨,合金".split(",")
for w in q:
    for s in ["download-count_desc","time_desc"]:
        d=get(f"{B}?page=0&size=60&sort={s}&name={urllib.parse.quote(w)}"); time.sleep(.25)
        if d: add("q:"+w,json.loads(d))
    print(w,len(items),flush=True)
json.dump(items,open("web/items.json","w"),ensure_ascii=False)
