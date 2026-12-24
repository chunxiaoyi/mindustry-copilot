# 测试台用法（蓝图库组，2026-12-25）

真的 160.9 游戏逻辑（server-release.jar 里的类），在平地上放一张蓝图，接上进料口、出料口、水、电，一 tick 一 tick 跑，量产量。不开窗口，一张几秒。

## 怎么装
- 要：JDK 17 以上、`server.jar`（v160.9 的 server-release.jar）。目录照 `~/bp/srv/server.jar`、`~/bp/bench/`；换地方就改 `bench/mk.sh`、`bench/b.sh` 里的路径。Windows 上 `Main.java` 里写死的 `/tmp` 数据目录要改。
- `bench/mk.sh` 编译；`bench/b.sh 命令 …` 运行。中文路径靠 `LC_ALL=C.UTF-8` 和 `-Dsun.jnu.encoding=UTF-8`，b.sh 里都带了。

## 命令
| 命令 | 干什么 |
|---|---|
| `b.sh map a.msch` | 画字符图，看布局（左下角 0,0） |
| `b.sh text a.msch` | 逐块列出：方块 x y 朝向 配置 |
| `b.sh info a.msch` | 尺寸、造价、方块数 |
| `b.sh make a.txt a.msch` | 把 text 格式变回蓝图；bench 也能直接吃 .txt |
| `b.sh bench [选项] a.msch` | 自动找口、接料、跑、输出一行 JSON |
| `b.sh serve` | 从标准输入一行一张：`选项\t选项\t文件`，批量用 |

## bench 选项
- 自动模式不给 in/out 就行。它会自己试哪个口进什么、核心贴哪里。
- `tests=0` 不做断料断电测试（快）；`dump=1` 把每座建筑最后的状态打到 stderr（eff=在不在干活，{} 里是存货，idle=产物满了或不缺，pw=供电）；`debug=1` 打印试过的核心位置。
- `core=nucleus@x,y`（shard/foundation/nucleus，x,y 是核心左下角，用蓝图坐标），`core=none`。
- `floor=sand-floor|darksand|shale…` 整块地面；`ore=thorium` 钻头底下的矿；`pump=deep-water|tar…` 泵底下。
- 手动接口（给了任何一个就不自动找）：`in=外格x,y>蓝图格x,y:sand*2+coal*1;…`（`*` 后是比例，再加 `:40` 是每秒上限）、`out=x,y;…`、`liq=外格>蓝图格:water;…`、`rawout=1` 允许原料从出口流走。
- `planet=serpulo|erekir|mix`；两边科技混用的图自动用 mix。
- `limit=秒` 单张最多算多久；`units=mono:2` 给处理器放几只单位。

## 输出怎么看
`main` 主产物，`main_per_min` 每分钟（电和液体是每秒）；`ports` 每个口在哪、过了多少；`busy` 每种机器忙的比例；`tests` 里 after_10min=十分钟后还剩几成，no_X=断一分钟 X 再给、两分钟后回到几成，out_blocked/no_power 同理；`notes` 里 no way in for X=没找到 X 的入口，needs a hand start=要先手动喂一点产物才转得起来，needs outside power=要外电启动。

## 老版本对照
`BV=v145 ver/b.sh bench …`：同一个测试台编译到老版 server.jar 上（v139、v141、v145、v146、v149 都从官方发布页下的）。同一张图、同一套接法，新老各跑一遍：老的也只有这么多，说明是没接对或本来就这样；老的正常、新的少，才是版本问题。`ver/diff.py v145 v160.9 [正则]` 直接比两个 jar 里每种方块的数值。

## 已知的坑（都是踩过的）
- 塑钢带要再接一节塑钢带才会往外卸货，末端直接接别的什么都出不来。
- 质驱收混料：某一种料多一点点就会把 120 格塞满卡死，要按比例或分开送。
- 冷冻液厂的储罐，进水的和出货的长得一样，接反就零产量。
- 相织布大厂（E 科技）要先往热源里手动塞几块布才转。
- 冲击堆要几分钟预热，要外电启动。
- 卸载器能从机器里往外抽原料，几台机器共用一个料口是正常设计，不是 bug。
