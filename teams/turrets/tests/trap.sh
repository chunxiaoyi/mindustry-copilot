#!/bin/sh
# trap.sh 1|2：先跑一次 trapset.sh。盖三门气旋，队友正好在完工（1）或写程序（2）的那一帧接手
cd ~/net; ./reset.sh > /dev/null; ./m.sh "auto aim off" >/dev/null 2>&1; ./m.sh "auto aim on" >/dev/null 2>&1
./m.sh <<'EOF' | grep -E "✗|reached"
build cyclone 108,104
build cyclone 108,100
build cyclone 113,100
until built max=80s
EOF
for i in $(seq 40); do ./m.sh "auto log 1" | grep -q "crew: logic-processor to aim 3 cyclone.*build" && break; sleep 1; done
./srv.sh "js trap=$1;1" >/dev/null; ./watch2.sh >/dev/null
sleep 22; ./m.sh "auto log 5"; ./who.sh
