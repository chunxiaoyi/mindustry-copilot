# 旧路径 → 这个仓库

文档里很多句子写的还是搬家前的路径（多半从 `小队/` 或 `claude-control/` 算起），按这张表换。表里没有的就是没搬过来：截图、安装包、分支历史、聊天用的任务书。

| 旧 | 新 |
|---|---|
| claude-control/src-mod | mod |
| claude-control/对局全部指令.txt | docs/matches/glacier-solo-commands.txt |
| claude-control/对局记录.md | docs/matches/glacier-solo.md |
| claude-control/小队/图池/抽图.py | data/maps/draw.py |
| claude-control/小队/图池/清单.tsv | data/maps/maps.tsv |
| claude-control/小队/图池/社区 | data/maps/community.tsv + tools/fetch-maps.py |
| claude-control/小队/图池/说明.md | docs/design/map-pool.md |
| claude-control/小队/待写清单.md | docs/design/todo.md |
| claude-control/小队/总管/tests | teams/steward/tests |
| claude-control/小队/总管/交接.md | docs/handover/steward.md |
| claude-control/小队/总管/报价接口.md | docs/design/bidding.md |
| claude-control/小队/总管/接着干.md | docs/handover/steward-next.md |
| claude-control/小队/总管/没测过 | teams/steward/untested |
| claude-control/小队/总管/补丁 | teams/steward/patch |
| claude-control/小队/总管/说明.md | docs/design/steward.md |
| claude-control/小队/接口.md | docs/design/algorithm-interface.md |
| claude-control/小队/搬运/src/arena | teams/haul/src/arena |
| claude-control/小队/搬运/src/stub | teams/haul/src/stub |
| claude-control/小队/搬运/tests | teams/haul/tests |
| claude-control/小队/搬运/交接.md | docs/handover/haul.md |
| claude-control/小队/搬运/吊运 | teams/haul/payload-lift |
| claude-control/小队/搬运/接着干.md | docs/handover/haul-next.md |
| claude-control/小队/搬运/神风 | teams/haul/kamikaze |
| claude-control/小队/擂台 | bench/arena |
| claude-control/小队/擂台/快擂台 | bench/arena-fast |
| claude-control/小队/数值 | teams/numbers |
| claude-control/小队/服务器/接着干.md | docs/handover/server-next.md |
| claude-control/小队/服务器/插件-样品补丁.diff | server/seat-patch.diff |
| claude-control/小队/服务器/插件方案.md | docs/design/server-plugin.md |
| claude-control/小队/服务器/源码 | server |
| claude-control/小队/服务器/说明.md | docs/server.md |
| claude-control/小队/灭火抢修/tests | teams/fire/tests |
| claude-control/小队/灭火抢修/交接.md | docs/handover/fire.md |
| claude-control/小队/灭火抢修/接着干.md | docs/handover/fire-next.md |
| claude-control/小队/灭火抢修/草稿 | teams/fire/draft |
| claude-control/小队/炮塔/交接.md | docs/handover/turrets.md |
| claude-control/小队/炮塔/弹药和水冷.md | docs/knowledge/ammo-and-coolant.md |
| claude-control/小队/炮塔/接着干.md | docs/handover/turrets-next.md |
| claude-control/小队/炮塔/测试 | teams/turrets/tests |
| claude-control/小队/真材料 | data/bases、data/blueprints/real12.txt |
| claude-control/小队/老玩家说.md | docs/knowledge/veteran-notes.md |
| claude-control/小队/考场/src | bench/exam/src |
| claude-control/小队/考场/快进/FF.java | bench/fast-forward/FF.java |
| claude-control/小队/蓝图库/对比草稿.md | docs/knowledge/blueprint-comparison-draft.md |
| claude-control/小队/蓝图库/接着干.md | docs/handover/blueprints-next.md |
| claude-control/小队/蓝图库/新库/*.msch | data/blueprints/library |
| claude-control/小队/蓝图库/新库/blueprints.json | data/blueprints/blueprints.json |
| claude-control/小队/蓝图库/档案馆/清单.tsv | data/blueprints/archive-index.tsv（没有图本身） |
| claude-control/小队/蓝图库/测试台 | bench/blueprints |
| claude-control/小队/蓝图库/测试台/用法.md | bench/blueprints/README.md |
| claude-control/小队/蓝图库/版本差异.md | docs/knowledge/blueprint-version-differences.md |
| claude-control/小队/蓝图库/老图 | data/blueprints/xiaoyi |
| claude-control/小队/蓝图库/说明书格式.md | docs/design/blueprint-spec.md |
| claude-control/小队/说明.md | docs/design/team-rules.md |
| claude-control/小队/选址走线/公开蓝图-许可没查/sources.md | teams/siting/test-blueprints.md |
| claude-control/小队/选址走线/成绩/旧办法对照.md | teams/siting/results-old-vs-new.md |
| claude-control/小队/选址走线/接着干.md | docs/handover/siting-next.md |
| claude-control/小队/选址走线/源码-maps | teams/siting/branch-maps |
| claude-control/小队/选址走线/源码-合并版 | teams/siting/merged |
| claude-control/打法经验.md | docs/knowledge/coop-playbook.md |
| claude-control/接着干.md | docs/design/mainline-status.md |
| claude-control/新命令.md | docs/usage-new-commands.md |
| claude-control/测试台 | bench/client |
| claude-control/用法.md | docs/usage.md |
| claude-control/社区规则-给mod.md | docs/knowledge/community-rules.md |
| smoke-test/README.md | docs/headless-smoke-test.md |
| 源码/ | tools/fetch-game.sh --src |
| 请教/Astra的评审.md | docs/reviews/design-review.md |
| 请教/Astra第一轮/分工.md | docs/reviews/teammate-harm-fixes.md |
| 请教/Astra第一轮/挑刺.md | docs/reviews/teammate-harm-findings.md |
| 请教/Astra第一轮/练习题 | bench/steward-exam |
| 请教/Astra第二轮/coop | bench/coop17 |
| 请教/Astra第二轮/solo | bench/solo |
| 请教/Astra第二轮/waves | teams/waves |
| 请教/体检.py | bench/coop17/check17.py |
| 请教/体检结果.md | docs/reviews/coop17-results.md |
| 请教/评审取舍.md | docs/reviews/design-review-decisions.md |

脚本里还留着的旧目录，用之前自己改：

| 写着 | 应该是 |
|---|---|
| `/home/user/w`、`/root/w` | 随便一个工作文件夹，里面放 `server.jar`（即 server-release.jar）、`Mindustry.jar`、`pool/maps`（即 build/maps）、`mg` 或 `src-mod`（即 mod/） |
| `/tmp/work` | 同上，运输组的 |
| `/root/bp`、`~/bp` | bench/blueprints 拷出去的那一份 |
| `$MC_WORK`（默认 ~/mindustry）、`$MC_REPO` | bench/client 用：工作文件夹、这个仓库的路径 |
