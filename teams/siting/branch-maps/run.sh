#!/bin/sh
# run.sh <Class> args…  (more memory than the shared lab script)
cls=$1; shift
unset JAVA_TOOL_OPTIONS
export LC_ALL=C.UTF-8
exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Xmx3g $JOPT -cp /root/w/r2-maps/out:/root/w/server.jar:/root/w/Mindustry.jar claudectl.$cls "$@"
