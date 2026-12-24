#!/bin/sh
# maps.sh "args" map… : each map in its own process, 4 at a time
A="$1"; shift
for m in "$@"; do echo "$m"; done | xargs -P 4 -I{} sh -c 'unset JAVA_TOOL_OPTIONS; timeout 150 java -Xmx2500m -cp /tmp/work/server.jar:${B:-build} arena.Lab "map={} '"$A"'" 2>&1 | sed "s#/tmp/pool/##"'
