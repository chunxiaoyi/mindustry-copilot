import re,sys,random,math
D=[]
for f in sys.argv[1:]:
  for l in open(f,errors='replace'):
    mp=re.search(r'map=(\S+)',l)
    if not mp: continue
    for m in re.finditer(r'\[(\S+) fire (\d+) wide (\d+) need (\d+) n (\d+) arrived (\d+) parts (\d+)/(\d+)/(\d+)/(\d+) bends (\d+) plan ms \d+ t (\d+)s died at (\S+?)( HIT)?\]',l):
        n,a=int(m[5]),int(m[6]); D.append((mp[1].split('/')[-1][:14],n,a,*[int(m[k]) for k in (7,8,9,10,11)],m[13]))
print(len(D))
H=1000.
def loss(p,n,s,w,f,t): 
    g=(p[0]*s+p[1]*w+p[2]*f+p[3]*t)/H
    return p[4]*g+p[5]*g*g+p[6]*w/H*n/12
def err(p,D):
    e=0
    for d in D:
        L=loss(p,d[1],*d[3:7]); pr=min(d[1],max(0,d[1]-L)); e+=(pr-d[2])**2/d[1]
    return e/len(D)
def fit(D,it=6000):
    best=None
    for r in range(4):
        p=[1,1,.4,1,.5,.05,0]; e=err(p,D); s=.3
        for i in range(it//4):
            q=[max(0,x*(1+random.gauss(0,s))+random.gauss(0,.02)) for x in p]; q[0]=1
            z=err(q,D)
            if z<e: p,e=q,z
            if i%300==299: s*=.7
        if best is None or e<best[0]: best=(e,p)
    return best
random.seed(1)
e,p=fit(D); print('err',round(e,3),[round(x,3) for x in p])
# leave maps out
ms=sorted({d[0] for d in D}); random.shuffle(ms); te=0;k=0
for i in range(4):
    out=set(ms[i::4]); tr=[d for d in D if d[0] not in out]; ts=[d for d in D if d[0] in out]
    if ts: _,q=fit(tr,2400); te+=err(q,ts)*len(ts);k+=len(ts)
print('held out',round(te/k,3))
old=[1,1,.4,2,.5,1/14,0]; print('old',round(err(old,D),3),'null all arrive',round(sum((d[1]-d[2])**2/d[1] for d in D)/len(D),3))
for d in sorted(D,key=lambda d:d[3]+d[4]+d[5]+d[6])[::max(1,len(D)//45)]:
    L=loss(p,d[1],*d[3:7]); print(d[0],'n',d[1],'arr',d[2],'pred',round(max(0,d[1]-L),1),'parts',d[3:7],'bends',d[7],'died',d[8])
