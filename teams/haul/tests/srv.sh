#!/bin/sh
# srv.sh map : (re)starts the server only
unset JAVA_TOOL_OPTIONS; cd /tmp/work/net; pkill -f "server.jar config port 6767"; sleep 1; rm -rf s; mkdir -p s/config/mods/lab/scripts
echo '{"name":"lab","displayName":"lab","author":"t","version":"1","minGameVersion":"154","hidden":true}' > s/config/mods/lab/mod.json; cp ${2:-lab.js} s/config/mods/lab/scripts/main.js
cd s; mkfifo in; setsid nohup sh -c 'sleep 100000 > in' >/dev/null 2>&1 &
cd /tmp/work/net/s; sleep 0.3; setsid nohup java -Xmx1500m -jar /tmp/work/server.jar "config port 6767" < in > log 2>&1 &
sleep 6; echo "host ${1:-Fork} survival" > /tmp/work/net/s/in
