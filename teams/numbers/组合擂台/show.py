import json,sys,glob,statistics as st,collections
tag=sys.argv[1]; ids=json.load(open(f'/tmp/cb/{tag}.json')); R=collections.defaultdict(list)
for f in glob.glob(f'/tmp/cb/res/{tag}.*.jsonl'):
    for l in open(f):
        if l.startswith('{') and l.rstrip().endswith('}'):
            r=json.loads(l); R[r['scn']].append(r)
en=[]
for v in ids.values():
    if v[1] not in en: en.append(v[1])
key=sys.argv[2] if len(sys.argv)>2 else 'lostPct'
T=collections.OrderedDict()
for k,v in ids.items():
    if R[k]: T.setdefault(v[0],{'c':v[2],'a':v[3]})[v[1]]=st.mean(r[key] for r in R[k])
med={e:st.median([t[e] for t in T.values() if e in t]) for e in en if any(e in t for t in T.values())}
rows=[]
for n,t in T.items():
    rows.append((st.mean(t[e]/max(med[e],1e-9) for e in en if e in t),n,t))
print(key,'n=',sum(len(x) for x in R.values()),' | '.join(en),'占地','造价')
for s,n,t in sorted(rows,key=lambda q:q[0]): print(f'{s:5.2f} {n:<14}',' '.join(f"{t.get(e,-1):8.1f}" for e in en),t['a'],t['c'])
