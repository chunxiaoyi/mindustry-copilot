import re,sys
from collections import Counter
t=open(sys.argv[1],encoding='utf8',errors='replace').read().split('\n')
rows=[]; slow=Counter(); sm=Counter(); thrown=[]; failed=[]
cur=[]
for l in t:
    if l.startswith('   SLOW'):
        m=re.search(r'SLOW (\w+) ([\d.]+)ms.*in (.*?)( FIRST)?$',l); f=float(m.group(2)); w=m.group(1)+' '+re.sub(r':\d+','',m.group(3))
        slow[w]+=1; sm[w]=max(sm[w],f)
    elif 'THROWN' in l: thrown.append(l[:400])
    elif 'FAILED' in l: failed.append(l[:300])
    elif '\terrors ' in l:
        q=l.split('\t'); i=re.search(r'us (\d+)/(\d+)',q[3]); f=re.search(r'us (\d+)/(\d+)',q[4]); rows.append((max(int(i.group(2)),int(f.group(2))),q[0],q[1],q[2],int(i.group(1)),int(i.group(2)),int(f.group(1)),int(f.group(2)),q[5],q[7]))
rows.sort(reverse=True)
print(len(rows),'maps; exceptions',len(thrown),'failed',len(failed))
for x in thrown+failed: print(x)
print('worst tick, five slowest:'); 
for r in rows[:int(sys.argv[2]) if len(sys.argv)>2 else 8]: print(' ',r)
n=len(rows)
for k,name in ((4,'idle avg us per tick'),(6,'fire avg us per tick'),(5,'idle worst tick us'),(7,'fire worst tick us')):
    v=sorted(r[k] for r in rows); print(name,'median',v[n//2],'90%',v[n*9//10],'max',v[-1])
print('maps with a call over 8 ms:',sum(1 for r in rows if r[0]>8000),' calls over 8 ms:',sum(slow.values()))
for k,c in slow.most_common(14): print('  ',c,k,'max %.1f ms'%sm[k])
