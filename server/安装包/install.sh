#!/bin/bash
# 装 Mindustry 160.9 测试服。用法：sudo bash install.sh   再跑一次也没事。
set -Eeuo pipefail; umask 022
export LC_ALL=C.UTF-8 DEBIAN_FRONTEND=noninteractive NEEDRESTART_SUSPEND=1
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
URL=https://github.com/Anuken/Mindustry/releases/download/v160.9/server-release.jar
SHA=426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d
OPT=/opt/mindustry; DATA=/var/lib/mindustry; CONF=/etc/mindustry; UNITS=/etc/systemd/system
STEP="准备"; CHANGED=0; TOUCHED=0

[ "$(id -u)" = 0 ] || { echo "要用 sudo：sudo bash $0"; exit 1; }
LOG=$(mktemp /tmp/mindustry-install.XXXXXX)
mask(){ sed -E -e 's/[0-9]{1,3}(\.[0-9]{1,3}){3}/<IP>/g' -e 's/([0-9a-fA-F]{0,4}:){4,}[0-9a-fA-F]{0,4}/<IP>/g' -e 's#[A-Za-z0-9+/]{16,}={1,2}#<ID>#g'; }
fail(){
  trap - ERR
  echo; echo "✗ 停在这一步：$STEP"; echo "  $*"
  if [ $TOUCHED = 0 ]; then echo "  机器上什么都没改。"; else echo "  已经改的一行撤掉：sudo bash $HERE/uninstall.sh"; fi
  echo; echo "把下面这段贴给 Claude（没有 IP 和玩家 ID）："; echo "----- 从这里开始复制 -----"
  { echo "步骤：$STEP · $*"; . /etc/os-release; echo "$PRETTY_NAME · 内核 $(uname -r) · $(nproc) 核"
    free -m | awk '/Mem/{printf "内存 %d MB，可用 %d MB\n", $2, $7}'
    tail -n 25 "$LOG"; } 2>&1 | mask
  if [ -x $OPT/mindustry ] && [ -f $UNITS/mindustry.service ]; then $OPT/mindustry report | grep -v -- '^-----' || true; fi
  echo "----- 到这里 -----"
  exit 1
}
trap 'fail "第 $LINENO 行的命令出错了"' ERR
step(){ STEP=$1; echo "· $1"; echo "== $1" >> "$LOG"; }
run(){ echo "\$ $*" >> "$LOG"; "$@" >> "$LOG" 2>&1; }
put(){ # 内容不一样才换，换了才需要重启
  if ! cmp -s "$1" "$2"; then install -m "$3" -o root -g root "$1" "$2"; CHANGED=1; fi
}
port_line(){ ss -Hlntup "sport = :6567" 2>/dev/null | sed -n 1p || true; }

step "先检查，不动任何东西"
for f in mindustry mindustry.service mindustry-pull.service mindustry-pull.timer startup.txt mindustry.conf nginx_add.py; do [ -f "$HERE/files/$f" ] || fail "安装包不完整，少了 files/$f，重新解压一次"; done
[ -d /run/systemd/system ] || fail "这台机器不是用 systemd 开机的，装不了"
command -v apt-get >/dev/null || fail "只支持 Debian 和 Ubuntu"
exec 9>/run/mindustry-install.lock; flock -n 9 || fail "另一个窗口里还有一个安装脚本在跑，先在那边按 Ctrl-C 停掉它"
# 0 没在跑；1 跑得好好的；2 我装的那份卡在开服或关服那一步
case "$(systemctl show mindustry.service -p ActiveState --value 2>/dev/null)" in active) WAS_RUNNING=1;; activating|deactivating|reloading) WAS_RUNNING=2;; *) WAS_RUNNING=0;; esac
[ -e $OPT/.claude-mindustry ] || WAS_RUNNING=0
if [ ! -e $OPT/.claude-mindustry ]; then
  for d in $OPT $CONF $UNITS/mindustry.service /usr/local/bin/mindustry; do [ ! -e $d ] || fail "$d 已经有了，不是我装的，不敢动它"; done
  [ ! -e $DATA ] || [ -e $DATA/.claude-mindustry ] || fail "$DATA 已经有了，不是我装的，不敢动它"
  ! id mindustry >/dev/null 2>&1 || fail "已经有一个叫 mindustry 的账号，不是我建的，不敢动它"
