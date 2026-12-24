#!/bin/sh
# srv2.sh file.msav lab.js : server on a map file, attack rules
unset JAVA_TOOL_OPTIONS; cd /tmp/work/net; pkill -f "server.jar config port 6767"; sleep 1; rm -rf s; mkdir -p s/config/mods/lab/scripts s/config/maps
echo '{"name":"lab","displayName":"lab","author":"t","version":"1","minGameVersion":"154","hidden":true}' > s/config/mods/lab/mod.json; cp $2 s/config/mods/lab/scripts/main.js; cp "$1" s/config/maps/raidmap.msav
cd s; mkfifo in; setsid nohup sh -c 'sleep 100000 > in' >/dev/null 2>&1 &
cd /tmp/work/net/s; sleep 0.3; setsid nohup java -Xmx1500m -jar /tmp/work/server.jar "config port 6767" < in > log 2>&1 &
sleep 7; echo "maps all" > /tmp/work/net/s/in; sleep 1; tail -8 /tmp/work/net/s/log
