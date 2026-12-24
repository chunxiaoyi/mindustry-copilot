rig: real Mindustry 160.9 logic (server.jar) stepped by hand, no window, about 100x real time.
go.sh compiles ../mod/src/claudectl (working copy of the mod, read only for helpers), src/claudectl (new algorithms) and src/rig.  NOTE go.sh and r.sh contain the absolute path of their own folder: change it in a copy.
r.sh reads argument lines from stdin and runs 4 JVMs at a time: `rig.Main key=value ...`
Rig.java boot/blank map/put/tick · Plant.java tonight's burning spore plant · Me.java stand-in for the player's unit · Main.java the fire experiments
Source of the game, tag v160.9: ../mindustry-src/core/src/mindustry
