#!/bin/bash
# probe.sh [our own probes…]: Astra's probes and ours against the current source, offline, in one process
cd ${MC_WORK:-$HOME/mindustry}; J=$PWD/jars/server-release.jar; O=/tmp/probe-out; rm -rf $O; mkdir -p $O/home
javac -nowarn -proc:none -encoding UTF-8 -cp $J -d $O $(find probe/exam/src mod/src -name '*.java') probe/exam/probes/ReviewProbe.java probe/exam/probes/CargoProbe.java $(ls probe/own/*.java 2>/dev/null) 2>&1 | grep -A3 error
go(){ (cd $O; timeout 100 java -Duser.home=$O/home -Dfile.encoding=UTF-8 -cp $J:$O exam.Main scene=claudectl.$1 answer=exam.answers.Idle "${@:2}" 2>&1 | grep '^{"scene"\|Exception\|at claudectl' | head -20); }
[ $# -gt 0 ] && { for s in "$@"; do go $s; done; exit; }
go ReviewProbe; for b in 0 1; do for f in 0 1; do go CargoProbe flag=$f burn=$b; done; done
for s in $(ls probe/own/*.java 2>/dev/null | xargs -n1 basename | sed 's/.java//'); do go $s; done
