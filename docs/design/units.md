# 兵种系统实现与续作指南

**开发版更新**　`c0a8935a` 已包含下文 8.1 之后的兵力采样与订单能力，托管 `Solo.run` 调用 `UnitDirector.update`。首台工程兵有独立付费与接管证据。`BuilderLine.supply` 的首台停供、`Hands` 的主控换机和 Swarm 助手派工分别查。助手普遍换机、连续造兵收益与进攻编队尚未验收。

复核兵种 03、07～09、12～17 时，先固定可用机甲数，看谁接管、原单位失去什么任务、关键工程节省多少工时，再比较多造一台。`siliconStart` 只给可能争料的硅启动项目有限勘测时间。`reconstructorDuty` 修正空载的超速收益估计，未解决第二台生产决策。

本页以 Mindustry v160.9、协作 8.1 构建 `94b944b3`、提交 `62ada86` 为检查点。Claude 交接基线为 `claude/hands` 的 `17713b5`。两份代码可在本地用 `git diff claude/hands 62ada86 -- mod/src server/server` 复核。后续候选的状态另记，避免拿新源码解释旧观战。

继续开发先读仓库 AGENTS.md、[访谈第六轮](../knowledge/veteran-interview.md)、[生产系统](production.md)、[防御系统](defense.md)和[搬运交接](../handover/haul.md)。本页编号独立于生产和防御。生产图的 25 指向这里。

## 目标与调用方向

生产、防御、进攻分别提出工作量、地点和期限。兵种系统只维护一份可用兵力及任务账，统一决定调谁、补什么、补多少、何时归还。厂房蓝图、选址、供电、供料与配平仍由生产负责。威胁和战术目标由防御、进攻负责。以下 20 项是职责划分，可共用代码与执行器。箭头表示目标依赖，接通情况见下表。

```text
       PRODUCTION             DEFENSE              ATTACK
           |                     |                    |
           v                     v                    v
     [04 Demand]           [05 Demand]          [06 Demand]
           |                     |                    |
           +---------------------+--------------------+
                                 |
                                 v
 [01 Unit catalog] ------> [07 Capability]
 [02 Ownership] --------->       |
 [03 Live inventory] ---->       v
                          [08 Priorities]
                                 |
                                 v
                          [09 Assignment] <---------------+
                                 |                        |
                    +------------+------------+           |
                    |                         |           |
                    v                         v           |
             [10 Shortage]              [14 Dispatch]     |
                    |                         |           |
                    v                         |           |
             [11 Composition]                 |           |
                    |                         |           |
                    v                         |           |
             [12 Feasibility]                 |           |
                    |                         |           |
                    v                         |           |
             [13 Production]                  |           |
                    |                         |           |
                    +----> [03 Inventory] ----+           |
                                              |           |
              +------------+------------+-----+------+    |
              |            |            |            |    |
              v            v            v            v    |
          [15 Mine]   [16 Haul]   [17 Build]   [18 Fight] |
              |            |            |            |    |
              +------------+------+-----------+------+    |
                                  |                       |
                           [19 Recovery]                  |
                                  |                       |
                                  v                       |
                           [20 Feedback] -----------------+
                                  |
                 +----------------+----------------+
                 v                v                v
             PRODUCTION        DEFENSE           ATTACK
```

两处 03 指同一份实时账。13 在单位真正进入世界后才把它转入现役。15 至 18 一般直接向 20 回报，需撤退时才经过 19。20 更新 09 的可用兵力，同时把缺口和到位情况反馈给原始需求方。

## 协作 8.1 的实际开关

共享代码在 `mod/src/claudectl`，服务端专用代码在 `server/server/claudectl`。从 `Ctl` 的 `Auto.add`、`ServerSide`、`Bench` 设置的 `a.on`、`Auto.tick` 和 `Solo.run` 依次检查。注册、开关打开、实际接单、到岗和验收分开记录。

