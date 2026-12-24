#!/bin/sh
# One exam: run.sh Scene [name=value…]. Examples: run.sh LastBelt v=0 seeds=5   run.sh WaveGlass lead=105 by=32 offer=kiln,8,17,0
# CHIEF_LOG=1 prints what the reasoner thought.
unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8; cd "$(dirname "$0")"; S=$1; shift
exec java -Xmx384m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -cp ../server.jar:$(readlink -f build) exam.Main scene=$(case $S in *.*) echo $S;; *) echo exam.scenes.$S;; esac) answer=${ANSWER:-exam.answers.Chief} "$@"
