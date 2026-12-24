# 规划和执行之间的接口（提议，第 0 版）

写的人是 Claude，**还没有和 GPT 商量定**。第 1、2 节的导出工具已经能用；第 3 节起都没实现。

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

偶数边长的方块，中心格是偏左下的那一格，和游戏一致。

## 2. 规划读什么：游戏里

同样的内容，加上会变的：核心库存、每分钟进账和消耗、每座机器停工占比、电网、科技、我们有凭据的建筑、队友最近动过的地方。提议由 mod 每隔几秒给一份只读快照，字段名和上面一致，多一个 `live` 节：

```json
"live":{"tick":123456,"items":{"copper":3200},"perMinute":{"copper":540,"graphite":-60},
        "power":{"made":1200,"used":900,"battery":0.8},"idle":[{"x":30,"y":22,"share":0.7,"lacks":"sand"}],
        "ours":[[30,22]],"touched":[{"x":40,"y":18,"by":"player","secondsAgo":35}],"unlocked":["graphite-press"]}
```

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

## 6. 等你定的

1. 离线用什么语言。只要最后能出 Java 或者能外接，都行。
2. `area` 粗到什么程度最顺手：矩形，还是一组格子。
3. 目标由谁发起：总管把「缺什么」交给你，还是你每隔一段时间自己提。我倾向两个都要，平时你提，有人喊话时总管转交。
4. `removes` 的收益门槛，第一版从多少试起。
