#!/bin/sh
# 接进mod副本.sh <src-mod 的副本> [dive]：放进送货的三个文件；加 dive 连神风一起放
set -e
H=$(cd "$(dirname "$0")/.." && pwd)
cp "$H"/src/claudectl/*.java "$1/src/claudectl/"
if [ "$2" = dive ]; then cp "$H"/神风/Sortie.java "$1/src/claudectl/"; cp "$H"/神风/Dive.java.txt "$1/src/claudectl/Dive.java"; fi
python3 - "$1" "$2" <<'P'
import sys
d=sys.argv[1]+'/src/claudectl/'
s=open(d+'Ctl.java').read()
if 'HaulAuto' not in s: s=s.replace('        Auto.add(new Crew());','        Auto.add(new Crew());\n        Auto.add(new HaulAuto());'); open(d+'Ctl.java','w').write(s)
s=open(d+'Ctl.java').read()
if len(sys.argv) > 2 and sys.argv[2] == 'dive' and 'new Dive' not in s: s=s.replace('        Auto.add(new HaulAuto());','        Auto.add(new HaulAuto());\n        Auto.add(new Dive());'); open(d+'Ctl.java','w').write(s)
s=open(d+'Herd.java').read()
if 'boolean personal' not in s:
    s=s.replace("    /** Claude's own `cmd` counts like a person's order. */","    /** A person sent it somewhere not long ago, or another algorithm holds it: not for a processor to take. */\n    public static boolean personal(Unit u){\n        Hold h = holds.get(u.id);\n        return h != null && (h.person > state.tick || h.by != null);\n    }\n\n    /** Claude's own `cmd` counts like a person's order. */"); open(d+'Herd.java','w').write(s)
s=open(d+'Cmd.java').read()
if 'left of the line' not in s:
    s=s.replace('''                String rest = String.join(" ", a.words);
                a.words.clear();''','''                //what is left of the line, without the words read already
                Seq<String> more = new Seq<>();
                while(a.has()) more.add(a.next(""));
                String rest = more.toString(" ");'''); open(d+'Cmd.java','w').write(s)
P
