#!/bin/bash
# Astra's one-command check against the source in mod/: coop.sh [--only 1,17]
unset JAVA_TOOL_OPTIONS; cd ${MC_WORK:-$HOME/mindustry}
python3 ${MC_REPO:?path of this repository}/bench/coop17/check17.py jars/server-release.jar ${MC_WORK:-$HOME/mindustry}/mod/src/claudectl "$@" 2>&1
