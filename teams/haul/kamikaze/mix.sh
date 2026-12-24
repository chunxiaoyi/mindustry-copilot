#!/bin/bash
# mix.sh out seeds n plan : all variants on all of mixmaps.txt
cd /tmp/work/haul; : > $1; unset JAVA_TOOL_OPTIONS
for s in $2; do for v in "pct=0" "k=need lead=0" "k=need lead=4" "k=need lead=-4" "k=need solo=1" "pct=100" "k=need lead=-4 then=next" "pct=0 then=next"; do for m in $(cat ${5:-mixmaps.txt}); do echo "raid=1 map=$m unit=zenith mode=mixed n=$3 plan=$4 warm=60 live=1 seed=$s $v"; done; done; done | xargs -P 4 -d '\n' -I{} sh -c 'timeout 150 java -Xmx2500m -cp /tmp/work/server.jar:b13 arena.Lab "{}" 2>&1 | grep "=>" | sed "s#/tmp/pool/##"' >> $1
echo done >> $1
