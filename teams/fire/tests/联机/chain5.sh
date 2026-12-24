cd /home/user/w/mpmod; . ./env.sh
while pgrep -f chain4.sh >/dev/null; do sleep 0.5; done
$m stop; cp run/server.jsonl logs/fix4-server.jsonl; cp run/client1.jsonl logs/fix4-client1.jsonl
bash start.sh
r="python3 run.py res/fix5.jsonl"
for s in 1 2 3; do
$r r3y on $s polys=0 waves=2 near=1 cut=1 k=40 cap=90
$r r3y off $s polys=0 waves=2 near=1 cut=1 k=40 cap=90
done
for s in 1 2; do $r drya on $s dry=1 polys=4 cap=60 setup_s=14 "setup=cmd poly assist; build unloader 70,47 set=spore-pod; line conveyor 70,48 70,61"; done
for s in 1 2; do $r deny on $s polys=4 waves=0 cap=60 "do=0|lab|deny 59 66 3"; $m lab "deny 0 0 0"; done
for s in 1 2; do $r r1 on $s polys=4 waves=0 cap=60; done
$r r7a on 2 polys=4 waves=0 cap=60 track=ripple "do=0.8|mdt|build ripple 84,38 88,38 92,38 96,38"
