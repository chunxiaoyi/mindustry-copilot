#!/bin/sh
cd /home/user/w/pool; timeout 100 java $J -Xmx1500m -cp ${O:-out5}:../server.jar rig.Fight "$@" 2>&1 | grep -v Picked
