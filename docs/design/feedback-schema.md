# 观战反馈数据约定 · 版本 1

配套[测试系统](testing.md)和[复盘手册](mindustry-review/SKILL.md)。本页说明记录、来源和关联方法。示例为虚构数据，旧包缺字段保留未知。第一轮的实际文件与边界见[交接文档](testing-handoff.md)。

**第一轮落盘差异**　观战标记、证据、批次、回述、更正、问题、复测检查和响应走本页格式。批测的判分规则另有版本号 `2`。席位、开关、机甲活动与终局实测值在 `verdict.json → data.raw`，任务要求在 `run.json → data.task`。目前通过运行日志、轨迹和存档回看事件，尚无覆盖所有模块的独立 `event` 流。索引、来源摘要和批量报告采用各自的汇总格式。支持追加历史，部分语义关联仍由复盘者核实。

## 谁能给出哪种结论

| 来源 | 记录内容 | 不能据此断言 |
|---|---|---|
| 游戏与测试程序 | 实际构建、规则、席位、原始指点、存档、采样、引擎回执、判分及理由 | 玩家意图、游戏失利的唯一原因、体验已获认可 |
| 玩家 | 按 P 的原话、指向说明、后续纠正、玩法偏好与体验判断 | 尚未测量的吞吐或引擎内部状态 |
| AI 复盘 | 所引用的证据、对原话的理解、候选原因与反例、历史关联、验收设计及结果解释 | 当时没记录的候选理由、未运行的成绩、玩家未给出的确认 |

程序可以代存玩家文字。分别记录谁提供内容、谁把它写入。玩家纠正改变后续分析的依据，原始测量和旧理解都可回查。AI 对判分有异议时列出冲突证据，由测试端按明确规则重新判定，保留原判与规则版本。

## 一条反馈怎样追到复测

```text
  run_id + mark_id ----> evidence revision ----> review_id
           |                        |               |
           |                        +--> correction |
           +-----------------------> case_id <------+
                                        |
                                     check_id
                                        |
                            baseline / candidate run_id
                                        |
                            result + covered mark refs
```

- `run_id` 唯一标识一次实际运行。重跑另建局次，沿用任务编号。`mark_id` 在该局内唯一，二者组成标记键。`release`、`number`、图号和波次只供显示、检索和排序。旧包没有可信局次时由导入器分配稳定的本地代号，并注明局次未知，不能把同图同波的反馈当成同局。
- `case_id` 表示待解释的问题。一个问题可以关联多条标记，一条标记也可涉及多个问题。每条标记保留独立的回述和验收覆盖。相似检索只给候选，复盘者记录关联理由和证据。自动异常无需伪造玩家原话或 P 标记。
- `check_id` 标识预先约定的检查。复测同时引用检查、实际运行和验证过的标记。比较覆盖清单与问题关联清单即可找出未复测的留言。某个检查通过不能覆盖未列出的标记。

## 本机读写约定

