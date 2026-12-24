#!/bin/bash
# 把测试台和工具同步到共享文件夹
D=bench/blueprints; cd ~/bp
mkdir -p $D/bench/src/bench $D/tools $D/ver
cp bench/src/bench/*.java $D/bench/src/bench/; cp bench/mk.sh bench/b.sh bench/planets.tsv $D/bench/; cp tools/*.py tools/*.sh $D/tools/; cp ver/b.sh ver/diff.py $D/ver/
