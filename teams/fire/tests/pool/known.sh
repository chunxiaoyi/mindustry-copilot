#!/bin/sh
# the known scene, the four commands that must not get worse
cd /home/user/w/pool; printf '%s\n' "mode=ours polys=4 seeds=12 secs=60" "mode=ours seeds=12" "mode=ours line=1 cut=2 seeds=12 ignite=12" "mode=guard warm=120 seeds=8 ignite=40" | sh r.sh
