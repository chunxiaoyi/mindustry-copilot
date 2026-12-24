import sys,glob,re,os
# table.py TAG[:mode][=name] ...   worst first by the last column's median, then worst
cols=[]
for a in sys.argv[1:]:
    t,_,m=a.partition(':'); cols.append((t,m))
data={}
for t,m in cols:
    for f in glob.glob('/home/user/w/pool/logs/%s/*.%s.txt'%(t,m)):
        n=os.path.basename(f)[:-len('.'+m+'.txt')]
        for l in open(f,encoding='utf8',errors='replace'):
            q=l.rstrip('\n').split('\t')
            if len(q)>8 and q[1]==m:
                g=re.search(r'median (\d+) worst (\d+)',q[6]); o=re.search(r'out (\d+) worst (\d+)',q[7])
                data.setdefault(n,{})[(t,m)]=(q[5][5:],int(g.group(1)),int(g.group(2)),int(o.group(1)),int(o.group(2)),q[2],q[3],q[4],q[9])
def key(n):
    r=data[n].get(cols[-1]); return (0,0) if r is None else (-r[1],-r[2])
print('map | size | buildings | '+' | '.join(t+' '+m+' lost med/worst, out med/worst' for t,m in cols))
tot={c:[0,0,0] for c in cols}
for n in sorted(data,key=key):
    d=data[n]; x=next(iter(d.values())); s=[]
    for c in cols:
        r=d.get(c)
        if r is None: s.append('-'); continue
        s.append('%d/%d %d/%d [%s]%s'%(r[1],r[2],r[3],r[4],r[0],'' if r[8]=='errors 0' else ' '+r[8])); tot[c][0]+=r[1]; tot[c][1]+=r[2]; tot[c][2]+=sum(map(int,r[0].split(',')))
    print(n+' | '+x[5]+' | '+x[6]+' | '+' | '.join(s))
print('sum of medians/worst/all: '+' | '.join('%d/%d/%d'%tuple(tot[c]) for c in cols))
