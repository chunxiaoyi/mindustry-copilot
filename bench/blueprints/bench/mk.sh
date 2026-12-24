#!/bin/sh
unset JAVA_TOOL_OPTIONS
cd "$(dirname "$0")" && mkdir -p build && javac -nowarn -cp ${SERVER_JAR:-$HOME/bp/srv/server.jar} -d build $(find src -name '*.java')
