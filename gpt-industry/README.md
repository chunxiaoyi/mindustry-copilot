# 纯发展 AI 与本机观战

用于 Mindustry v160.9 的独立实验。这个目录包含有限资源、无敌军条件下的生产规划源码、游戏命令适配层和本机观战主机。它不改动仓库根目录的模组或线上服务器。

- `game/industry` 负责选矿、建厂、物资预留、配水、供电、运输与多机甲施工。兵厂支持独影、幻型、巨像、脉冲星和恒星，助手可借用巨像施工后归还。采矿任务按单位能力、库存与工程欠料分配。工厂按本地目录加载，选型时考虑供料与回程。
- `mod/industry` 提供游戏命令适配。仅观战的主机直接使用游戏层，在独立配置中运行。
- `watch/server` 提供仅回环地址监听的观战主机、内存接入检查和同局网页。首次有游戏观众加入时开始，最后一名游戏观众离开后暂停。

## 回核带选线

新增的普通带和钛带在选择回程时优先沿已完工、同向且仍受控的传送带并行铺设。相邻线各自运货，选路优惠不减少建材报价。独立爆钻的回程尽量避矿，缺料时仍会比较可行的跨矿路径。协建时会重新读取已确认工地的剩余付款。

## 编译检查

用 JDK 24、目标 Java 17 和自行取得的 v160.9 原版 server-release.jar。在本目录的 PowerShell 中执行下面的命令。先把环境变量 `MINDUSTRY_SERVER` 指向该 JAR 的完整路径。

```powershell
$src = (Get-ChildItem -Path game,mod,watch/server -Recurse -File -Filter *.java).FullName
javac -encoding UTF-8 -proc:none --release 17 -classpath $env:MINDUSTRY_SERVER -d build/classes $src
```

## 运行所需的本地资料

本分支只发布源代码。玩家蓝图、目录清单、地图、存档、实验数据和已打包模组均未包含。编译检查无需这些资料。没有本地目录时，依赖蓝图的工厂和水电方案不可用，不能复现含这些方案的实局。

自行准备有使用权的资料时，游戏层在类路径的 `industry/` 下读取 `factories.tsv`、按模块编号命名的 `module-<id>.msch` 和可选的 `module-WaterMini.msch`。兵厂也使用本地模块资源，见 `Airframe.java` 和 `Hangars.java`。产业和供电的接口校验见 `FactoryLibrary.java` 与 `WaterPower.java`。观战主机从独立工作目录的上一级读取 `live.html`、`maps.tsv` 和 `maps/<编号>.msav`。地图表每行四列，依次为编号、文件 SHA-256、特殊图标志和显示名，用制表符分隔。地图须符合主机对阵营、无敌军、禁用世界处理器、有限资源和共享库存的检查。

请将观战工作目录与游戏配置分开。观战主机只在本机提供服务。反馈包可能包含局面和留言，请始终留在本机。

## 固定观战版本

在仓库根目录使用 Python 3.10 或更新版本。准备工具只写入独立目录并执行不监听端口的观战自检。它不会启动、替换或停止正在运行的主机。

首次选版前，先用以下环境变量指向自己的本机资料。请使用绝对路径和可信的构建归档。公开源码不含这些输入。

| 环境变量 | 内容 |
|---|---|
| `MINDUSTRY_SERVER` | v160.9 原版服务端 JAR |
| `MINDUSTRY_MAP_PACK` | 含 `development.json`、`special-maps.json` 与 `maps/` 的开发图目录 |
| `MINDUSTRY_ARCHIVE` | 已完成的开发批次、模组构建和本机选版清单的父目录 |

开发批次须包含构建清单、游戏和实验器 JAR、汇总，以及同一张图的主动局与空闲对照。两局须有效、跑满设定时长且使用相同的助手数量。选用零库存下限、无额外消耗、1 至 28 名助手的批次。模组构建须包含配套的构建清单、游戏层、命令层和合并包。具体字段见 [mainline.py](watch/mainline.py) 和 [local.py](watch/local.py)。

首次选版或主动换版时，在 PowerShell 中把 `$batch`、`$mod` 设为归档内的两个目录名，`$slot` 设为批次内的图号。通过文件校验和观战自检后，工具才替换归档内的 `releases/latest.json`。

```powershell
python -B -X utf8 gpt-industry/watch/server/prepare.py --select $batch $mod $slot
```

之后无参数准备将读取这份清单，核对文件和原始验收结果，重新执行自检。失败时停止，不会回退到按时间搜索目录。只复验其他版本时传入三个参数并省略 `--select`。

```powershell
python -B -X utf8 gpt-industry/watch/server/prepare.py
```

自检通过后，工具在输出目录写入 `launch.json`。需要启动新实例时，在该目录下的 `host` 中将清单的 `args` 数组作为参数传给 Java。运行中的对局继续使用已加载的版本。

以下单元测试使用临时模拟数据，无需游戏、地图或已选版本。

```powershell
python -B -X utf8 -m unittest discover -s gpt-industry/watch -p test_mainline.py
```
