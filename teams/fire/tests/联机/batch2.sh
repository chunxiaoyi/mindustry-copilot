cd /home/user/w/mpmod; r="python3 run.py res/base.jsonl"
for s in 1 2 4 5 6; do
$r r3 on $s polys=4 waves=2 near=1 cut=1 cap=90
$r r3 off $s polys=4 waves=2 near=1 cut=1 cap=90
done
