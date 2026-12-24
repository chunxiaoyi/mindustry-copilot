cd /home/user/w/mpmod; r="python3 run.py res/base.jsonl"
for s in 1 2 3 4 5 6; do
$r r1 on $s polys=4 waves=0 cap=120
$r r1 off $s polys=4 waves=0 cap=120
$r r2 on $s polys=0 waves=0 cap=120
[ $s = 6 ] || $r r2 off $s polys=0 waves=0 cap=120
done
