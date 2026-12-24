import sys,os,math
C={};S={}
for l in open('/tmp/num/out4.tsv'):
    if l.startswith('B\t'):
        _,n,s,c=l.split(); C[n]=float(c); S[n]=int(s)
FRONT=62; Y0,Y1=24,56
def layout(parts):
    """parts: [(block,count,args)]; interleave, pack in columns from the front backwards"""
    seq=[]
    tot=sum(p[1] for p in parts)
    pos=[]
    for b,n,a in parts:
        for i in range(n): pos.append(((i+0.5)/n,-S[b],b,a))
    pos.sort(key=lambda t:(t[0],t[1]))
    items=[(b,a) for _,_,b,a in pos]
    out=[]; x=FRONT; 
    # column by column, each column holds blocks of any size, width = widest; centred on y=40
    i=0; H=Y1-Y0
    while i<len(items):
        col=[];h=0;w=0
        while i<len(items) and h+S[items[i][0]]<=H:
            col.append(items[i]); h+=S[items[i][0]]; w=max(w,S[items[i][0]]); i+=1
        y=40-h//2
        for b,a in col:
            s=S[b]; llx=x-s+1; lly=y
            out.append(f"build {b} {llx+(s-1)//2} {lly+(s-1)//2} {a}".rstrip()); y+=s
        x-=w
    if x<33: raise SystemExit('too deep %d'%x)
    return out
def scn(name,parts,enemy,extra=''):
    wall='row titanium-wall-large 66 20 0 2 20'
    L=['include base-n.inc',wall]+layout(parts)+enemy
    os.makedirs('/tmp/cb/c',exist_ok=True)
    open(f'/tmp/cb/c/{name}.txt','w').write('\n'.join(L)+'\n')
def fill(budget,mains,fixed=()):
    """fixed parts first, then share the rest between mains by weight"""
    left=budget-sum(C[b]*n for b,n,a in fixed); r=list(fixed)
    tw=sum(w for _,w,_ in mains)
    for b,w,a in mains: r.append((b,max(1,round(left*w/tw/C[b])),a))
    return r
def cost(parts): return sum(C[b]*n for b,n,a in parts)