| 状态 | 已核对的入口 |
|---|---|
| 观战初始开启 | 本机包的对局配置为 `solo+crew+aim+ammo+power+fire+lifeline+hold+heal+hands+econ+aura`。Watch 依据配置传入 localPlanning 和 processorPower。Hands、Crew、Hold、Medic 随该配置启用。辅助玩家 Swarm 由观战命令调节，与兵种数量分开统计 |
| 运行时变化 | Bench 初始按 Unfit.names 排除 haul。Solo.workers 看到独影后能打开 haul、mine 和 crew。Solo.run 也会按施工积压和工程兵数量打开 hands。不能把前者的日志当作已有运力 |
| 已注册但上述配置未开启 | Army 的开关是 army，Menders 的开关是 fix。处理器调度、攻击与维修的实际调用都要再看运行时状态。Fight、Blast 是工具类，Haul.Manager 会使用 Blast.Fire 估算危险 |
| 不依赖单独开关 | Herd 在 Ctl 中逐帧维护控制权。MainLine、FrontSupport、LocalIndustry、BuilderLine 受 Solo 路径驱动。开了 solo 仍须符合预算、资源、规则、安全和建设条件 |

## 职责、现有能力与缺口

“复用”表示交接时已有可调用的执行基础，“部分”表示已有分散实现，“待建”表示缺统一决策。交接时的 5 项复用、12 项部分、3 项待建仅用于定位工作。各行右栏同时给出下一步的验收条件。

| 编号与职责 | Claude 交接时已有 | 接手后至 8.1 | 后续输入、输出与验收 |
|---|---|---|---|
| 01 兵种能力数据库 · 部分 | Haul.carrier、Army.fights、Miners、Hands 分别读 UnitType 属性 | Mobility.of/terrain 区分移动类别，BuilderLine.recipe 读工程兵配方 | 按版本和队规整理移动、采矿、载货、建造、修理、战斗、生存、成本与升级路径。向 07 输出能力和限制。用独影与星辉验证分类 |
| 02 控制权 · 复用 | Herd.tick、commandable、free、claim、release、personal 处理指挥权和交还 | 沿用 Herd，Swarm 另管辅助机甲 | 03、09、14 共用同一权限检查。人工改令、带货、有载荷或外部处理器接管时不得重新分派。验同一单位只归一方 |
| 03 实时兵力 · 部分 | 队伍 countType、Herd.held/text、Haul.Manager.posts 分散计数 | BuilderLine 读取各级 payload 和现役巨像，Swarm.report 跟踪副机甲 | 以世界、队伍和单位 ID 记闲置、在途、执行、受伤、失控、损失。以产线和批次另记在产、停机。验换图清空、出厂去重 |
| 04 生产需求 · 部分 | MainLine.carriers、Miners.need、Hands.jobs、Haul.Look.wants | LocalIndustry.outlook 纳入首批缺料，生产账见 production.md | 将矿物缺口、物品每分钟、施工工时及期限交给 07。固定线投运后撤掉对应需求 |
| 05 防御需求 · 部分 | Board.Need、Army.guard、Medic、Menders | DefenseAssessment.evaluate、DefenseSupply.inspect、FrontSupport.reinforce | 按防区提交首发前送弹、增援、修复时限和安全落点。验断弹和失守时能抢占且不重复派兵 |
| 06 进攻需求 · 部分 | Army.plan/campaign、Fight.judge、Blast.worth | 沿用原评估 | 按目标、路程、损耗及撤退条件提出所需编队和出发时限。验守军预留不足时推迟出发 |
| 07 有效能力 · 部分 | Miners.rate、Hands.seconds、MainLine.hands、Fight.dps | 有了多机甲和专用工程线，估算仍分散 | 从 01 至 06 计算到岗时间、存活概率、有效吞吐和机会成本。MainLine.hands 会合计可建造的 Poly、Mega，需扣除远处、受控、在修及其他承诺 |
| 08 优先级与预留 · 部分 | Board.urgency、Herd 的采矿、战斗、修理、治疗优先级 | Board.defer、Book.commissioning 增加施工推迟和首批物资预留 | 另留应急兵力与物资。优先级随期限变化，验相近任务不会频繁往返抢兵 |
| 09 全局兵力分配 · 待建 | Herd 提供逐个认领，Board 可登记需要 | 仍由各模块分别争取 | 按价值、到达期限、距离、能力、放弃原任务的损失分配。把同一单位对同一时段的唯一承诺交给 14，缺员交给 10 |
| 10 未来兵力缺口 · 待建 | Haul.Look 跟踪短缺，局部能估算工期 | 首批缺料可见，缺兵未统一 | 扣除能按时到位的现役、在产及固定线。零搬运兵也须读需求。验临时缺口、持续不足和战损补位 |
| 11 兵种选择与编制 · 待建 | Solo.crew 和 workers 有独影目标 | 新增专用巨像线和旧线升级路径 | 从 10 决定兵种、数量、等级、停产和补损。运力不足评估星辉。工程兵按未来工时收益评估，不能只看灾后积压 |
| 12 可行性与收益 · 部分 | MainLine 的造价、工期和回本估算 | BuilderLine.affordable、outstanding、supply 核算专线建设及首批物料、供电和上限 | 合并禁用规则、单位上限、启动时间、完整供应和服役期净收益。验缺资源时保留防御底线并反馈短缺 |
| 13 生产协调 · 部分 | Solo.hangar/workers、Pilot.restock | FrontSupport 给旧线升级，LocalIndustry.expand/builders 建专线，BuilderLine 给 Pilot.targets 单批配额，Board.discharge 保护出口 | 向生产交付可追踪的批次。核对实际出厂后回写 03，任何阶段卡住都报告原因。验两套控制器不抢同一厂 |
| 14 调派与归还 · 部分 | Herd.releaseAll、Army.callsAll/fighters、HaulAuto.stop | 沿用，尚无全局交还确认 | 只分派 09 已获授权的单位。被征用立即扣减原能力，待回货、解除控制、归队后恢复额度。验伤退和战后归还 |
| 15 自动采矿 · 复用 | Miners.run/pick/order 和 Herd.mine | 沿用，已观察巨像转去采矿 | 回报实际入库、航程和占用。验充足时让位、空闲时恢复 |
| 16 兵种空运 · 复用 | Haul.Look、Manager.tick、HaulAuto.run 和生成的处理器程序 | 沿用，已观察开关打开，未证明星辉自动补充 | 读取缺货、路线、安全和可用兵。验领料、送到目标、停机不丢货、固定线接手后释放 |
| 17 协作建造与抢修 · 复用 | Hands.sit/muster、Crew.start、Menders.rebuild/repair、Hold.giveBack | Swarm 协助施工，Pilot 按配额补料。已观察 Hands 切换到巨像施工 | Crew 主要执行本机机甲任务。按施工进度和修复量验收，避免把主控切换前后重复算作两名工人 |
| 18 作战与进攻 · 部分 | Army.defend/engage/campaign、Fight.route/judge、Blast | 基础沿用，防御评估已有多种地形和威胁 | 按目标反馈集结、接敌、撤离和战损。混编同步、护航和神风实效仍需独立验证 |
| 19 伤兵撤退与恢复 · 复用 | Medic.limit/go/back 选择伤员、维修点和返回路径 | 沿用 heal | 回报离岗、预计恢复、归队或损失。验断电、维修点被毁、旧任务已取消时重新分配 |
| 20 运行反馈与校准 · 部分 | Auto.log、Herd.text、HaulAuto.count、Army.learn | BoothTrace、Swarm.report 和专线阶段日志扩充观测 | 将目标、实际到达、实际完成、损失和失败原因关联到同一任务。向 09 和三个需求方反馈，按闲置、迟到、损耗、升级效果及固定线替代修正下一次判断 |

