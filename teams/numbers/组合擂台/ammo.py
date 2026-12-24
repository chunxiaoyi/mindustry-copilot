import json,sys,glob,collections,statistics as st
tag=sys.argv[1]; ids=json.load(open(f'/tmp/cb/{tag}.json')); I={}
for l in open('/tmp/num/out4.tsv'):
    if l.startswith('I\t'): _,n,c=l.split(); I[n]=float(c)
R=collections.defaultdict(list)
for f in glob.glob(f'/tmp/cb/res/{tag}.*.jsonl'):
    for l in open(f):
        if l.startswith('{') and l.rstrip().endswith('}'):
            r=json.loads(l); v=ids[r['scn']]; R[v[0]].append(r)
rows=[]
for n,rs in R.items():
    cnt=st.mean(sum(r['ammo'].values()) for r in rs); val=st.mean(sum(I[k]*c for k,c in r['ammo'].items()) for r in rs); sec=st.mean(r['secs'] for r in rs); 
    kill=st.mean((r['spawnedHp']-r['leftHp']) for r in rs)
    rows.append((val,n,cnt,sec,kill/max(cnt,1)))
for v,n,c,s,k in sorted(rows): print(f'{n:<16} 弹药{c:7.0f}个 折价{v:7.0f} 用时{s:5.0f}秒 每个弹药打掉{k:6.0f}血')
