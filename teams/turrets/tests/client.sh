#!/bin/sh
# client.sh <mod.jar>：换上这份 mod 重开客户端并进服
p=$(pgrep -f 'jar Mindustry.jar'); [ -n "$p" ] && kill $p && sleep 2
cp "$1" ~/net/client/data/mods/claude-control.jar; cd ~/net/client; unset JAVA_TOOL_OPTIONS
DISPLAY=:77 nohup ./start.sh > game.log 2>&1 &
for i in $(seq 20); do sleep 2; ~/net/m.sh auto >/dev/null 2>&1 && break; done; ~/net/m.sh "join localhost aimtest" 2>&1 | tail -1
