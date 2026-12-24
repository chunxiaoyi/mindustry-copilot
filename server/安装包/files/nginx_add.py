#!/usr/bin/env python3
"""把成绩页挂到现有的 nginx 网站上，只加一个只读的 location。
nginx_add.py find                 列出能挂的 https 网站，一行一个：编号<TAB>文件<TAB>行号<TAB>域名
nginx_add.py add <文件> <行号>     在那个 server { 后面插入
nginx_add.py strip <文件>          把插入的几行去掉
看不懂的配置不动，返回 1。"""
import os, re, subprocess, sys

LINES = """    # mindustry begin，成绩页，只读；去掉：sudo mindustry web off
    location ^~ /mindustry/ {
        alias /var/lib/mindustry/web/;
        index index.html;
        disable_symlinks on;
        autoindex off;
        limit_except GET { deny all; }
        add_header Cache-Control "no-cache";
        add_header X-Robots-Tag "noindex";
    }
    # mindustry end
"""


def tokens(text):
    """(行号, 词)；认得引号、注释、反斜杠"""
    i, line, n = 0, 1, len(text)
    while i < n:
        c = text[i]
        if c == "\n":
            line += 1; i += 1
        elif c.isspace():
            i += 1
        elif c == "#":
            while i < n and text[i] != "\n": i += 1
        elif c in "{};":
            yield line, c; i += 1
        elif c in "\"'":
            j, at = i + 1, line
            while j < n and text[j] != c:
                if text[j] == "\\": j += 1
                elif text[j] == "\n": line += 1
                j += 1
            yield at, text[i + 1:j]; i = j + 1
        else:
            j = i
            while j < n and not text[j].isspace() and text[j] not in ";{}\"'":
                if text[j] == "$" and j + 1 < n and text[j + 1] == "{":
                    j = text.find("}", j)
                    if j < 0: raise ValueError("变量没写完")
                elif text[j] == "\\": j += 1
                j += 1
            yield line, text[i:j]; i = j


def servers(path):
    """这个文件里每个 server 块：起始行、listen、server_name、自己的 location"""
    out, stack, words, text = [], [], [], open(path, encoding="utf-8").read()
    for line, t in tokens(text):
        if t == "{":
            b = {"kind": words[0][1] if words else "", "line": line, "listen": [], "names": [], "loc": [], "inc": 0}
            if b["kind"] == "location" and stack and stack[-1]["kind"] == "server": stack[-1]["loc"].append(" ".join(w for _, w in words[1:]))
            if b["kind"] == "server": out.append(b)
            stack.append(b); words = []
        elif t == "}":
            if not stack: raise ValueError("括号对不上")
            stack.pop(); words = []
        elif t == ";":
            if stack and stack[-1]["kind"] == "server" and words:
                k, v = words[0][1], [w for _, w in words[1:]]
                if k == "listen": stack[-1]["listen"].append(v)
                if k == "server_name": stack[-1]["names"] += v
            words = []
        else: words.append((line, t))
    if stack: raise ValueError("括号对不上")
    return out, text


def files():
    r = subprocess.run(["nginx", "-T"], capture_output=True, text=True)
    if r.returncode: sys.exit("nginx 现在的配置自己就没通过检查，不动它")
    seen = []
    for p in re.findall(r"^# configuration file (.+):$", r.stdout, re.M):
        p = os.path.realpath(p)
        if p not in seen: seen.append(p)
    return seen


def find():
    k = 0
    for p in files():
        try: l, _ = servers(p)
        except (ValueError, UnicodeDecodeError, OSError): continue
        for s in l:
            tls = any(a and (re.search(r"(^|:)443$", a[0]) or "ssl" in a[1:]) for a in s["listen"])
            names = [n for n in s["names"] if re.fullmatch(r"[A-Za-z0-9.*-]+", n) and "." in n]
            if not tls or not names: continue
            k += 1
            has = any("/mindustry" in x for x in s["loc"])
            print(k, p, s["line"], " ".join(names), "有了" if has else "", sep="\t")


def write(path, text):
    """原地写，权限和主人不变"""
    with open(path, "w", encoding="utf-8") as f: f.write(text)


def add(path, line):
    l, text = servers(path)
    if not any(s["line"] == line for s in l): sys.exit("那一行不是 server 块了，不动它")
    rows = text.split("\n")
    head = rows[line - 1]
    at = head.rindex("{") if head.count("{") == 1 else -1
    if at < 0 or head[at + 1:].split("#")[0].strip(): sys.exit("这个 server 块的写法我没把握，不动它")
    rows.insert(line, LINES.rstrip("\n"))
    write(path, "\n".join(rows))


def strip(path):
    text = open(path, encoding="utf-8").read()
    write(path, re.sub(r"[ \t]*# mindustry begin.*?# mindustry end[ \t]*\n", "", text, flags=re.S))


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["find"]: find()
    elif a[:1] == ["add"] and len(a) == 3: add(a[1], int(a[2]))
    elif a[:1] == ["strip"] and len(a) == 2: strip(a[1])
    elif a == ["lines"]: print(LINES, end="")
    else: sys.exit(__doc__)
