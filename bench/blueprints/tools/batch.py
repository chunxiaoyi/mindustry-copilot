"""python3 -I batch.py 名单.txt 结果.jsonl [进程数] [选项 k=v ...]  名单每行：文件[\t选项…]；断点续跑；单张超时用 limit=秒"""
import sys,subprocess,json,os,threading,queue,time
lst,out=sys.argv[1],sys.argv[2]; n=int(sys.argv[3]) if len(sys.argv)>3 else 4; opts=sys.argv[4:]
B=os.environ.get("BENCH","/root/bp/bench/b.sh")
done=set()
if os.path.exists(out):
    for l in open(out):
        try: done.add(json.loads(l)["file"])
        except Exception: pass
q=queue.Queue()
for l in open(lst):
    l=l.rstrip("\n")
    if l and l.split("\t")[0] not in done: q.put(l.split("\t"))
tot=q.qsize(); lock=threading.Lock(); c=[0]; t0=time.time()
def work():
    p=None
    while True:
        try: j=q.get_nowait()
        except queue.Empty: break
        if p is None or p.poll() is not None: p=subprocess.Popen([B,"serve"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,encoding="utf8")
        s=None
        try:
            p.stdin.write("\t".join(opts+j[1:]+[j[0]])+"\n"); p.stdin.flush()
            while True:
                s=p.stdout.readline()
                if not s or s.startswith("{"): break
        except Exception as e: s=""
        if not s: s=json.dumps({"file":j[0],"error":"worker died"}); p=None
        with lock:
            open(out,"a").write(s.strip()+"\n"); c[0]+=1
            if c[0]%50==0: print(c[0],"/",tot,round(time.time()-t0),"s",flush=True)
    if p: p.stdin.close(); p.wait()
ts=[threading.Thread(target=work) for _ in range(n)]
[t.start() for t in ts]; [t.join() for t in ts]; print("done",c[0],round(time.time()-t0),flush=True)
