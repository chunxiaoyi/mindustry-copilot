#!/bin/sh
# run.sh Class [-p n] lines…
unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8; cd "$(dirname "$0")"; C=$1; shift; P=1; [ "$1" = -p ] && { P=$2; shift 2; }
i=0; while [ $i -lt $P ]; do java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 --add-opens java.base/java.lang=ALL-UNNAMED -Xmx1500m -XX:+UseSerialGC -cp ../server.jar:build claudectl.$C -shard $i/$P "$@" & i=$((i+1)); done; wait
