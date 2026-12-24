cd /home/user/w/mpmod; r="python3 run.py res/fix2.jsonl"
for s in 1 2 4 5 6; do
#a person's own order in the middle of the fire, by the CLI (r7a) or with the mouse (r7b); their unit dies (r7c); their list is emptied (r7d)
$r r7a on $s polys=4 waves=0 cap=60 track=ripple "do=0.8|mdt|build ripple 84,38 88,38 92,38 96,38"
[ $s -le 4 ] && $r r7b on $s polys=0 waves=0 cap=60 track=ripple "do=0.8|probe|plan ripple 84 38 0 ripple 88 38 0"
[ $s -le 4 ] && $r r7c on $s polys=4 waves=0 cap=60 "do=1.0|lab|die probe1"
[ $s -le 4 ] && $r r7d on $s polys=4 waves=0 cap=60 "do=1.0|probe|clear"
done
