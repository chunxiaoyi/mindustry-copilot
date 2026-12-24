cd /home/user/w/mpmod; r="python3 run.py res/fix2.jsonl"; . ./env.sh
#a bad line: a tenth of the snapshots lost, the others up to 150 ms late
$m probe "bad 0.1 150"
for s in 1 2 4 5 6; do $r r8 on $s polys=4 waves=0 cap=60; done
$m probe "bad 0 0"
