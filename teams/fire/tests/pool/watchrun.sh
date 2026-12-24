#!/bin/sh
# three quiet minutes with the watch, results in logs/TAG, the state afterwards in snap/*.watch.msav:  O=classes sh watchrun.sh TAG LIST args
cd /home/user/w/pool; G=$1; L=$2; shift 2; mkdir -p logs/$G
while read m; do echo "timeout ${T:-250} java $J -Xmx${M:-3g} -cp ${O:-out}:../server.jar rig.Pool do=watch maps=$m $* > logs/$G/$m.txt 2>&1"; done < $L | xargs -P ${P:-2} -d '\n' -I{} sh -c "{}"
