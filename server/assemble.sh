#!/bin/bash
# 组装服务器版：拿 mod/ 的源码，给用到 player 的文件加座位，和 server/ 里的几个类一起编，带上蓝图说明书。
# 用法：先 tools/fetch-game.sh，再 server/assemble.sh [输出.jar] [mod 文件夹]
set -euo pipefail
H=$(cd "$(dirname "$0")" && pwd); R=$(dirname "$H"); OUT=$(realpath -m "${1:-$R/build/server/claude-control.jar}"); IN=$(realpath "${2:-$R/mod}"); T=$(mktemp -d)
export LC_ALL=C.UTF-8; mkdir -p "$(dirname "$OUT")" $T/src $T/out; cp "$IN"/src/claudectl/*.java $T/src/; cp "$H"/server/claudectl/*.java $T/src/
python3 - $T/src <<'P'
import re,sys,pathlib
d=pathlib.Path(sys.argv[1])
for f in sorted(d.glob('*.java')):
    s=f.read_text(encoding='utf-8')
    if f.name in('Seat.java',): continue
    if 'import static claudectl.Seat.player;' not in s and 'import static mindustry.Vars' in s and re.search(r'(?<![.\w])player(?!\w|\()',s):
        s=s.replace('import static mindustry.Vars','import static claudectl.Seat.player;\nimport static mindustry.Vars',1)
    s=s.replace('control.input.lastPlans','Seat.lastPlans()').replace('        control.input.isBuilding = ','        if(control != null) control.input.isBuilding = ')
    if f.name=='Gate.java': s=s.replace('if(!net.client()) return true;','if(!net.active()) return true;')
    if f.name=='ControlMod.java' and 'ServerSide' not in s:
        s=s.replace('        if(Vars.headless || Vars.mobile){','        if(Vars.headless){\n            ServerSide.init();\n            return;\n        }\n        Seat.follow();\n        if(Vars.mobile){')
        i=s.rindex('}'); s=s[:i]+'\n    @Override\n    public void registerServerCommands(arc.util.CommandHandler h){\n        ServerSide.commands(h);\n    }\n}\n'
    f.write_text(s,encoding='utf-8')
left=[f.name for f in d.glob('*.java') if re.search(r'Vars\.player\b',f.read_text(encoding='utf-8')) and f.name!='Seat.java']
if left: sys.exit('还在直接用 Vars.player：'+' '.join(left))
P
javac --release 17 -encoding UTF-8 -nowarn -cp "$R/vendor/Mindustry.jar:$R/vendor/server-release.jar" -d $T/out $T/src/*.java 2>&1 | { grep -v "Picked\|^Note" || true; }; [ -f $T/out/claudectl/Bench.class ]
python3 "$H/call.py" $T/out > /dev/null
cp "$IN/mod.json" "$H/bench.html" $T/out/
mkdir $T/out/shelf; cp "$R"/data/blueprints/library/blueprints.json "$R"/data/blueprints/library/*.msch $T/out/shelf/; (cd $T/out/shelf && ls *.msch | LC_ALL=C sort > list.txt)
# 版本号从源码和蓝图来，同一份源码在哪编都一样
(cd $T; cat $(ls src/*.java out/shelf/* | LC_ALL=C sort) | sha256sum | cut -c1-8) > $T/out/build.txt
(cd $T/out && find . -exec touch -d '2026-01-01' {} + && jar cf "$OUT" .); echo "built $OUT version $(cat $T/out/build.txt)"; rm -rf $T
