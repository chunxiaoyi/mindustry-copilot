"""读写 .msch 的标签（名字、说明、分类），方块数据原样不动"""
import zlib,struct,json
def read(p):
    b=open(p,"rb").read(); assert b[:4]==b"msch",p; v=b[4]; d=zlib.decompress(b[5:]); w,h,n=struct.unpack(">hhB",d[:5]); o=5; t=[]
    def s():
        nonlocal o
        l=struct.unpack(">H",d[o:o+2])[0]; x=d[o+2:o+2+l].decode("utf8","surrogatepass"); o+=2+l; return x
    for _ in range(n): k=s(); t.append((k,s()))
    return v,w,h,dict(t),d[o:]
def write(p,v,w,h,t,rest):
    e=lambda x:(lambda b:struct.pack(">H",len(b))+b)(x.encode("utf8"))
    d=struct.pack(">hhB",w,h,len(t))+b"".join(e(k)+e(x) for k,x in t.items())+rest
    open(p,"wb").write(b"msch"+bytes([v])+zlib.compress(d,9))
def rename(src,dst,name,desc=None,labels=None):
    v,w,h,t,r=read(src); t=dict(t); t["name"]=name
    if desc is not None: t["description"]=desc
    if labels is not None: t["labels"]=json.dumps(labels,ensure_ascii=False)
    write(dst,v,w,h,t,r)
if __name__=="__main__":
    import sys
    for p in sys.argv[1:]: v,w,h,t,r=read(p); print(p,v,w,h,t,len(r))
