#!/bin/sh
# build the zip for a desktop computer (without the game itself)
set -e
cd ${MC_WORK:-$HOME/mindustry}
mod/build.sh jars/Mindustry.jar "$PWD/mod/claude-control.jar" 2>&1 | grep -v "^Picked"
t=$(mktemp -d); mkdir -p $t/p/data/mods
cp mod/pack/* $t/p/; cp mod/claude-control.jar $t/p/data/mods/
mkdir -p $t/p/data/schematics; cp ${MC_REPO:?path of this repository}/data/blueprints/library/* $t/p/data/schematics/
rm -f out/claude-mindustry.zip; mkdir -p out
(cd $t/p && python3 -c "
import zipfile,os
z=zipfile.ZipFile('out/claude-mindustry.zip','w',zipfile.ZIP_DEFLATED)
for r,d,f in os.walk('.'):
    for n in sorted(f): z.write(os.path.join(r,n))
z.close()")
python3 -m zipfile -l out/claude-mindustry.zip
