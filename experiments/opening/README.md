# 开局投资实验源码档案

这些增量只作用在单独导出的开发快照上。日常组装只读游戏源码目录，游戏开关本身不会安装这些补丁。此处只保留通用 Java 改动与无地图依赖的检查。原始测试输入、地图、蓝图、运行记录和本机观战适配另存。

## 恢复哪一版

从 `680c1c7` 的空白副本开始。下面的编号按顺序应用。03-old 与 03-new 走两条路径。

| 顺序 | 原始构建 | 研究问题 |
|---|---|---|
| 01-g2 | `8b0e86a0` | 增加一次响应预测与协调储备、场地、工时分别有何作用 |
| 01-g2 → 03-old | `566c0669` | 旧版如何在没有大仓提案的情况下评估爆钻 |
| 01-g2 → 02-g3 | `ce3bc0c7` | 分开整线报价、选择、预约与履约，固定其他能力换一次偏好 |
| 01-g2 → 02-g3 → 03-new | `fbe04ecc` | 在冻结重构上解决与 03-old 相同的需求 |
| 01-g2 → 02-g3 → 03-new → 04-dependency | `5b06249b` | 等待防线就绪时，是否占用了建出前置设施的人手 |

从仓库根执行。PowerShell 示例假设 `$game` 指向 v160.9 服务端，`$work` 为仓库外独立目录。不要对活动工作区或运行目录执行。导出目录不含 Git 元数据，因此用 `git -C` 在副本里应用补丁。

```powershell
$archive = (Resolve-Path experiments/opening).Path
$game = (Resolve-Path $game).Path
$src = Join-Path $work "source"
New-Item -ItemType Directory -Path $src -ErrorAction Stop | Out-Null
$zip = Join-Path $work "base.zip"
git archive --format=zip -o $zip 680c1c7 mod/src mod/mod.json server/assemble.sh server/call.py server/bench.html server/server server/测试 data/blueprints/library tools/lab
if ($LASTEXITCODE) { throw "export" }
Expand-Archive -LiteralPath $zip -DestinationPath $src
foreach ($name in "01-g2","02-g3","03-new","04-dependency") {
    git -C $src apply --whitespace=error (Join-Path $archive "$name.patch")
    if ($LASTEXITCODE) { throw $name }
}
python -B -X utf8 "$src/tools/lab/build.py" --server $game --out "$work/build"
```

回退时选择另一份独立副本，或按相反次序逐步 `git apply --reverse`。归档时已在仓库外对照所有分支的游戏源文件，并重建末版和验证逆向恢复。构建 ID 对行尾敏感。

## 开关和证据

- 两臂都需显式打开 `-Dclaudectl.openingStudy=true` 才进入专项。G2 的 `openingResponse`、`openingCoordination` 分开控制额外推演和执行协调，均用 `claudectl.` 前缀。两者都关仍可能有共同报价开销。协调包含预约、首装复核和可派工能力，不能将整组效果归给单一因素。
- G3 的 `-Dclaudectl.openingPolicy=COORDINATE` 尝试先保矿、空挡扩仓。另可选 SUPPLY、STORAGE、CLOSURE、PAUSE。封墙仍由防御系统复核，仅可比较请求时机。G2 额外响应分支在原实验保留。04 的 `-Dclaudectl.openingDependency=true` 在缺前置条件时让回调度，防御准入仍生效。
- `ChoiceCheck.java` 与补丁中的 `OpeningChoice.java` 可单独用 Java 17 编译，运行 `claudectl.ChoiceCheck`。其余检查使用服务端及末版模组作为类路径，连同 `server/测试/DepotCheck.java` 编译。用独立临时工作目录运行 `claudectl.LeaseCheck`，再设 `localPlanning=true`、`openingStudy=true` 和 `openingDependency` 两种取值，运行 `claudectl.AdmissionCheck` 并传相同的布尔实参。JVM 开关均带上述前缀。
- 旧版与重构版都能完成开发题。重构版只需改调度入口，但交付也有下降。另一项修正仍牵涉四个文件。候选搜索可能拖延常规工程，未搜索完要记为未知。未证明跨地图稳定收益。以上检查只覆盖选择、储备和许可，不证明整局胜负或实际产能。
