# Mindustry 测试服，装和用

给 Debian 13 / Ubuntu，1 核 1 GB 就能开。装好以后算法自己一局接一局打，不用开着游戏。

## 装，或者换新版（照着复制，尖括号里换成你的）
1. 在你电脑上传过去：`scp mindustry-server.zip <用户名>@<公网IP>:`
2. 登上去解压：`python3 -m zipfile -e mindustry-server.zip .`
3. 装：`sudo bash mindustry-server/install.sh`

第 3 步会问一次要不要把成绩页加进你的 nginx，先给你看要加哪几行，打 `y` 才动；检查不过它自己还原。
换新版也是这三步，名单、存档、成绩都留着。新版跑不稳会自动退回上一版；想自己退：`sudo mindustry update back`。这是第一份带算法的，还没有上一版可退；只想让算法停手就打 `sudo mindustry bench off`，服务器照常开着。

第一次装的话，还要放行 6567 的 TCP 和 UDP（云服务商的安全组，加上机器自己的防火墙），然后在游戏里连一次 `<公网IP>:6567`，被挡下来以后在服务器上打 `sudo mindustry allow` 挑自己，再连一次就进去了。朋友来也是这样。

## 擂台
| 想做的事 | 命令 |
|---|---|
| 现在打到哪 | `sudo mindustry bench` |
| 停、再开 | `sudo mindustry bench off`、`sudo mindustry bench on` |
| 最近的成绩（可以直接贴给我） | `sudo mindustry results` |
| 成绩页挂上、去掉 | `sudo mindustry web on`、`sudo mindustry web off` |

- 你随时能进去看，它不停也不踢人。你动手盖了东西，那局只是不算进成绩。
- 打哪些图写在 `/var/lib/mindustry/config/claude-control/bench/list.txt`，一行一局，改完下一局就生效。
- 开擂台时会把当时那局存成 `before-bench`。想自己玩：`bench off`，再 `sudo mindustry load before-bench` 或者 `map` 换图。
- 一小时崩满 5 次它就自己停手，不会一直重开；`sudo mindustry status` 第一行写着为什么。

## 平时用
| 想做的事 | 命令 |
|---|---|
| 看谁在线、第几波 | `sudo mindustry status` |
| 换图 | `sudo mindustry map Glacier attack`（有哪些图：`sudo mindustry maps`；也可以给一个 .msav 地图文件） |
| 读存档 | `sudo mindustry load <存档名>`（有哪些：`sudo mindustry saves`；也可以给一个 .msav 存档文件） |
| 控制台命令 | `sudo mindustry cmd say 你好` |
| 看日志 | `sudo mindustry log -f` |

换图和读档前会先把现在这局存成 `before-switch`。换的时候在线的人会掉线，重新进就行。

## 出错了
把 `sudo mindustry report` 打出来的整段贴给我，里面已经去掉 IP 和玩家 ID。安装时停住的话，它自己会打出要贴的那一段。

## 撤掉
`sudo mindustry uninstall`，装到一半也能撤的是 `sudo bash mindustry-server/uninstall.sh`。成绩页那几行会一起从 nginx 里拿掉。存档和 Java 会先问，直接回车就是留着。安全组的规则要你自己关。

## 它在机器上放了什么
- 程序 `/opt/mindustry`，设置 `/etc/mindustry`（长期改设置改 `startup.txt`），存档 `/var/lib/mindustry/config/saves`，成绩页 `/var/lib/mindustry/web`
- 一个叫 mindustry 的低权限账号，只能写自己的数据目录；开机自启，崩了自动重开
- 只从两处下载：系统自带软件源的 Java 21，和 GitHub 上 Mindustry 官方的 160.9 服务器（核对 sha256）。算法就在 zip 里
- 成绩页谁拿到网址都能看，上面只有图名和数字，没有 IP、玩家名、ID 和存档
- 没有开远程控制口；算法只走玩家能走的路，盖东西照样花料花时间，不作弊
