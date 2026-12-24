cd /home/user/w/mpmod; r="python3 run.py res/fix1.jsonl"
for s in 1 2 4 5 6; do
$r r5a on $s polys=4 waves=0 cap=90 p1=58,44 p2=83,48
$r r5b on $s polys=4 waves=0 cap=90 p2=125,30 polyat=122,30
done
