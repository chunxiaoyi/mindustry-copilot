#!/bin/sh
# run.sh [-p n] lines… : n processes side by side
unset JAVA_TOOL_OPTIONS; cd "$(dirname "$0")"; P=1; [ "$1" = -p ] && { P=$2; shift 2; }
i=0; while [ $i -lt $P ]; do java -Xmx1500m -cp ${SERVER_JAR:-/tmp/work/server.jar}:build arena.Lab -shard $i/$P "$@" & i=$((i+1)); done; wait
