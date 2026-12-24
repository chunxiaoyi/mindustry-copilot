#!/bin/sh
# start a second/third game with its own data folder: inst.sh N
. ${MC_WORK:-$HOME/mindustry}/env.sh
export MDT_DATA=${MC_WORK:-$HOME/mindustry}/data$1 DISPLAY=:77 LIBGL_ALWAYS_SOFTWARE=1
mkdir -p $MDT_DATA/mods; cp ${MC_WORK:-$HOME/mindustry}/mod/claude-control.jar $MDT_DATA/mods/
[ -f $MDT_DATA/pid ] && kill $(cat $MDT_DATA/pid) 2>/dev/null; sleep 1
mdt --launch
for p in $(pgrep -f "java -jar $MDT_JAR"); do tr '\0' '\n' < /proc/$p/environ | grep -q "MINDUSTRY_DATA_DIR=$MDT_DATA$" && echo $p > $MDT_DATA/pid; done
