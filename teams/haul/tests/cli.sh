#!/bin/sh
# (re)starts the client with the current jar
unset JAVA_TOOL_OPTIONS; pkill -f "Mindustry.jar" ; sleep 1; cp /tmp/work/mod/claude-control.jar /tmp/work/net/c/mods/
MDT_DATA=/tmp/work/net/c MDT_JAR=/tmp/work/Mindustry.jar setsid nohup python3 /tmp/work/mod/mdt --launch > /tmp/work/net/launch.log 2>&1 &
sleep 14; cat /tmp/work/net/launch.log
