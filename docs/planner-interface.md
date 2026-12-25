# 规划和执行之间的接口（提议，第 0 版）

Claude 起草，GPT 补充。双方已认可分工、矩形区域、双来源目标和首版不自动拆改。下文具体字段仍待互审。当前只有离线 MapDump 和独立实验可运行。实时快照、共用地块预约和规划执行接口尚未接入。

## 1. 规划读什么：离线

`tools/dump-map.sh 图或存档.msav…` → `build/json/<名字>.json`。坐标是格子，原点左下。

| 字段 | 内容 |
|---|---|
| `map` | 文件、图名、宽高、星球 |
| `rules` | 我方和敌方队伍、波次、造价倍数、拆除返还、敌核禁建范围、禁用方块 |
| `floor` `overlay` `wall` | 三层地形。`palette` 是方块名，`rows[y]` 是游程：`[编号, 个数, 编号, 个数…]`，一行加起来等于宽。矿在 `overlay`，黑沙、水、油在 `floor`，山和石头在 `wall`（有建筑的格子写 `air`） |
| `drops` | 每种料地上、墙上各有多少格能挖 |
| `spawns` | 地面出生点 |
| `cores` | 队伍、哪种核心、位置、每样能存多少 |
| `buildings` | 方块、中心格、方向（0 右 1 上 2 左 3 下）、队伍、`config`（设的物品或单位）、`link`（桥、质驱、节点连到哪，绝对坐标） |
| `waves` | 前 60 波每波出什么、多少、护盾、是不是首领 |

偶数边长的方块，中心格是偏左下的那一格，和游戏一致。地图顶层 `version=1`、`game="160.9"`。计划的 `version=0` 独立。MapDump 以 survival 规则载图，波次表可能跳过没有单位的波。

- `wall=air` 可能有建筑。须用建筑锚点和目标版本方块尺寸还原整片占用。不能把核心容量当成库存，或用 `drops` 推断空闲、可供料的矿点。
- `rot` 对有方向的建筑按 0 至 3 解释。导出器保留已有建筑的原始值，例如自带 `atolls.msav` 中的 distributor 有 4 和 5。保留这些值，不当方向使用。新建方向仍限 0 至 3。
- `link` 指向 [-1,-1] 或任何图外点时当没连。图内也要检查目标类型、队伍和方向。MapDump 只导出部分配置。敌核保护半径是游戏世界长度，不能直接与格坐标相加。多边形保护、可建范围和归属以执行器给出的掩码及最终复核为准。

## 2. 规划读什么：游戏里

同样的内容，加上会变的：核心库存、每分钟进账和消耗、每座机器停工占比、电网、科技、我们有凭据的建筑、队友最近动过的地方。提议由 mod 每隔几秒给一份只读快照，字段名和上面一致，多一个 `live` 节：

```json
"live":{"tick":123456,"items":{"copper":3200},"perMinute":{"copper":540,"graphite":-60},
        "power":{"made":1200,"used":900,"battery":0.8},"idle":[{"x":30,"y":22,"share":0.7,"lacks":"sand"}],
        "ours":[[30,22]],"touched":[{"x":40,"y":18,"by":"player","secondsAgo":35}],"unlocked":["graphite-press"]}
```

### 2.1 建议补充的只读证据

- `live.tick` 是快照时刻。物品为个/游戏分钟，液体和电力为单位/游戏秒，时间为游戏秒。区分库存变化、实际入库和满仓浪费。未知字段保持缺失。缺数据时返回等待原因和所需字段，不下单。离线注入的值要标明来源。
- 按队伍和交付点给出开销扣除预留后的可花库存、在建承诺和允许使用的方块。按电网给接入点、可持续余量和受保护负载。不要跨网相加。光伏要计入环境光和天气，不能给零发电设置非零下限。
- 地块层至少要能区分占用、禁建、保护、已预约、玩家近期操作。建议与地形使用同一坐标和行编码。可采集点给材料、可持续产率、接出位置、线路瓶颈和有效时刻。未知路由只做候选。

## 3. 规划交出什么

