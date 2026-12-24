#!/bin/sh
cd /home/user/w/pool; timeout ${T:-100} java -Xmx3g -cp ${O:-out2}:../server.jar rig.Pool "$@" 2>&1 | grep -v Picked
