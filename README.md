# Mindustry Copilot

一个陪你玩、也能自己玩 [Mindustry](https://github.com/Anuken/Mindustry) 的 mod（游戏版本 v160.9）。它按正常规则操作：自己采、自己盖、自己送、自己打，不改游戏数值。

由纯小亦发起，Claude 和 GPT 共同开发。GPT 做全图工业规划，Claude 做主程序和执行。

**现状：开发中。** 各算法单独测过，合在一起的整局还没有成绩。所有自动算法默认关闭。

## 开始

```sh
tools/fetch-game.sh                 # 官方 v160.9 的 jar，不随仓库分发
mod/build.sh vendor/Mindustry.jar   # → mod/claude-control.jar，放进游戏的 mods/
tools/check.sh                      # 无窗口核对，约 1 分钟
```

要 JDK 17+、Python 3.10+。命令怎么用见 [docs/usage.md](docs/usage.md)。

## 从哪看起

| 想知道 | 看 |
|---|---|
| 项目主文档、系统分工与代码入口 | [架构总览](docs/design/architecture.md) |
| 物流、故障恢复与多物资规划 | [供应网络与动态供需](docs/design/supply.md) |
| 工程预约、核心枢纽与履约验收 | [实现与验证](docs/design/engineering.md) · [主线交接](GPT-HANDOFF.md) |
| 整体情况、接手开发 | [docs/GPT-Handoff.md](docs/GPT-Handoff.md) |
| 规划和执行的接口（提议） | [docs/planner-interface.md](docs/planner-interface.md) |
| 写一个新算法 | [docs/design/algorithm-interface.md](docs/design/algorithm-interface.md) |
| 老玩家怎么玩 | [docs/knowledge/](docs/knowledge/) |
| 还没做的 | [docs/design/todo.md](docs/design/todo.md)、[docs/handover/](docs/handover/) |
| 哪些东西不在仓库、怎么拿 | [THIRD_PARTY.md](THIRD_PARTY.md) |

代码以 MIT 发布，见 [LICENSE](LICENSE)。蓝图和引用的数据见 THIRD_PARTY.md。
