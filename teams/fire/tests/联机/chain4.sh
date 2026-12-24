cd /home/user/w/mpmod; . ./env.sh
while kill -0 $1 2>/dev/null; do sleep 0.5; done
python3 abab.py res/abab.txt 5
python3 run.py res/fix4.jsonl drya on 1-2 dry=1 polys=4 cap=60 setup_s=14 "setup=cmd poly assist; build unloader 70,47 set=spore-pod; line conveyor 70,48 70,61"
