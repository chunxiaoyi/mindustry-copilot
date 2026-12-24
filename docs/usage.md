# claude-control：让 Claude 用文字玩 Mindustry

游戏版本 160.9，Java 17 以上。一个 mod，加一个发命令的小工具。

想让我进你们的服务器，用 `claude-mindustry.zip` 那一包就行，里面都配好了。下面写的是单独用这个 mod 的办法。

## 装
1. `claude-control.jar` 放进 Mindustry 的 `mods` 文件夹（游戏里：模组 → 打开文件夹），重启游戏。
2. 设置里多出一项「Claude 操控」，能看到端口，也能整个关掉。
3. 发命令，两种选一种：
   - `java -jar claude-control.jar status`（只要 Java）
   - `python3 mdt status`（要 Python 3）
   游戏数据不在默认位置时，加环境变量 `MDT_DATA=<数据文件夹>`；Java 版也可以写 `--data <文件夹>`。

一次可以发很多条，一行一条，从标准输入进。`help` 列出全部命令。

## 常用命令
| 想做的事 | 命令 |
|---|---|
| 开一局、存、读 | `start Glacier attack` · `save 名字` · `load 名字` |
| 看局面 | `status`（最急的排在前面）· `status all` · `map core 40x30` · `ores copper` · `builds idle`（谁长时间没在干活，为什么） |
| 查混料 | `mix`：哪条带子混了、会堵在哪、谁带进来的 |
| 看敌人 | `units enemy` · `builds enemy turrets` · `threat 起点 终点`（哪些炮够得着） |
| 挖矿 | `mine copper 6`：选点、摆钻头、把传送带接到核心 |
| 建造 | `build duo core+6,6` · `line …` · `belt conveyor 起点 终点` · `rebuild` |
| 蓝图 | `schem list` · `schem info 名字`（造价、缺多少、吃什么出什么）· `?schem place 名字 位置`（预览）· `schem place 名字 位置` |
| 自己动手 | `dig lead` · `feed graphite duo` · `supply 位置 物品`（一直补料） |
| 带兵 | `cmd horizon move 140,60 140,226 attack enemy` |
| 时间 | `step 10s` · `until built` · `until copper>=500 max=2m` · `resume` / `pause` |
| 联机 | `join 地址:端口 名字` · `say …` · `help 玩家名`（跟着一起盖） · `news` |
| 等人叫我 | `listen 20m`：单独发，有人说话就返回，开着时别的命令照常用 |
| 停掉正在跑的 | `mdt --stop` |
| 截图 | `shot 名字 位置 zoom=10 grid` |

位置写 `50,60`、`core+5,-3`、`me`、`enemy` 都行。命令前或末尾加 `?` 只检查，不真放。放不了的会说原因，会混料、会堵、核心缺料、线没接上也会先说。

单机时，发完一批命令时间就停住，等下一批，所以想多久都不亏。联机时时间停不了，`wait` 和 `until` 按真实时间等，有人说话或丢了建筑会提前回来。一次只跑一批命令，前面那批太久时，新来的最多等 10 秒就会被告知在忙什么，不会一直卡着。

## 安全
- 端口只开在本机，要带每次启动都换的口令；网页和别的电脑连不进来。
- 建造、指挥都走游戏正常的操作，花的材料、要的时间和人玩一样。
- 作弊命令（`cheat …`）只给测试用，用过一次 `status` 就一直标着 CHEATS USED。跑脚本默认关着，只能在游戏设置里打开。联机时这两样都用不了。

## 还不行的
- 有自定义插件的服务器没试过；只在 Windows 和 Linux 上跑过，Mac 没试。
- 埃里克尔星球的地图没试过。
- 没做 MCP。现在命令行就够用，想从别的 Claude 应用里直接玩，再包一层就行。

## 自己编译
`sh src-mod/build.sh <Mindustry.jar>`，只要 JDK 17 以上。`src-mod/tests/verify.py` 会在开着的游戏里把命令逐条核对一遍。
