import re,sys,collections
d=collections.defaultdict(dict)
vs=[]
for l in open(sys.argv[1]):
    m=re.search(r'map=(\S+).* seed=(\d+) (.*?) => (.*)',l)
    if not m: continue
    v=m[3]; k=(m[1].split('/')[-1][:-5],m[2])
    if v not in vs: vs.append(v)
    n=re.search(r'net (-?\d+) worth (\d+) spent (-?\d+).*cores (\d+)',m[4])
    d[k][v]=(int(n[1]),int(n[2]),int(n[3]),int(n[4]),'HIT' in m[4]) if n else None
order=["pct=0","k=need lead=0","k=need lead=4","k=need lead=-4","k=need solo=1","pct=100","k=need lead=-4 then=next","pct=0 then=next"]
vs=[v for v in order if v in vs]+[v for v in vs if v not in order]
print('%-24s'%'map',*['%15s'%v.replace('k=need ','N ').replace('lead=','L') for v in vs])
for k in sorted(d):
    print('%-24s'%(k[0]+' '+k[1]),*['%15s'%('-' if v not in d[k] else 'home' if d[k][v] is None else '%d%s c%d'%(d[k][v][0],'*' if d[k][v][4] else '',d[k][v][3])) for v in vs])
full=[k for k in d if all(d[k].get(v) for v in vs)]
print('%-24s'%('mean of %d'%len(full)),*['%15d'%(sum(d[k][v][0] for k in full)/max(1,len(full))) for v in vs])
print('%-24s'%'hits',*['%15d'%(sum(d[k][v][4] for k in full)) for v in vs])
print('%-24s'%'net>0',*['%15d'%(sum(d[k][v][0]>0 for k in full)) for v in vs])
