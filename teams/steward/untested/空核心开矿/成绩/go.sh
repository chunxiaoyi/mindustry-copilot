#!/bin/sh
# go.sh tag policy build maps extra : 2 processes, results in /tmp/grow/tag.csv
cd /root/w/grow/rig; sed "s|^|sheet=/tmp/grow/$1.csv who=grow policy=$2 $5 map=|" ${4:-maps11.txt} > /tmp/grow/$1.txt; rm -f /tmp/grow/$1.csv
export LC_ALL=C.UTF-8; unset JAVA_TOOL_OPTIONS
for i in 0 1; do timeout 1500 java -Dfile.encoding=UTF-8 --add-opens java.base/java.lang=ALL-UNNAMED -Xmx1500m -XX:+UseSerialGC -cp ../server.jar:$3 claudectl.Race -shard $i/2 @/tmp/grow/$1.txt > /tmp/grow/$1.out.$i 2>&1 & done; wait
