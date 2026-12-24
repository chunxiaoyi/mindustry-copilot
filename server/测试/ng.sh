u(){ curl -sk -o /tmp/o -w "%{http_code}" --path-as-is --resolve example.org:443:127.0.0.1 "$@"; }
echo "首页 $(u https://example.org/) $(cat /tmp/o)"
echo "成绩页 $(u https://example.org/mindustry/) $(head -c 60 /tmp/o)"
echo "now $(u https://example.org/mindustry/now.json) $(cat /tmp/o | head -c 100)"
for p in /mindustry../config/settings.bin /mindustry/../config/settings.bin /mindustry/%2e%2e/config/settings.bin /mindustry/..%2fconfig/settings.bin; do echo "$p $(u https://example.org$p)"; done
echo "POST $(u -X POST https://example.org/mindustry/now.json) DELETE $(u -X DELETE https://example.org/mindustry/now.json) /mindustry $(u https://example.org/mindustry)"
echo "-- 再挂一次"; mindustry web on; echo "-- 摘掉"; mindustry web off; cmp /etc/nginx/sites-available/site /opt/mindustry/nginx-backup/$(ls /opt/mindustry/nginx-backup | head -1) && echo 和原来一模一样; echo "摘掉后 $(u https://example.org/mindustry/now.json) 首页 $(u https://example.org/)"
echo "-- 配置本来就坏"; echo "garbage here" > /etc/nginx/conf.d/x.conf; mindustry web on </dev/null | head -3; rm /etc/nginx/conf.d/x.conf
echo "-- 看不懂的写法"; cp /etc/nginx/sites-available/site /tmp/s; sed -i 's/^    listen 443 ssl;   # tls/&/; 7s/server {/server { listen 443 ssl;/' /etc/nginx/sites-available/site; sed -i '8d' /etc/nginx/sites-available/site; nginx -t 2>&1 | tail -1; echo y | mindustry web on 2>&1 | tail -14 | head -3; cp /tmp/s /etc/nginx/sites-available/site
echo "-- 打 n"; echo n | mindustry web on | tail -1; cmp /tmp/s /etc/nginx/sites-available/site && echo 没动
echo y | mindustry web on | tail -2 | head -1
