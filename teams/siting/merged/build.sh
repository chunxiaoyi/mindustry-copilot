#!/bin/sh
# build.sh : compiles the mod (../mg, patched by 接上.py) + these classes + tests into out/ ; here wins over ../mg
here=$(cd "$(dirname "$0")" && pwd)
W=${W:-/root/w} # holds Mindustry.jar, server.jar and mg (a copy of src-mod after 接上.py)
mkdir -p "$here/out"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:none -cp "$W/Mindustry.jar:$W/server.jar" -d "$here/out" $(ls "${MOD:-$W/mg}"/src/claudectl/*.java | while read f; do [ -f "$here/src/claudectl/$(basename "$f")" ] || echo "$f"; done) "$here"/src/claudectl/*.java "$here"/tests/claudectl/*.java 2>&1 | grep -v "JAVA_TOOL_OPTIONS\|^Note:" || true
