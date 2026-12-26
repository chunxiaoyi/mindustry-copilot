# 生产决策与安全区

协作 08 的实现和续作入口。先读 AGENTS.md 和九轮访谈，重点查第 3、4 轮的厂、仓库和电源，第 5 轮的断供，第 6 轮第 1、6 题的运输和提前出兵。对照 [防御系统](defense.md)。图中是职责，代码可以共用模块。* 表示尚有局部实现或近似，+ 表示从上一个决策返回重算。

```text
                   [01 world] <---------------------------------+
                  /     |     \                                 |
              [02]     [03]   [04]                              |
                |       |      |                                |
                |      [05] -> [06] <------- defence demand      |
                |               |                               |
                |       [07] -> [08] <---- [25* units]           |
                |               |                               |
                |   +-----------+---------------+               |
                |   |       CORE DECISIONS      |               |
                +-> | [10 upgrade] [13 expand]  | <--> defence  |
                    |         [21 choose]       |               |
                    +-----------+---------------+               |
                                |                               |
            +-----------+-------+--------+----------+            |
           [09]       [10]             [11]       [12]          |
            +-----------+-------+--------+----------+            |
                                |                               |
                           [13 site]                            |
                                |                               |
                           [14 survey]                          |
                      /         |          \                    |
                  [15]         [16*]       [17*]                 |
                      \         |          /                    |
                           [18 balance]                         |
                                |                               |
                     [19 cost] -> [20 gain]                     |
                                   |                            |
                    +---------- [21 choose] ----> [08] retry     |
                    |                                           |
            [22 work] --> [14] after clearance                  |
                    |                                           |
            [23 verify] --> keep old line if uncertain          |
                    |                                           |
            [24 actuals] ---------------------------------------+
```

10、13、21 在图中出现两次，表示先提出需要评估的方案，再按实际可行性回算。核心决策要同时看到补料、升级、新建和外扩。施工队不能因厂的规划图已经画出就拆掉旧线。

## 从需求到实收

共享代码在 `mod/src/claudectl`，服务器在 `server/server/claudectl`。每种物料按件/游戏分钟核算。电力统计按每秒，读取 PowerGraph 的每 tick 数据时换算。不要把计算耗时和游戏时间混用。

| 编号 | 职责、代码和边界 |
|---|---|
| 01 世界快照 | Board、EconBooks、EconGround 分时读取世界和团队设施。执行前再核实归属、占地和资源 |
| 02 地形价值 | TerritoryPlan.plots/value 计算完整空地、矿、热源和浅液面。开局尽量圈入高价值地。当天然地形分割厂地，不能按同面积空地等价处理 |
| 03 设施与线路 | EconFlow 拓扑、EconBooks.Line 和 Deed 区分生产、共享、弹药、授权及保护对象 |
| 04 库存与承诺 | Book、Econ.left/kept、ProductionBudget 扣在建承诺、维修和弹药保留，等待另一项材料时复查负收入 |
| 05 实际收支 | ProductionLedger、Econ.learn、EconModel.net 区分带口入库、观察估计、扣取料后的净变化。满仓或样本不足时不推断缺产 |
| 06 目标与缺口 | LocalIndustry.outlook、Board.shortOf、Econ.aimAt 综合指定目标、防务物资、即将耗尽的物品和主动升级机会 |
| 07 蓝图库 | EconPrint、LocalIndustry.catalog 解析可用输入、输出和成本。过渡以后新建工厂及任何工厂升级均用蓝图。钻头、防线例外。缺蓝图主动报场景 |
| 08 产业链瓶颈 | Econ.ideas/hurdle/missing、EconModel.settle 逆查限流、待补原料、缺电和前置建筑所需物资 |
| 09 钻头 | EconStep.Mine、DrillUpgrade 按矿脉、供水、上下游运力和能耗选址或替换。自有设备另走权限校验 |
| 10 工厂升级（核心） | ProductionStrategy.opportunity/choose、EconUpgrade.compare 允许在库存耗尽前主动寻找能显著增产的蓝图。先修料再比较基准，避免临时断供让拆旧显得划算。当前自动退役只覆盖可证明独立的自有单机过渡线 |
| 11 电站 | LocalIndustry、StationGrid、OilSteam 选择按图建造的电站，确认冷启动条件和真实并网 |
| 12 核心仓库 | Depot、CoreExpansion 负责对齐、分阶段建仓和迁带。独立于工厂拆旧 |
| 13 安全区与选址（核心） | 生产提出资源或整片厂地需求。Solo.push、TerritoryPlan、Neck、Seal 合批计算防线。DefenseSafety 和 EconSite 在确认可防守后筛选厂址 |
| 14 可建造性与拆改 | SiteClearance、Plan.survey、EconGround 看清障后的地。真实拆建另验权限。清完必须复算 |
| 15 物品物流 | EconBooks.carries、ProductionLoad、CorePorts 分别看带桥、沿途瓶颈、贴核心的共用装卸能力。不可把一个装卸器的容量分给两种原料各一份 |
| 16 液体 | Drip、EconPrint、专用电站规划核查泵与连通。全基地液体分流、抢水和压力的持续联合预测仍有缺口 |
| 17 电网与储能 | Power、StationGrid、DefenseSupply 区分持续余电与短时电池缓冲。还需统一预测抢修、开火和启动峰值 |
| 18 全厂配平 | ProductionLoad.fraction、EconStep.Make/Attach、EconModel 让输入扣量和产出共用一个负载。就近少缺料可接受，缺失必需料不可按满产算 |
| 19 付款与投产时间 | ProductionBudget、Econ.time 先判断库存，避免零除。等待、净消耗、施工、启动分开核算。多人协同工期仍需校准 |
| 20 增益与风险 | ProductionLedger.pays/extra、EconUpgrade.Quote 比较可恢复旧产能、入库增量、耗电和回本，计入施工和启动时间 |
| 21 方案比较（核心） | Econ.choose、ProductionStrategy.choose 比较可付费的单项与组合，兼顾交期和后续增产。选中首步后重估下一步。扩张仍由防御侧审核，未穷举全图边界与所有工厂的组合 |
| 22 施工调度 | Board、MainLine、Pilot、Swarm 处理预约、清场、供料和施工，紧急补防可优先 |
| 23 验收和退役 | EconUpgrade.finish 要求后继线独立运行、样本和核心净增长均达标。拒绝共享线路和弹药线退役。原址拆建、多旧厂合并和小蓝图换大蓝图待另做验证 |
| 24 持续监测 | Econ.prove、EconBooks.sample、Booth 和测试台记录误差。预测、施工完成、实收、对局胜利分开报告 |
| 25 单位发展（新增） | MainLine.carriers、Solo.workers、FrontSupport.reinforce、LocalIndustry.builders/supply。目前重点是 Mono、Poly、Mega。依据预计建造和运输量、矿物收益、物资机会成本选数量和升级时机。还要跟踪真实出厂、存活和实际工作，战斗兵、T4/T5 暂无同等自动评估 |

