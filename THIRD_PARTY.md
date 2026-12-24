# 别人的东西

| 东西 | 归谁 | 在这里怎么处理 |
|---|---|---|
| Mindustry 本体（jar、源码、自带地图） | Anuken 和贡献者，GPL-3.0 | 不收。`tools/fetch-game.sh` 从官方发布页取并核对 SHA-256，`--src` 取源码 |
| `data/blueprints/library/` 的 13 张蓝图 | 作者写在每张蓝图的说明和 `blueprints.json` 里：Carrot、rcy&.ran、铜铅煤无、MyIndustry2、.ran、红黄（原型源于 Carrot），三张作者不详 | 来自「Mindustry 蓝图档案馆」。只改了名字和说明，方块没动 |
| 档案馆其余蓝图 | 各作者；档案馆由管理团队维护 | 不收。档案馆写明没有管理团队同意不要大批转传。仓库只有索引（名字、作者、尺寸、摘要）和我们自己量的结论。自己导出后用 `tools/import-archive.py` 认 |
| `data/blueprints/xiaoyi/` 的 235 张 | 纯小亦收集和自己做的，部分出自其他玩家，名字和说明里的署名都原样保留 | 收录。作者若不希望收录，开 issue 就撤 |
| 社区地图 | 各作者，mindustry-tool.com 上公开下载 | 不收。`tools/fetch-maps.py` 按清单下载，只用来测试 |
| `docs/knowledge/community-rules.md` 等 | 我们从社区资料整理的要点 | 用自己的话写，出处写在文内 |

MIT 许可只管本仓库里我们自己写的代码和文档，不改变上面这些东西的归属。
