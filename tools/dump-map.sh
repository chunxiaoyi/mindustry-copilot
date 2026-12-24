#!/bin/bash
# What stands on a map or in a save, as JSON:  tools/dump-map.sh <file.msav>…  → build/json/<name>.json (format: docs/planner-interface.md)
set -e; here=$(cd "$(dirname "$0")/.." && pwd); J=$here/vendor/server-release.jar; O=$here/build/dump; unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8
[ -f "$J" ] || { echo "run tools/fetch-game.sh first"; exit 2; }
[ "$O/MapDump.class" -nt "$here/tools/java/MapDump.java" ] || { mkdir -p "$O"; javac -nowarn -proc:none -encoding UTF-8 -cp "$J" -d "$O" "$here/tools/java/MapDump.java" 2>&1 | grep -v '^Note' || true; }
java -Xmx1500m -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp "$J:$O" MapDump "$here/build/json" "$@"
