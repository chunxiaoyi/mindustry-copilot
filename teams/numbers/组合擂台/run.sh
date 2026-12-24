#!/bin/bash
# run.sh tag seeds pattern
unset JAVA_TOOL_OPTIONS; cd /tmp/cb; mkdir -p res
for i in 0 1 2 3; do
java -Xmx1800m -XX:+UseSerialGC -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp /tmp/arena/server.jar:build arena.Main $(ls c/$3) -v default -n $2 -shard $i/4 > res/$1.$i.jsonl 2> res/$1.$i.err &
done; wait; echo done > res/$1.done
