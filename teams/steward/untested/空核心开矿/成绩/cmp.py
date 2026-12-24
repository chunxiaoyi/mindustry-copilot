import sys,collections
base={}
for l in open('/tmp/grow/base.csv'):
    q=l.strip().split(',')
    if q[0]=='dumb': base[q[1]]=[float(x) for x in q[2:]]
rows=collections.OrderedDict()
for f in sys.argv[1:]:
    tot=[0]*4; n=0; g=[];print('==',f)
    for l in open(f):
        q=l.strip().split(','); m=q[1]; v=[float(x) for x in q[2:]]
        b=base.get(m)
        if not b or b[0]==0: print(m,v); continue
        r=[v[i]/b[i] for i in range(4)]
        for i in range(4): tot[i]+=r[i]
        n+=1; print(f"{m:22s} {int(v[0]):6d} {int(v[1]):6d} {int(v[2]):6d} {int(v[3]):6d} goal {int(v[4]):4d} full {int(v[5]):4d} edge {int(v[6]):2d} | x "+' '.join(f'{x:.2f}' for x in r)+f" | B goal {int(b[4])} full {int(b[5])} edge {int(b[6])}")
    if n: print('mean x',' '.join(f'{x/n:.3f}' for x in tot), 'n',n)
