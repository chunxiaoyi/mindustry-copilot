#!/bin/sh
# current mod sources (fin/mod) + the team's (fin/src) into a new folder
cd /home/user/w/fin; O=$1; mkdir -p $O
javac -nowarn -source 17 -target 17 -encoding UTF-8 -cp ../Mindustry.jar:../server.jar -d $O mod/*.java $(find src -name '*.java') 2>&1 | grep -v "^Note\|Picked\|Unsafe\|warning"
