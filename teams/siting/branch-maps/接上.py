#!/usr/bin/env python3
"""把选址走线接进 mod 源码。用法: python3 接上.py <src-mod 文件夹>
只在认得的句子旁边加行，每处都要正好找到一次；找不到就停下，一个字也不写。重复跑不会加两遍。"""
import pathlib, shutil, subprocess, sys
here = pathlib.Path(__file__).resolve().parent
src = pathlib.Path(sys.argv[1]) / "src" / "claudectl"
edits = {
 "Cmd.java": [
  ("        SELF  go pos [stay] |", "BEFORE", """        PLANT plant <blueprint> [item=core|mine|x,y…] [out=core|x,y|none] [near=pos] [r=n] [edge=ok] [by=driver] [pick=n]: finds the place, lays every belt, pipe and node, builds it, repairs it and reports when it runs. ?plant … only shows the best places
              plant status | plant stop | water <pos [pos]|block> [from=pos] [liquid=oil] (pipes for drills and machines) | ammo <pos [pos]|turret name> [item=…] [from=pos] (one belt for all of them)
"""),
  ("              conds: built · ", "AFTER", "planted (every plant, water and ammo order runs or says why not) · "),
  ("""            case "cancel" -> {
""", "BEFORE", """            case "plant" -> Plant.command(b, rest, dry);
            case "water" -> Serve.water(b, a, dry);
            case "ammo" -> Serve.ammo(b, a, dry);
"""),
  ("""                    Pilot.supplies.clear();
                    b.print("dropped \"""", "REPLACE", """                    Pilot.supplies.clear();
                    Plant.drop();
                    b.print("dropped \""""),
  ("""        if(c.equals("jobs")) return""", "BEFORE", """        if(c.equals("planted")) return () -> !Plant.busy();
"""),
 ],
 "Ctl.java": [
  ("            Watch.reset();\n", "AFTER", "            Plant.reset();\n"),
  ("        Watch.tick();\n", "AFTER", "        Plant.tick();\n"),
 ],
 "View.java": [
  ("}else if(c instanceof ConsumeItemFilter cf) miss.add(", "REPLACE", "}else if(c instanceof ConsumeItemFilter cf && !(c instanceof ConsumeItemExplode)) miss.add("),
  ("else if(k instanceof ConsumeItemFilter cf) s.append(o)", "REPLACE", "else if(k instanceof ConsumeItemFilter cf && !(k instanceof ConsumeItemExplode)) s.append(o)"),
 ],
 "Budget.java": [
  ("else if(c instanceof ConsumeItemFilter f && t > 0) inc(either,", "REPLACE", "else if(c instanceof ConsumeItemFilter f && t > 0 && !(c instanceof ConsumeItemExplode)) inc(either,"),
 ],
}
out = {}
for name, l in edits.items():
    s = (src / name).read_text(encoding="utf-8")
    for a, how, b in l:
        if b in s: continue
        n = s.count(a)
        if n != 1: sys.exit(f"{name}: 这句找到 {n} 次，要正好 1 次，什么都没改:\n{a}")
        s = s.replace(a, b if how == "REPLACE" else b + a if how == "BEFORE" else a + b)
    out[name] = s
flow = (src / "Flow.java").read_text(encoding="utf-8")
if "private void settle()" not in flow:
    r = subprocess.run(["patch", "-s", "-o", "/tmp/Flow.new", str(src / "Flow.java"), str(here / "Flow.diff")], capture_output=True, text=True)
    if r.returncode: sys.exit("Flow.java: 补丁对不上，什么都没改\n" + r.stdout + r.stderr)
    out["Flow.java"] = open("/tmp/Flow.new", encoding="utf-8").read()
for name, s in out.items(): (src / name).write_text(s, encoding="utf-8")
for f in (here / "src" / "claudectl").glob("*.java"): shutil.copy(f, src / f.name)
print("接好了:", ", ".join(out))
