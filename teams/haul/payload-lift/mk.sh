#!/bin/sh
# compile; needs the real server jar (SERVER_JAR or /tmp/work/server.jar)
unset JAVA_TOOL_OPTIONS
cd "$(dirname "$0")" && mkdir -p build && javac -nowarn -cp ${SERVER_JAR:-/tmp/work/server.jar} -d build $(find src -name '*.java')
