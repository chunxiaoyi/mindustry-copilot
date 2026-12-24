cd /home/user/w/mpmod; . ./env.sh
while pgrep -f chain5.sh >/dev/null; do sleep 0.5; done
$m stop; cp run/server.jsonl logs/fix5-server.jsonl; cp run/client1.jsonl logs/fix5-client1.jsonl
bash start.sh
r="python3 run.py res/fix6.jsonl"
for s in 1 2; do $r deny on $s polys=4 waves=0 cap=60 "do=0|lab|deny 59 66 3"; $m lab "deny 0 0 0"; $r r7e on $s polys=4 waves=0 cap=60 "do=0.6|probe|clear"; done
for s in 1 2 4; do $r r7a on $s polys=4 waves=0 cap=60 track=ripple "do=0.8|mdt|build ripple 84,38 88,38 92,38 96,38"; $r r1 on $s polys=4 waves=0 cap=60; done
