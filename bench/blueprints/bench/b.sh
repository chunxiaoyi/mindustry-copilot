#!/bin/bash
# 真 160.9 测试台。bench/serve 会排队：全机最多同时 5 个
unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8
run(){ exec java -Xmx1200m -XX:+UseSerialGC -Dsun.jnu.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp ${SERVER_JAR:-$HOME/bp/srv/server.jar}:$HOME/bp/bench/build bench.Main "$@"; }
if [ "$1" = bench ] || [ "$1" = serve ]; then
  mkdir -p /tmp/benchslots
  while true; do for i in 1 2 3 4 5; do exec 9>/tmp/benchslots/$i; if flock -n 9; then run "$@"; fi; done; sleep 0.3; done
else run "$@"; fi
