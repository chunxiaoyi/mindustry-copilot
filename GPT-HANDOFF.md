# Mindustry Copilot · 游戏算法主线交接

## 当前开发主线

`gpt/bastion-defense` 已合流至 v160.9 开发构建 `c0a8935a`。观战、测试与反馈工具单独存档于 `deaa10fb`，共享的席位生命周期与 Swarm 一并接入 `ce677e05`。当前游戏算法提交 `b9447ae9`。协作 12 使用同一模组，自动协作、正常波次。没有更新稳定发行版。

- 01 全局战略和 03 防御共用自然波次补防预测。工业按最晚回防余量复核开工，02 保留部分补产和硅启动调查。超速收益按重构厂实际工作情况估算。开发默认开启，实验可按[生产专题](docs/design/production.md)和[防御专题](docs/design/defense.md)逐项消融。
- 优秀对照组固定为本地标签 `gpt/excellent-30w-1dcc87d5`。沉没码头 27001 默认开关，单人、28 人各一局守完 30 波，均无算法报错。此版统一火力余量，仍分别前瞻。相邻的共用预测版本另标 `gpt/reference-30w-c9310092`，其单人默认局有一次油料规划异常。不要用关闭新开关的当前包冒充历史构建。
- `c0a8935a` 同条件默认组单人第 30 波失守，28 人第 29 波失守。保留工业提前启动的收益，继续追查玻璃实收和海侧射界。席位和种子相同也可能发生分歧，需重复对照。旧文第 10 节仅代表交接当时的分工。

## 历史交接 · 工程预约阶段

2026-12-27，本机 Windows。接手人是下一位 GPT 主代理。小亦要求本轮验证和分支存档后暂停，收到新对话里的开发指令再开始。**先看 [项目主文档](docs/design/architecture.md)，再看 [工程预约与验收](docs/design/engineering.md) 和本文。** 跟踪代码请锁定下列 Git 对象，工作树同时有另一条开发线。

