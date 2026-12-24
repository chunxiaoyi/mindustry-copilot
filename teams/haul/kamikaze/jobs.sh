#!/bin/bash
# jobs.sh jobs out build : one line of arguments per run, four at a time
cd /tmp/work/haul; unset JAVA_TOOL_OPTIONS; : > $2
B=$3; export B; cat $1 | xargs -P ${P:-4} -d '\n' -I{} sh -c 'timeout 200 java -Xmx2500m -cp /tmp/work/server.jar:$B arena.Lab "{}" 2>&1 | grep "=>" | sed "s#/tmp/pool/##"' >> $2; echo done >> $2
