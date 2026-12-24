import zlib,struct,re,os,glob,json
R="/root/bp/"; names={l.split("\t")[0] for l in open(R+"ver/v160.9.tsv")}
fb=dict(re.findall(r'"([a-z0-9-]+)",\s*"([a-z0-9-]+)"',re.search(r"fallback\s*=\s*ObjectMap\.of\((.*?)\);",open(R+"src-game/core/src/mindustry/io/SaveFileReader.java").read(),re.S)[1]))
out={}
def pal(f):
    raw=open(f,"rb").read(); z=zlib.decompressobj().decompress(raw[5:],8_000_000); w,h,k=struct.unpack(">hhB",z[:5]); p=5; tags={}
    for _ in range(k):
        kv=[]
        for _ in "kv": L=struct.unpack(">H",z[p:p+2])[0]; kv.append(z[p+2:p+2+L].decode("utf8","replace")); p+=2+L
        tags[kv[0]]=kv[1]
    n=z[p]; p+=1; b=[]
    for _ in range(n): L=struct.unpack(">H",z[p:p+2])[0]; b.append(z[p+2:p+2+L].decode()); p+=2+L
    return raw[4],w,h,tags,b
if __name__=="__main__":
    print(fb)
    for d in ["qq","old"]:
        for f in sorted(glob.glob(R+d+"/*.msch")):
            v,w,h,t,b=pal(f); gone=[x for x in b if x not in names and x not in fb]; ren=[x+">"+fb[x] for x in b if x in fb and x not in names]
            out[d+"/"+os.path.basename(f)]=dict(ver=v,gone=gone,renamed=ren,name=t.get("name",""),desc=t.get("description",""))
            if gone: print(f,t.get("name"),gone)
    print(sum(bool(x["renamed"]) for x in out.values()),"with renamed"); json.dump(out,open(R+"pal.json","w"),ensure_ascii=False)
