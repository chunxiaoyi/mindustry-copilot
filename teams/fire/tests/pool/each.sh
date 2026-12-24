#!/bin/sh
# one JVM per map: each.sh LISTFILE args...   (two at a time)
cd /home/user/w/pool; L=$1; shift
xargs -P 2 -d '\n' -I{} timeout ${T:-75} java -Xmx${M:-3g} -cp ${O:-out}:../server.jar rig.Pool maps={} "$@" < $L 2>&1 | grep --line-buffered -v Picked