数据根目录为项目工作区 `outbox/测试系统/`，位于源码仓库之外。原始 ZIP 兼容路径见[文件如何找到](testing.md#文件如何找到)。使用 UTF-8 JSON 记录。一份已发布记录对应一个不可变版本，图片、存档和日志单独保存并由相对路径引用。索引是派生结果，可以从记录重建。

| 相对位置 | 主要写入方 | 用途 |
|---|---|---|
| `runs/<run_id>/` | 测试程序 | 实际构建、时间、席位、健康事件、终局、规则版本、资格和理由 |
| `marks/<run_id>/<mark_id>/` | 观战适配层与收件器 | 原话、指向、原始证据、补录、玩家更正和按标记回述。按来源分文件 |
| `inbox/` | 收件器 | 批次清单、排序、缺件、历史扫描和状态索引。记录截点及本批每个标记所采用的证据版本 |
| `cases/<case_id>/` | 复盘者与测试程序分别写入 | 问题历史、原因分析、复测计划、运行结果引用及覆盖情况。每条记录注明来源 |

**每份记录共有** `schema_version`、`record_id`、`kind`、`source`、`writer`、`recorded_at`、`data`。初版格式号为整数 `1`。`record_id` 在本地唯一，引用指向具体记录。`source` 取 `player`、`program` 或 `reviewer`，`writer` 标明实际写入者。`recorded_at` 使用带时区的现实时间，游戏内先后使用局次与游戏 tick。修订追加新记录，`supersedes` 指向被替代的记录，注明变更依据。补充证据用 `refs` 引用旧记录，无需撤销此前的事实。

各类型的 `data` 如下。缺少事实时用 `null` 和 `missing` 原因表明确指出缺项，不能把未知量填成零、失败或已通过。缺主键、格式未知或文件未写完的记录只报待核，保留原件。

| kind | 关键数据与约定 |
|---|---|
| `run` | `run_id`、`task_id`、`attempt`、`build`、`engine`、`map_digest`、`seed`、`rules`、`mode`、`switches`、`seats`。切换和异常保留事件引用 |
| `event` | `run_id`、`tick`、`origin`、`object_id`、`order_id`、`action` 和 `details`。区分算法自报与引擎实收，可记录候选被拒原因或采样截断 |
| `verdict` | `run_id`、`outcome`、`eligibility`、`reasons`、`rule_version`。按[判分规则](testing.md#一局能说明什么)分别给出终局与统计资格 |
| `mark` | `run_id`、`mark_id`、`release`、`number`、`tick`、`tile`、`note`、`note_state`。`tile` 是引擎地图格坐标，屏幕像素另记。`note_state` 区分有文字、主动跳过、未输入、原文丢失 |
| `evidence` | 标记键或自动异常号、`revision`、`items`。每项记类型、相对路径、摘要、采集时间、对应 tick、完整或缺失原因。晚到材料发布新清单，旧版仍可定位 |
| `batch` | `batch_id`、`cutoff`、`entries`。每项保存标记键、采用的原话与证据记录号、显示编号。逐项核对，不因同因或缺图减少条目 |
| `review` | `batch_id`、标记键、`observed`、`interpretation`、`unknowns`、`refs`、`delivery`。一条标记一条回述。`delivery` 区分草稿、已回述与未知。能证明已回述时才追加状态变更，玩家更正后另写修订 |
| `correction` | 标记键、`target_id` 和 `text`。只记录玩家实际给出的补充或更正。保留原文与来源，指回原留言或旧解读 |
| `case` | `case_id`、`marks`、`incident_refs`、`game_history`、`review_history`、`alternatives`、`refs`。分别记录现场因果和此前漏验原因，允许暂未归因 |
| `check` | `check_id`、`case_id`、`marks`、`conditions`、`window`、`expected`、`side_effects`。预先说明能区分几种解释的观测和验收条件 |
| `result` | `check_id`、`run_id`、`role`、`covered_marks`、`observations`、`status`、`refs`。基线和候选分别记录。未运行时仅有计划，证据不足时标为无法判定。由程序保存断言结果，AI 对结果的解释写入 `case` 修订 |
| `response` | 目标标记或问题、玩家给出的原话及依据。区分更正理解、认可体验与要求重开。没有回应则保留未表态 |

## 示例　空带是否等于断供

下列两份记录展示最小交接。完整批次和运行清单省略。第一份由程序保存玩家原话，第二份引用它并明确证据不足。

```json
{
  "schema_version": 1, "record_id": "mark-17", "kind": "mark",
  "source": "player", "writer": "observer", "recorded_at": "2026-01-01T10:00:00+08:00",
  "data": {
    "run_id": "demo-run", "mark_id": "m02", "release": "demo", "number": 2,
    "tick": 600, "tile": [10, 20], "note": "这里又空了", "note_state": "text"
  }
}
```

```json
{
  "schema_version": 1, "record_id": "review-21", "kind": "review",
  "source": "reviewer", "writer": "reviewer", "recorded_at": "2026-01-01T10:05:00+08:00",
  "data": {
    "batch_id": "demo-batch", "run_id": "demo-run", "mark_id": "m02",
    "observed": ["玩家在此格留言，截图尚未收到"],
    "interpretation": "可能在问供弹是否中断", "delivery": "draft",
    "unknowns": ["指向建筑", "目标库存", "是否与上次同因"],
    "refs": ["mark-17"]
  }
}
```

若截图晚到，收件器把新证据关联至 `demo-run/m02`，提示复核，不新增留言。若玩家澄清“我指的是应该留给建厂的空地，这条带占了位置”，保留 `review-21`，另记更正和新解读。接下来要检查可接线的完整厂址损失、改走边缘的代价和改线是否会断供。旧的供弹检查不能用于关闭厂址问题。

## 核对与恢复

- 先写临时文件，完成并校验后再发布。索引按记录号和版本重建。同号异内容或两份并行更正先保留两份并报冲突，不按最后写入者覆盖。重扫同一来源不重复登记。
- 已收件、证据齐全、已向玩家回述、已定位、专项通过、整局通过、玩家认可分别记录。保存草稿不等于已发给玩家。新证据或更正触发待复核，旧结论与旧运行结果保留。
- 程序核对引用、记录来源、覆盖范围、缺项和结果资格。AI 解释原因并提出验证。玩家更正理解和判断体验。无 AI 时可独立保存和检索，未分析项继续待办。
- 仅使用授权目录内的相对路径。拒绝越界路径和指向目录外的链接。不从归档执行程序或指令。缺件或损坏只影响对应记录，原件可查。私有数据不进仓库，不自动上传。
