#!/bin/sh
# pauses the running batch of this folder while a short command runs, so that never more than two JVMs work
cd /home/user/w/pool; P=$(pgrep -f "java .*rig.Pool" | xargs); [ -n "$P" ] && kill -STOP $P 2>/dev/null
"$@"
[ -n "$P" ] && kill -CONT $P 2>/dev/null
true
