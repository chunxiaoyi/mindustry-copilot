#!/bin/sh
# a second player
unset JAVA_TOOL_OPTIONS
MDT_DATA=/tmp/work/net/d MDT_JAR=/tmp/work/Mindustry.jar setsid nohup python3 /tmp/work/mod3/mdt --launch > /tmp/work/net/launch2.log 2>&1 &
sleep 14; cat /tmp/work/net/launch2.log