fi
AVAIL=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo); TOTAL=$(awk '/MemTotal/{print int($2/1024)}' /proc/meminfo)
if [ $WAS_RUNNING != 0 ]; then U=$(systemctl show mindustry.service -p MemoryCurrent --value); if [[ $U =~ ^[0-9]+$ ]]; then AVAIL=$((AVAIL + U / 1048576)); fi; fi
DISK=$(df -m --output=avail /var | tail -n 1 | tr -d ' ')
echo "  内存 ${TOTAL} MB，能用 ${AVAIL} MB；磁盘剩 ${DISK} MB；$(nproc) 核"
[ "$AVAIL" -ge 330 ] || fail "能用的内存只剩 ${AVAIL} MB，至少要 330 MB。先停掉别的东西再来"
[ "$AVAIL" -ge 560 ] || echo "  内存偏紧：能装能开，但只给游戏一小份，图大了会不够。腾出来以后 mindustry restart 就会自动多用。"
[ "$DISK" -ge 1200 ] || fail "磁盘只剩 ${DISK} MB，至少要 1200 MB"
if [ $WAS_RUNNING = 0 ] && P=$(port_line) && [ -n "$P" ]; then fail "6567 端口已经被别的程序占了：$(sed -E 's/.*users:\(\("([^"]*)".*/\1/' <<<"$P")。先弄清楚那是什么"; fi

step "Java（只从系统自带的软件源装）"
has(){ local t; t=$(cat); grep -qE -- "$1" <<<"$t"; }  # 先收完再找：直接接 grep -q 会把前面的命令掐断，被当成出错
java_ok(){ [ -x "$1" ] && "$1" -version 2>&1 | has 'version "(1[7-9]|2[0-9])'; }
find_java(){ local j; for j in /usr/lib/jvm/java-21-openjdk-*/bin/java /usr/lib/jvm/java-25-openjdk-*/bin/java /usr/lib/jvm/java-17-openjdk-*/bin/java; do if java_ok "$j"; then echo "$j"; return; fi; done; }
JAVA=$(find_java)
# 上次装到一半断过线：Java 在，但系统里没登记装完，就让 apt 接着装完
if P=$(cat $OPT/.java-package 2>/dev/null) && ! dpkg-query -W -f '${Status}' "$P" 2>/dev/null | has 'install ok installed'; then JAVA=""; run dpkg --configure -a || true; fi
if [ -z "$JAVA" ]; then
  APT=(apt-get -o DPkg::Lock::Timeout=180 -o APT::Get::AutomaticRemove=false)
  run "${APT[@]}" update || echo "  有软件源没刷新成功，先用能用的继续"
  PKG=""; for p in openjdk-21-jre-headless openjdk-17-jre-headless; do
    if apt-cache policy $p 2>/dev/null | has 'Candidate: [0-9]'; then PKG=$p; break; fi; done
  [ -n "$PKG" ] || fail "软件源里找不到 openjdk-21-jre-headless。先跑一次 sudo apt update 看看有没有报错"
  echo "  要装 $PKG，几十到一百多 MB"; TOUCHED=1
  mkdir -p $OPT; touch $OPT/.claude-mindustry; echo $PKG > $OPT/.java-package
  run "${APT[@]}" install -y --no-install-recommends $PKG || fail "$PKG 没装上，原因在下面的日志里"
  JAVA=$(find_java); [ -n "$JAVA" ] || fail "装完了却找不到 Java"
fi
echo "  $("$JAVA" -version 2>&1 | sed -n /version/p)"

step "官方 160.9 服务器"
TOUCHED=1; mkdir -p $OPT; chmod 755 $OPT; touch $OPT/.claude-mindustry
good(){ [ -f "$1" ] && [ "$(sha256sum < "$1" | cut -d' ' -f1)" = $SHA ]; }
if ! good $OPT/server-release.jar; then
  rm -f $OPT/.part
  if good "$HERE/server-release.jar"; then cp "$HERE/server-release.jar" $OPT/.part
  else run curl -fL --retry 4 --connect-timeout 20 -o $OPT/.part "$URL" || fail "从 GitHub 下载失败。也可以自己下好 $URL ，放到 $HERE/ 里再跑一次"; fi
  good $OPT/.part || { rm -f $OPT/.part; fail "下载的文件和官方的对不上（sha256 不一样），没有用它。再跑一次试试"; }
  chmod 644 $OPT/.part; mv -f $OPT/.part $OPT/server-release.jar; CHANGED=1
fi
echo "  sha256 对得上"

step "低权限账号和数据目录"
srv(){ runuser -u mindustry -- "$@"; }   # 数据目录里的东西都用它自己的账号碰，root 不伸手
if ! id mindustry >/dev/null 2>&1; then run useradd --system --user-group --home-dir $DATA --no-create-home --shell /usr/sbin/nologin mindustry; touch $OPT/.made-user; fi
[ -d $DATA ] || mkdir $DATA
if [ "$(stat -c %U $DATA)" != mindustry ]; then chown -R -h mindustry:mindustry $DATA; fi
chmod 711 $DATA   # 别人只能路过去看成绩页，列不出也读不了别的
srv touch $DATA/.claude-mindustry

step "开服脚本、设置和 systemd"
mkdir -p $CONF; T=$(mktemp -d)
sed "s#@JAVA@#$JAVA#" "$HERE/files/mindustry.conf" > "$T/conf"
if ((TOTAL >= 1900)); then M=$((TOTAL >= 3500 ? 1600 : 1000))M; else M=620M; fi
sed "s#@MEM_MAX@#$M#" "$HERE/files/mindustry.service" > "$T/service"
put "$HERE/files/mindustry" $OPT/mindustry 755
put "$HERE/uninstall.sh" $OPT/uninstall.sh 755
put "$HERE/files/nginx_add.py" $OPT/nginx_add.py 644
if [ -f "$HERE/files/claude-control.jar" ]; then
  put "$HERE/files/claude-control.jar" $OPT/claude-control.jar 644
  srv mkdir -p $DATA/config/mods
  L=$DATA/config/mods/claude-control.jar; [ "$(readlink $L 2>/dev/null)" = $OPT/claude-control.jar ] || { srv ln -sfn $OPT/claude-control.jar $L; CHANGED=1; }
fi
# 这两个你可能改过，有了就不覆盖
[ -f $CONF/mindustry.conf ] || put "$T/conf" $CONF/mindustry.conf 644
[ -f $CONF/startup.txt ] || put "$HERE/files/startup.txt" $CONF/startup.txt 644
grep -q "^JAVA=$JAVA$" $CONF/mindustry.conf || { sed -i "s#^JAVA=.*#JAVA=$JAVA#" $CONF/mindustry.conf; CHANGED=1; }
put "$T/service" $UNITS/mindustry.service 644
C=$CHANGED; for f in mindustry-pull.service mindustry-pull.timer; do put "$HERE/files/$f" $UNITS/$f 644; done; CHANGED=$C   # 这两个换了不用重启服务器
if [ -f $UNITS/mindustry.socket ]; then   # 第一版用的控制台口，现在不用了
  run systemctl stop mindustry.service || true; run systemctl disable --now mindustry.socket || true; rm -f $UNITS/mindustry.socket; CHANGED=1; WAS_RUNNING=0
fi
rm -rf "$T"
[ -e /usr/local/bin/mindustry ] || ln -s $OPT/mindustry /usr/local/bin/mindustry
run systemctl daemon-reload
run systemctl enable mindustry.service

step "开服（一核的机器要等十几秒到一分钟）"
srv rm -f $DATA/.starts; systemctl reset-failed mindustry.service 2>/dev/null || true
bad(){ # 新版不行就自动退回最近一份好好装上过的：current 只在装成以后才换
  local b=$OPT/current; diff -rq "$HERE" $b >/dev/null 2>&1 && b=$OPT/prev
  if [ -f $b/install.sh ] && [ "$HERE" != $b ] && [ -z "${NO_BACK:-}" ]; then
    trap - ERR; echo; echo "✗ 新的一版不行：$1。把下面这段贴给 Claude："; $OPT/mindustry report || true
    echo; echo "自动退回上一版："; flock -u 9; exec 9>&-
    if NO_BACK=1 bash $b/install.sh; then echo; echo "✗ 新的没装上（$1），✓ 已经退回上一版，照常在跑。把上面那段贴给 Claude。"; else echo; echo "✗ 新的没装上，退回也没成。把上面那段贴给 Claude。"; fi; exit 1
  fi
}
if [ $WAS_RUNNING = 1 ] && [ $CHANGED = 0 ]; then echo "  已经在跑，也没有东西要更新，不重启"
elif [ $WAS_RUNNING = 1 ]; then echo "  有更新，先存档再重启"; run systemctl restart mindustry.service || { bad "重启没成功"; fail "重启没成功"; }
elif [ $WAS_RUNNING = 2 ]; then echo "  上次卡在开服那一步，关掉重来"; run systemctl stop mindustry.service || true; run systemctl start mindustry.service || { bad "服务没起来"; fail "服务没起来"; }
else run systemctl start mindustry.service || { bad "服务没起来"; fail "服务没起来"; }; fi
[ -n "$(port_line)" ] || { bad "6567 没开"; fail "服务在跑，但 6567 没开"; }

step "核对白名单真的开着"
$OPT/mindustry cmd config whitelist | tee -a "$LOG" | has "currently true" || { systemctl stop mindustry.service; fail "白名单没开，先把服务器关了"; }

if [ -f $OPT/claude-control.jar ]; then
  step "算法和擂台"
  for i in 1 2 3 4 5 6; do H=$($OPT/mindustry claude health 2>>"$LOG" || true); [[ $H == *"health ok"* ]] && break; sleep 2; done
  if [[ $H == *"health ok"* ]]; then
    # 头一次装，或者上次是自己停手、这次换了新的：开起来。你手动关的就不动
    B=$DATA/config/claude-control/bench/state
    if [ ! -f $B ] || { [ $CHANGED = 1 ] && srv grep -q '^halted=.' $B; }; then $OPT/mindustry bench on >> "$LOG" 2>&1 || true; fi
    N=$(systemctl show mindustry.service -p MainPID --value); echo "  装上了，看它跑 30 秒"; sleep 30
    H=$($OPT/mindustry claude health 2>>"$LOG" || true); echo "$H" >> "$LOG"
    E=$(sed -n 's/.*errors \([0-9]*\).*/\1/p' <<<"$H")
    [ "$N" = "$(systemctl show mindustry.service -p MainPID --value)" ] && [ "${E:-999}" -lt 50 ] || H=bad
  fi
  if [[ $H != *"health ok"* ]]; then
    bad "算法没跑稳"
    systemctl stop mindustry.service || true; srv rm -f $DATA/config/mods/claude-control.jar; rm -f $OPT/claude-control.jar; systemctl start mindustry.service || true
    fail "算法没跑稳，已经拿掉了，服务器照常开着"
  fi
fi

# 自动更新：除非你关过，装好就开着
if [ -f $OPT/claude-control.jar ] && [ ! -e $OPT/.no-autoupdate ]; then run systemctl enable --now mindustry-pull.timer || true; fi

# 留一份这次的安装包，好退回来
if ! diff -rq "$HERE" $OPT/current >/dev/null 2>&1; then
  T=$(mktemp -d $OPT/.new.XXXXXX); cp -r "$HERE/." "$T/"; rm -f "$T/server-release.jar"; chmod 755 "$T"
  if [ -d $OPT/current ]; then rm -rf /opt/mindustry/prev; mv $OPT/current $OPT/prev; fi
  mv "$T" $OPT/current
fi

WALL=""
if command -v ufw >/dev/null && ufw status 2>/dev/null | has "Status: active"; then WALL="sudo ufw allow 6567"; fi
if systemctl is-active --quiet firewalld 2>/dev/null; then WALL="sudo firewall-cmd --permanent --add-port=6567/tcp --add-port=6567/udp && sudo firewall-cmd --reload"; fi
trap - ERR; rm -f "$LOG"
echo; echo "✓ 装好了，开机会自己起来，崩了会自己重开。"
$OPT/mindustry status || true
if [ -f $OPT/claude-control.jar ]; then
  echo; if srv grep -q '^on=true' $DATA/config/claude-control/bench/state; then echo "擂台开着，算法一局接一局自己打。关掉：sudo mindustry bench off"; else echo "擂台关着。打开：sudo mindustry bench on"; fi
  if systemctl is-active --quiet mindustry-pull.timer; then echo "自动更新开着，仓库 main 有新版会自己换上。关掉：sudo mindustry autoupdate off"; fi
  if [ -t 0 ]; then echo; echo "成绩页："; $OPT/mindustry web on || true; elif ! grep -rqs "mindustry begin" /etc/nginx; then echo "成绩页还没挂，挂上：sudo mindustry web on"; fi
fi
[ ! -s $DATA/config/settings.bin ] || ! $OPT/mindustry cmd whitelist 2>/dev/null | has UUID || exit 0
echo; echo "还差你点的几下："
echo "  1. 6567 的 TCP 和 UDP 要放行。游戏里连不上时，去云服务商的控制台看这台机器的安全组，入站规则里加上"
[ -z "$WALL" ] || echo "     这台机器自己也开着防火墙，再跑一句：$WALL"
echo "  2. 游戏里 加入游戏 → 添加服务器 → 填 公网IP:6567，连一次，会被挡下来（这是对的）"
echo "  3. 回到这里打 sudo mindustry allow，挑你自己的名字，再连一次就进去了"
