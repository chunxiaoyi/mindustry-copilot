#!/usr/bin/env python3
"""跑对战出成绩：python3 -I 打.py 场景.txt… -v default,打法 -n 10 [-j 4] [-D 名=值] [--json 存哪]
每场都是真 160.9 的逻辑（server-release.jar 里的类），不开窗口，不等真实时间。"""
import fcntl,json,os,subprocess,sys,statistics as st,collections,unicodedata
HERE=os.path.dirname(os.path.abspath(__file__))
JAR=os.environ.get('SERVER_JAR',os.path.expanduser('~/w/server-release.jar'))
CP=os.pathsep.join([JAR]+os.environ.get('ARENA_CP',HERE+'/build').split(os.pathsep))
def run(args,jobs=4,quiet=False):
    lock=open('/tmp/arena.lock','w'); fcntl.flock(lock,fcntl.LOCK_EX) # 同一台机器一次只跑一批，抢 CPU 会让成绩不准
    env=dict(os.environ); env.pop('JAVA_TOOL_OPTIONS',None)
    ps=[subprocess.Popen(['java','-Xmx1800m','-XX:+UseSerialGC','-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Dfile.encoding=UTF-8','-cp',CP,'arena.Main',*args,'-shard',f'{i}/{jobs}'],stdout=subprocess.PIPE,stderr=None if not quiet else subprocess.DEVNULL,env=env) for i in range(jobs)]
    out=[]
    for p in ps:
        o,_=p.communicate(); 
        for l in o.decode().splitlines():
            if l.startswith('{'): out.append(json.loads(l))
        if p.returncode: print('有一个进程出错，退出码',p.returncode,file=sys.stderr)
    return out
# 指标：名字, 取值, 越小越好?
M=[('丢血%',lambda r:r['lostPct'],1),('丢炮',lambda r:r['turretsLost'],1),('漏网血',lambda r:r['leakedHp'],1),('核心没了',lambda r:0 if r['coredead'] is None else 1,1),
   ('清完秒',lambda r:r['clear'] if r['clear'] is not None else 999,1),('敌血×秒(千)',lambda r:r['enemyHpSec']/1000,1),('剩敌血',lambda r:r['leftHp'],1),('弹药',lambda r:sum(r['ammo'].values()),1),('撑到波',lambda r:r['wave'],0)]
def w(s): return sum(2 if unicodedata.east_asian_width(c) in 'WF' else 1 for c in s)
def pad(s,n): return s+' '*max(0,n-w(s))
def table(rs,metrics=None):
    by=collections.OrderedDict()
    for r in sorted(rs,key=lambda r:(r['scn'])): by.setdefault(r['scn'],collections.OrderedDict()).setdefault(r['var'],[]).append(r)
    for scn,vs in by.items():
        ms=[m for m in M if (metrics is None or m[0] in metrics) and any(m[1](r) for v in vs.values() for r in v)]
        names=list(vs); 
        if 'default' in names: names.remove('default'); names.insert(0,'default')
        base={r['seed']:r for r in vs[names[0]]}
        print(f'\n## {scn}（每种 {len(vs[names[0]])} 场，中位数/最差；括号里是同种子比第一行赢的场数）')
        L=max(w(n) for n in names)+2
        print(pad('',L)+''.join(pad(m[0],22) for m in ms))
        for n in names:
            row=''
            for nm,f,low in ms:
                x=[f(r) for r in vs[n]]; worst=max(x) if low else min(x)
                wins=sum(1 for r in vs[n] if r['seed'] in base and ((f(r)<f(base[r['seed']])) if low else (f(r)>f(base[r['seed']]))))
                row+=pad(f'{st.median(x):.4g}/{worst:.4g}'+('' if n==names[0] else f' ({wins})'),22)
            print(pad(n,L)+row)
P=lambda r: r['lostPct']
def matrix(rs):
    # 每格：丢血%中位数（比第一行同种子少丢多少%，赢几场）
    vs=list(collections.OrderedDict((r['var'],1) for r in rs)); vs.sort(key=lambda v:(v!='default',0)); scn=sorted({r['scn'] for r in rs})
    d={(r['scn'],r['var'],r['seed']):r for r in rs}; L=max(w(v) for v in vs)+2
    print(pad('丢血% 中位(比默认) 赢/场 核心没',L)); print(pad('',L)+''.join(pad(x,27) for x in scn)+'平均')
    for v in vs:
        row='';al=[]
        for sc in scn:
            seeds=[k[2] for k in d if k[0]==sc and k[1]==v]; x=[P(d[sc,v,q]) for q in seeds]
            b=[P(d[sc,vs[0],q]) for q in seeds if (sc,vs[0],q) in d]; dead=sum(1 for q in seeds if d[sc,v,q]['coredead'] is not None)
            rel=100*(st.mean(x)/st.mean(b)-1); al.append(rel); win=sum(1 for i,j in zip(x,b) if i<j)
            row+=pad(f'{st.median(x):.1f} ({rel:+.0f}%) {win}/{len(x)}'+(f' 没{dead}' if dead else ''),27)
        print(pad(v,L)+row+f'{st.mean(al):+.1f}%')
if __name__=='__main__':
    a=sys.argv[1:]; jobs=8; mx='--矩阵' in a or '-x' in a; a=[q for q in a if q not in('-x','--矩阵')]; js=None; met=None
    if '-j' in a: i=a.index('-j'); jobs=int(a[i+1]); del a[i:i+2]
    if '--json' in a: i=a.index('--json'); js=a[i+1]; del a[i:i+2]
    if '-m' in a: i=a.index('-m'); met=a[i+1].split(','); del a[i:i+2]
    rs=run(a,jobs); 
    if js: open(js,'a').write('\n'.join(json.dumps(r,ensure_ascii=False) for r in rs)+'\n')
    matrix(rs) if mx else table(rs,met)
