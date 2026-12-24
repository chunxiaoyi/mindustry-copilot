import sys,re,collections
rows=[]
for l in sys.stdin:
    if '=>' not in l:
        if l.strip(): print(l[:200].rstrip()); 
        continue
    a,b=l.split('=>',1); kv=dict(w.split('=',1) for w in a.split()); m=re.search(r'fire on the way (\d+) \| worth (\d+) hp (\d+) buildings (\d+)/(\d+) guns (\d+) target (\S+) left (\d+)/(\d+) t (\d+)s died at (\S+)',b)
    if not m: print(l[:200].rstrip()); continue
    kv.pop('raid'); mp=kv.pop('map'); rows.append((mp,kv,m.groups()))
for mp in sorted({r[0] for r in rows}):
    for _,kv,g in [r for r in rows if r[0]==mp]:
        print(f"{mp[-28:]:28s} {' '.join(k+'='+v for k,v in kv.items()):62s} fire {g[0]:>6s} worth {g[1]:>7s} hp {g[2]:>7s} blds {g[3]:>4s} guns {g[5]:>3s} target {g[6]:>5s} left {g[7]}/{g[8]} {g[9]}s d {g[10]}")