## 续作顺序和易错处

1. **先统一认兵与记账。** 模拟时间 60 tick 为一游戏秒，格与世界坐标按 `tilesize` 转换。用世界、队伍、需求键、单位 ID、批次号和采样 tick 关联记录。Herd.free 是带优先级的征用判断，会更新标记，不能把它的每次肯定答复都算成空闲。Hands.takeable 在 Role.ALONE 下能临时借用部分 LogicAI，其他系统不能据此把处理器的兵算进闲兵。Herd 在总动员时还有软标记例外。换图、停机、人工改令、阵亡都要注销旧承诺。
2. **再接零运力到实收。** 8.1 的 Haul.Manager.tick 在筛选出零可用运输兵时提前返回，前面仍会运行 Look.tick。用候选兵载量对 Look.wants 和 Board.SUPPLY 去重，独立估算缺口。Haul.carrier 要求能载货、可控制、飞行、直接从厂生产且不能采矿、施工或治疗。星辉 Flare 符合，独影 Mono、幻型 Poly 和巨像 Mega 均不符合。Haul.free 排除带货、标记、指令和非 CommandAI，仍要核对 Herd 认领、人工保护及 Manager.waiting 为别人的处理器保留的名额。
3. **处理长期需求与临时调拨。** 按访谈 6.2、6.3、6.11，前线缺弹优先救急并同步铺固定线，其次为超速和维修补料、新厂临时投产、远端低耗补给。综合往返、装卸、风险、仓底、上限、在产和固定线完工时间，再决定是否补星辉。不改玩家的厂，不把独影专用升级链切成运输兵生产线。若军队征用，HaulAuto 会走 stop，Manager.stop 只给 Post.holds 确认仍属自己的站写返货程序。leave 会让站继续工作。历史站、改写过的程序或链接、已关的开关都要独立验证，不能靠识别程序标识自动接管。
4. **最后扩大工程投资和作战范围。** 旧厂路径 FrontSupport.reinforce 依赖重建积压，至少 3 独影且积压达 12 才评估加法，积压达 30 并已有 2 幻型再评估乘法。专线走 LocalIndustry.expand，先起蒸汽站，再用蓝图的工厂和两级重构厂。不要将旧厂条件套到专线。结合访谈 6.1、6.6、6.9，比较未来建设与维修工时、出兵时间、供电、留给炮塔的硅和部队生存。随后扩展陆海空、护航及高阶编制，桌面考场和对照策略不能代替已接线的生产算法。

