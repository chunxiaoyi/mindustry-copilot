#!/bin/sh
# the harness of today with the algorithms as they came: classes in outb
O=${1:-outb}; cd /home/user/w/pool; mkdir -p $O tmp/base/claudectl tmp/base/rig
cp src/rig/*.java tmp/base/rig/; cp base/claudectl.orig/*.java tmp/base/claudectl/; cp src/claudectl/Peek.java tmp/base/claudectl/
javac -nowarn -source 17 -target 17 -encoding UTF-8 -cp ../Mindustry.jar:../server.jar -d $O ../mod/src/claudectl/*.java $(find tmp/base -name '*.java') 2>&1 | grep -v "^Note\|Picked\|Unsafe\|warning\|\^\|^ " || true
