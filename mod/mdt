#!/usr/bin/env python3
"""mdt: talk to the claude-control mod of a running Mindustry.

  mdt status                       one command
  mdt "start Fork survival"        same
  mdt <<'EOF'                      many commands, one per line
  build duo core+5,3
  step 10s
  EOF
  mdt listen 20m                   wait until somebody speaks, other commands go on beside it
  mdt --stop                       interrupt a running step
  mdt --launch                     headless machines: start Xvfb and the game, wait until it answers

The game's data folder is found by itself; override with --data DIR, MDT_DATA or MINDUSTRY_DATA_DIR.
"""
import http.client, json, os, pathlib, subprocess, sys, time


def data_dir():
    for k in ("MDT_DATA", "MINDUSTRY_DATA_DIR"):
        if os.environ.get(k):
            return pathlib.Path(os.environ[k])
    home = pathlib.Path.home()
    if sys.platform == "win32":
        return pathlib.Path(os.environ.get("APPDATA", home)) / "Mindustry"
    if sys.platform == "darwin":
        return home / "Library/Application Support/Mindustry"
    return pathlib.Path(os.environ.get("XDG_DATA_HOME", home / ".local/share")) / "Mindustry"


def call(path, body="", data=None):
    info = (data or data_dir()) / "claude-control" / "connection.json"
    if not info.exists():
        sys.exit(f"the game isn't running with the claude-control mod (no {info})")
    c = json.loads(info.read_text())
    con = http.client.HTTPConnection("127.0.0.1", c["port"], timeout=3600)
    try:
        con.request("POST", path, body.encode(), {"X-Token": c["token"]})
        r = con.getresponse()
        return r.status, r.read().decode()
    except ConnectionRefusedError:
        sys.exit("the game isn't running (nothing answers on its port)")
    except (ConnectionError, http.client.HTTPException):
        sys.exit("✗ the game ended before it answered")


def launch(data):
    jar = os.environ.get("MDT_JAR")
    if not jar:
        sys.exit("set MDT_JAR to the path of Mindustry.jar")
    disp = os.environ.get("MDT_DISPLAY", ":77")
    size = os.environ.get("MDT_SCREEN", "1280x800")
    env = dict(os.environ, DISPLAY=disp, LIBGL_ALWAYS_SOFTWARE="1", MINDUSTRY_DATA_DIR=str(data))
    null = subprocess.DEVNULL
    if not os.path.exists("/tmp/.X11-unix/X" + disp.lstrip(":")):
        subprocess.Popen(["Xvfb", disp, "-screen", "0", size + "x24", "+extension", "GLX"], stdout=null, stderr=null, start_new_session=True)
        time.sleep(1.5)
    data.mkdir(parents=True, exist_ok=True)
    info = data / "claude-control" / "connection.json"
    info.unlink(missing_ok=True)
    log = open(data / "game.log", "w")
    p = subprocess.Popen(["java", "-jar", jar], env=env, stdout=log, stderr=log, start_new_session=True)
    for _ in range(240):
        if p.poll() is not None:
            sys.exit(f"the game ended, see {data / 'game.log'}")
        if info.exists():
            print(call("/run", "status", data)[1], end="")
            return
        time.sleep(0.5)
    sys.exit(f"the game didn't answer within two minutes, see {data / 'game.log'}")


def main():
    a = sys.argv[1:]
    data = data_dir()
    if a[:1] == ["--data"]:
        data, a = pathlib.Path(a[1]), a[2:]
    if a[:1] in (["-h"], ["--help"]):
        print(__doc__)
        return
    if a[:1] == ["--launch"]:
        return launch(data)
    if a[:1] == ["--stop"]:
        print(call("/stop", "", data)[1], end="")
        return
    body = " ".join(a) if a else sys.stdin.read()
    code, text = call("/run", body, data)
    print(text, end="")
    if code != 200 or "✗" in text:
        sys.exit(1)


main()
