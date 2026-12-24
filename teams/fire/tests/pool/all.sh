#!/bin/sh
# everything once more: O=classes sh all.sh TAG      (about half an hour; snapshots of the maps have to be in snap/, see each.sh)
cd /home/user/w/pool; export O=${O:-out}; G=$1
sh known.sh > logs/$G-known.txt 2>&1
sh chunks.sh do=crash each=10 > logs/$G-crash.txt 2>&1
rm -rf logs/$G-quiet logs/$G-fire
sh watchrun.sh $G-quiet logs/names.txt keep=1
sh fires.sh $G-fire logs/fires.txt "mode=watch near=70 v=1 d=30" "mode=ours near=70 v=1 d=20" "mode=none near=70 v=1"
sh fires.sh $G-fire logs/fires2.txt "mode=none near=70 v=1" "mode=ours near=70 v=1 d=20" "mode=watch near=70 v=1 d=30"
touch logs/$G.done
