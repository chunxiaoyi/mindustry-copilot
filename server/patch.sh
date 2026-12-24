#!/bin/bash
# 主线合并到一半时用：拿上一份能跑的 jar，只把 server/ 里的几个类换成现在的。用法：patch.sh <旧.jar> <输出.jar>
set -euo pipefail
H=/home/user/w/plug; OLD=$1; OUT=$2; T=$(mktemp -d); mkdir $T/x
(cd $T/x && unzip -q $OLD)
javac --release 17 -encoding UTF-8 -nowarn -cp $OLD:/home/user/w/dl/Mindustry.jar:/home/user/w/dl/server-release.jar -d $T/x $H/server/claudectl/*.java 2>&1 | { grep -v "Picked\|^Note" || true; }
python3 $H/call.py $T/x
cp $H/bench.html $T/x/; (cat $T/x/build.txt $H/server/claudectl/*.java | sha256sum | cut -c1-8) > $T/v; cp $T/v $T/x/build.txt
(cd $T/x && find . -exec touch -d '2026-01-01' {} + && jar cf $OUT . 2>/dev/null); echo "patched $OUT version $(cat $T/v)"
