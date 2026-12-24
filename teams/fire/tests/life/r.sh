#!/bin/sh
# run lines of arguments from stdin, 4 at a time
cd /home/user/w/life; xargs -P 4 -d '\n' -I{} sh -c 'timeout 100 java -Xmx1500m -cp out:../server.jar rig.Main {} 2>&1 | grep -v Picked'
