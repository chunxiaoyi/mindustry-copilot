"""挑出要在当年版本里对照的，按版本各跑一批：python3 -I old.py 进程数"""
import sys,subprocess,os; sys.path.insert(0,"/root/bp/tools"); from check import *
M=meta(); N=load(R+"res/qq.jsonl"); done=load(R+"res/qq_old.jsonl"); opts={l.split("\t")[0]:l.rstrip("\n").split("\t")[1:] for l in open(R+"runQ.txt")}
g=collections.defaultdict(list); BL={v:{l.split('\t')[0] for l in open(R+f'ver/{v}.tsv')} for v in('v139','v141','v145','v146','v149')}
for k,d in N.items():
    if k in done or "error" in d: continue
    x=info(M[k]); m=d.get("main") or ""; ref=claim(x,m) or theory(d["blocks"],m); v=d.get("main_per_min") or 0
    bad=any(b<0.9 for a,b in (d.get("tests")or{}).items() if a=="after_10min")
    if ref and v>=0.9*ref and not bad: continue
    if {r["分页"] for r in M[k]}&{"防御","逻辑-单位控制","逻辑-小游戏","逻辑-建筑控制","世界处理器","特殊蓝图页"}: continue
    J=jar(ver(x)); O=['v139','v141','v145','v146','v149']; J=next((j for j in O[O.index(J):] if set(d['blocks'])<=BL[j]),'v149')
    g[J].append("\t".join([f"qq/{k}.msch"]+opts.get(f"qq/{k}.msch",[])))
print({a:len(b) for a,b in g.items()})
for v,l in g.items():
    open(R+f"runO_{v}.txt","w").write("\n".join(l)+"\n")
    subprocess.run(["python3","-I",R+"tools/batch.py",R+f"runO_{v}.txt",R+"res/qq_old.jsonl",sys.argv[1],"limit=80"],env={**os.environ,"BENCH":R+"ver/b.sh","BV":v})
