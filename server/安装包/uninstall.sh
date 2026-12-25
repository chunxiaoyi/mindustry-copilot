#!/bin/bash
# 卸载测试服。存档和 Java 会先问，直接回车就是留着。装到一半的也能撤。
set -u; umask 022
export LC_ALL=C.UTF-8
OPT=/opt/mindustry; DATA=/var/lib/mindustry; CONF=/etc/mindustry; UNITS=/etc/systemd/system
[ "$(id -u)" = 0 ] || { echo "要用 sudo"; exit 1; }
[ -e $OPT/.claude-mindustry ] || { echo "没找到我装的东西，什么都没动。"; exit 0; }
yes_to(){ local a=""; [ -t 0 ] && read -rp "$1" a; [ "$a" = "$2" ]; }
PKG=$(cat $OPT/.java-package 2>/dev/null); [ -e $OPT/.made-user ] && MADE=1 || MADE=0

[ -x $OPT/mindustry ] && [ -f $OPT/nginx_add.py ] && $OPT/mindustry web off
systemctl disable --now mindustry-pull.timer >/dev/null 2>&1; rm -f $UNITS/mindustry-pull.timer $UNITS/mindustry-pull.service
if [ -f $UNITS/mindustry.service ]; then
  systemctl disable --now mindustry.service mindustry.socket >/dev/null 2>&1
  rm -f $UNITS/mindustry.service $UNITS/mindustry.socket; systemctl daemon-reload; systemctl reset-failed mindustry.service 2>/dev/null
fi
[ "$(readlink /usr/local/bin/mindustry 2>/dev/null)" = $OPT/mindustry ] && rm -f /usr/local/bin/mindustry
rm -rf /opt/mindustry /etc/mindustry /run/mindustry /run/mindustry-pending
echo "✓ 服务器停了，程序、设置和开机自启都删了。"

if [ -e $DATA/.claude-mindustry ]; then
  N=$(ls $DATA/config/saves/*.msav 2>/dev/null | grep -vc -- '-backup.msav$')
  if yes_to "存档（$N 份）和名单也删吗？删了找不回来。要删就打 delete，直接回车留着：" delete; then rm -rf /var/lib/mindustry; echo "✓ 存档也删了。"
  else chown -R -h root:root $DATA; chmod 700 $DATA; echo "· 存档留在 $DATA/config/saves，重装会自动接上。要删：sudo rm -rf $DATA"; fi
fi
[ $MADE = 1 ] && userdel mindustry 2>/dev/null
if [ -n "$PKG" ]; then
  if yes_to "Java（$PKG）是我装的，也卸掉吗？别的程序要用就留着。要卸打 y，直接回车留着：" y; then apt-get remove -y --purge "$PKG" >/dev/null && echo "✓ Java 卸了。顺带装进来的小东西：sudo apt autoremove"
  else echo "· Java 留着。要卸：sudo apt remove $PKG"; fi
fi
echo "云服务商的安全组里放行的 6567 记得自己关掉。"