## 圈地与投产

1. 开局将可达区内能放完整厂房的连片土地纳入选边。当前用矩形前缀和识别 5×5、9×9 或请求蓝图的两种朝向，天然石墙和深水切断厂地，可清废墟不切断。场地价值只是粗筛，仍要逐块验真实蓝图、接口和出口。尚未精确计算每片地的新增吨位和全部共用通道收益。
2. 有余力时合并矿物缺口和厂址需求，一次重算大范围边界，沿用等价的旧防线。现有最小割仍同时计入墙长和距离，资源充足时降低距离代价。不要通过缩短半径代替减少施工浪费。城区和玩家的生产线不因目标变动自动拆除。
3. 生产可以提出扩张，不能自行宣布安全。旧外侧变成新内侧的地块先等待，按最近的陆军关口分别确认至少两格墙深和可开火的地面火力。海路、腿行和空袭仍单独检查。按最近关口归属有近似误差，首次圈地也没有历史防线可对比。下一步要结合多路真实威胁、施工队余量、弹药和工期。
4. 现有上限、余量和收益阈值均为可校准参数。工厂升级以新增实收衡量，安全区按实际解开的瓶颈衡量，游戏整局另评。绝不因玩家手速而强制等固定波数。

## 发展能力与独立起电

访谈 3.3、3.4、3.6、4.3 和 6.1 是决策依据。服务端的 `Development.inspect` 分开看库存、已建和正在运转的制造设备、单张电网余量、装填中的防御火力、采矿及工程兵。库存门槛只用于启动选型，付费仍查 `Book`，供电回到实际接入的电网检查。当前工业计数用运行中的加工建筑近似，不能证明成品已入库。具体防区和临战安全仍看防御系统。

`LocalIndustry.starter` 只管手搓过渡厂。第一波富开局可直接采用蓝图，库存下降也不会反复手搓。尚未起电、缺工程兵等各自有独立的补齐入口。钻头和防线不受厂房蓝图限制。

`LocalIndustry.power → OilSteam.station` 在防务允许、施工空闲时查本地小电站蓝图。先验油量、近水或抽水、光照启动、接线和费用。无独影、禁空军或跳过开局工厂均能运行。小电站自带电力节点，近处有可用节点时尝试接入。没有跨全图自动联通所有电网。已投产的小站能支撑当前负载时，再为工程兵扩电要核算整条产线与首批兵。大蒸汽站不再按独影数量解锁。

`LocalIndustry.miners` 从本地出兵蓝图取朝向匹配的首段，预留出兵方向，已有工程专线仍由 BuilderLine 管理。完整的三段生产线可以利用已有可用电网。后续仍需追踪各网长期负载和原料流水，供料不足不能只看电力。

