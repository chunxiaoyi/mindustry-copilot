# go2.sh <名单文件或-> <等几秒>
cd /home/user/w/plug; bash assemble.sh ../mod /home/user/w/plug/p.jar || exit 1
cd /home/user/w/srv; [ -f pid ] && kill $(cat pid) 2>/dev/null; sleep 0.7; rm -rf in out.log web config/claude-control/bench; mkdir -p config/mods config/claude-control/bench; cp ../plug/p.jar config/mods/claude-control.jar
[ "$1" = - ] || cp "$1" config/claude-control/bench/list.txt
mkfifo in; setsid nohup sh -c 'exec 3<>in; echo $$ > pid; exec java -Xmx320m -XX:+UseSerialGC -jar ../dl/server-release.jar <&3 > out.log 2>&1' >/dev/null 2>&1 &
sleep 4; printf 'config port 6570\nconfig logging off\nclaude bench on\n' > in; sleep ${2:-20}; sed 's/\x1b\[[0-9;]*m//g' out.log | tail -n +4 | tail -40
