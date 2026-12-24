#!/usr/bin/env python3
"""Two real clients on a local server, in real time: "short of glass" said in the chat, a plant laid by one line, a fire put out.
usage: real.py <data of A> <data of B> <address> <server console> <part: wish|plant|fire> [map] [blueprint or number of polys, 'off' for no help]"""
import os, pathlib, re, subprocess, sys, time
MDT = os.environ.get("MDT", str(pathlib.Path(__file__).resolve().parents[2] / "mdt"))
A, B, ADDR, CONSOLE, PART = sys.argv[1:6]
MAP = sys.argv[6] if len(sys.argv) > 6 else "Fork"
LOG = pathlib.Path(CONSOLE).with_name("server.log")

def run(who, text, limit=400):
    p = subprocess.run([sys.executable, MDT, "--data", who], input=text, capture_output=True, text=True, timeout=limit)
    return p.stdout + p.stderr

def console(text, wait=0.6):
    n = LOG.stat().st_size
    with open(CONSOLE, "w") as f: f.write(text + "\n")
    time.sleep(wait)
    return LOG.read_text(errors="replace")[n:] if LOG.stat().st_size >= n else ""

def js(code): return console("js " + code.replace("\n", " "))

for w in (A, B): run(w, "auto off\nleave")
console("stop"); console(f"host {MAP} survival", 4)
js(("Vars.state.rules.waves=false; Vars.state.rules.waveTimer=false; Call.setRules(Vars.state.rules); Vars.content.items().each(i=>Vars.state.teams.get(Team.sharded).core().items.set(i, {NONE}Math.min(2500, Vars.state.teams.get(Team.sharded).core().storageCapacity)))").replace("{NONE}", "i==Items.metaglass||i==Items.sand?0:" if PART == "wish" or sys.argv[-1] == "dry" else ""))
run(A, f"join {ADDR} Claude"); run(B, f"join {ADDR} mate")
time.sleep(2)
say = lambda t: run(B, "say " + t)
if PART == "wish":
    run(A, "auto boss mate\nauto on\n" + "\n".join(f"auto {a} on" for a in ("crew", "steward")))
    say("缺玻璃了")
    t0, first, asked = time.time(), None, False
    while time.time() - t0 < 240:
        time.sleep(5)
        if not asked and "行吗" in run(B, "chat"):
            asked = True
            print(f"asks after {time.time() - t0:.0f} s, is told yes")
            say("行")
        m = re.search(r"(\d+)\D*$", re.sub(r"\x1b\[\d*m", "", js("Vars.state.teams.get(Team.sharded).core().items.get(Items.metaglass)")))
        n = int(m[1]) if m else 0
        if n and first is None: first = (time.time() - t0, n)
        if first and time.time() - t0 > first[0] + 60: break
    print("glass:", "none" if not first else f"first after {first[0]:.0f} s, {n - first[1]} more in the next minute")
    print(run(B, "chat")[-1500:])
    print(run(A, "auto\nauto log 25\nmix")[-4500:])
elif PART == "plant":
    bp = sys.argv[7]
    print(run(A, f"auto off\n?plant {bp}")[-900:])
    t0 = time.time()
    print(run(A, f"plant {bp}\nuntil planted max=5m\nplant status")[-1500:], f"{time.time() - t0:.0f} s")
    print(run(A, "step 30s\nmix\nstatus")[-1800:])
elif PART == "fire":
    polys = sys.argv[7] if len(sys.argv) > 7 else "0"
    js("var c=Vars.state.teams.get(Team.sharded).core(); var n=0; for(var i=0;i<10;i++)for(var j=0;j<6;j++){var t=Vars.world.tile(c.tile.x+18+i*2,c.tile.y-8+j*2); if(t!=null&&Build.validPlace(Blocks.container,Team.sharded,t.x,t.y,0,false)){t.setNet(Blocks.container,Team.sharded,0); t.build.items.add(Items.sporePod,150); n++;}}; n")
    #a pond beside it
    js("var c=Vars.state.teams.get(Team.sharded).core(); for(var i=0;i<7;i++)for(var j=0;j<6;j++){var t=Vars.world.tile(c.tile.x+24+i,c.tile.y-17+j); if(t!=null&&t.build==null){t.setNet(Blocks.air); t.setFloorNet(Blocks.water,Blocks.air);}}")
    if polys.isdigit(): js(f"var c=Vars.state.teams.get(Team.sharded).core(); for(var i=0;i<{polys};i++) UnitTypes.poly.spawn(Team.sharded,c.x+40,c.y);")
    run(A, "auto off" if polys == "off" else "\n".join(f"auto {a} on" for a in ("crew", "fire", "hold", "lifeline")) + "\nauto on")
    time.sleep(2)
    count = "var c=Vars.state.teams.get(Team.sharded).core(); var n=0; Vars.state.teams.get(Team.sharded).getBuildings(Blocks.container).each(b=>{n++}); var f=0; for(var x=c.tile.x+8;x<c.tile.x+50;x++)for(var y=c.tile.y-20;y<c.tile.y+20;y++) if(Fires.has(x,y))f++; n+' containers, '+f+' fires'"
    print("before:", js(count).strip()[-60:])
    js("var l=Vars.state.teams.get(Team.sharded).getBuildings(Blocks.container); for(var k=0;k<4;k++){var b=l.get(k*7+3); for(var d=0;d<4;d++) Fires.create(Vars.world.tile(b.tile.x+(d&1),b.tile.y+(d>>1)));}")
    t0, out = time.time(), None
    while time.time() - t0 < 100:
        time.sleep(10)
        s = js(count).strip()[-60:]
        print(f"{time.time() - t0:.0f} s:", re.sub(r"\x1b\[\d*m|\[\d*m", "", s))
        if ", 0 fires" in s: out = out or time.time()
        if out and time.time() - out > 25: break
    print(run(A, "auto\nauto log 40")[-6000:])
print(len(re.findall(r"\[claude-control\] auto", (pathlib.Path(A) / "game.log").read_text(errors="replace"))), "errors in the log")
