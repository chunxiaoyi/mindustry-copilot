#!/usr/bin/env python3
"""从清单里抽测试图。例：
  python3 -I draw.py 3                       随便抽 3 张
  python3 -I draw.py 5 类型=攻基地 星球=塞普罗  按条件抽
  python3 -I draw.py 8 分层                   大小、水、地形尽量各不相同
  加 种子=123 可以重抽出同一批；不给种子就用当前时间，并打印出来。"""
import csv,os,random,sys,time
here=os.path.dirname(os.path.abspath(__file__))
rows=list(csv.DictReader(open(here+'/maps.tsv',encoding='utf8'),delimiter='\t',quoting=csv.QUOTE_NONE))
n=3; layered=False; seed=int(time.time()); cond={}
for a in sys.argv[1:]:
    if a.isdigit(): n=int(a)
    elif a=='分层': layered=True
    elif a.startswith('种子='): seed=int(a[3:])
    elif '=' in a:
        k,v=a.split('=',1)
        if k not in rows[0]: sys.exit('没有这一列：'+k+'，可用：'+' '.join(rows[0]))
        cond[k]=v.split(',')
    else: sys.exit(__doc__)
pool=[r for r in rows if all(r[k] in v for k,v in cond.items())]
rng=random.Random(seed); rng.shuffle(pool)
if layered:
    seen={}; 
    def key(r): return (r['类型'],r['大小'],r['水'],r['地形'])
    for r in pool: r['_k']=seen.get(key(r),0); seen[key(r)]=r['_k']+1
    pool.sort(key=lambda r:r['_k'])
print('种子=%d 符合条件 %d 张'%(seed,len(pool)))
for r in pool[:n]: print('\t'.join(r[k] for k in ('来源','文件','图名','宽','高','星球','类型','水','地形','敌核','敌炮')))
