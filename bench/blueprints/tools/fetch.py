import json,subprocess,time,os
B="https://api.mindustry-tool.com/api/v4/schematics"
ids=json.load(open("/root/bp/web/sel.json")); n=0; bad=[]
for k in ids:
    p=f"/root/bp/web/raw/{k}.msch"
    if os.path.exists(p): continue
    ok=False
    for i in range(3):
        r=subprocess.run(["curl","-s","-m","30","-w","%{http_code}","-o",p+".t",f"{B}/{k}/data"],capture_output=True,text=True)
        if r.stdout.strip()=="200" and open(p+".t","rb").read(4)==b"msch": os.rename(p+".t",p); ok=True; break
        time.sleep(2*(i+1))
    if not ok: bad.append((k,r.stdout))
    n+=1
    if n%100==0: print(n,len(bad),flush=True)
    time.sleep(.2)
print("done",n,bad[:20],flush=True)
