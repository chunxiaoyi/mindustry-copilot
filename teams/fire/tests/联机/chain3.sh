cd /home/user/w/mpmod; . ./env.sh
while kill -0 $1 2>/dev/null; do sleep 0.5; done
r="python3 run.py res/fix4.jsonl"
for s in 1 2 3 4 5; do
$r r1 on $s polys=4 waves=0 cap=120
$r r2 on $s polys=0 waves=0 cap=120
$r r3 on $s polys=4 waves=2 near=1 cut=1 cap=90
#the line stays cut (nobody but our unit builds) and more than the tanks can put out burns
$r r3x on $s polys=0 waves=2 near=1 cut=1 k=12 cap=90
$r r3x off $s polys=0 waves=2 near=1 cut=1 k=12 cap=90
done
for s in 1 2 3 4 5; do python3 guard.py res/fix4.jsonl r4 off $s-$s skip2=1; done
python3 guard.py res/fix4.jsonl r4 all 2-5 guard=090
python3 idle.py res/idle.txt blind all 300
python3 idle.py res/idle.txt blind off 120