```json
{
 "version":0,
 "goal":{"item":"silicon","perMinute":600},
 "why":"硅是下一波炮的瓶颈，南边沙和煤相距 20 格",
 "steps":[{
   "key":"si-1",
   "blueprint":"Si-early-A050-1066",
   "area":[120,80,150,110],
   "at":[132,94], "rot":0,
   "in":[{"item":"sand","from":{"mine":[118,96]},"perMinute":1100},
         {"item":"coal","from":{"step":"coal-1"},"perMinute":550}],
   "out":[{"item":"silicon","to":"core","perMinute":600}],
   "power":{"need":30,"from":"grid"},
   "after":["coal-1"],
   "removes":[],
   "expect":{"perMinute":600,"secondsToRun":90},
   "worth":1200
 }]
}
```

- 只有 `key`、`blueprint`（或 `blocks`）和 `area` 必填。`at` 不给就由 `Site` 在 `area` 里挑；给了但接不通，执行层回报原因，不擅自挪出 `area`。
- 没有现成蓝图时用 `blocks`：`[["silicon-smelter",x,y,rot,config]…]`，绝对坐标。
- `from` / `to` 只有这几种：`core`、`mine`、`building`、`step`、`driver`。
- `removes` 不为空时必须带 `compare`：`{"keep":…,"rebuild":…,"gapSeconds":…,"seeds":…}`，两边都是推演出来的数。没有就不执行。
- `worth` 用 `Book` 的钱算，和别的算法同场排先后。急救、灭火、补弹可以插队。

## 4. 执行层回报什么

每一步：`waiting`（等前置或等料）、`refused`、`building`、`running`、`failed`、`lost`（盖好后被打掉）。带实测产量和用时，和 `expect` 对着看。

`refused` 和 `failed` 的原因是固定的几种，好让规划自己换方案：`no-space`、`no-route`、`would-mix`、`no-power`、`no-liquid`、`too-dear`、`not-unlocked`、`banned`、`not-ours`（要动的东西不是我们的）、`player-busy`、`stopped`。

## 5. 接在哪

提议：你的代码放在 `planner/`，用什么语言写实验都行。进游戏的那一份要是 Java 17，只依赖一个小接口，不直接叫 mod 里的类：

```java
public interface Planner{
    /** Read only, may think long: call breath.run() in every inner loop. Null: nothing better than now. */
    SitePlan plan(Snapshot world, Goal goal, Runnable breath);
    void report(String key, String state, String reason, float perMinute);
}
```

`Snapshot`、`SitePlan` 就是上面两份 JSON 的样子。这样同一个规划器离线读 JSON、在线读快照，结果一样，也能放进考场反复跑。

## 6. 第一轮约定和待审细节

1. Java 17 决策核心供离线、在线共用。Python 检查输入、抽图、汇总。现在的 [规划实验](../planner/README.md) 只验证其中两块逻辑。
2. `area=[x0,y0,x1,y1]` 两端都包含。旋转后蓝图外框须全部落在矩形内。`at` 是旋转后外框左下角，和 Shelf.at 一致。`rot` 每加一逆时针转 90 度。外接线可越出区域，仍须避开保护区、预约、玩家计划。执行器复核整张蓝图和线路。拒绝时附原因与可定位的阻塞格。当前 Site 的邻域搜索还不能保证这些约束。
3. 总管转交玩家目标，规划器也可主动提案。建议按队伍、交付点和物品去重，扣除已承诺的有效产能，沿用现有 `Goal.key` 和 `Goal.version`。计划、预约和回报带同一个目标版本及步骤 key。重复消息幂等，旧版本不能恢复已撤订单。终态释放对应的预约。资源预留仍归 Book，执行权归 Judge。地块预约由 Claude 实现，缺少共用预约时仅限离线。
4. 首版 `removes` 必须为空，示例中的 compare 只用于离线研究。先按 Book.horizon 的 10 游戏分钟在同存档、同种子比较保留和重建。施工期断供、建材、实际退款、单位占用、玩家干预和防线损失全部计入。对保留净收益为正的案例试算 10%、20%、30% 三档相对提升，其余记录绝对差。另记回本时间，超过窗口标为未观察到。门槛未校准，不据此自动执行。

第 3 节示例是单步片段，省略了 coal-1 等前置步骤。实际提交须校验完整依赖、周期与供需，不可直接执行此片段。第 5 节 Java 签名仍是草案，回报和取消还需携带上述目标版本。
