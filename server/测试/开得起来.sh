#!/bin/bash
# 真开一次服务器，让擂台打一分钟：装得上、开得了局、盖得出东西、不报错。用法：开得起来.sh <claude-control.jar>
set -euo pipefail; unset JAVA_TOOL_OPTIONS; export LC_ALL=C.UTF-8
R=$(cd "$(dirname "$0")/../.." && pwd); JAR=$(realpath "$1"); D=$R/build/server/try; rm -rf "$D"; mkdir -p "$D/config/mods" "$D/config/claude-control/bench"
cp "$JAR" "$D/config/mods/"; echo "map Fork survival 5 all" > "$D/config/claude-control/bench/list.txt"
cd "$D"; mkfifo in; exec 3<>in
java -Xmx400m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "$R/vendor/server-release.jar" <&3 > out.log 2>&1 & P=$!
trap 'kill $P 2>/dev/null || true' EXIT
said(){ local i; for ((i=0; i<$2; i++)); do grep -aq "$1" out.log && return 0; kill -0 $P 2>/dev/null || break; sleep 1; done; echo "✗ 没等到：$1"; tail -n 30 out.log; exit 1; }
said 'Server loaded' 60; said 'blueprints on the shelf' 5; echo "config port ${PORT:-6599}" >&3; sleep 1; echo "claude bench on" >&3; said 'bench. match' 30
# 成绩页一分钟才写一次，等它写出第一分钟的
for ((i=0; i<100; i++)); do grep -qE '"minutes":([1-9]|[0-9]{2,})' web/now.json 2>/dev/null && break; sleep 1; done
# 叫机甲往边上飞一趟，它得真的挪窝：它曾经钉在核心上打了 24 局，近处照造不误，谁也没看出来
echo "claude go 166,52" >&3; said 'flying to' 10; sleep 8
echo "claude health" >&3; said 'health ok' 10
H=$(grep -a 'health ok' out.log | tail -1 | sed 's/\x1b\[[0-9;]*m//g'); N=$(cat web/now.json); echo "$H"; echo "$N"
E=$(sed -n 's/.*errors \([0-9]*\).*/\1/p' <<<"$H"); B=$(sed -n 's/.*"buildings":\([0-9]*\).*/\1/p' <<<"$N")
F=$(sed -n 's/.*flown \([0-9]*\).*/\1/p' <<<"$H")
[ "${F:-0}" -gt 5 ] || { echo "✗ 叫机甲飞出去，它只挪了 ${F:-0} 格"; exit 1; }
[ "$E" = 0 ] && [ "$B" -gt 10 ] || { echo "✗ 报错 $E 次，建筑 $B 座"; grep -a -A6 '\[E\]' out.log | tail -n 40; exit 1; }
echo "ok 开得起来：建筑 $B 座，机甲飞了 $F 格，没有报错"
