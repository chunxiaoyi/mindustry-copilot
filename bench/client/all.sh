#!/bin/bash
# every check we have, side by side: two games alone, two clients on the local server, the headless ones
cd ${MC_WORK:-$HOME/mindustry}; O=/tmp/all; rm -rf $O; mkdir -p $O; . ./cl.sh
TEST=1 bash mod/build.sh jars/Mindustry.jar 2>&1 | grep -A3 error && exit 1
(./ag.sh run main > /dev/null & ./ag.sh run main b > /dev/null & ./inst.sh 2 > /dev/null 2>&1 & ./inst.sh 3 > /dev/null 2>&1 & wait)
v(){ d=$1; n=$2; shift 2; MDT_DATA=$PWD/$d timeout 280 python3 mod/tests/verify.py "$@" > $O/verify$n.txt 2>&1; }
(timeout 200 python3 mod/tests/guard.py dataW-main > $O/guard.txt 2>&1; v dataW-main 1 look time build belts mix) &
(v dataW-main-b 2 watch plan mining self power units losses saves modes; v dataW-main-b 3 campaign see queue safety auto) &
(timeout 100 python3 mod/tests/friend.py data2 data3 127.0.0.1:6567 server/in > $O/friend.txt 2>&1; timeout 100 python3 mod/tests/listen.py data2 data3 > $O/listen.txt 2>&1; timeout 200 python3 mod/tests/talk.py data2 data3 127.0.0.1:6567 server/in > $O/talk.txt 2>&1) &
(./coop.sh > $O/coop.txt; ./probe.sh > $O/probe.txt 2>&1; ./rig.sh $PWD/pool/maps/default/fork.msav > $O/rig.txt 2>&1) &
wait
for f in $O/*.txt; do echo "$(basename $f .txt): $(grep -c '^ok\|"pass":true\| 过 ' $f) ok, $(grep -c '^FAIL\|"pass":false\|没过 \|没测 ' $f) not"; done; tail -1 $O/rig.txt $O/friend.txt 2>/dev/null | cat
grep -A12 '^FAIL\|Traceback' $O/verify*.txt $O/guard.txt $O/friend.txt $O/listen.txt $O/talk.txt | cut -c1-220 | head -${1:-60}