## 战略投资的第一条实装路径

跨系统分工见[项目主文档](architecture.md)。下表只跟踪战略职责在本轮开矿路径上的落点，生产 01～25 编号不变。全局战略仍有未接通的路径。

| 战略职责 | 当前入口和边界 |
|---|---|
| 01 阶段、02 资源 | `Development.inspect` 提供五个维度。`MineInvestment.field` 优先选可守、密集、离核心近的矿。当前在核心周围各 60 格内粗筛，未覆盖全图所有候选。 |
| 03 需求、04 瓶颈、05 目标 | `GlobalStrategy.shortage` 结合库存、预计供给、出兵缺料和价格，从钛、铅、铜、钍里选一个候选。只尝试当前排名最高的一种。供给仍按产能近似，堵带会造成高估。 |
| 06 前置、07 步骤 | `LocalIndustry.proposal` 和 `MineInvestment.quote` 先把油电、接线、爆钻、可选供水和出矿线一同预排。预排可以接假想电源，电站落地后必须改接真实余电充足的电网。清障和接电后都重算。 |
| 08 分配、09 比较 | `Book.free` 扣除防御、已承诺和首批出兵的用料。`GlobalStrategy.compare` 比较高级方案与同片矿的无电钻方案，按线路吞吐、可用库容、工期、剩余波次和造价估值。全链报价后分步支付，未独占后续材料。条件变化时可能只剩一座可独立工作的电站。 |
| 10 扩地、11 风险 | `Solo.considerTerritory` 复用 `TerritoryPlan` 和现有防区复核。紧急救火、漏怪、抢修优先。分片搜索期间防务结果过期，重新评估才可发单。 |
| 12 监督、13 重算、14 校准 | `GlobalStrategy.observe` 分别跟踪电网、钻头实际速度及核心净增长。超时释放目标并下调该资源的候选分数。核心净增长可能来自其他途径，净变化也可能被消费掩盖。不能用它计算单条线路的实收。 |

`Solo.run` 调用战略层，施工仍交给 `LocalIndustry.order`、`SiteClearance` 和 `Plan.order`。`MainLine` 在同一矿种有已付费的投资时让出该项，其余应急和常规决策继续。其他生产线仍用 `Econ.Plot` 等原入口。油制煤补硅、扩硅再出工程兵等多步组合尚未进入同一比较器。

玻璃同时是工业原料与炮弹。已存在以玻璃供弹的炮排时，`GlobalStrategy.glassDemand` 每 30 游戏秒采一次核心净消耗，并平滑最近的下降速度。按预计 4 分钟消耗提前向 `LocalIndustry.outlook` 申请补库。保留原先基础库存下限，选择和施工仍由 `Econ` 负责。库存消耗包括施工和其他取料，不能全部记作炮弹消耗。真实对局要分别核对提出需求、清障、蓝图建成、窑炉运行和入库。

运行 `verify_industry.py` 并带上 `--fuel` 可复现 `StrategyCheck`。在无其他来料的离线合成场景，同样的 4×4 钛矿、库存与机甲，比较两套方案前五分钟的核心库存。另验核心受损、缺硅，以及玻璃补库在存量回升和换弹后的解除，不把先开工、通电或已有库存当作实收。

## 首台工程兵

专用蓝图在下单前通过 BuilderLine 读取当前规则下独影、幻型、巨像各级配方。建造材料、增量维修储备和首批用料一并核算。Book.commissioning 只锁定尚缺的部分。已有载荷会抵扣前级需求，机甲按实际缺口补料。若尚未开工且不足，交回 LocalIndustry.outlook 申请生产，不能把用于扩产的材料也锁死。FrontSupport 不接管专线，Board.discharge 为末级保留出兵口。

验收看实际进入世界的单位、到岗和施工，分别记录。BuilderCommissionCheck 验付费建造、低库存首批、实际送达、各级载荷和单位落地。高库存另加 JVM 参数 `-Dclaudectl.builderHighStock=true`。整局仍可能因防线、资源或施工顺序不建专线。

## 接手复测

附加 `--pier81` 指向本地的 01、02 两份存档，并提供 `--fuel`。OilCommissionCheck 用原波次及同存档改第 1 波各跑一次，停波、清敌、扣料，要求无空军厂和独影时连续三段各 20 秒净发电为正。OilSupplyCheck 另验加上空军厂负载、水泵改抽水机、已预约管路和防混液。

运行 `server/测试/verify_industry.py`。重点用 ProductionBudgetCheck、ProductionLedgerCheck、ProductionLoadCheck、TerritoryCheck、DefenseCheck 和 DefenseSafetyCheck 验证边界。用 IndustryReplayCheck 校验共享弹药线、StationGridCheck 校验付费发电和并网。改单位生产时验首台物资、单位上限、各级进料和供电、载荷出口及实际生成。只用本地授权样本，不提交存档和蓝图。