### 反馈口径

需求方提交目的地、所需能力、数量或速率、时限、风险、当前固定线状态。执行方分别回报已派、预计到达、实际到达、完成、失败和撤销。HaulAuto.count 用远离核心时载货下降估数，不能单独证明货到了指定目标。需要目标 ID、物品、实际交付量和时间，若目标同时消耗则用交付事件或独立计数核对。

| 接收方 | 需要看到的结果 |
|---|---|
| 生产 | 实际采矿入库、投递吞吐、在岗和可调工程兵、施工速度、缺料与补兵期限。调离立刻减少可用额度 |
| 防御 | 各区能及时赶到的兵、有效火力、送弹和抢修的预计与实际完成、尚缺能力、战损与恢复时间 |
| 进攻 | 可出发编队、留守和伤退扣减、实际到达、战损和剩余战力。战后释放要回写 03 |

## 8.1 之后的独立候选

以下变更随后并入开发分支，历史观战 8.1 按上文检查点理解。以下为这份工作分支新增和更新的部分，编号沿用同一张图。

| 编号 | 已接入的代码与数据 | 仍需验证或实现 |
|---|---|---|
| 01～03、07 | Solo.run 在托管规划中调用 UnitDirector.update。每 30 游戏刻读取世界状态，Herd 和 HaulAuto.assigned 只算一个控制者。区分空闲运输、受控运输、在产、采矿、建造、维修、军队、伤退、受保护和损失。当前机甲由 MainLine 单算 | 暂按角色记人数、按可用工程兵记造速。尚无全兵种成本库、分地形作战效能和逐个单位的历史队列。损失是采样间已见单位的死亡数，可能漏掉极短期单位 |
| 04～06、08～10 | Haul.Manager.tick 在没有运输兵时也调用 HaulDemand.survey。分开算生产和防御需要的星辉数量，复用 Look 断供观测、Board 请求、航程、敌火和处理器可用性。UnitDirector.split 先保送弹，后分生产，一架只计一次。在产星辉抵扣补兵数量，不抵消当前未送达的缺口 | 目前分配的是运输能力，实际路线和控制权仍由 Haul、Herd 负责。还没统一计算进攻编队、逐区援军和未来全厂建造工时。持续缺料是固定线不足的近似，尚无完工时间预测 |
| 11～13 | FlightOrder.tick 在缺口持续后依次检查可用工厂、上限、解锁、供电、配方和处理器预算。只借用 Deed 可核实且空闲、无存货、出口畅通的独影厂，每次只供一架。出厂后恢复原厂并冷却再评估。FrontSupport 和 Solo.workers 不接管借出的产线。BuilderLine 的巨像专线独立保留。缺料反馈给 LocalIndustry.outlook | 暂不专门新建星辉厂，不会为临时运货拆工程兵产线。先观察 5 游戏秒以上的紧急缺口，普通需求按航程等 10 至 30 秒。尚未联合求解所有 T1～T5 编制和升级时机 |
| 14～19 | 继续使用 Claude 的采矿、施工、战斗、伤退与搬运执行器。Hands 不再接管 LogicAI。HaulAuto 写处理器前复核地点、程序、链接和归属。旧处理器、别人先用、带货、已关停和 Army 总动员要单独处理。正常空运不主动给托管单位厂和重构厂塞两批原料 | 已验证停机退货及单元级征用归还。现有战斗与医疗算法仍按各自规则行动，未完成统一的战役级调拨 |
| 20 | 单一 UnitDirector.Report 记录运输缺口及分配、航程、在产、人员状态、损失、工程速度、生产状态和累计到货。MainLine.hands 按当前可用工程兵算工时。DefenseDirector.dispatch 在单座干炮仍缺运力时提早处理永久供弹。Haul 的非返仓任务在处理器投递指令前后比较同一受控单位货量，HaulAuto 读取累计回执 | 回执汇总到车队，切换程序时可能漏计。尚不能按每个目的地对账。tripTicks 是估计往返时间，没有包含排队和建厂时间。还需补真实采矿入库、施工节约与各防区到岗时间 |

