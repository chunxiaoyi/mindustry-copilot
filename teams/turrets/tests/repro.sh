#!/bin/sh
# 复现：三门气旋，处理器排队（还没盖好）时队友接上第一门。最后每门炮只该有一块处理器在瞄
cd ~/net; ./reset.sh > /dev/null; ./m.sh "auto aim off" >/dev/null 2>&1; ./m.sh "auto aim on" >/dev/null 2>&1
./m.sh <<'EOF' | grep -E "✗|reached"
build cyclone 108,104
build cyclone 108,100
build cyclone 113,100
until built max=80s
EOF
for i in $(seq 40); do ./m.sh "auto log 1" | grep -q "crew: logic-processor to aim 3 cyclone.*build" && break; sleep 1; done
echo "--- 开工了，队友接上 108,104"; ./friend.sh 104,106 >/dev/null 2>&1; ./friend.sh 104 106 108 104 $1
sleep 22; ./m.sh "auto log 5"; ./who.sh
