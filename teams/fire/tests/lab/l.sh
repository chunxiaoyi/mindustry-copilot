#!/bin/sh
# run lines of arguments from stdin, 2 at a time
cd /home/user/w/lab; xargs -P 2 -d '\n' -I{} sh -c 'timeout 100 java -Xmx1500m -cp out:../server.jar rig.${CLS:-Lab} {} 2>&1 | grep -v Picked'
