#!/bin/bash
# ab.sh "dirs" "seeds" maps… : versions side by side
D=$1; S=$2; shift 2; unset JAVA_TOOL_OPTIONS
for m in "$@"; do for s in $S; do for d in $D; do echo "$d $s $m"; done; done; done | xargs -P 4 -L1 sh -c 'timeout 110 java -Xmx2000m -cp /tmp/work/server.jar:$0 arena.Lab "map=$2 who=haul seed=$1 plants=5 groups=4 units=6 off=30 secs=${SECS:-120}" 2>&1 | grep "=>" | sed "s#^#$0 #"' | python3 -I -c '
import sys,re,collections
d=collections.defaultdict(dict)
for l in sys.stdin:
    b=l.split()[0]; m=re.search(r"map=\S*/(\S+) .*seed=(\d+)",l); g=re.search(r"guns empty ([\d.]+)",l); k=re.search(r"machines out ([\d.]+)",l); i=re.search(r"min (\d+) items",l); w=re.search(r"wants (\d+)",l); u=re.search(r"uploads (\d+)",l)
    d[m[1][:22],m[2]][b]=(float(g[1]) if g else 0,float(k[1]) if k else 0,int(i[1]) if i else 0,int(w[1]) if w else 0,int(u[1]) if u else 0)
B=sorted({b for e in d.values() for b in e})
for k in sorted(d): print(k,*[f"{b}: g{d[k][b][0]:5.1f} m{d[k][b][1]:5.1f} i{d[k][b][2]} w{d[k][b][3]} u{d[k][b][4]} |" for b in B if b in d[k]])
c=[e for e in d.values() if len(e)==len(B)]
for b in B: print(b,"mean guns %.1f machines %.1f items %.0f"%tuple(sum(e[b][j] for e in c)/len(c) for j in range(3)))'
