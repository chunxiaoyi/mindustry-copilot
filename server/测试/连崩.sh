D=/var/lib/mindustry; mindustry start | head -3; mindustry bench on; n=$(date +%s)
runuser -u mindustry -- sh -c "for i in 1 2 3 4 5 6 7 8 9; do echo $n; done > $D/.starts"
systemctl kill -s KILL mindustry; for i in $(seq 40); do [ "$(systemctl show mindustry -p ActiveState --value)" = failed ] && break; sleep 1; done
systemctl show mindustry -p ActiveState -p Result -p ExecMainStatus; a=$(wc -l < $D/.starts); sleep 15; echo "15 秒后：$(systemctl show mindustry -p ActiveState --value)，又起了 $(( $(wc -l < $D/.starts) - a )) 次"; journalctl -u mindustry -n 4 -o cat --no-pager; mindustry status; mindustry report | tail -8
echo "-- 手动开"; mindustry start | head -5; mindustry bench
