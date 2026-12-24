#!/bin/sh
# Copies our sources into the examiner's kit (run.py compiles what lies there) and compiles kit and tests. build is a link to the newest result, so that running tests keep theirs.
unset JAVA_TOOL_OPTIONS; cd "$(dirname "$0")"
rm -rf exam/src/claudectl; cp -r src/claudectl exam/src/; cp src/exam/answers/*.java exam/src/exam/answers/; cp src/exam/scenes/*.java exam/src/exam/scenes/
N=builds/$(date +%s); mkdir -p $N
javac --release 17 -proc:none -nowarn -encoding UTF-8 -cp ../server.jar -d $N $(find exam/src src/exam/own tests -name '*.java') 2>&1 | grep -v '^Note' 
[ -f $N/exam/answers/Chief.class ] && { [ -L build ] || rm -rf build; ln -sfn $N build; }
ls -d builds/* | head -n -4 | xargs -r rm -rf
