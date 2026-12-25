#!/bin/bash
# 把安装包打成 zip：server/打包.sh [输出.zip]。先 tools/fetch-game.sh
set -euo pipefail; export LC_ALL=C.UTF-8
H=$(cd "$(dirname "$0")" && pwd); R=$(dirname "$H"); OUT=$(realpath -m "${1:-$R/build/server/mindustry-server.zip}"); T=$(mktemp -d)
cp -r "$H/安装包" $T/mindustry-server; "$H/assemble.sh" $T/mindustry-server/files/claude-control.jar
mkdir -p "$(dirname "$OUT")"; rm -f "$OUT"
(cd $T && python3 - "$OUT" <<'P'
import zipfile,os,sys
z=zipfile.ZipFile(sys.argv[1],'w',zipfile.ZIP_DEFLATED)
for r,d,f in os.walk('mindustry-server'):
    for x in sorted(f): z.write(os.path.join(r,x))
print(*z.namelist(),sep='\n')
P
); rm -rf $T
