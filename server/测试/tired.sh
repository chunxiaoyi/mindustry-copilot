S=/var/lib/mindustry/.starts; t=$(date +%s)
echo "== 6 次以后不带算法"; for i in 1 2 3 4 5 6; do echo $((t-i*60)); done > $S; systemctl kill -s KILL mindustry; for i in $(seq 1 40); do sleep 1; systemctl is-active -q mindustry && break; done
journalctl -u mindustry -o cat --no-pager | sed "s/\x1b\[[0-9;]*m//g" | grep "崩了\|stays off\|接着打\|Opened" | tail -4; mindustry claude status; mindustry status | sed -n 1,4p
echo "== 9 次以后彻底停"; for i in 1 2 3 4 5 6 7 8 9; do echo $((t-i*60)); done > $S; systemctl kill -s KILL mindustry; sleep 14; systemctl show mindustry -p ActiveState -p Result; journalctl -u mindustry -o cat --no-pager | grep "停手" | tail -1; mindustry status
echo "== 手动开回来"; mindustry start | tail -3; mindustry bench on; sleep 3; mindustry bench | head -2
