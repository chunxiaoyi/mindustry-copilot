#!/bin/sh
unset JAVA_TOOL_OPTIONS
cd "$(dirname "$0")" && javac -nowarn -cp ${SERVER_JAR:-$HOME/w/server-release.jar} -d build $(find src -name '*.java')
