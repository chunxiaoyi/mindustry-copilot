#!/bin/bash
# 组装服务器版：拿一份 src-mod，给用到 player 的文件加座位，和 server/ 里的几个类一起编。用法：assemble.sh <src-mod> <输出.jar>
set -euo pipefail
H=/home/user/w/plug; IN=$1; OUT=$2; T=$(mktemp -d)
mkdir $T/src $T/out; cp $IN/src/claudectl/*.java $T/src/; cp $H/server/claudectl/*.java $T/src/
python3 - $T/src <<'P'
import re,sys,pathlib
d=pathlib.Path(sys.argv[1])
for f in sorted(d.glob('*.java')):
    s=f.read_text()
    if f.name in('Seat.java',): continue
    if 'import static claudectl.Seat.player;' not in s and 'import static mindustry.Vars' in s and re.search(r'(?<![.\w])player(?!\w|\()',s):
        s=s.replace('import static mindustry.Vars','import static claudectl.Seat.player;\nimport static mindustry.Vars',1)
    s=s.replace('control.input.lastPlans','Seat.lastPlans()').replace('        control.input.isBuilding = ','        if(control != null) control.input.isBuilding = ')
    if f.name=='Gate.java': s=s.replace('if(!net.client()) return true;','if(!net.active()) return true;')
    if f.name=='ControlMod.java' and 'ServerSide' not in s:
        s=s.replace('        if(Vars.headless || Vars.mobile){','        if(Vars.headless){\n            ServerSide.init();\n            return;\n        }\n        Seat.follow();\n        if(Vars.mobile){')
        i=s.rindex('}'); s=s[:i]+'\n    @Override\n    public void registerServerCommands(arc.util.CommandHandler h){\n        ServerSide.commands(h);\n    }\n}\n'
    f.write_text(s)
left=[f.name for f in d.glob('*.java') if re.search(r'Vars\.player\b',f.read_text()) and f.name!='Seat.java']
if left: print('还在直接用 Vars.player：',left)
P
javac --release 17 -encoding UTF-8 -nowarn -cp /home/user/w/dl/Mindustry.jar:/home/user/w/dl/server-release.jar -d $T/out $T/src/*.java 2>&1 | { grep -v "Picked\|^Note" || true; }; [ -f $T/out/claudectl/Bench.class ]
python3 $H/call.py $T/out
cp $IN/mod.json $T/out/; cp $H/bench.html $T/out/
(cd $T/src; cat *.java | sha256sum | cut -c1-8) > $T/out/build.txt
(cd $T/out && find . -exec touch -d '2026-01-01' {} + && jar cf $OUT . 2>/dev/null); echo "built $OUT version $(cat $T/out/build.txt)"; rm -rf $T
