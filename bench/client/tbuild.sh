#!/bin/bash
# a test build for the game in dataW-main; stops when it doesn't compile
cd ${MC_WORK:-$HOME/mindustry}; out=$(TEST=1 bash mod/build.sh jars/Mindustry.jar 2>&1); echo "$out" | grep -A4 'error' && exit 1; ./ag.sh run ${1:-main} > /dev/null; echo built and running
