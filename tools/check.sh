#!/bin/bash
# Everything that can be checked without a window, side by side, from a clean clone:  tools/fetch-game.sh && tools/check.sh [part…]
# Parts: build coop steward siting solo arena waves. Logs and classes go to build/check/. Exit code 0 only when every part passed.
cd "$(dirname "$0")/.."; ROOT=$PWD; unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8
J=$ROOT/vendor/server-release.jar; C=$ROOT/vendor/Mindustry.jar; B=$ROOT/build/check; mkdir -p "$B"
[ -f "$J" ] && [ -f "$C" ] || { echo "run tools/fetch-game.sh first"; exit 2; }
[ -d build/maps/serpulo ] || tools/fetch-game.sh
[ -d build/real12 ] || { mkdir -p build/real12; while read -r f; do cp "data/blueprints/xiaoyi/$f" build/real12/; done < data/blueprints/real12.txt; }
java_="java -Xmx1500m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 --add-opens java.base/java.lang=ALL-UNNAMED -Dmc.maps=$ROOT/build/maps -Dmc.real=$ROOT/build/real12 -Dmc.shelf=$ROOT/data/blueprints/library"
comp(){ local o=$1; shift; rm -rf "$o"; mkdir -p "$o"; javac -nowarn -proc:none -Xlint:none -XDignore.symbol.file -encoding UTF-8 -cp "$J:$C" -d "$o" "$@" 2>&1 | grep -A3 'error'; [ "${PIPESTATUS[0]}" = 0 ]; }

build(){ bash mod/build.sh "$C" "$B/claude-control.jar" 2>&1 | grep -v '^Note'; [ -f "$B/claude-control.jar" ]; }
coop(){ python3 -I bench/coop17/check17.py "$J"; }
steward(){ # the client jar is there for the item names in Chinese: the server jar has no bundles, and Ask reads them from there
  comp "$B/steward" mod/src/claudectl/*.java $(find teams/steward/tests -name '*.java' ! -name Ask.java) || return 1
  cd "$B/steward"; local r=0
  $java_ -cp "$J:.:$C" claudectl.T2 map=$ROOT/build/maps/default/fork.msav | tee t2.txt; grep -q '✗\|xception' t2.txt && r=1
  $java_ -cp "$J:.:$C" claudectl.Want "map=$ROOT/build/maps/default/fork.msav ask=缺玻璃了" | tee want.txt; grep -q '^OK' want.txt || r=1
  $java_ -cp "$J:.:$C" claudectl.AskTest file=$ROOT/teams/steward/tests/听话/cases.tsv | tee ask.txt; grep -q '450 of 450' ask.txt || r=1
  return $r
}
siting(){
  comp "$B/siting" mod/src/claudectl/*.java teams/siting/merged/tests/claudectl/*.java || return 1
  cd "$B/siting"; local r=0
  for t in LastLook CasesRead; do timeout 280 $java_ -cp ".:$J:$C" claudectl.$t > $t.txt 2>&1 || r=1; tail -4 $t.txt; done
  return $r
}
solo(){ cd bench/solo && python3 run.py "$J" example.py --both; }
arena(){
  comp "$B/arena" $(find bench/arena-fast/src -name '*.java') || return 1
  SERVER_JAR=$J ARENA_CP=$B/arena python3 -I bench/arena-fast/打.py bench/arena-fast/scn/z-mid.txt -v default -n 4 -j 2
}
waves(){ cd teams/waves && python3 check.py "$J"; }

parts=("$@"); [ $# = 0 ] && parts=(build coop steward siting solo arena waves)
declare -A pid; bad=0
for p in "${parts[@]}"; do ( $p ) > "$B/$p.log" 2>&1 & pid[$p]=$!; while [ "$(jobs -rp | wc -l)" -ge "${JOBS:-4}" ]; do sleep .3; done; done
for p in "${parts[@]}"; do if wait "${pid[$p]}"; then echo "ok    $p: $(tail -1 "$B/$p.log" | cut -c1-150)"; else echo "FAIL  $p, see build/check/$p.log: $(tail -1 "$B/$p.log" | cut -c1-150)"; bad=1; fi; done
exit $bad
