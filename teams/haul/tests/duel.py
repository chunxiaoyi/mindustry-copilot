import re,sys,collections
d=collections.OrderedDict(); W=['plain','fool','ours']
for f in sys.argv[1:]:
  for l in open(f,errors='replace'):
    m=re.search(r'map=(\S+)',l); w=re.search(r'who=(\w+)',l); s=re.search(r'seed=(\d+)',l)
    if not m or not w: print(l[:200]); continue
    k=(m[1].split('/')[-1][:-5][:22],s[1]); q=re.search(r'net (-?\d+) worth (\d+).*core (\S+)',l); e=d.setdefault(k,{})
    e[w[1]]=(int(q[1]),int(q[2]),q[3]) if q else l.split('=>')[1].strip()[:50]
    if w[1]=='ours': e['t']=re.sub(r'plan ms \d+ ','',l.split('=>')[1].split('|')[0])[:int(__import__('os').environ.get('T','150'))]
win=[0,0,0]
for k,e in sorted(d.items(),key=lambda z:str(z[0])):
    f=lambda v: f"{v[0]:7d}{'*' if v[2]=='DOWN' else ' '}" if isinstance(v,tuple) else f"{str(v)[:8]:8s}"
    print(f"{k[0]:22s} {k[1]} "+' '.join(f(e.get(w)) for w in W)+' '+e.get('t',''))
