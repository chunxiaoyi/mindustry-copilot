#!/bin/sh
# srv.sh start | srv.sh <控制台命令…>
cd ~/net/server
if [ "$1" = start ]; then
  rm -f in; mkfifo in; (sleep 100000 > in &) 
  unset JAVA_TOOL_OPTIONS
  nohup java -Xmx1200m -jar ~/w/server-release.jar < in > log 2>&1 &
  exit
fi
pgrep -f 'jar /root/w/server-release.jar' >/dev/null || { echo SERVER DOWN; tail -30 log | cut -c1-200; exit 1; }
n=$(wc -l < log); timeout 5 sh -c 'printf "%s\n" "$1" > in' _ "$*"; sleep ${W:-1.5}; tail -n +$((n+1)) log | sed 's/\x1b\[[0-9;]*m//g' | cut -c1-${C:-900}
