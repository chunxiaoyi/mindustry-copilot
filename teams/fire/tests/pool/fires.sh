#!/bin/sh
# fires on a list of maps: O=classes sh fires.sh TAG LIST "mode=ours ..." ["mode=none ..."]   one JVM per map and mode, two at a time; results in logs/TAG/
cd /home/user/w/pool; G=$1; L=$2; shift 2; mkdir -p logs/$G
for a in "$@"; do k=$(echo "$a" | sed 's/mode=\([a-z]*\).*/\1/'); while read m; do echo "timeout ${T:-250} java $J -Xmx${M:-3g} -cp ${O:-out}:../server.jar rig.Pool do=${DO:-fire} maps=$m $a > logs/$G/$m.$k.txt 2>&1"; done < $L; done | xargs -P ${P:-2} -d '\n' -I{} sh -c "{}"
