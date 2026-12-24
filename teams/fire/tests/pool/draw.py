# maps with a real base that can burn, drawn by a seed, layered by origin, water and size:  python3 draw.py SEED COUNT [names to leave out]
import re,random,sys,glob
from collections import Counter
rows={}
for f in glob.glob('/home/user/w/pool/logs/snap*.txt'):
    for l in open(f,encoding='utf8',errors='replace'):
        q=l.rstrip('\n').split('\t')
        if len(q)>7: rows[q[0]]=q
out=set(open(sys.argv[3]).read().split()) if len(sys.argv)>3 else set()
c=[]
for n,q in sorted(rows.items()):
    w,h=map(int,q[1].split('x')); b=int(q[4].split('->')[1]); water=float(q[5].split()[1][:-1]); hot=int(re.search(r'hot (\d+)',q[7]).group(1))
    if q[2]!='serpulo' or 'yes' not in q[6] or hot<10 or b<300 or n in out or n in('base','c-sector-serpulo-229'): continue
    c.append((n,w,h,b,water,hot,'c' if n.startswith('c-') else 'b','wet' if water>=3 else 'dry','L' if w*h>=170000 else 'S'))
r=random.Random(int(sys.argv[1])); r.shuffle(c)
seen=Counter(); k=[]
for x in c: k.append((seen[x[6:]],x)); seen[x[6:]]+=1
k.sort(key=lambda t:t[0])
for t in k[:int(sys.argv[2])]: print(t[1][0])
