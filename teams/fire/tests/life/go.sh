#!/bin/sh
# mod classes (working copy) + mine + the rig
set -e
cd /home/user/w/life; rm -rf out; mkdir -p out
javac -nowarn -source 17 -target 17 -encoding UTF-8 -cp ../Mindustry.jar:../server.jar -d out ../mod/src/claudectl/*.java $(find src -name '*.java') 2>&1 | grep -v "^Note\|Picked\|Unsafe\|warning\|\^\|^ " || true
