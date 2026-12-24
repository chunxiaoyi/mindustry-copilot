#!/bin/sh
# mod classes (working copy) + mine + the rig; go.sh [folder for the classes]
cd /home/user/w/pool; O=${1:-out}; mkdir -p $O
javac -nowarn -source 17 -target 17 -encoding UTF-8 -cp ../Mindustry.jar:../server.jar -d $O ../mod/src/claudectl/*.java $(find src -name '*.java') 2>&1 | grep -v "^Note\|Picked\|Unsafe\|warning\|\^\|^ " || true
