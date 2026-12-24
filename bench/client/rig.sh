#!/bin/bash
# the steward team's own examples against our merged source, headless: rig.sh <map file>…
cd ${MC_WORK:-$HOME/mindustry}; J=$PWD/jars/server-release.jar; O=/tmp/rig-out; rm -rf $O; mkdir -p $O; T=${MC_REPO:?path of this repository}/teams/steward/tests; mkdir -p probe/steward; cp $T/*.java probe/steward/
javac -nowarn -proc:none -encoding UTF-8 -cp $J -d $O mod/src/claudectl/*.java probe/steward/*.java 2>&1 | grep -A3 error
for m in "$@"; do (cd $O; timeout 200 java -Dfile.encoding=UTF-8 -cp $J:$O claudectl.T2 map=$m 2>&1 | grep -v "Picked up"); done
