# Mindustry smoke test, 2026-12-24 (coordinator)
Machine: 4 cores, 15 GB RAM, no GPU, Java 21, gradle at /opt/gradle, Xvfb, ffmpeg. xdotool not installed; python-xlib from pip works (x.py).
Worked:
- curl -L https://github.com/Anuken/Mindustry/releases/download/v160.9/Mindustry.jar and server-release.jar: 200. api.github.com for that repo: 403. git ls-remote https://github.com/Anuken/Mindustry: works.
- Client: Xvfb :77 -screen 0 1600x900x24 +extension GLX; DISPLAY=:77 LIBGL_ALWAYS_SOFTWARE=1 MINDUSTRY_DATA_DIR=<dir> java -jar Mindustry.jar. Loads in about 4-5 s, window 900x700 centred, OpenGL 4.5 llvmpipe. Audio init fails, sound off, harmless.
- Server: java -jar server-release.jar, commands on stdin: "maps all", "host Fork sandbox", "status". Ran at 60 FPS. "host groundZero sandbox" fails (no such map). Keep stdin open or it ends.
- Script mod in <data dir>/mods/probe (mod.json + scripts/main.js, minGameVersion 154) loads in 160.9, starts a map, places duos with tile.setNet, spawns 40 daggers, reads Groups.unit. FPS at 900x700: 16, 28, 33 while fighting; the later 36-39 samples were on the Game Over screen (core lost after 6 s), so they do not count.
- Mouse through XTest works but needs slow presses (about 0.3-0.4 s): a fast drag placed nothing.
Not tested: HTTP port from a script mod, Java mod, client joined to local server, pausing/stepping time from a mod.
