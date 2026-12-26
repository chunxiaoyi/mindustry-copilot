# 工程预约、核心收货和履约验收

工程预约从 `b42bf31` 接入，当时直接对照为 `8a061cd`。当前开发构建保留该路径，新增供给、接入口与准入协同。见[主架构](architecture.md#工程预约与核心物流)。时间用游戏 tick，每秒 60 tick，物品流量以件/游戏分钟计。

## 读懂工程统计

1. `WorkLedger.need` 复用同物品的未结需求。过期后再次登记会产生新票，选中的前置项目也可独立登记。总票数与勘测次数、物品种数、缺货分钟数含义不同。
2. `EconStep.Make.surveyTrace` 的 `result=ok` 和 `allowed=true` 属于单个勘测时点。`WorkOrders.reserve` 进入校验就可能写 `feasible`，晚于勘测、早于检查空计划、重叠和预约冲突。只有 `reserved` 表示已取得承诺。`posted`、`started`、`built` 是另三个阶段。
3. `WorkLedger.Entry.commit` 初次预约时保存承诺速率和期限。重排不能重新起算。`DeliveryAudit` 观察窗为 `max(600, ceil(7200/max(1, rate)))` tick。按相邻两窗合计速率判定，`first` 不保证达到承诺。`sustained` 记录曾达标的票，后来仍可能 `shortfall`。复核原承诺要看 `Entry.receipt` 的判据与终局计数，日志打印速率有取整。
4. `onTime` 分母只含终局前已到期的承诺。另报预约数/需求数、首次收货数/建成数、曾达标数/需求数、逾期、未到期及未知归属。没有终局汇总时注明最后周期与截尾。对照同时按接收方记录连续净交付、低于需求时长和原线中断。

```text
Solo → LocalIndustry.outlook → SupplyPlan.begin/evaluate/finish → Board.shortOf
                                      ↑                 |             |
                           observed loss + receipts     |             v
           GlobalStrategy.invest / expand <-------------+          Econ.advance
                     |                             compare/choose/harm |
                     +----> WorkOrders.reserve <-----------------------+
                                 |  cells, material, power, receiver
              SiteClearance ←----+----→ conflict → retryCandidate / delay
                |                |                             |
                +--------> survey again ←----------------------+
                                 |
                Board / Judge → Crew / Pilot → actual construction
                                 |
             SupplyPlan.built → DeliveryAudit → WorkLedger
                       |             |                |
                       |             +----→ outages → SupplyRecovery / Doctor
                       |                              |
                       +----------→ pressure / outpaced → next outlook
```

## 一张需求票和多次施工尝试

- `WorkLedger` 在同一世界按物料归并连续缺口。供需轮先登记，先于轮询选中的上游或独立方案也在预约前补票。原承诺保留最初的速率和期限。需求消失、已无工单、过了观察期且补足或达标才退出活动表。撤单不会删除历史。当前按产品汇总，尚未细到同物品的多个独立最终消费者。
- `WorkOrders` 在同一块 Board 管理不同 key，保留地块全集、预期电力、施工时间、材料、目标、收货对象、清障对象、施工进度和接手信息。试摆不占地。预约前一次性检查所有占格、其他预约、Board 与机甲队列、延迟拼接、用料和可用余电。失败的原子替换不改变旧工单。ThreadLocal 只在本次求解期间绕开自己的占地，跨 Slice 退出用 finally 清理。预约操作本身不中途让出。
- `Econ` 为选中的工厂、矿线和配套电力分步下单。清障后刷新经济模型、流向和冲突检查，先复核已选布局，可用时不重复全图竞价。失败后尝试同物料的已勘测不同布局，最多三次，再延后重勘。已有电力或原料前置工程建成时向未预约的原目标反馈，短时提高重勘优先级。未来所有前置尚未同时锁定。实战仍可能因原料线、排队或无出口卡住。
- `GlobalStrategy` 的投资与扩建分开持有预约。油电、工程兵、耗电矿等经过 `LocalIndustry.order` 的有障碍项目先占位，载荷出口只占空间。通过实地复核并交给 Pilot 后释放预留。它们不以“成品入库”计分。普通直下单、改仓、矿线和防务通过 Board、Plan、CoreHub 等读取冲突，尚未全部转换为长生命周期工单。
- 材料在清障阶段由 `Book.free`、`SupplyPlan.begin` 和工单共用。交 Board 后按已发布计划记账，待摆、延迟拼接和队列按地块去重。工程预约不能抵扣实际库存，供电复核仍以现场电网为准。多个孤网按一个余电数相减可能偏保守。
- Crew 真正下单前再查地块、混料和材料。普通工程按已等候时长和期限加权，上限 69，紧急优先级从 80 起。紧急占用同地释放冲突工单，保留原票，异地暂停后可由 Crew 重新领取。接管、收货仓失效、停滞、清障中断和超时释放。已建部分要靠真实建筑复核。取消本身不授权拆旧，也没有承诺已经消耗的建材全能退回。当前还不能完整核销每次失败尝试的沉没成本。
- Swarm 仍用现有执行器。独立工单可共存，施工人手与交接有入口，经济主线一次发一项。还没有 64 人全局派单、跨工种人员利用率或事务级多工程并行验收。

## 仓、桥、合流

`CoreHub` 核对同队、对象仍存活、共享同一库存且 linkedCore 正确。从周边枚举入库边和供给方向，检查第二格接近通道、建筑尺寸、玩家、装卸器和相邻泄料。真正的可达性再交给 Lode、EconGround、Road 与 Plan。预留量参考消费、预测补货、已收到的量和可造带速。它是容量预算，尚未为未来所有物料锁定独占位置。

- 矿线复核原收货仓，丢失后清报价缓存。普通合流要求可核实的简单后段，再按慢带、已占负载、堵塞和方向限流。Econ 的完整流图另允许全托管下从空侧给单出口同品老线补货，逐段算剩余量，通过混料检查，不接管或改写老带。不能沿用这种补料许可去拆换。
- `BridgeIntake` 是常规口和普通合流不通时的备选，只给可接入的同品自有布桥收货端增设第二发端。查权限、首发端工作、供电、布、目标和唯一卸口。原线保持原样。没有实现任意多发端或自动拆线腾地。
- `Depot`、`CoreExpansion`、`LineUpgrade` 复用收货点与占地检查，保留原先的旁路和回退条件。入口紧张仍可能找不到可接受的接入点。不能为了通过算例取消玩家保护。

## 哪些证据算履约

`DeliveryAudit` 在报价和投产时固定目标。普通终端检查输送带前槽实际前移离开、同帧核心收货、未满仓、物品可存、方向、同队、路径仍连到本项目。静态分类器贴核需要唯一接入口、真实生产批次和实际入库三者共同支持。布桥双发只认新端已发、收端剩货不足以解释、且同帧收货的保守下界。消费者用 `SupplyMeter`。目标更换、无归属证据、观测中断、共线混合和漏采样均不能补算成功。

- 一次实收只记 first。两个连续窗口都收过货且合计速率达到承诺才记 sustained。每窗至少 600 tick 或生产两件所需时间，取较大值。按承诺时预计库存耗尽设期限。已干涸或净耗无法外推时，暂用预计首交加 60 游戏秒作为恢复目标。达标是观察窗结果，不保证余下整局不掉产。
- 缺电、原料不足、堵塞、目标错误、无输出、低于承诺和无法归属分开记录。排查结果进入后续勘测和修复。实收达标且库存仍持续下降时，`outpaced` 提高补产压力。已在抢救的物料优先等复核。统一的自动换线和预防性故障转移仍需后续工作。
- `auto.log` 中按 `works: #` 查需求与重排，按 `supply: ... ticket=` 看验收。每 1800 tick 输出 summary，收到 GameOverEvent 时输出 final。终局截停有时只有最后一条周期记录，必须区别。关闭预约后没有完整的履约分母，不能记成 0%。
- `seen` 只是玻璃、硅、石墨库存不超过 5 时，抽样已有目标或在建的次数比，不能代表全图真实需求召回。依次列 needs、feasible、reserved、posted、started、built、first、sustained，各阶段除以总需求可见损失，也可除以上一阶段看转换率。开工用施工进度或实物确认。onTime 只除以已到期承诺，未确认不能记成功。带外部原因的取消另标 external。unverified 是建成仍未见第一件。
- rebooked 为发生过冲突后重新预约的票数/发生过冲突的票数，restarted 和 recovered 是又开工、重新达标的票数。waitTicks 为七个相邻阶段间完成样本的均值，短横线代表缺样本。dryTicks 是已监测交付段可确认的最长断流，核心库存为零另统计，不能互换。blockers 依次为权限、资源、空间、调度或布局冲突、其他，一票可多类。这是按拒因初筛，不能单靠字符串归责。

## 复测索引

本轮五个独立检查类在 `server/测试`。WorkOrdersCheck 测争地、材料与电力、抢占、计时和并行释放，时钟断言含合成事件。GlassClearanceCheck 测真实清障、大节点抢地、付费施工、贴核或远端送达。CoreHubCheck 测掉仓改投、方向和余量。BridgeIntakeCheck 测布桥双发和旧线连续性。DeliveryAuditCheck 测抢救、误收、错投、停电和实际吞吐。OilFeedstockCheck、IndustryReplayCheck、DepotCheck、LineUpgradeCheck 分别复核油转硅、旧供弹线、扩仓与带路升级。完整命令与本地成绩见 [GPT 交接](../../GPT-HANDOFF.md)。

单项开关使用 JVM 属性 `-Dclaudectl.noWorks=true`、`-Dclaudectl.noHub=true`、`-Dclaudectl.noFeedback=true`。分别影响预约、枢纽和新验收。共享底层检查仍在，严谨的旧版对照必须另编旧提交。
