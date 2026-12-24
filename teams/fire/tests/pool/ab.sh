#!/bin/sh
# known scene without helpers, two sets of classes or options side by side: ab.sh "outA [-Dx=..]" "outB [-Dx=..]" args
cd /home/user/w/pool; A=$1; B=$2; shift 2
for s in "$A" "$B"; do echo "$s"; done | xargs -P 2 -d '\n' -I{} sh -c 'set -- $1 "$2"; o=$1; shift; j=""; while [ $# -gt 1 ]; do j="$j $1"; shift; done; r=$(timeout 110 java $j -Xmx1500m -cp $o:../server.jar rig.Fight $1 2>&1 | grep "lost median"); echo "$o$j :$r"' x {} "$*"
