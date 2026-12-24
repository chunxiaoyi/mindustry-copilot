import sys,re,collections,statistics as st
d=collections.defaultdict(list)
for l in sys.stdin:
    if '=>' not in l: 
        if l.strip(): print(l[:300].rstrip())
        continue
    a,b=l.split('=>',1); k=' '.join(w for w in a.split() if not w.startswith('seed='))
    g=re.search(r'guns empty ([\d.]+)%',b); m=re.search(r'machines out ([\d.]+)%',b); it=re.search(r'min (\d+) items in (\d+) drops, back (\d+)',b)
    ph=re.search(r'fly ([\d/]+)%',b)
    d[k].append((float(g.group(1)) if g else 0,float(m.group(1)) if m else 0,int(it.group(1)) if it else 0,int(it.group(2)) if it else 0,int(it.group(3)) if it else 0,int(ph.group(1).split('/')[0]) if ph else 0))
for k,v in sorted(d.items()):
    z=list(zip(*v)); print(f"{k:70s} n={len(v)} guns {st.mean(z[0]):5.1f} (worst {max(z[0]):5.1f}) mach {st.mean(z[1]):5.1f} (worst {max(z[1]):5.1f}) items/min {st.mean(z[2]):5.0f} drops {st.mean(z[3]):4.0f} back {st.mean(z[4]):4.0f} free {st.mean(z[5]):3.0f}%")
