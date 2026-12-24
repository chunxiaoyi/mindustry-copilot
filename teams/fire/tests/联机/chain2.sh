cd /home/user/w/mpmod; . ./env.sh
while kill -0 $1 2>/dev/null; do sleep 0.5; done
$m stop; cp run/server.jsonl logs/fix2-server.jsonl; cp run/client1.jsonl logs/fix2-client1.jsonl
bash start.sh
r="python3 run.py res/fix3.jsonl"
for s in 1 2; do $r dry on $s dry=1 polys=4 cap=90 setup_s=14 "setup=build unloader 70,47 set=spore-pod; line conveyor 70,48 70,61"; done
$r dry off 1 dry=1 polys=4 cap=90 setup_s=14 "setup=build unloader 70,47 set=spore-pod; line conveyor 70,48 70,61"
for s in 1 2 4 5 6; do
$r r7a on $s polys=4 waves=0 cap=60 track=ripple "do=0.8|mdt|build ripple 84,38 88,38 92,38 96,38"
[ $s = 5 -o $s = 6 ] || $r r7b on $s polys=0 waves=0 cap=60 track=ripple "do=0.8|probe|plan ripple 84 38 0 ripple 88 38 0"
done
#the list is emptied while the first turret is half built
for s in 1 2 4 5 6; do $r r7e on $s polys=4 waves=0 cap=60 "do=0.6|probe|clear"; done
sed 's/fix2/fix3/' batch6.sh > b6.sh; bash b6.sh
python3 guard.py res/fix3.jsonl r4 all 1-1 guard=180
