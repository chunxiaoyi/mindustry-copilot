# Mindustry Copilot 观战、测试与人类反馈系统交接

**恢复版本先查[开发存档](../../GPT-HANDOFF.md#当前开发主线)。** 下节构建号对应适配器最初验证时的游戏树。当前分支另含 G1，重新组装得到 `3043731f`。观战清单同步检查要求构建和文件精确匹配。不可拿旧包直接替换新构建。通用观战服务的绑定范围由网络实现决定，连接本机地址本身不能限制访问范围。含非公开材料的观战只在隔离环境或核实仅绑定回环的专用实例进行。

## 跨地图开发观战 12.1

观测适配构建 `4f1fef7f`，游戏策略沿用协作 12 的 `c0a8935a`。此次改动集中在测试工具、Bench 和观战取证接口。原观战目录、已运行实例及发行版独立保留。旧成绩仍按原判分版本复查。

- [scenario.py](../../tools/lab/scenario.py) 共用本地 ZIP 或解压目录、文件摘要、计划、开关和蓝图库摘要。只解析数据。社区原图由 `--maps` 或 `COPILOT_MAPS` 指向本地目录，工具不下载。留出任务默认拒绝，观战始终排除。仅冻结后的离线验证显式使用 `--allow-holdout`。短测另存 JSON，保留原映射，标明 `test=true`。
- 单任务用 `--only` 加任务 ID。完整计划保留各任务的种子、席位、时限和目标。观战仍能变速及人为干预，统计单列。无计划时沿用原观战清单。盲观战保留已有图号，在本包内为新图及重复目标分配独立编号，换包核对映射。不要把观战号当作跨包地图身份。
- 本机 `--settings` 指向 UTF-8 属性文件，支持 `localIndustry`、`localFuel`、`catalog`、`trace` 与 [scenario.FLAGS](../../tools/lab/scenario.py) 中的布尔开关。库路径相对属性文件，Windows 使用正斜杠。JSON 任务的 `flags` 可以覆盖布尔开关。单个观战进程须使用同一套启动属性。打包后若要改条件，另建版本。含本机路径的计划和文件均留在仓库外。
- [MatchAudit](../../server/server/claudectl/MatchAudit.java) 的逐局原始记录位于实例 `config/claude-control/bench/receipts/<run_id>.jsonl`。标记、换图、开局、波次、每游戏分钟及终局可关联，库存池编号仅在一次采样内有效。区分波次事件、敌方生成事件、静态编组和引擎终局。规则原文含动态天气计时等字段，比较开局摘要，局中变化应按字段查。终局席位沿用 `seatHistory`。
- 判分版本 3 区分请求与实际配置，校验载入地图原始文件、启动与结束回执。地图清单记录原图规则、战役目标及任务波表。按计划、模式、阈值、人数、诊断和多核条件分层。不同层不计算混合胜率。异常、落败或到时可生成 `runs/<run_id>/incident.json`，问题和检查可用 `incident_refs` 及空 `marks` 引用，对应复验用 `covered_incidents`。收件索引的 `identity` 独立于反馈复盘状态，`terminal_linked` 仅表示已关联结束记录，手动切图也可能有结束记录。

从源码仓库根目录使用。下例中的路径变量均指本机文件，使用新批次名和未占用的观战版本。首行可独立执行，不启动对局。

```powershell
python -B -X utf8 tools/lab/check_sync.py --server $game --kit $watch
python -B -X utf8 tools/lab/runner.py --server $game --mod $mod --catalog $pack --plan 01 --settings $settings --only sunkenPier --batch $batch
python -B -X utf8 tools/lab/kit.py --server $game --mod $mod --catalog $pack --plan 01 --settings $settings --edition $edition --first 23
python -B -X utf8 tools/lab/verify_watch.py --server $game --mod $mod --catalog $pack --settings $settings
```

最后一项使用隔离传输层，验证同一地图两个阈值、切换、重开、模拟留言及终局关联。前台真实按 P 的截图时机仍需独立核实。下文为协作 12 及此前的交接记录。

**合流更新**　测试工具见 `deaa10fb`，共享席位接入见 `ce677e05`。协作 12 使用开发模组 `c0a8935a`，首图 23，种子 27001，正常波次，自动协作。已核启动握手、隔离观战验收与自动收件，本版真人按键及截图时机仍待实看。下文的首次交付状态及 Git 边界是历史记录。

**核查实际条件**　开局清单、最终 `enabled`、`moduleRounds` 和关键触发日志分别留存。`Solo` 发现可用采矿单位时可在局中启用 `mine`。`swarmPeak` 是峰值，实际并行时段以 `seatHistory` 为准。`benchBooth=true` 的场次即使 `visited=false` 仍归观战。核对 `watchRun`、构建和换局时钟后再切分追加日志。不要将不同局的同一 tick 拼起来。

游戏端 `WorkLedger` 的工单号在单局内使用。以局号、版本、票号、尝试次数和接收端联合查证。取证层目前没有完整跨规划器候选标识。新实验需保留首个拒因、备用方案是否变化、实际扣款和受益方，详见[履约口径](engineering.md#读懂工程统计)。历史日志缺项保持未知。

制作自动协作包时给 `kit.py` 增加 `--auto-swarm`，生成的第六列 `swarm=it` 适用于每个地图条目。省略时沿用旧包行为。观战目录可单独放 UTF-8 的 `watch.properties`，用 `localIndustry`、`localFuel`、`catalog` 指向本机库，路径相对于该目录，Windows 可用正斜杠。设置 `trace=true` 记录增炮、工业与战略决策。此配置和私有材料留在本机。复测用固定席位，真人观战会随加入和退出调整，统计时单列。

Mindustry v160.9 · 现行开发构建 `c0a8935a` · 数据格式 1 · 判分规则 2

**首轮历史检查点**　`db8140de` 对应观战系统第一轮，`probe03` 是当时的隔离验收。现行分支已包含这批工具与后续席位接口。接手先读[项目主架构](architecture.md)、[职责](testing.md)、[复盘手册](mindustry-review/SKILL.md)与[数据格式](feedback-schema.md)。

**最短路径**　收到“看新反馈”先确认玩家允许查看的版本和批次，按下文的[收件与复盘](#收件与复盘)处理。只想核实旧成绩，直接看[判分与历史兼容](#判分与历史兼容)。需要跑程序时看[构建与隔离验证](#构建与隔离验证)。准备交付新观战包时看[制作和使用观战包](#制作和使用观战包)。接手前核对[Git 边界](#git-边界)。

## 系统与决策权

游戏端的八个决策系统、六个公共模块负责实际游玩。测试端负责取证和验证。F 是运行事实的来源之一。测试程序独立于模型，观战适配层随模组和启动器加载。玩家留言、旧归档、测试结果都不直接改变游戏决策。

```text
  Game decisions F + engine events         Human P + original note
                  |                                   |
        Bench / SeatAudit                     Booth / WatchMark
                  |                            BoothTrace + PNG
     OfflineServer + runner.py                        |
                  |                          ZIP -> feedback.py
         run + verdict                                |
                  +----------> local evidence <-------+
                                      |
                         AI review + player correction
                                      |
                             case -> planned check
                                      |
                 authorized run -> result -> review again
```

| 谁负责 | 范围 |
|---|---|
| 测试程序 | 记录身份、环境和原始事件，按明示规则判分、去重、列出缺件与比较条件。无 AI 会话时本机仍可收件 |
| AI 按手册执行 | 看整批、逐条回述、查访谈和实际版本、追溯选择与遗漏原因、提出反例和验收条件、解释复测结果。手册由项目 [AGENTS.md](../../AGENTS.md) 引用，未安装全局技能，不会唤醒聊天 |
| 玩家 | 指出值得看的现象、更正意图、决定模糊的玩法取舍和实际体验。说“先收着”时留待以后看，问问题不自动中止原任务 |

### 游戏端接口

- [Bench](../../server/server/claudectl/Bench.java) 读 `config/claude-control/bench/list.txt` 和 `state`，设置模式、种子、波数与开关。席位就绪后启用 [SeatAudit](../../server/server/claudectl/SeatAudit.java)，在逻辑帧及终局检查。输出仍兼容 `web/results.jsonl`，新增 `seatHistory`、`visited`、`benchBooth`、`watchRun`（观战时）、`enabled`、`moduleRounds`、`autoActive`、`winWave`、资源与规划开关。主线策略不依赖 Python。
- [Seat](../../server/server/claudectl/Seat.java) 在基准局检查主机甲是否意外消失，防止自动补席掩盖掉线。[Swarm](../../server/server/claudectl/Swarm.java) 登记助手就座、正常缩编和异常离席。按玩家席位记录起止 tick、实体生命次数、位移、建成数和退出原因。重生不算掉线，退席后再进保留两个区间。算法自动增减员与手动改人数分别处理。
- [Booth](../../server/server/claudectl/Booth.java) 接收观战地图指点和 `/bug`，暂停、接收留言、恢复原速度。只有 `-Dclaudectl.booth=true` 的观战环境启用。[WatchMark](../../server/server/claudectl/WatchMark.java) 用目录原子占号和每条 UUID 关联截图。[BoothTrace](../../server/server/claudectl/BoothTrace.java) 记录约 30 游戏秒的轨迹和受击事件。`mark.json` 里的 `run_id` 对应同一观战局的 `watchRun`。离线复测另有独立局号，须明确关联。
- `tools/watch/Watch.java` 启动服务端、截图进程和收件器。`WatchServer.java` 负责时钟、观战控制和实例握手。`tools/lab/OfflineServer.java` 只用于隔离批测，替换网络传输层，保留引擎与真实模组执行。日志里即使打印 6567，离线模式也只通过 `LAB_OFFLINE` 和局次令牌确认，游戏端口不对外监听。
- 模块 F 仍缺统一的历史候选、拒绝原因和工单到下游实收的完整事件流。现有依据是模组现场、引擎回执、局部轨迹、日记与日志。缺证时标明未知，不从当前源码推断旧版本必然做过什么。需要新增领域字段时由游戏端提供只读事实，避免为观战重跑或改动战略决策。

## 实现状态

| 编号 | 已有能力 | 仍需补齐 |
|---|---|---|
| T01–04 队列、隔离、端口和版本 | 固定 JSON 任务、批次锁、独立工作目录、实例令牌、引擎和模组摘要、种子与规则。观战先试 6567 的 TCP 和 UDP，冲突向后试，等待本实例端口回报 | 端口预检与真正绑定间仍有竞争，握手失败会报错。批测 CLI 当前覆盖生存图，支持默认内置图和显式指定的内置战区文件 |
| T05–07 自检、席位和算法健康 | 按本批构建及快慢时钟跑远建、送弹；核查机甲在场区间、位移、重生、开关和调度次数 | 未全面核实每个算法最后进展与每个助手的长期闲置原因。预检是独立固定场景，不覆盖每张图及每种 Swarm 组合 |
| T08–12 时钟、负载、异常、干预和判分 | 模拟时钟与现实看护分开，采样 tick、波次、暂停、帧耗时与内存，核对异常离席、终局同帧离席、进程退出、真人活动与统计资格 | CPU 争抢和取证开销未量化。外部看护用总时限，未依据进展自动延长暂停预算。观战暂停仍需留意旧版实际时间限制 |
| T13–14 取证、重试 | 本机自动收件、证据版本、部分缺件补录、原始失败与独立重试、同配置续跑、完成批次防重复 | 断电恢复、磁盘写满、强制终止进程树和多收件器竞争未全部实测 |
| T15–20 指标、对照、回归与报告 | 明细、任务和尝试统计、基础配对、数值断言、验收脚本。可提前列多个种子与并发上限 | 未自动设计单项与组合实验、统计运行波动或完成跨系统持续交付、原防线突破与观战推荐的完整分析。AI 按任务判断 |
| H01–03 观战收件 | 按 P 独立编号、单字和跳过、版本名、存档、轨迹、补图和旧 ZIP 兼容 | 自动收件依赖本机 Python 和可写目录。真实前台窗口抓拍尚需玩家客户端验证 |
| H04–06 复盘与回归 | 十问手册、固定批次、原话与更正、问题及测试记录、终局数值检查 | 归因和实际体验由 AI 与玩家核对。尚未用正式新观战包完成一批来自真人的全流程闭环 |

## 构建与隔离验证

以下 PowerShell 命令从包含源码仓库的项目父目录执行。`gpt-bastion` 是源码仓库。测试结果写入其外面的 `outbox/测试系统/`。本机验证使用 Python 3.10 标准库和 JDK 24，编译目标为 Java 17，需 `java`、`javac` 在 PATH。游戏包沿用项目内已有的 v160.9 副本。若只有仓库，另指定本机对应版本的 server-release.jar。脚本不拉取私图。

```powershell
$lab = ".\gpt-bastion\tools\lab"
$game = ".\mindustry-copilot\vendor\server-release.jar"
$mod = (python -B -X utf8 "$lab\build.py" --server $game | Select-Object -Last 1)
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $mod)) { throw "Build failed" }
python -B -X utf8 "$lab\test_lab.py"
python -B -X utf8 "$lab\verify_watch.py" --server $game --mod $mod
$batch = "verify-" + (Get-Date -Format yyyyMMdd-HHmmss)
python -B -X utf8 "$lab\runner.py" --server $game --mod $mod --plan "$lab\acceptance.json" --batch $batch --workers 2 --watchdog 450
python -B -X utf8 "$lab\report.py" ".\outbox\测试系统\batches\$batch" --acceptance
```

逐条核对退出码。[build.py](../../tools/lab/build.py) 复用仓库内 [assemble.sh](../../server/assemble.sh) 的源文件转换和 `server/call.py`，不读旧观战包中的脚本。若上游改了内联 Python 段格式，要同步调整构建入口。`build.txt` 的 8 位编号只代表组装源码和蓝图库，另看二进制 SHA-256 及启动器和采集器版本。新建批次前检查工作树是否含主线未完成的改动。

[runner.py](../../tools/lab/runner.py) 每任务一个进程，`--workers` 是并行局数，`swarm` 是每局机甲设置。`--watchdog` 单位为现实秒，`minutes` 为游戏分钟。`clock` 可为 `fast` 或 `normal`，两种都按模拟时间计游戏动作。全速不主动跳波。游戏内时间推进相同也会有实际 CPU 预算差，保持负载可比。`--retries` 默认 0，最高 2。只有指定环境失败可追加尝试，明确注入故障的任务不自动重试。

[acceptance.json](../../tools/lab/acceptance.json) 的故障注入只限离线验收。另建正式方案时用自己的 JSON 数组，每项有唯一 `id`、地图名和种子。地图名空格写成下划线。`file` 仅供从游戏包自带 `maps/serpulo/` 复制战区图，填不带后缀的文件名。不要把私图放进仓库。示例只作格式说明。

```json
[
  {"id":"fork-a","map":"Fork","seed":1033,"win":30,"minutes":70,"plays":"solo","swarm":1,"clock":"fast"},
  {"id":"fork-b","map":"Fork","seed":1034,"win":30,"minutes":70,"plays":"solo","swarm":"it","clock":"fast"}
]
```

同一 `--batch`、同一方案、程序和二进制可重入。完成时直接读取报告，中断的尝试标为 `interrupted`，是否再跑取决于事先约定的重试额度。更换版本、脚本、并发或时限另起批次。不能用同一编号覆盖旧记录。`--compare <另一个批次目录>` 按任务 ID 核实引擎、条件、规则、地图、算法开关与有效性，缺一侧和无效局单列。配对仍要人工确认代码变更和运行负载。

## 制作和使用观战包

[kit.py](../../tools/lab/kit.py) 只建新目录，已有版本会拒绝覆盖。它检查引擎、模组取证类、地图清单、公开蓝图名与内容，编译观战启动组件，打入本机收件器和 `kit.json`。使用已获准的新版本号。以下以协作 09 为命令示例，本轮没有发行该版本。

```powershell
python -B -X utf8 "$lab\kit.py" --server $game --mod $mod --edition 协作09 --first 1 --seed 27001 --plays "solo+crew+aim+ammo+power+fire+lifeline+hold+heal+hands+econ+aura"
```

1. 检查 `outbox/观战-GPT-协作09/` 的 `kit.json`、`对局.txt`、`地图.txt`。示例开关来自旧观战习惯，正式对照要和实际候选对齐。未指定 `--plays` 时为 `solo`。默认只开一局，`对局.txt` 各列是首选端口、首图、种子减 1000、算法组合、版号。
2. 双击 `开看.bat`。等启动器确认后用游戏加入提示的 `127.0.0.1:端口`。看结果时以实际端口为准。与已有实例冲突时不关闭旧进程。无人离线验收不需要开这个窗口。
3. `/maps` 查看选项，`/map 23` 换图，`/again` 重开，`/swarm 4` 指定人数，`/swarm it` 自动调整。正数上限时按全服其他占位数计算，并预留一席。`+`、`++`、`+++` 升一至三档，减号同理。`/speed 0` 暂停，`/speed 1` 继续。
4. 指向位置按 P，输入说明，回车。输入 `1` 跳过说明，其他单字保留。`/bug` 也能触发记录。关闭窗口前等到出现问题文件名。`问题/` 含原始 ZIP，截图助手只针对前台游戏窗口。若缺图，查看 `截图.log`。收件器未启动时检查 `收件.log`、Python 路径及目录权限。服务器日志在 `运行/<端口>/out.log`。
5. 关闭本次启动的窗口结束本次观战。保留安装目录，尤其是 `问题/.slots`、原包和迟到的图片。不要碰其他服务端或玩家存档。普通观战使用实际网络服务，不能仅凭本机地址推断外部不可访问。

## 收件与复盘

**玩家无需搬 ZIP。** 新套件在启动时拉起 [feedback.py](../../tools/lab/feedback.py) 的 `watch` 模式，每两秒检查本机约定目录。玩家说“看新反馈”后由有权读本机文件的代理按手册核对。旧安装包没有收件器，可由代理按授权补扫。以下命令使用前文的 `$lab`。只读请求用 `list` 和读取已落盘文件即可。`scan`、`batch`、`append`、`evaluate` 会写本机记录。

```powershell
python -B -X utf8 "$lab\feedback.py" list
python -B -X utf8 "$lab\feedback.py" list --history --release 协作06
python -B -X utf8 "$lab\feedback.py" scan
python -B -X utf8 "$lab\feedback.py" batch --release 协作09
```

- 只扫项目 `outbox/观战-GPT-*/问题/`。新包由 `run_id + mark_id` 定位，旧包按路径与内容摘要生成本机代号。旧包外层无编号时检查包内成员，编号不唯一就报错。`.part` 不导入。发现已写完的标记但错过 ZIP 定时器，超过 5 秒可从同名 JSON 及现场文件补收。截图以 UUID 精确关联。不要按相邻时间把另一局的图补上。
- 首次接手的 46 个旧包已用 `scan --baseline` 标为 `history`。以后正常操作不要再对新增批次使用这个参数。它只用于明确的历史迁移。`list` 默认列 `new` 和 `recheck`。`--history` 也包括历史和已回述项。索引丢失可重扫。本机保留私有原件和副本，勿提交这些目录。
- `inbox/index.json` 是可重建索引，`errors` 单列损坏或不明格式。`batch` 固定当前清单和证据版本，`inbox/batch-*.json` 保存顺序。操作时按 `folder` 进入 `marks/<局次>/<标记>/`，读 `mark.json` 与 `evidence-*.json`，按清单上的记录号找准确修订。`assets/` 存实际材料，`sources/` 关联原包，`history/` 存逐条回述和更正。读取过不能当作已回述。
- [复盘手册](mindustry-review/SKILL.md) 要求先按版本、数字编号读整批。核对原话、指向、截图、存档、轨迹和日志，明确材料缺失。聊天中每个独立标记或旧 ZIP 一条，重复问题也逐条列，区分现象、理解、推测、旧问题疑似复现。先给玩家看，再按授权范围继续。玩家让我等确认时就停，明确要求列完继续则接续。不要因为玩家问了一个问题就放弃原任务。
- 追两条历史。第一条核对游戏当时实际启用了什么、何时看到需求、哪里首次偏离、是否建成和下游是否实收。第二条查旧反馈、旧修复、发行构建和旧验收中漏掉什么。相似措辞或同一位置只作检索线索。结论变更时保留原话和旧解释，通过新证据记录修正。
- 玩家只要值得看的图号时，只报图号。由玩家观战发现问题，未经要求不要遍历其他地图主动找新毛病。对已修问题可用留出图检查副作用。查访谈与后续补充后仍拿不准的玩法取舍，直接问玩家。

### 记录与验证接口

[字段表](feedback-schema.md)列出各类数据。`append` 从标准输入读取一个 UTF-8 JSON 对象，外层只有 `kind` 和 `data`。支持 `review`、`correction`、`response`、`case`、`check`。命令返回记录号。`review` 引用真实批次中的标记号和证据号，`delivery` 取 `draft`、`shared` 或 `unknown`。真正向玩家展示后才能写 `shared`。`correction` 和 `response` 不代写玩家意见。没有授权时只在聊天中完成分析。

`case` 关联多条标记及现场、开发两条历史。`check` 从中选定要复测的标记，明确条件、时间窗口、预期和副作用。程序当前可执行的断言仅支持 `window` 为 `terminal`、`conditions` 为任务等值条件、`expected` 为终局数字字段到比较条件的映射。仅支持 `>=`、`<=` 和 `==`。下例展示检查数据形状，需替换占位引用并在跑候选前确定条件。

```json
{
  "kind": "check",
  "data": {
    "case_id": "example",
    "marks": ["mark-example"],
    "conditions": {"map":"Fork","win":30,"seed":1033},
    "window": "terminal",
    "expected": {"errors":["==",0],"pilotFlown":[">=",1]},
    "side_effects": "另外核实原失守路线和附近供弹"
  }
}
```

`evaluate` 从标准输入读取 `case_id`、`check_id`、`run_id`、`role`（`baseline` 或 `candidate`）和 `covered_marks`。它读取实际 `verdict.json`，检查标记范围，对不匹配的条件、无效局或缺失数字返回 `unknown`。结果保存在 `cases/<case_id>/`。一次数值断言通过只支持对应指标。实际路线是否守住、弹药有没有持续送到、扩建空间是否保住，需要查原场景证据再得出结论。不要用总建成数或波次代替。

## 判分与历史兼容

1. 批次先在独立场景验证位移、有限资源远建、扣料、实际送达和交互计时。快慢时钟分别做。没有通过就阻止本批开始。曝光的早期“机甲原地罚站”问题不能靠有建成数来排除。
2. 按真实引擎终局保留 `WIN / LOSS / TIMEOUT / STOPPED / INCOMPLETE / NOT_STARTED`。到达第 30 波与守完该波分开。看对局结果还要看统计资格。`benchmark` 才可用于同条件无人胜负对照，`diagnostic` 是专项、跳波或故障注入，`observation` 是观战参考，`timeout` 是单列到时，`invalid` 不参与胜负。
3. 异常离席、断联、异常换队、机甲未证明移动、模块未运行、版本和场景不符、真人操作或异常结束都要保留理由。普通观战、主动调人数和引擎内正常缩编要分清。助手闲置不能只凭零位移判掉线。缺截图影响该条证据，不能单凭这一点撤销整局。无终局记录时不推断算法缺电、机甲停摆或战败。
4. `runs/<run_id>/run.json` 保存条件和预检，`console.log` 含令牌和游戏时钟，`web/results.jsonl` 是引擎原始行，`verdict.json` 保存机器判定。`batches/<批次>/plan.json` 冻结任务和摘要，`report.json` 同时列任务与尝试。报告胜率须带分母、异常、重试、超时和缺对照。故障注入批次总胜率没有玩法意义。只看有效胜负也会掩盖可靠性问题。
5. 老 `results.jsonl` 可能缺席位历史、实际开关或模拟时钟，不能静默补成通过。本机先核对 `mindustry-copilot/planner/motion-audit.md`、`outbox/交互限流复核.md`、`outbox/交互限流作废清单.csv`。早期 WaveProbe 18 局和 16 局预试已撤回。旧服最早 24 局按交接记录有机甲不动风险。旧数据只按已有证据使用，未重新给历史成绩判分。

## 玩家原则

- 先看[老玩家九轮访谈](../knowledge/veteran-interview.md)相关轮次与后续明确补充。区分玩家经验、待验证猜想以及 v160.9 的实测。涉及玩法取舍有实质歧义时向玩家确认。玩家说先收件就不分析，玩家更正要保留历史。
- 评估分系统。生产看可持续实收，物流看目的地、吞吐、等待和断供，防御看实际失守路线和拦截，施工看预约到交付，整局结果检验配合。单项和组合都要留对照，不能仅靠波次挑选生产算法。
- 通用策略不得写死地图编号或复现场景坐标。少占地、留扩建空间、改线不断供，在合理距离内集中占地。保护玩家设施与预留。开局过渡后工厂用蓝图，升级工厂一律蓝图。钻头与防线按现场适配。具体以[游戏端长期规则](../../AGENTS.md)为准。
- 本机观战优先 6567。默认单人，人数变化可追溯。私有蓝图、地图、截图、存档、原话、原始日志、测试目录和凭据留在本机。项目只使用授权工作区内材料。不得为了交接把它们送到 Git、公开报告或其他会话。外部发布单独确认范围。

## 验证结果和证据

以下均为本机实测。相对位置以工作区根目录为准。`outbox/测试系统/` 记作 `T/`。验收重点是测试系统能否区分异常、专项和真实成绩。没有将本轮用作新游戏策略的优劣对照。

| 检查 | 结果 | 可回查位置 |
|---|---|---|
| 本地构建 | `db8140de`，v160.9。开发打包与可复现打包的 477 个条目内容逐个相等。ZIP 排序与时间戳不同，文件 SHA 不同，勿向同一冻结批次替换文件 | `T/dev/candidate.jar` 用于 probe03，`T/builds/claude-control-db8140de.jar` 用于最终观战联测 |
| 历史收件 | 46 个归档登记为历史，0 个导入错误。协作 03、04、05、06、07、08.1 分别为 12、7、10、12、3、2。协作 06 的 `问题.zip` 由包内文件恢复为 12 号。只核对材料登记，未替玩家重做历史复盘 | `T/inbox/index.json`、`T/marks/` |
| 单元与合成测试 | 10 项通过，覆盖旧包、去重、损坏或越界归档、补图、更正、关窗后补收、数值断言、资格、重试统计和配对 | [test_lab.py](../../tools/lab/test_lab.py) |
| 观战联测 | TCP 和 UDP 端口碰撞回退、观战实例信号、连续加减速与暂停、四人切换、开关取证、4 份独立抓拍、收件器运行中自动收件、迟到图片只补到原标记、重启无重复。测试图代替真实桌面，不等于真人抓屏通过 | `T/checks/ae808007dea14d36b1c9eaa71ea934ac/`，含 `match/console.log`、`collector.log` 和隔离收件目录 |
| 引擎预检 | 快速和普通时钟各一轮。模拟玩家移动 13 格，超出初始建造距离建成 1 门双管炮，扣 35 铜，另送 15 铜，实际读到 30 发。仅证明固定场景的移动、施工和送弹路径 | [LabProbe](../../server/测试/LabProbe.java)、`T/sessions/<实例>/*-probe.json`，实例路径见各局 `run.json` |
| 最终验收 | `probe03` 的 12 项检查全部符合预期。6 次异常离席含终局同帧踢出、1 次强制崩溃都排除。正常阵亡重生、主动缩编、短波次及普通计时到时共 4 次只算专项。仅 1 次进入正常胜负样本。完成后重用原命令没有重复启动，复查无本批离线 JVM 残留 | `T/batches/probe03/report.json`，用 [report.py](../../tools/lab/report.py) 的 `--acceptance` 核对 |
| 真实引擎正常波次 | 岔路 Fork，种子 1033，单人 `solo`，实际启用 `lifeline+fire+crew+solo`，有限资源，全速未跳波，目标守完 30 波。55.4 游戏分钟，第 27 波失守，错误 0。样本仅一局 | `T/runs/3fcf4e7d955927a912843f2ab41f/verdict.json` |

**旧验收批次限制**　`probe01`、`probe02` 期间发现 Windows Oracle javapath 启动器退出后真实 JVM 仍会继续运行。两批只供诊断，不采用其性能或胜负比较。已核实并关闭本测试自己的遗留进程。`probe03` 直接解析 `java.home`，核对实际 JVM PID、离线信号和局次握手。以后若再发现残留，应按工作目录、局次和进程命令行逐一查证，不能按进程名批量关闭。

## 遗留事项与建议顺序

1. 用获准发布的下一个本机观战包做真人验收。前台按 P、切窗、跨地图、双实例、短时间连按、单字、跳过、恢复原倍速、等待截图和关窗后复扫。`截图.ps1` 只允许前台标题匹配及进程名白名单，需确认实际客户端标题和进程名。未在玩家桌面抓图。
2. 测试磁盘满、收件器崩溃、多进程同时写索引、重试预算与异常中断后的恢复。当前一个收件器可扫描全部目录，尽量避免重复启动。保留证据并在停止写入后复扫。旧格式缺少身份时不假定重复，同一旧包复制到不同路径可能显示两条。
3. 由主线按需补齐 F 的决策和工单事件。优先支持“为什么没下单”“实际交给了谁”“旧修复是否启用”。增加原失守路线和持续供给的领域验收，再扩大多图多种子和 Swarm 对照。不要为取证裁定战术。
4. 性能结论需要同构建重复、相同开关和负载对照。离线引擎将逻辑帧固定为 60，`fpsMean` 不代表真实机器吞吐。记录真实耗时、采样开销、异常率和缺样。生产与战斗的因果结论仍需对照。
5. 后续单独评估历史档案的存储成本、保留策略和导出格式。现有证据和旧 ZIP 同时保留，不自动删除或外传。不要把过时的观战包装成新版交给玩家。

## Git 边界

工具与游戏端已经在 `gpt/bastion-defense` 合流。仓库包含测试工具提交 `deaa10fb`、席位适配 `ce677e05` 和自动协作观战入口 `f2e411f`。以下清单说明职责边界。历史 `68a46e7` 只代表合流前的工程交接，旧版未提交状态已结束。

| 范围 | 文件与用途 |
|---|---|
| 项目入口 | `AGENTS.md` 增加测试接手入口，`docs/design/architecture.md` 限于测试系统边界、导航与 F。主线的工程预约章节和实际进度独立维护 |
| 文档与手册 | 本页、`docs/design/testing.md`、`docs/design/feedback-schema.md`、`docs/design/mindustry-review/SKILL.md` |
| 游戏内观测适配 | `server/server/claudectl/` 下 `Bench.java`、`Seat.java`、`Swarm.java`、`SeatAudit.java`、`Booth.java`、`WatchMark.java`。`Bench.java` 是共享文件，只核对建成计数、席位生命周期、终局及输出字段的本轮改动块 |
| 引擎检查 | `server/测试/BoothTraceCheck.java`、`server/测试/LabProbe.java`。复用原有 DepotCheck、BenchSeatCheck、WatchCheck |
| 观战入口 | `tools/watch/Watch.java`、`WatchServer.java`、`截图.ps1`。保留现有地图清单、启动批处理和游戏逻辑 |
| 独立测试工具 | [tools/lab](../../tools/lab/) 下 `build.py`、`kit.py`、`feedback.py`、`runner.py`、`report.py`、`verify_watch.py`、`test_lab.py`、`OfflineServer.java`、`WatchAcceptance.java`、`acceptance.json` |

交付前先看 `git status -sb -uall`、`git diff`、`git diff --cached` 与新文件内容，逐文件及逐块核对。主线还可能继续修改共享文件。不要全目录暂存、重置工作树、借用主线的暂存区或覆盖其他人的新改动。运行材料在工作区 `outbox/`，不随代码提交。
