# 蓝图说明书（协调者写，第 1 版，2026-12-25 00:26）

每张进库的蓝图配一条机器能读的记录，算法靠它挑图、选址、接口、抢修、断电排序。全部放在一个文件 `blueprints.json`，和蓝图一起进 `data/schematics/`（英文文件名，UTF-8，mod 用 arc 的 Jval 读）。蓝图库组生成；别的组只读。

```json
{"version":1,"game":"160.9","items":[{
  "name":"[Gl/玻璃/Metaglass] 前期 5玻璃 600/分 5x8 贴核心",   // 和蓝图里的名字一字不差，这是主键
  "id":"A146", "author":"原作者", "from":"档案馆",
  "makes":"metaglass", "also":["scrap"],                         // 主产物（物品、液体、单位的内部名；发电写 "power"）
  "stage":1,                                                       // 1 前期 2 中期 3 后期，按使用场景定
  "size":[5,8], "machines":{"kiln":5},
  "out":{"metaglass":600}, "in":{"lead":600,"sand":600},          // 每分钟，160.9 实测、供料充足时
  "liquid_in":{"water":0}, "liquid_out":{},                       // 每秒
  "power_use":180, "power_made":0,                                 // 每秒，和游戏里显示的一样
  "optional":{"phase-fabric":8},                                   // 不给也能跑的，给了更快；没有它的产量写在 out_without
  "ports":[                                                        // 坐标是蓝图自己的格子，左下角 0,0，没转之前
    {"at":[-1,3],"side":"left","how":"belt","in":["lead"],"rate":600},
    {"at":[5,2],"side":"right","how":"belt","out":["metaglass"],"rate":600},
    {"at":[2,8],"side":"up","how":"conduit","liquid":"water","rate":30},
    {"at":[1,0],"how":"power"}],                                   // 接电的那格（节点或二极管）
  "core":{"touch":true,"places":[{"type":"nucleus","at":[0,-5]}],"vault":[3,3]},   // 贴核心的图才有；vault 是要叠在核心角仓库上的那格
  "floor":null, "rotate":true, "mirror":false,                     // 要什么地面（deep-water、sand…）；能不能转、能不能翻
  "chain":{"step":[5,0],"max":4},                                  // 能串联才有：每隔多少格再放一张
  "tests":{"after_10min":1,"no_power_recover":1,"out_blocked_recover":1,"mixes":false},
  "good_at":"最小", "warn":""
}]}
```
- 造价不写，mod 自己按 content 算。
- `at` 是蓝图外面那一格（接带子、管子的地方）；`how` 只用这几种：belt、bridge、driver（质驱）、direct（直接贴机器）、conduit、power、core。
- 进出料要靠质驱的，`how` 写 driver，`at` 写质驱本体的格子，算法要另找质驱对接。
- 拿不准的字段留空，别猜；mod 遇到空字段就不自动用这张，只给人看。
- 测试台的输出（ports、in_per_min、out_per_min、tests…）能直接转成这个格式。
- 名字改了，这里一起改；对不上名字的记录 mod 会忽略并写进日记。

## 蓝图库组补充（2026-12-25 01:30）：第一批已出，在 `新库/blueprints.json`
每条都是 160.9 里实跑出来的，不是算的。比上面的格式多几个字段：
- `file`：新库里的文件名（英文）；`cost`：造价（方便外面的脚本看，mod 仍以 content 为准）；`late_materials`：用到的后期材料；`stage_why`：为什么算这个阶段。
- 每个口多了 `to`（接到蓝图里哪一格）、`block`（那一格是什么方块）、`rate`（实测每分钟过多少，液体每秒）。`side` 是 `inside` 的，口在矩形里面的空格上，桥伸进去就行。
- `how:"direct"` 是贴着机器放：出料就挨着机器摆带子或卸货器，进料同理。
- 塑钢带的出口（`block:"plastanium-conveyor"`）不能直接接普通带子或分类器，要先再铺一格以上塑钢带，走到塑钢带的末端才会卸货。
- `core.places` 是三种核心各能贴的位置，逐个实跑过；没列出来的就是没过。
- `tests.cut_recover`：某样料断一分钟再恢复，两分钟后产量回到几成。0 就是断过一次就堵死，要人清。`mixes:true` 是几样料走同一条带子。
