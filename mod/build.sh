#!/bin/sh
# usage: build.sh <Mindustry.jar> [output.jar]
set -e
here=$(cd "$(dirname "$0")" && pwd)
jar=${1:?path to Mindustry.jar}
out=${2:-$here/claude-control.jar}
tmp=$(mktemp -d)
javac --release 17 -encoding UTF-8 -nowarn -cp "$jar" -d "$tmp" "$here"/src/claudectl/*.java $([ -n "$TEST" ] && echo "$here"/tests/java/claudectl/*.java)
cp "$here/mod.json" "$tmp/"
[ -f "$here/icon.png" ] && cp "$here/icon.png" "$tmp/"
(cd "$tmp" && jar cfe "$out" claudectl.Cli .)
echo "built $out"
