#!/bin/bash
# ag.sh new <name> | build <name> | run <name> [data] | stop <name> [data] | c <name> [data] < commands
# a worker's own copy of the mod and its own game(s): w/<name>/mod, data folder dataW-<name>[-data]
R=${MC_WORK:-$HOME/mindustry}; n=$2; W=$R/w/$n; D=$R/dataW-$n${3:+-$3}
export DISPLAY=:77 LIBGL_ALWAYS_SOFTWARE=1 MDT_SCREEN=480x320 MDT_JAR=$R/jars/Mindustry.jar MDT_DATA=$D
case $1 in
new) mkdir -p $W; cp -r $R/mod $W/;;
build) bash $W/mod/build.sh $R/jars/Mindustry.jar 2>&1 | grep -v Picked | grep -A3 'error\|built' | head -60;;
stop) [ -f $D/pid ] && kill $(cat $D/pid) 2>/dev/null; rm -f $D/pid;;
run) $0 stop $n $3; sleep 1; mkdir -p $D/mods; cp $W/mod/claude-control.jar $D/mods/
  python3 $R/mdt --launch 2>&1 | grep -v Picked | tail -2
  for p in $(pgrep -f "java -jar $MDT_JAR"); do tr '\0' '\n' < /proc/$p/environ | grep -q "^MINDUSTRY_DATA_DIR=$D$" && echo $p > $D/pid; done
  echo "background blind" | python3 $R/mdt | head -1;;
c) timeout 550 python3 $R/mdt;;
esac
