#!/bin/sh
# raids.sh "args" map… : each map in its own process, 4 at a time
A="$1"; shift
for m in "$@"; do echo "$m"; done | xargs -P 4 -I{} sh -c 'unset JAVA_TOOL_OPTIONS; timeout ${TL:-110} java -Xmx2500m -cp /tmp/work/server.jar:${B:-b3} arena.Lab "raid=1 map={} '"$A"'" 2>&1 | sed "s#/tmp/pool/##"'
