import re,collections,statistics as st,sys
d=collections.defaultdict(lambda: collections.defaultdict(list)); odd=[]
for l in open(sys.argv[1],errors='replace'):
    if '=>' not in l:
        odd.append(l.strip()[:160]); continue
    m=re.search(r'map=(\S+) who=(\w+) seed=(\d+)',l); g=re.search(r'guns empty ([\d.]+)%',l); k=re.search(r'machines out ([\d.]+)%',l); it=re.search(r'min (\d+) items',l)
    d[m[1]][m[2]].append((float(g[1]) if g else None,float(k[1]) if k else None,int(it[1]) if it else None))
f=lambda v,i:[x[i] for x in v if x[i] is not None]
for m in d:
    print(f"{m[-36:]:36s}",end='')
    for w in ('none','hand','haul'):
        v=d[m][w]; a=f(v,0); b=f(v,1); c=f(v,2)
        print(f" {w}: guns {st.mean(a) if a else -1:5.1f} mach {st.mean(b) if b else -1:5.1f}"+(f" items {st.mean(c):4.0f}" if c else "")+" |",end='')
    print(' n',len(v))
for o in sorted(set(odd))[:12]: print(o)
