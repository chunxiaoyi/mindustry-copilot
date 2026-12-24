cd /home/user/w/mpmod; r="python3 run.py res/fix2.jsonl"
#the second player commands the polys by hand while it burns, twice with rebuild, twice with move
for s in 1 2; do
$r r5c on $s polys=4 waves=0 cap=45 p1=58,44 p2=83,48 "do=0.2|lab|keep 67 66;4|probe2|cmd rebuild;30|lab|keep off"
$r r5d on $s polys=4 waves=0 cap=45 p1=58,44 p2=83,48 "do=0.2|lab|keep 67 66;4|probe2|cmd move;30|lab|keep off"
done
