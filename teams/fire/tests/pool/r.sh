#!/bin/sh
# run lines of arguments from stdin, 2 at a time
cd /home/user/w/pool; xargs -P 2 -d '\n' -I{} sh -c 'set -- {}; OPT="$OPT"; timeout 100 java $J -Xmx1500m $OPT -cp ${O:-out}:../server.jar ${CLS:-rig.Fight} {} 2>&1 | grep -v Picked'