### 复现候选

保留 Unfit.names 的普通测试台限制，取消因场上出现独影而自动开启 haul 的路径。只有在本地试验台启用 `-Dclaudectl.localPlanning=true -Dclaudectl.unitPlanning=true` 且模式明确含 `solo+crew+haul` 并带 `econ` 或 `aura` 时，才同时具备本机试验和托管生产条件。不能把普通 `all` 当作许可。线上观战包未切换。

1. 用 `server/测试/verify_industry.py` 跑 HaulDemandCheck、FlightCheck 和 UnitDirectorCheck。FlightCheck 还会在单独进程传 `-Dclaudectl.haltFlight=true` 再跑一次。工程兵也分两个库存档位跑 BuilderCommissionCheck。
2. 隔离场上只有独影，另有缺弹齐射炮和可借的独影厂。候选 fa850e02 在 t600 发现缺口、t900 切换、t1819 出星辉、t3012 处理器接手、t3023 拿货、t3150 到货。实收 4 件、弹药增加 20，回执 4，合计消耗 95 硅含处理器。再观察 80 游戏秒未追加，厂已恢复独影，原所有权保留。
3. 停机变体在带货时连续停两次，核心收回货物，兵已释放，回执为零。其他隔离检查覆盖零运力、处理器不可得、外部控制、现有线路接手、满编、无硅、工程兵预留、重复承诺、征用、归还、死亡和换图。后续要加不同队规和多核心实测。

4. 同种子自动协作实战的早期候选 d72b90c3 在 t51948 首次借用空军厂，t53195 出厂。t72652 已累计 25 件投递回执。增加处理器预算检查后的候选 fa850e02 在 t22977 观察到巨像，t84467 已检测到空运需求但受硅储备限制。两局不用于计算胜率。

## 已有证据和复测

- Claude 的搬运交接记载了停机与带货检查。它是历史证据。针对新控制权和自动出兵需要重跑。可先看 `bench/coop17/wire/HaulWire.java`、`teams/haul/tests/HaltProbe.java` 和 `teams/hands/tests/claudectl/HandsTest.java`，核对是否使用当前源码。
- 8.1 已在隔离引擎付费施工验首台巨像。用 `python server/测试/verify_industry.py --help` 查看参数，提供本机授权的 `--pier` 和 `--industry`，按环境补齐 `--server`、`--mod`、`--catalog` 和 `--fuel`。BuilderCommissionCheck 关闭波次，分别用建后余硅 520 和 1100 对照，高库存另传 JVM 参数 `-Dclaudectl.builderHighStock=true`。均约 79.5 游戏秒出厂，机甲送入 200 硅、15 铅、40 石墨、40 玻璃、80 钛。完整专线出厂不能外推到所有工厂和地图。
- 协作 8.1 正常波次、23 号、种子 27001、自动协作的一局过程记录中，t9992 运行时打开 haul 和 mine，t24268 专线下单，t27920 加法接到独影，t28460 乘法接到幻型，t30320 确认巨像在场，t30940 挖铅，t34238 Hands 切换，t36000 观察到施工。该样本验证了出厂与使用，不能据此判断空运实收或通关率。
- 后续最低验收包含零兵时发现持续缺货、实际出星辉、真实接单送达、固定线稳定接手后停止追加、同一兵不被两边重复承诺、调离和归还、货物保全、伤亡和断供、处理器被人改写、关机与换图。再跑有敌人的同种子对照，核查主副机甲在线、位移、人工干预和异常退出。私有蓝图、地图、存档及原始日志留在本机。