- GitHub 仓库 [chunxiaoyi/mindustry-copilot](https://github.com/chunxiaoyi/mindustry-copilot)，游戏开发分支 [gpt/bastion-defense](https://github.com/chunxiaoyi/mindustry-copilot/tree/gpt/bastion-defense)。本轮算法提交 `b42bf31e635e81217a1c580a7ce50486d6e69d32`，服务端算法构建 `5cdaa97c`，直接对照 `8a061cd` / `ee9fc873`。紧随其后的交接提交仅加本文，用下列命令查完整编号。项目父目录同名索引也存有交接时的提交号。
- 当前成果为**工程候选**。本轮未换玩家观战包、未发 Release、未合入 main、未改线上。当前在线版本未知，不能用本地分支、旧网页战绩或新 jar 名推断线上内容。最后可核实的玩家观战交付为协作 08.1。测试线可能另有新包，先核对。
- 首要问题已经从清障时被抢地推进到选址前后的进出料可达性。两场自动协作都出现玻璃出不去。即使守完 30 波也要看实收和库存。下一轮先读第 7 节的定位证据和第 10 节的边界，跟小亦确认新指令后再动手。

## 1. 找对工作副本

在含 `gpt-bastion` 的项目父目录执行。读父目录 AGENTS.md 和 [仓库约定](AGENTS.md)。切换对话或压缩后先恢复架构、约定和实际分支。

```powershell
git -C gpt-bastion status --short --branch
git -C gpt-bastion worktree list
git -C gpt-bastion log -4 --oneline
git -C gpt-bastion log -1 --format=%H -- GPT-HANDOFF.md
git -C gpt-bastion rev-parse HEAD
git -C gpt-bastion ls-remote --heads origin refs/heads/gpt/bastion-defense refs/heads/main
git -C gpt-bastion diff --stat 8a061cd..b42bf31
git -C gpt-bastion diff -- docs/design/architecture.md
```

| 位置 | 实际用途 |
|---|---|
| `gpt-bastion/` | 本文所在工作树。游戏逻辑在 `mod/src/claudectl`，服务器专用调度在 `server/server/claudectl`，检查类在 `server/测试`。同包名跨两处。改前两处一起搜，单编 mod 和合成服务器都要测 |
| `mindustry-copilot/` | 同一仓库另一个 worktree，旧 `gpt/industrial-planner` 分支。保留早期工业实验、`vendor`、`planner`、`build/hands1226` 和私有资源。不要在这里切换到当前分支或清理 build |
| 父目录的 `handoff/`、`inbox/`、`docs/`、`outbox/` | 本地交接包、授权副本、访谈与实验、报告和离线复测。父目录本身与算法 Git 工作树不同。临时隔离目录 `handoff-engineering-83` 仅供复核，后续用 git archive 重建 |
| 仓库 `docs/`、`teams/`、`data/blueprints/library` | 设计和旧考场、原型及已授权公开的 13 张蓝图。旧 [Claude 交接](docs/GPT-Handoff.md)、[接口](docs/planner-interface.md)、[归属](THIRD_PARTY.md) 有历史价值，当前任务和分支以本文为准 |

本机 Git 作者为 Codex，邮箱 codex@openai.com，沿用小亦授权的独立署名。只在开发副本用 `git config --local`，同仓库 worktree 可能共享配置。凭据仍由用户保管。小亦已交由 GPT 主责。不得进入或改动 Claude 的工作目录。旧本地 `claude/hands` 指向 `17713b5`，交接时远端同名分支为 `e2b6679`，不要用名字假定内容相同或重新合并。存档只推明确的开发分支，禁强推。不要因工作树脏而整体清理、还原、暂存或提交。

## 2. 先理解玩家目标和判断方法

目标为 Mindustry v160.9 的通用全图规划和协作执行。用真实游戏规则从缺口走到持续交付。地图号、坐标、固定种子只进回归用例。小亦负责挑图、观战、抓现象，主代理负责分析、普适修复、回归、整合和说明局限。未经要求不要主动替她找别的图的 bug。

**分系统看成效，整局看协同，用对照找原因。** 生产比有效产量、投产速度与升级净收益，物流比实收和断流，防御比守波、突破与损失，工程比按期履约和人手利用，其他见主文档。保留局部领先的候选。某项翻倍但少守三波时，检查与防御、能源、调度的组合。先单项、再组合、再多种子和留出图。一次胜利或一次回退都不足以切默认。并行局会共享墙钟思考预算。

每次方案取舍重新查 [九轮老玩家访谈](docs/knowledge/veteran-interview.md) 和 [v160.9 物流实测](docs/knowledge/logistics-v160.9.md)，父目录另有 `docs/Mindustry-interview.md`、`docs/Mindustry-logistics.md`。按 1 布局、2 寻路、3 经济、4 社区图、5 抢救、6 兵种、7 联机、8 蓝图、9 操作与末尾对照题查原话。第三轮与物流实测用于入口和扩建，第六轮用于出兵和空运。把后续玩家明确修正写进判断，区分玩家经验、待验设想和目标版本机制。拿不准玩法取舍就问小亦，有更好方案先讲依据、收益、代价和验证办法。架构与具体工程实现自主判断，避免把同一职责缝成多个调度器。

- **少占地、留出扩建空间、改线不断供。** 直顺优先，避矿、油池、地热、完整厂址与人用入口。绕行很大时集中牺牲一处通道，保护其余地块。同产区同品集中、蓝带并行，按吞吐选塑钢带、布桥、质驱与液桥。算上落点、供电、维护。禁止混料、堵口、无谓绕核。改线先验权限、旧线、旁路、缓冲、下游切换和回滚。未证明不断供就不拆，空运不能是唯一保障。即使带上少量货的损失可容忍，也要记录。
- 可拆无主废墟在工厂、带路、钻头、墙和扩建预测中投影为空地。基本防御和产线后尽早清厂区、周边、进出料及到核心或共享仓的走廊。清后重新核实地形、端口和占用。仅熔毁、幽灵、厄兆三类重炮优先保留，条件合适修复后按真实可用火力计入，可因防线升级再评估拆换。保护玩家、在建和受控建筑。自有旧设施拆换另走权限流程。
- **四种升级各归各的规划器。** 工厂只有第一批过渡设施可手搓，脱离前期的新厂和任意时期的换厂都用蓝图，造兵厂也算。算旧产量、可持续新增产量、电、材料、建造时间和断供风险，高收益可积极换旧。允许就近欠配，别为最后一点沙跨图拉料。缺图先核私库、存档和已验模块，分清无图、解析不支持、现场放不下、供料不足。需要补图时说明产品、产量、原料、地形、尺寸和预算，绝不上传私图。
- 钻头按地形现场摆，考虑加水、换大钻、多钻合并和拆后用地，供水后重新配平。防线也按地形，墙默认 2×2，仅大前期且塞不下时考虑 1×1。优先成排大墙、炮、共享弹带和溢流门、炮、冷却管和路由器，按射界和风险穿插维修、投影。先水后冷冻液，齐射炮可优先评估钍弹，少与造兵抢硅。仓库独立规划，5×5 核心目标是可旋转的 8 大仓加 2 小容器，按材料分步补，可以在验证入库等效后缩短旧带尾。
- 资源、产能、电力、防御、兵种分别判断阶段，富开局可跳级。先问能否创造前置条件，例如起适配电站再直上爆钻。安全区由生产与防御共判，开局尽量大，能守时积极扩，按能解开哪些矿、厂址与走廊评估价值，合并多次扩张避免反复迁防。中后期可考虑一次截断多个出生点的有效出口，仅算需要防守的线段。按陆、海、空、悬浮、跨墙能力分图，深水不挡海军，墙不挡空军。规划圈入后仍要守稳再投产。

## 3. 现有能力地图

按 `b42bf31` 查过入口、注册和主要调用关系。表里是职责边界，成熟度不能按类数或框图格数换算。专题保留原编号和当时版本语境，后续差量见本页和工程专题。

| 系统 | 已有入口和接通范围 | 仍缺的部分 |
|---|---|---|
| 01 全局战略 | `Solo.run`、`MainLine`、`GlobalStrategy`、`Development`、`SupplyPlan`、`Steward`。分维度评估、预算、耗尽预测、多需求候选、起电到耗电钻、扩地和重勘 | 多前置联合保留、独立项目同时施工、长期机会成本和失败后的跨系统重排 |
| 02 [生产 01～25](docs/design/production.md) | `LocalIndustry.outlook`、`ProductionStrategy`、`Econ`、`EconStep`、`EconUpgrade`、`DrillUpgrade`、`CoreExpansion`。蓝图选址与配平、首批过渡厂替换、矿线与仓库升级、工程兵和电力配套 | 换厂主要覆盖独立单机过渡厂。小蓝图换大、多旧厂合并、原址重建、共线保护和实战增产仍缺完整闭环 |
| 03 [防御 01～20](docs/design/defense.md) | `Mobility`、`DefenseAssessment`、`DefenseDirector`、`DefenseSafety`、`DefenseSupply`、`WallContinuity`、`TerritoryPlan`、`SpawnContainment`。通行、威胁、真实可用炮火、墙缺口、常漏点、供弹、后方电力和扩张评估 | 海岸侧翼、连续厚度、深水绕行、多出生点封锁还需玩家标注和正常波次验收。不要把地面墙的作用外推给所有兵种 |
| 04 [兵种 01～20](docs/design/units.md) | `Herd` 保护控制权，`UnitDirector`、`HaulDemand`、`FlightOrder` 分配运输缺口并借空厂出星辉，`BuilderLine` 协调工程兵，采矿、施工、抢修和战斗执行复用旧模块 | 运输是首个集中分配场景。尚缺所有角色统一工时与调拨、长期补损、战斗编队、T4/T5 规划和跨任务实效统计 |
| 05 [物流](docs/design/supply.md) | `Flow`、`EconFlow`、`Track`、`Gives`、`SupplyNetwork`、`SupplyMeter`、`CoreHub`、`BridgeIntake`、`LineUpgrade`。已有与规划线路共享端口判断，部分液体、空运、共享瓶颈、同品合流与带升级可核实 | 仍会无可行出入口。未统一求解任意多源多目标、远端液体、质驱和有旁路的安全改线。候选可行性要以完整路径复核 |
| 06 能源 | `Power` 或 `Shed` 管负载，`Feeds`、`Rejoin`、`Volt`、`Wire`、`StationGrid`、`ElectricPost`、`OilSteam` 管接入与发电。油电已经能脱离独影评估 | 多孤网预算、冷启动、持续净发电、负载优先级与恢复时间仍分散。不能按全图一个正余电推断本地有电 |
| 07 故障诊断与抢救 | `Doctor`、`SupplyRecovery`、`SupplyMeter`、`DeliveryAudit`。识别共因断点、反向、混料、损毁、缺电、上游和运力不足，先救可恢复产能，再看下游实际回货 | 有些故障只能诊断或延后。多源货物归因、误判分类、自动疏通混料、复发率和多次抢救顺序未齐 |
| 08 进攻 | `Army.campaign`、`Fight`、`Blast` 有目标评估、伤害和执行基础，空运可复用危险判断 | 本轮未开进攻验收，护航、点杀、自杀攻击、联合编队和攻克效率不能当已经完成 |

| 公共模块 | 现状和需补的接口 |
|---|---|
| A 世界感知与空间规划 | `Grid`、`EconGround`、`SiteClearance`、`Plan.survey` 共享清障、保护、通行与占地。部分现场路径仍需统一说明何处不通 |
| B 资源与预算管理 | `Book.free`、`ProductionBudget`、`ProductionLedger`、`EconBooks` 核材料、负荷与用量。清障预约和发布计划去重，跨孤网和失败沉没成本还粗 |
| C 多 Copilot 协作与任务调度 | `Board`、`Judge`、`Crew`、`Pilot`、`Hands`、`Swarm` 加 `WorkOrders`、`WorkLedger`。多工单可共存，经济主线分步发布，尚无完整全局派工 |
| D 玩家协作与权限 | `Ask`、`Talk`、`People`、`Role`、`Deed`、`Lessons`、`Herd`。玩家接管、计划、处理器和带货单位要保护，一次拆改不产生永久授权或偏好 |
| E 蓝图解析与知识库 | `Shelf`、`Print`、`EconPrint`、`Plant`、`LocalIndustry.catalog`。区分公开书架和本地工业库。能解析不等于可独立启动、接线和达产 |
| F 实战监测与反馈 | 游戏端 `Auto`、`WorkLedger`、`Econ.prove`、`Leaks`、`Swarm.report` 提供可观察证据。测试适配、观战、判分和反馈规范归侧线，见第 10 节 |

### Claude 的基础与实际开关

Claude 的手头分支已有 `Auto/Board/Judge/Crew/Pilot`、`Solo/MainLine`、`Flow/Doctor`、`Shed`、`Aim/Ammo`、`Douse/Lifeline/Hold`、`Miners/Hands/Herd/Haul/HaulAuto/Medic/Menders/Army` 等。桌面交接还提供全厂配平、电力、光环等实现与试验，后续集成和改造已改变调用方式。可用 `git diff --name-status 17713b5..b42bf31 -- mod/src server/server` 核主分支差量。不能把所有新增文件都归为 GPT 从零实现。桌面造兵部分有考场和方案，正式统一调度仍待补。用代码和当前配置核实旧文档里的“已写好”。

1. 看 `Ctl` 中的 `Auto.add`、服务器装配注入、`Bench` 筛选和现场日志。注册、开关打开、确实下单、已建、出厂、实际到达和持续有效各是一步。托管需看 solo 与 econ 或 aura。处理器电力开关选择 Power，否则 Shed，禁止两套同时启停同一负载。
2. 本轮对局模板为 `solo+crew+aim+ammo+power+fire+lifeline+hold+heal+hands+econ+aura`，另开 localPlanning、processorPower。Army、fix 和显式 haul 试验未列入本轮。普通台 `Unfit.names` 排除 haul。08.1 之后已移除有独影就自动开空运的旧通路。验证星辉需显式获准的本地试验、localPlanning 与 unitPlanning 均 true、模式包含 solo 和 haul，并配 crew 与 econ 或 aura 使托管执行。不要给普通 all 擅自开处理器。独影可挖矿，不符合 `Haul.carrier`。
3. 08 的建造专线曾被硅 600/900 阈值饿死。08.1 隔离付费场约 79.5 游戏秒出巨像，实战另看到施工。后续星辉专项 `fa850e02` 实收 4 件增弹 20，80 游戏秒未追加，恢复独影厂。尚不能外推全部空运或工程兵收益。要查实际启用、出厂、领取、到货、伤亡、调离、归还和停止增产。
4. 玩家角色名 `mindustry_copilot`，随后加 `_2`、`_3`。此提交单人默认，`/swarm 4` 是共 4 人，`/swarm it` 自动，`Swarm.limit=8`。64 人和 `/swarm it N` 是目标。Swarm 控制多个玩家机甲，与造兵、处理器和玩家单位分账。

## 4. 本轮工程到底改了什么

看 [工程专题](docs/design/engineering.md) 的调用图、字段说明和复测类。上一轮 27001 单人日志 t22189 清 12 个障碍时选的是钛矿线，t26082 重算切到玻璃，和已排大电力节点重合。不能把它写成同一座玻璃厂从头清障到冲突。

- 连续需求按物料领票，保留承诺的首交期限和速率。试摆不占地。确认项目后跨清障保留占地、出入线、收货对象、供电和用料，预约替换失败保留旧单。清后先复核原方案，再试同料备用布局，最多三次后延迟重勘。战略投资和扩建可分别预约。已预约的材料和已交 Board 的计划不能扣两次。
- 正常项目等待加权封顶 69，紧急优先级从 80 起。防务异地暂停、同地释放让位，保留票据。超时、玩家接手、掉仓、清障中止可退订。重领单要按实际在建进度核算。不要在预约临界区让出 Slice，也不能让自有预约豁免漏到别人的求解中。普通直下单路径有读冲突检查，尚未全部持有长周期票。
- 共享仓必须活着、同队、同库存且 linkedCore 对。掉仓使缓存失效，重找目标。按接近方向、第二格、实际容量、原线、装卸器、混料和保护区审入口，走通还要过 `EconGround.Road`、`Lode` 和 `Plan`。布桥第二发端限同品、自有、原端工作、有电和唯一卸口等条件。不能由一次成功推广到任意桥接。
- `DeliveryAudit` 和 `SupplyMeter` 用前槽移动、目的地收货和下游同帧消费核实实收。贴核和双发布桥用更严格证据。看不到可归属入库就列未确认。一次实收记 first，至少两个连续窗口都有收货且合计达到承诺才记 sustained。观察窗达标后仍可能断供。消费超过实收时压力回传供需规划。下一步还需要把多消费者、跨工程替代和连续失约放到同一张账里。

## 5. 版本与保留理由

| 版本 | 用途、收益和局限 |
|---|---|
| `0635649`、`cd957a8`、`1dcd7f8` | 废墟投影、分移动方式和常漏点、隔离本机机甲与网络交互限额。限流修复前的成绩先复核 |
| `92f97e8`、`d7243bc` | 防御与生产整合。08 早期候选 `dbd9d608` 有一局 result=stop、arena closed，专线已盖但多次采样无存活 T2/T3。仅作过程线索，不能断言从未出生 |
| `62ada86` / 观战 08.1 `94b944b3` | 已交付玩家的本机观战包，修首批工程兵与共同出口评估。旧包保留以重放两份反馈，未带后续运力、油电、工程改造 |
| `eff8602`、`03ee221`、`ca0c24e`、`6610809` | 运输缺口到星辉、海侧护带与独立起电、爆钻联合投资及玻璃预测、架构存档。历史基线 strategy81d / `e0c0d9f7` 自动能通关，供需失衡 |
| 供应实验 E / `b76c2580`、I / `8a061cd` / `ee9fc873` | 上一轮多构建同种子共 16 局，E 两模式均守完，单人末采硅 0 石墨 2，自动末采玻璃 0。I 可识别多缺口与共享仓失效，履约受限。保留 E 实验资产和 I 源码作对照 |
| works83a/b/c/d/g | 本机调试过程 jar 和日志。a、b 自动曾通关，后续有回退。部分带临时测试字段，口径不同，无逐个 Git 源码承诺。保留作线索，勿拿占位 works83unit 当有效版本 |
| `b42bf31` / `5cdaa97c` | 预约、入口与实收联合候选。包含小亦指定的架构工程章节。有真实投产，仍有未能投产的项目。可复编，尚不足以替换默认 |

### 历史数据避坑

先读父目录 `mindustry-copilot/planner/motion-audit.md` 和 `outbox/交互限流复核.md`、`outbox/交互限流作废清单.csv`。早期 WaveProbe 18 局和 4+12 局预试因机甲被当成真人远控而钉在核心，不能比较强弱。旧线上 24 局同类问题，Claude 那边的核查以她的复核为准。另有加速环境按现实时间限流踢出模拟玩家，旧台仍可能报 errors=0。清单列 21 局，15 测试、6 观战，按清单剔除。旧 `outbox/survival-320/progress.md` 显示 48/320 异常停止，不能引用为已完成长测，也不建议续旧构建。

正常判分先核主副机在线、真实位移、远建、送弹和人类干预。启动失败、断线、超时、stop、被踢、玩家插手单列，不能记正常负局。看过一眼与真正介入要保留玩家说明和原标记。跳波只作压力测试，快进按正常 tick 走。无限资源旧玻璃 558 预计、527 实测只能说明布局、产率和混料，不能证明付得起或能按期建成。

## 6. 本轮验证

编译了独立客户端源码和服务器合成包。公开书架常规检查 34 类，2 项双配置，追加 5 个专项。完整本机库常规检查 46 类，4 项双配置，追加相同 5 项。两套均通过。按类计数不能把重叠的检查累加成独立用例。检查 jar 只含 13 张公开蓝图，没有打入私人存档和额外蓝图。脚本和命令见第 8 节。

| 检查 | 证据和限制 |
|---|---|
| WorkOrdersCheck | 预约冲突、地块、材料、电力、抢占、恢复、释放和履约计时。含合成事件，不能直接报实战工期 |
| GlassClearanceCheck | 在引擎内抢地复测，公开书架清 4 障、下 27 件、实扣 363 铜，窗口 603/承诺 558 件每分钟。私库清 1 障、211 件、扣 1200 铜，锁定提交复跑玻璃 849，窗口 501/456。预设供电、现有库存、无敌人。验证付费、复核、首收、持续，不是完整战局 |
| CoreHubCheck、BridgeIntakeCheck | 掉仓重选铅实收与报价均 96/分钟。核心和连接仓的布桥原线 1800，双发 1810，双饱和 3600，最长收货空隙 1 tick。只代表该接法 |
| DeliveryAuditCheck | 核对同帧消费、误收、错目标、停电、恢复和窗口达标。错投、同品其他来源不能当本项目交货 |
| 既有回归 | OilFeedstockCheck 油转硅 1482 tick，建成后 532 tick 首达，120/分钟。IndustryReplayCheck、DepotCheck、LineUpgradeCheck 核旧供弹、改仓与带路，带升级 240 到 566/分钟。不能保证所有拓扑都能安全改线 |

## 7. 实战证据和下一处断点

隔离服务器、23 号沉没码头，正常波次、目标 30 波、每局上限 70 游戏分钟。下表每格仅一局。括号内是第 24 波首次采样的玻璃/硅/石墨。历史局复用原始记录。两种子都没有独立留出图。外部并跑和实时思考预算会令同种子分岔。

| 种子与组别 | 单人 | 自动协作 |
|---|---|---|
| 27001 历史 strategy81d | 29 败（881/0/2） | 30 胜（10754/0/3） |
| 27001 供应 I | 25 败（0/0/37） | 25 败（0/4926/4） |
| 27001 工程组合 | 27 败（2305/0/3） | 29 败（0/12/429） |
| 27002 供应 I | 24 败（0/3413/0） | 24 败（0/6116/4） |
| 27002 工程组合 | 30 胜（1884/36/3） | 30 胜（0/112/3823） |

另测 27001 单人预约单项 29 败（5647/0/3152），入口单项 26 败（0/23/49）。单项关闭新验收，不能按零实收或零履约解释。组合 4 局主机初筛均通过。27002 自动峰值 5、副机建 1063 件，helperFlownMin=0。该值是结束时仍在队的副机累计位移最小值取整，空队也返回 0。未追溯每位历史成员，不能确认全员始终有效，别拿来估算 Swarm 增益。也不能仅凭 0 指认旧罚站复发。

| 组合日志截止 | 低库存有目标的采样 | 需求/可行/预约/发布/开工/建成/首收/持续 | 按期/到期 | 冲突后重约/冲突，复工，重达标 | 监测到的最长断流 |
|---|---|---|---|---|---|
| 27001 单人，周期 | 400/400 | 7/3/3/3/3/3/2/1 | 1/2 | 2/2，2，1 | 0 tick |
| 27001 自动，终局 | 1001/1001 | 4/0/0/0/0/0/0/0 | 无到期 | 无 | 无可核交付 |
| 27002 单人，周期 | 306/306 | 10/4/4/3/3/3/2/2 | 1/2 | 1/1，1，0 | 0 tick |
| 27002 自动，周期 | 762/762 | 6/3/3/3/3/3/3/3 | 2/2 | 无 | 1107 tick |

周期为最后可见的 1800 tick 周期快照，可能少尾段。四个截面累计 27 票，10 可行并预约、9 开工建成、7 首收、6 持续，已到期 6 票有 4 票按期。**这组数字只衡量跟踪范围，不能换算成整局或所有工厂履约率。** 低库存采样仅三项物资不超过 5 时已有目标或在建的次数。0 tick 不代表库存没空。27001 单人预约到发布平均 21625 tick，约 6 游戏分钟。具体阶段均值、阻因、未确认数和单项开关见父目录 `outbox/工程复测/对照.md`、`results.csv`。拒因中的权限、资源、空间、调度或布局、其他可重叠，其他占比高，待细分。

**目前最有价值的四条复现线索**，在对应目录的 `config/claude-control/auto.log` 查 `works: #` 和 `supply: metaglass ticket=`。

- 27001 单人 #3 已有交付但未持续满足承诺，t54344 再报无入核路径。区分扩产被拒与旧厂完全停产。
- 27001 自动 #1 反复出现 `no way for metaglass out of it`，至少 t42810～88547 仍出现。4 票无可行方案。末采样三项均为零，应优先定位从蓝图出口到入库口到底哪一段失败。
- 27002 单人 #3 在 t47234 达到 195/166 件每分钟，#7 在 t71760 又找不到入核口。首厂达标不等于再扩一座有路。
- 27002 自动 #3 t40382 铅进不去，随后玻璃出不去，t67750 报无入核口。三张达标票为石墨、硅和钍，玻璃仍为零。守完不代表供应问题解决。

不要把拒绝字符串当最终根因。候选范围、上游接入、核心方向、预约排斥、容量与已有线路竞争均需分开记录。没有据此认定本图失守由玻璃单独造成。

## 8. 可重复的编译、检查、实战与长测

本机 PowerShell、Python 3.10.7、JDK 24（javac --release 17）、Git，游戏 v160.9。服务端依赖在父目录 `mindustry-copilot/vendor/server-release.jar`，19359009 字节，SHA256 `426719062D280A3C5CEF02A203EA37D708B829873EA8055877932E10A651839D`。下列命令从父目录运行，路径有空格时保持引号。脚本保存在本机授权区 `outbox/工程复测/`，只用于重现本轮，未提交测试线工具或私有数据。只克隆仓库无法还原私有对局。

```powershell
$env:Path = 'C:\Program Files\Java\jdk-24\bin;' + $env:Path
$env:PYTHONUTF8 = '1'
$runner = '.\outbox\工程复测\engineering.py'
python --version
javac -version
Get-FileHash -Algorithm SHA256 -LiteralPath '.\mindustry-copilot\vendor\server-release.jar'
python $runner build --rev 8a061cd --name supply82i
python $runner build --rev b42bf31 --name works83final
python $runner check --rev b42bf31 --name works83final
python $runner check --rev b42bf31 --name works83final --local
python $runner check --rev b42bf31 --name works83final --local --extra
```

每步确认退出码为 0，构建号分别应为 ee9fc873、5cdaa97c。最后一行是单独重跑 5 项，前两条 check 已包含它们。脚本按提交 `git archive` 到临时目录，在本机编客户端源码，再按 `server/assemble.sh` 的装配片段合成服务器、跑 `server/call.py`，产物为 `mindustry-copilot/build/hands1226/<name>.jar`。运行 `server/测试/verify_industry.py` 后另编 5 项。仓库常规检查入口未修改，单跑它不包含这 5 项。若仅有公开库和已装配服务器 jar，可在仓库根运行 `python server/测试/verify_industry.py --server <v160.9服务端路径> --mod <装配后jar路径>`。本机同名 jar 构建号相同则复用，号不符会拒绝。强制全新复编换一个 name，再把 check、play、summary 的 name 一并换掉。check 的 rev 选择测试源码，play 的 name 选择 jar，别混用。未提交修改不会进快照。

```powershell
foreach ($seed in 27001,27002) {
    python $runner play --name supply82i --mode base --seed $seed
    python $runner play --name supply82i --mode base --seed $seed --auto
    python $runner play --name works83final --mode both --seed $seed
    python $runner play --name works83final --mode both --seed $seed --auto
}
python $runner play --name works83final --mode work --seed 27001
python $runner play --name works83final --mode hub --seed 27001
python $runner summary
python '.\outbox\工程复测\report.py'
```

模式 work 关闭 Hub 和新 Feedback，hub 关闭 Works 和新 Feedback，parts 仅关闭新 Feedback，both 全开。对应 JVM 属性 `-Dclaudectl.noWorks=true`、`-Dclaudectl.noHub=true`、`-Dclaudectl.noFeedback=true`。全开 jar 与老 jar 有共同底层变动，单项开关不能代替独立编译旧版。base 本身不改变 jar。上表 27001 的 I 复用了上一轮原结果，重跑会新建独立目录，不能覆盖原记录或挑最好的一次。

**长测配方，交接时没有开启。** 获得新一轮任务后才执行。以下每组从 27003 起连续 40 个种子，单进程串行，沿用同一图。若要做直接对照，再跑相同种子的供给 I 两组。多地图统一跑分需与测试线协调。

```powershell
python $runner play --name works83final --mode both --seed 27003 --count 40 --timeout 1000 --resume
python $runner play --name works83final --mode both --seed 27003 --count 40 --timeout 1000 --resume --auto
python $runner play --name supply82i --mode base --seed 27003 --count 40 --timeout 1000 --resume
python $runner play --name supply82i --mode base --seed 27003 --count 40 --timeout 1000 --resume --auto
python $runner summary
python '.\outbox\工程复测\report.py'
```

- `FastServer.java` 将每帧固定为 1/60 游戏秒，去掉等待，仍按正常波次。每局独立配置、空闲 TCP/UDP 端口、白名单和临时目录，不读写玩家存档。timeout 单位为真实秒。resume 遇同标签同种子的非空 results.jsonl 会跳过，仍需人工核验结果、种子、位移、掉线和接管。重跑异常局去掉 resume，单独指定 seed。
- 固定夹具是 `mindustry-copilot/build/hands1226/coop06ywatch-Sunken_Pier-27001-*/` 的 config/maps、library、industry、fuel、config/claude-control/bench/list.txt。别清掉。对局结果在同层独立子目录，按 `web/results.jsonl` 看版本和判分，`out.log` 查 PIER、PORTS、LANE 采样和异常，`config/claude-control/auto.log` 查报价与工单。分析脚本按标签筛选，额外名称用 `python $runner summary --name 新标签`。summary 与 report 会刷新派生表，原局仍保留。表含早期实验，不要跨构建混算。
- 若装配脚本、字段、基准夹具、目录、模块开关或 JDK 改变，先用一个已知提交复刻，失败先查版本和权限。不要把独立复测脚本当成正式测试平台继续扩建。

## 9. 私有材料与历史索引

位置均相对本机父目录。**原始材料仅限本地。** 不进公开仓库、Issue、PR、云盘、外部分析服务或聊天附件。不要把目录清单、截图、用户名、令牌、私人服务器配置和绝对路径贴进公开提交。授权的公开书架与玩家库必须分开，不能把私有图裁一段就当成公开资产。

- `handoff/` 有 for-GPT-private.zip、交接给GPT.zip、桌面端交接及私密压缩包。已收到的副本在 `inbox/`，包括 takeover-1226、balance-de5fe700。原始归档保持只读。私有蓝图库在 `mindustry-copilot/private/archive`（551），社区图在 `mindustry-copilot/build/maps/community`（51）。
- 本机 check --local 依赖 `inbox/` 下 watch-library-05、watch-fuel-05、watch-industry-02、coop05-power-1226、coop05-coast-1226/10.msav、coop06-pier-1226、coop081-pier-1226。后续换目录只改本地参数映射。存档、私人地图、配置、截图、ZIP、可逆编码和原始日志不能打进 jar。
- 在 `outbox/` 查 `观战-GPT-协作08.1/问题/` 及各版本同级目录。查 `协作06逐包复核与协作07验证.md`、`协作06-25号逐包复核.md`、`协作07逐包复核与协作08验证.md`、`协作08.1逐包复核与候选验证.md`。08.1 两包分别是海侧供弹带暴露和油池闲置，已在后续候选分别验证补墙后仍供弹、无空军厂或独影时油水电净供电约 321～322/秒。旧包本身保持原样。
- 上轮详见 `outbox/供应网络与动态供需对照.md` 和 `供应网络与动态供需采样.csv`。本轮 `outbox/工程复测/` 有独立复测入口、固定 tick 启动器、分析脚本、CSV 和对照表。不要删除承载原局、构建与夹具的 hands1226。若换电脑，需通过小亦授权的私密方式迁移本地工作区，GitHub 只能恢复公开代码和文档。

## 10. 同一工作树内的并行开发和用户协作

**观战、测试与人类反馈系统归另一条侧聊独立负责。** 本文交接的是游戏算法。侧线源码和文档可以只读查阅。涉及重叠先告知小亦、协调接口，禁止顺手改、覆盖或代发。交接时侧线正在工作，未假设已发布或完成。不要按文件时间猜归属。

- 同树查 `docs/design/testing-handoff.md`（测试线交接，若尚未生成看其最新进度）、`docs/design/testing.md`（当时为 v2.1 草案）、`docs/design/feedback-schema.md`、`docs/design/mindustry-review/SKILL.md`。这些文件由侧线维护，当前 Git 快照可能还没有。查工作树后再按实际版本对接。观战或原问题复测先读侧线交接和复盘流程，仅收件时不要擅自提前复盘。
- 本轮已将主架构中先前要求的工程章节和供应进度按内容选入算法提交。工作区中其余测试链接、边界与模块 F 变动和 AGENTS.md 的测试说明留给侧线。相关 `Bench`、`Booth`、`Seat`、`SeatAudit`、`WatchMark`、`Swarm`、`BoothTraceCheck`、`LabProbe`、`tools/watch/`、`tools/lab/` 等以侧线工作树为准。本轮曾临时试接测试输出，已撤回本人对 Bench 和常规检查入口的改动。最终用游戏端 `Auto` 写日志和额外独立检查类验收，未依赖侧线未完成字段。
- 下一步要协调工单 ID、截止时钟、快照还是终局、到货来源、人员在线区间、干预和异常判分，确保可从游戏只读日志重建事实。游戏逻辑不应依赖测试服务在线。尤其在改 64 人调度、Swarm 统计、报表或 `verify_industry.py` 前先解决编辑范围。脚本与旧成绩只作复现依据。
- 开发时小亦会随时提问。先回答，再继续原活，除非明确暂停、改变方向或只让收件。有歧义可问，普通实现自主处理。适合独立验证的任务可按明确边界交给子代理，告知写入范围、隐私、测试及验收条件。主代理负责通读、整合、跨问题根因和整局复验。子代理单项通过不能替代真实对局。
- 玩家观战优先给值得看的图号。默认端口 6567，协作 06 的 6599 是历史例外，已有实例不抢占。输出文件带协作或守波版号。每批反馈按版本与编号逐包核原话、坐标、截图、存档和日志，主代理先通读全批。**全部看完后先在聊天逐包单列问题给玩家核对，重复也单列**，区分事实、推测、复发和缺证，再改算法。独立包可分人，共用决策或同一文件的包合并分工。复测要回到原始场景和失守路径。若要求先完成手头任务，就按她指定的顺序处理。
- 提交时用明确路径和分块暂存，逐项检查 `git diff --cached`、`git diff --cached --check`、新旧提交之间文件列表。特别注意同文件的别线改动。禁用全树暂存、重置、清目录、跨线 stash 或擅自并 main。使用用户授权的开发分支做存档，推后对照远端哈希。分支存档不等于发布或部署。

## 11. 恢复开发后的顺序

1. 优先把第 7 节的四个工单拆到具体拒绝阶段。先核蓝图出口、原料、走廊、末端方向、同品桥接或合流余量、共享仓可达性，再判能否换布局、改施工顺序、改投其他入口或先扩仓。保留旧线，保护既有供弹和玩家入口。用相同样本核首收、持续、按期、最长断供和重排成功，复测单人和自动。再补多种子和留出图，按玩家观战边界执行。
2. 完善未成案和排队过久的回告。区分资源、地形、权限、算法失配与过期。若已建无货，就查供料、供电、出口、吞吐、下游实际收货与追不上消耗的差别。建立可核的基线后再决定保留哪个组合。当前没有证据可以忽略低履约换取单次守波。
3. 按小亦最新排序，工程、枢纽、供需第二轮之后是全局任务池与 Swarm 1～64、能源重构、生产第二轮蓝图换厂、兵种第二轮和进攻。可按依赖和实测调整。防御暂按玩家反馈改。不要因看到旧交接或侧聊远景，越过当前优先事项。**本次交接后暂停，等待新对话。**
