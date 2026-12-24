B=/var/lib/mindustry/config/claude-control/bench
printf 'map Labyrinth survival 3 all\nmap Maze survival 3 all\nmap Fork survival 3 all\nmap Islands survival 3 solo\nmap Glacier attack 3 all\n' > $B/list.txt
echo '{"x":1}' >/dev/null
for i in 1 2 3 4 5 6; do
  for k in $(seq 1 60); do M=$(grep '^running=' $B/state | cut -c1-60); [ -n "$M" ] && [ "$M" != "$L" ] && break; sleep 1; done; L=$M
  echo "$i 正在打 $M"; [ -z "$M" ] && break
  sleep 1; systemctl kill -s KILL mindustry; sleep 3
done
sleep 12; mindustry bench; mindustry status | head -4; systemctl show mindustry -p ActiveState -p NRestarts; tail -6 /var/lib/mindustry/web/results.jsonl | cut -c1-260; cat /var/lib/mindustry/web/now.json; cat /var/lib/mindustry/.starts | wc -l
