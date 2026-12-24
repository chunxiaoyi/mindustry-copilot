# 编好的类里，凡是叫游戏的 Call，都改成先过 server/ 里的 Call（被拒绝时不把服务器带崩）。用法：call.py <类文件夹>
import pathlib, sys
old, new = b"\x01\x00\x12mindustry/gen/Call", b"\x01\x00\x0eclaudectl/Call"
for f in pathlib.Path(sys.argv[1]).glob("claudectl/*.class"):
    if f.name.startswith("Call"): continue
    b = f.read_bytes()
    if old in b: f.write_bytes(b.replace(old, new)); print("Call ->", f.name)
