#!/bin/sh
# b.sh dir : compile into dir, fail loudly
unset JAVA_TOOL_OPTIONS; cd /tmp/work/haul; mkdir -p $1
javac -nowarn -cp /tmp/work/server.jar -d $1 $(find src -name '*.java') > /tmp/b.log 2>&1 || { grep -A6 "error:" /tmp/b.log | cut -c1-240 | head -30; exit 1; }
