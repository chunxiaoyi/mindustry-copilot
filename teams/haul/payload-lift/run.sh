#!/bin/sh
# ./run.sh "kind=carrier unit=mega d=150" ["kind=..." ...]   or   ./run.sh @cases/file.txt
unset JAVA_TOOL_OPTIONS
D="$(cd "$(dirname "$0")" && pwd)"
exec java -Xmx1500m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -Dmlog="$D/mlog" -cp ${SERVER_JAR:-/tmp/work/server.jar}:"$D/build" pay.Lab "$@"
