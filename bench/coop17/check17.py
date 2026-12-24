"""合并前的 17 项体检：mod 会不会坑到队友。约 25 秒，不用显示器。

  python3 bench/coop17/check17.py vendor/server-release.jar              mod/ 里现在的代码
  python3 bench/coop17/check17.py vendor/server-release.jar my/src/claudectl   再盖上你的文件：文件夹或单个 .java，后写的盖前面的
  --only 3,10 只跑几项，--json 文件 留原始结果

退出码 0 全过，1 有没过，2 有没测（多半是编译不过，看报错）。
"""
import sys, shutil, subprocess, tempfile, pathlib
P = pathlib.Path
here = P(__file__).resolve().parent
top = here.parent.parent
args, rest, extra = sys.argv[1:], [], []
if not args: raise SystemExit(__doc__)
while args:
    a = args.pop(0)
    if a == "--only": extra += [a, args.pop(0)]
    elif a == "--json": extra += [a, str(P(args.pop(0)).resolve())]
    else: rest.append(a)
jar, own = P(rest[0]).resolve(), rest[1:]
with tempfile.TemporaryDirectory(prefix="tijian-") as t:
    # Java here can't open Chinese paths without UTF-8, so everything is copied to a plain folder first
    code, coop = P(t) / "code", P(t) / "coop"
    code.mkdir()
    shutil.copytree(here, coop)
    main = {f.name: f for f in (top / "mod/src/claudectl").glob("*.java")}
    for o in own:
        p = P(o)
        got = [p] if p.is_file() else sorted(p.glob("*.java"))
        if not got: raise SystemExit("没找到 .java：" + str(p))
        for f in got: main[f.name] = f
    for n, f in main.items(): shutil.copyfile(f, code / n)
    sys.exit(subprocess.run([sys.executable, str(coop / "coop.py"), str(jar), str(code), *extra], cwd=t).returncode)
