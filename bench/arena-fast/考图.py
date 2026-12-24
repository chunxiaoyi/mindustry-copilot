#!/usr/bin/env python3
"""到真地图上考：python3 -I 考图.py [-n 种子数] [-s 起始种子] [--maps 清单文件] [--mix 炮阵] 打法 打法…
先用默认打法给每张图找一个刚好吃力的波次，再同种子对打。图和出兵都照图自己的规则，炮阵按种子随机摆在敌人来的方向。"""
import sys,os,json,statistics as st,collections,importlib.util
HERE=os.path.dirname(os.path.abspath(__file__)); sp=importlib.util.spec_from_file_location('da',HERE+'/打.py'); da=importlib.util.module_from_spec(sp); sp.loader.exec_module(da)
a=sys.argv[1:]; n=6; s0=1; lst=HERE+'/图.lst'; mix='cyclone*4,salvo*4,spectre*1,ripple*2,scatter*2,lancer*3'; extra=''; js=None
def opt(k,d):
    if k in a: i=a.index(k); v=a[i+1]; del a[i:i+2]; return v
    return d
n=int(opt('-n',n)); s0=int(opt('-s',s0)); lst=opt('--maps',lst); mix=opt('--mix',mix); extra=opt('--extra',''); js=opt('--json',None); fix=opt('--cal',None); every=opt('--every','25')
maps=[l.split('\t') for l in open(lst,encoding='utf8').read().splitlines() if l.strip()]  # 名字 \t 路径
os.makedirs('/tmp/kt',exist_ok=True); scn={}
path=dict(maps)
# 难度从轻到重：（从第几波打起，炮阵放大几倍）。图和图差得远，攻基地的图第 10 波就能推平一切
LV=[(2,3),(5,3),(2,1),(10,3),(5,1),(20,3),(10,1),(20,1),(40,1),(70,1)]
def write(nm,f,k):
    mx=','.join(f"{q.split('*')[0]}*{int(q.split('*')[1])*k}" for q in mix.split(','))
    scn[nm]=f'/tmp/kt/{nm}.txt'; open(scn[nm],'w').write(f'map {path[nm]}\nauto dist=15 mix={mx} plant=3 {extra}\nmapwaves from={f} count=4 every={every}\nlimit 160\n')
if fix and os.path.exists(fix): cal={k:tuple(v) for k,v in json.load(open(fix)).items()}
else:
    lo={nm:0 for nm in path}; hi={nm:len(LV)-1 for nm in path}; at={nm:6 for nm in path}; seen={nm:{} for nm in path}
    for _ in range(4):
        todo=[nm for nm in path if lo[nm]<=hi[nm] and not any(20<=v<=45 for v in seen[nm].values())]
        if not todo: break
        for nm in todo: write(nm,*LV[at[nm]])
        rs=da.run([*[scn[m] for m in todo],'-v','default','-n','1','-s','101'],quiet=False)
        for nm in todo:
            x=[r['lostPct'] for r in rs if r['scn']==nm]
            if not x: hi[nm]=-1; continue
            v=st.mean(x); seen[nm][at[nm]]=v
            if v>30: hi[nm]=at[nm]-1
            else: lo[nm]=at[nm]+1
            at[nm]=(lo[nm]+hi[nm])//2
    cal={}
    for nm in path:
        if seen[nm]: i=min(seen[nm],key=lambda i:abs(seen[nm][i]-30)); cal[nm]=(*LV[i],seen[nm][i])
    if fix: json.dump(cal,open(fix,'w'),ensure_ascii=False)
for nm,(f,k,m) in cal.items(): print(f'  {nm}: 从第 {f} 波打起，炮阵 {k} 倍，默认约丢 {m:.0f}%')
use=[nm for nm,(f,k,m) in cal.items() if 3<=m<=90]; print('太轻或太重、不算的：',[nm for nm in cal if nm not in use] or '无','；没跑起来的：',[nm for nm in path if nm not in cal] or '无',flush=True)
for nm in use: write(nm,*cal[nm][:2])
rs=da.run([*[scn[m] for m in use],'-v',','.join(['default',*a]),'-n',str(n),'-s',str(s0)])
if js: open(js,'a').write('\n'.join(json.dumps(r,ensure_ascii=False) for r in rs)+'\n')
d={(r['scn'],r['var'],r['seed']):r['lostPct'] for r in rs}
for v in a:
    rows=[]
    for m in use:
        q=[k for k in range(s0,s0+n) if (m,'default',k) in d and (m,v,k) in d]
        if not q: continue
        b=[d[m,'default',k] for k in q]; x=[d[m,v,k] for k in q]
        rows.append((100*(st.mean(x)/max(0.01,st.mean(b))-1),m,st.median(b),max(b),st.median(x),max(x),sum(i<j for i,j in zip(x,b)),len(q)))
    rows.sort(reverse=True); print(f'\n## {v}（最差的在最前；中位/最差 丢血%）')
    for r in rows: print(f'{r[0]:+6.1f}%  {da.pad(r[1],30)} 默认 {r[2]:.1f}/{r[3]:.1f}  →  {r[4]:.1f}/{r[5]:.1f}   赢 {r[6]}/{r[7]}')
    print(f'平均 {st.mean(r[0] for r in rows):+.1f}%，{sum(r[0]<0 for r in rows)}/{len(rows)} 张图更好')
