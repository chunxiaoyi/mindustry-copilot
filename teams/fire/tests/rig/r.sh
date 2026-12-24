#!/bin/sh
# run lines of arguments from stdin, 4 at a time
cd /home/user/w/rig; xargs -P 4 -d '\n' -I{} sh -c 'set -- {}; OPT="$OPT"; timeout 100 java -Xmx1500m $OPT -cp out:../server.jar ${CLS:-rig.Fight} {} 2>&1 | grep -v Picked'
