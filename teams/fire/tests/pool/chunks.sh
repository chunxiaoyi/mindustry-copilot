#!/bin/sh
# all maps, twelve to a JVM, two JVMs at a time: O=classes sh chunks.sh do=crash ...
cd /home/user/w/pool
ls logs/chunks/*.txt | xargs -P 2 -I{} timeout ${T:-120} java -Xmx${M:-3g} -cp ${O:-out}:../server.jar rig.Pool maps=@{} "$@" 2>&1 | grep --line-buffered -v Picked
