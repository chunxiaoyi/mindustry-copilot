#!/bin/bash
# cmp.sh map secs seeds : none, hand, flares, flares and hand
cd /tmp/work/haul; for s in $3; do for w in ${W:-none hand haul haul+hand}; do echo "map=$1 who=$w seed=$s secs=$2 $X"; done; done | xargs -P 4 -I{} sh -c 'timeout 115 java -Xmx2000m -cp /tmp/work/server.jar:${B:-b9} arena.Lab "{}" 2>&1 | grep "=>"' | sed 's/map=\S*\///' | cut -c1-${C:-330} | sort -t= -k3
