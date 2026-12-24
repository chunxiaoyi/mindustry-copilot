#!/bin/sh
# JAR=server.jar 停机.sh <装着 mod 全部 .java 的英文文件夹>：关掉、再开、别人改过、换图，处理器和货怎么样
unset JAVA_TOOL_OPTIONS; set -e; H=$(cd "$(dirname "$0")" && pwd); COOP=${COOP:-$H/../../../../请教/Astra第二轮/coop}; W=$(mktemp -d); mkdir $W/c $W/t $W/box
cp "$COOP"/test/Lab.java "$COOP"/test/Game.java "$COOP"/test/Cases.java "$COOP"/wire/*.java $H/HaltProbe.java $W/t; python3 $H/Lab.patch.py $W/t/Lab.java
J=${JAR:-/tmp/work/server.jar}
javac -proc:none -nowarn -encoding UTF-8 -cp $J -d $W/c $1/*.java $W/t/*.java 2>&1 | grep -A4 "error" | head -30
cd $W/box; java -Xmx1500m -Djava.io.tmpdir=$W/box -Duser.home=$W/box -Dfile.encoding=UTF-8 -cp $J:$W/c claudectl.Lab halt
