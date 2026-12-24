#!/bin/sh
unset JAVA_TOOL_OPTIONS; cd "$(dirname "$0")" && mkdir -p build && javac -nowarn -cp ${SERVER_JAR:-/tmp/work/server.jar} -d build $(find src -name '*.java') 2>&1 | grep -v "^Note"
