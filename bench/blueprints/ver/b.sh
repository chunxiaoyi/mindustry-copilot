#!/bin/bash
# 用法：BV=v145 ver/b.sh bench … ：同一套测试台跑在旧版游戏里
unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8
exec java -Dbench.old=1 -Xmx1200m -XX:+UseSerialGC -Dsun.jnu.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp $HOME/bp/ver/$BV.jar:$HOME/bp/ver/bb_$BV bench.Main "$@"
