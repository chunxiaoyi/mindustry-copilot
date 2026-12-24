#!/bin/sh
# (re)start the test server: srv.sh "<commands...>"
cd ${MC_WORK:-$HOME/mindustry}/server
[ -f pid ] && kill $(cat pid) 2>/dev/null; sleep 1
rm -f in; mkfifo in
(sleep 100000 > in &) 
java -jar ../jars/server-release.jar < in > server.log 2>&1 &
echo $! > pid
sleep 6
