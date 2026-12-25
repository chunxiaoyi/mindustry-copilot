u(){ curl -sk -o /tmp/o -w "%{http_code}" --path-as-is --resolve example.org:443:127.0.0.1 "$@"; }
mindustry update /root/new.zip > /tmp/up 2>&1 </dev/null; echo "升级 RC=$?"
echo "-- 摘掉"; mindustry web off; sleep 2; echo "摘掉后 $(u https://example.org/mindustry/now.json) 首页 $(u https://example.org/)"
echo "-- 挂上"; echo y | mindustry web on; echo "成绩页 $(u https://example.org/mindustry/) now $(u https://example.org/mindustry/now.json) 首页 $(u https://example.org/)"
runuser -u mindustry -- ln -s /etc/hostname /var/lib/mindustry/web/evil.txt; echo "链接 $(u https://example.org/mindustry/evil.txt)"; runuser -u mindustry -- unlink /var/lib/mindustry/web/evil.txt
echo "上级 $(u https://example.org/mindustry/..%2fconfig/settings.bin) $(u https://example.org/mindustry../config/settings.bin)"
