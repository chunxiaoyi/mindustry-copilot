#!/bin/bash
# 停批跑 → 换新测试台 → 丢掉没到 95% 的结果 → 接着跑
cd ~/bp; pkill -f "tools/batch.py runQ.txt"; sleep 0.5; pkill -f "bench2/build"; rm -rf bench2; cp -r bench bench2; sed -i 's#/bench/build#/bench2/build#' bench2/b.sh
python3 -I tools/show.py 0.93 | grep -o "^A[0-9]*" > /tmp/low2.txt; cat /tmp/low1.txt /tmp/low2.txt | sort -u | grep -vxFf /tmp/skip.txt > /tmp/low.txt
python3 - <<'P'
import json; low={x.strip() for x in open("/tmp/low.txt")}; L=open("/root/bp/res/qq.jsonl").read().splitlines()
k=[l for l in L if json.loads(l)["file"][3:7] not in low and "error" not in json.loads(l)]; open("/root/bp/res/qq.jsonl","w").write("\n".join(k)+"\n"); print(len(L),"->",len(k))
P
python3 - <<P2
low={x.strip() for x in open("/tmp/low.txt")}; L=open("/root/bp/runQ.txt").read().splitlines(); f=lambda l:l.split("\t")[0][3:7] in low; open("/root/bp/runQ.txt","w").write("\n".join([l for l in L if not f(l)]+[l for l in L if f(l)])+"\n")
P2
BENCH=/root/bp/bench2/b.sh nohup python3 -I tools/batch.py ${1:-runQ.txt} res/qq.jsonl 4 limit=80 > res/qq.log 2>&1 &
