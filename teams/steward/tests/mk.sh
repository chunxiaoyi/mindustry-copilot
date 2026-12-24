#!/bin/sh
unset JAVA_TOOL_OPTIONS; cd "$(dirname "$0")"; rm -rf build.new; mkdir -p build.new
javac -nowarn -encoding UTF-8 -cp ../server.jar -d build.new ../mod/src/claudectl/*.java  src/*.java -XDignore.symbol.file 2>&1 | grep -v "^Note" ; rm -rf build; mv build.new build
