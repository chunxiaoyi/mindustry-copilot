# 纯发展 AI 与本机观战

用于 Mindustry v160.9 的独立实验。这个目录包含有限资源、无敌军条件下的生产规划源码、游戏命令适配层和本机观战主机。它不改动仓库根目录的模组或线上服务器。

- `game/industry` 负责选矿、建厂、物资预留、配水、供电、运输与多机甲施工。工厂按本地目录加载，选型时考虑供料与回程。
- `mod/industry` 提供游戏命令适配。仅观战的主机直接使用游戏层，在独立配置中运行。
- `watch/server` 提供仅回环地址监听的观战主机、内存接入检查和同局网页。首次有游戏观众加入时开始，最后一名游戏观众离开后暂停。

## 编译检查

用 JDK 24、目标 Java 17 和自行取得的 v160.9 原版 server-release.jar。在本目录的 PowerShell 中执行下面的命令。先把环境变量 `MINDUSTRY_SERVER` 指向该 JAR 的完整路径。

```powershell
$src = (Get-ChildItem -Path game,mod,watch/server -Recurse -File -Filter *.java).FullName
javac -encoding UTF-8 -proc:none --release 17 -classpath $env:MINDUSTRY_SERVER -d build/classes $src
```

## 运行所需的本地资料

本分支只发布源代码。玩家蓝图、目录清单、地图、存档、实验数据和已打包模组均未包含。编译检查无需这些资料。没有本地目录时，依赖蓝图的工厂和水电方案不可用，不能复现含这些方案的实局。

自行准备有使用权的资料时，游戏层在类路径的 `industry/` 下读取 `factories.tsv`、按模块编号命名的 `module-<id>.msch` 和可选的 `module-WaterMini.msch`。接口校验见 `FactoryLibrary.java` 与 `WaterPower.java`。观战主机从独立工作目录的上一级读取 `live.html`、`maps.tsv` 和 `maps/<编号>.msav`。地图表每行四列，依次为编号、文件 SHA-256、特殊图标志和显示名，用制表符分隔。地图须符合主机对阵营、无敌军、禁用世界处理器、有限资源和共享库存的检查。

请将观战工作目录与游戏配置分开。观战主机只在本机提供服务。反馈包可能包含局面和留言，请始终留在本机。
