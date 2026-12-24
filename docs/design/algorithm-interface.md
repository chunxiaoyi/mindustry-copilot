# 接口（主线写，第 2 版，2026-12-25 01:35 新加坡时间）

**第 2 版加了什么**（旧写法都还能用，只有下面标「改了」的要看）：凭据 `Deed`、`Plan.order` / `Plan.retract`、`Pilot.bring`、`Slice.breathe()`、`Gate`、`Role`、统一收尾口。

源码已同步到 `../src-mod/`，这份能编译：`sh src-mod/build.sh <Mindustry.jar> <输出.jar>`。相关的类都在 `src/claudectl/`：`Algo`（算法的样子）、`Board`（任务板）、`Auto`（开关、轮流调用、日记）、`Crew`（用自己的单位干板上的活，也是最短的例子）。以后只会加，不会改已有的写法；要改我会在这里写明。

## 一个算法长这样
```java
package claudectl;

public class Douse extends Algo{
    Douse(){
        super("fire", 60, "puts fires out");   // 开关名、每隔多少 tick 跑一次、一句话说明
    }

    @Override
    public void run(Board board){
        // 看游戏状态，贴需求。跑在游戏线程上、两个 tick 之间，几毫秒内结束。
        Board.Need fire = board.post("fire", "fire:410,357", Board.Kind.TELL, 410, 357, 85, 180, "spores burn in the steam plant");
        Board.Need pipe = board.post("fire", "pipe:402,350", Board.Kind.BUILD, 402, 350, 40, 180, "3 conduits to the wave turret are gone");
        pipe.plans.clear();
        pipe.plans.add(new BuildPlan(402, 350, 0, Blocks.conduit));
        pipe.after = "fire:410,357";            // 火在等这段水管，所以它继承 85
    }

    @Override public void reset(){}             // 换了地图，忘掉一切
    @Override public void stop(){}              // 被关掉，把占着的东西还回去
    @Override public String line(){ return "2 fires, 1 waits for water"; }   // auto 里显示的一行，没话说就 null
    @Override public String set(String words){ return null; }                // auto fire <words> 的自己的设置，看不懂就 null
}
```
在 `Ctl.init()` 里 `Auto.add(new Douse())` 就接上了（交接.md 里写一句就行，我来加）。抛异常不会拖垮别的：连着错三次，它自己关掉并写进日记。

## 贴需求
`board.post(谁贴的, key, 种类, x, y, 多急, 多久作废(tick), 说明)`
- 同一个 key 就是同一件事，每轮重新贴一次等于续期；不贴了，到时自己作废。key 用「种类:位置」。
- 说明是英文短句，命令输出统一是英文；坐标不用写进说明，会自动加。
- 多急：20 有空再说；50 影响产量；80 正在丢建筑；100 核心。`need.after = 另一条的 key` 表示那条在等这条，急的程度自动取大的往下传，链多长都行。
- `need.taken` 不为 null 就是有人在做。贴的人负责核对做没做好，好了就 `board.drop(key)`。

| 种类 | 谁来做 | 要填什么 |
|---|---|---|
| BUILD | 我们自己的单位插队盖，缺料不动手 | `plans`（BuildPlan，绝对坐标） |
| REMOVE | 同上，只能拆自己盖的 | `plans`，breaking 为 true |
| SUPPLY | 自己的单位从核心拿料送过去 | `item`，x,y 是建筑 |
| REPAIR | 单位指挥派修理机 | x,y |
| GUARD | 单位指挥派战斗兵 | x,y |
| TELL | 没人能自动做，只报给 Claude 和队友 | 说明写清楚 |

只贴，不直接下命令、不直接 `Call.…`。真要自己下手的（比如往处理器写代码），在交接.md 里写明为什么。

## 凭据 Deed：这东西是不是我们的（17 条里 1、2、5、9、10 都靠它）
我们自己的单位开工、游戏确认完工之后，**自动**记一份，不用你登记：同一个 Building 对象、方块、方向、配置摘要（处理器是代码加链接）、为谁盖的（贴需求的算法名）。队友转过、设过、重盖过，凭据当场作废，转回来也不恢复。换图、读档、重连以后全部作废：看见像自己的，只报告。

```java
Deed.holds(b)                 // 还是我们盖的那个，没被动过
Deed.holds(b, "fire")         // 而且是为这个算法盖的
String no = Deed.why(b);      // 为什么不能动，null 就是能动；拿来写日志
Deed.remove(b, "fire")        // 让自己的单位拆它。排队期间每一帧都再核对，有人换了、转了、改了就自动撤。返回 null 是排上了，否则是原因
Deed.take(b, "haul")          // 只有一种情况要自己叫：往建筑里写了代码或配置，看到写进去的内容真的到了以后
Deed.giveBack(b)              // 不管了
```
任务板上的 REMOVE 也走它：贴坐标可以，但那里站着的不是凭据里的那个，就不拆，日志里写原因。

## 盖东西：Plan.order，撤东西：Plan.retract
- 贴 BUILD 的不用管，Crew 替你走这条路。自己盖的才直接叫：`String no = Plan.order(plans, 插队, "你的算法名", key)`，null 是排上了。
- 它会先看：有带子、分类器这类要流东西的，**少一块就整段不放**；放下去会堵的不放；从现有带子接料的那几块**最后才放**，前面有一块没盖成就永远不接，料不会漏出来。
- `Plan.whyNot`、`Plan.route`（**改了**）：不是自己凭据里的建筑、不是自己排的计划，一律不能换掉，别人的带子当墙。报告里会说「isn't known to be ours」。
- `Plan.retract("算法名", key)`：撤掉为这件事排的、还没完工的计划，别人的和手工排的不碰。key 给 null 就是这个算法的全部。

## 送东西：Pilot.bring
`Pilot.Errand e = Pilot.bring(key, 建筑, 物品, 数量)`：从核心送一次，送完就完，不会一直补。`e.end` 空着是在送，`"done"` 送到了，其它是原因；`e.delivered` 是真到了多少；`e.cancel()` 撤单，手上的货会送回核心，从不丢掉。（`Pilot.supplies` 是玩家手工要的常驻补给，算法别碰。）

## 收尾口（停机、喊停、连错三次、离开服务器，都走同一个）
先叫你的 `stop()`，再由 Auto 兜底：撤掉你名下排着的计划、放掉你占的单位、撤掉你贴的需求。`stop()` 里只要收自己另外弄的东西（临时停掉的机器、写进处理器的程序），要能重复叫、要快。
离开服务器叫的是 `leave()`，默认等于 `stop()`。本来就该在我们掉线后接着干的（送料处理器），改写 `leave()`，说清留下了什么。

## 单位：Herd
`Herd.claim(u, "名", 优先级, "在干什么")` 认领，`Herd.release` 放。**改了**：认领时和每次真正发命令前，都当场看一眼有没有人刚指挥过它，有就作废；第一次见到的兵先看它手上有没有别人给的命令，有就等 3 分钟。带货的、带着载荷的不是闲兵。命令只走 `Herd.move / attack / command / mine / stance`，别自己 `Call.commandUnits`。

## 长活分口吃：Slice.breathe()
每轮的活在单独一条线程上跑，但只在游戏停下来等它的时候跑，所以不会和游戏撞车。**在每个可能跑几百遍的循环里加一句 `Slice.breathe();`**，时间用完它会让游戏先走，下一帧接着算。代价：歇过之后世界可能变了，手里的 Building 要再看 `isValid()`。考试线：单次停顿 8 毫秒以内。`auto times` 会写每个算法最长停在哪一行。

## 点击额度：Gate
服务器只认每人 6 秒 25 次（改设置、转向、存取物品；盖、拆、指挥单位不算）。所有算法共用一份：`if(!Gate.pass(false)) return;` 问一次算一次；急事 `Gate.pass(true)`；或者 `Gate.run(() -> Call.tileConfig(...))`，满了自动排队。排队的闭包里要再核对一次现场。

## 陪玩、看家、独自打：Role
`Role.now`：HELP 有人在玩，KEEP 他们几分钟没动静，ALONE 说了「交给你了」。`Role.busy(方块, x, y)` 队友正在那儿弄，先别放。`board.quiet()` 队友多久没动了（秒）。

## 可以直接用的
- `Plan.whyNot(block, x, y, rot, 已打算放的)`：能放返回 null，不能放返回原因。
- `Plan.route(传送带或管道, x1, y1, x2, y2, null, 物品或 null)`：找路并给出 plans，会绕开别的带子、过不去就架桥。管道也行（conduit）。
- `new Flow(打算放的 plans, null)` 加 `meetings()`、`jams()`；或者直接 `Flow.check(plans, false)`：放下去会不会混料、堵在哪，空字符串就是没事。
- `new Budget(plans, true)`：每分钟吃什么、出什么、耗多少电；`Budget.shortage(Plan.cost(plans))` 核心缺什么。
- `Watch.share(建筑)`：最近半分钟停了多少（0 到 1，-1 是还没看够）；`Watch.fuel(建筑)` 里面最易燃的货；`Watch.losses` 丢过的建筑和原因。
- `Pilot.supplies`、`Pilot.waiting` 别直接改，走任务板或 `Pilot.bring`。

## 日记
做了决定才写，一行说清「看到什么 → 做了什么」，过后再补一行结果：
`Auto.log("fire", "410,357 burns spores, no wave turret in reach", "asked for one at 402,352");`
存在数据文件夹的 `claude-control/auto.log`，游戏里用 `auto log 30` 看。打完一局拿它看哪条判断老是错。

## 开关
`auto on|off` 总开关，默认关；`auto fire on|off` 单独一个，默认开（总开关开了才跑）。设置跨地图、跨重启都在。

## 联机时要记得
- 我们是客户端：血量、火、物品、单位的状态是服务器同步来的，晚一点；`Call.…` 发出去要一个来回才生效。
- 别每轮都下命令，状态变了才下。服务器按玩家限速：改设置、转向、存取物品这些，默认 6 秒最多 25 次，超过就丢掉，6 秒超过 60 次会被踢 30 秒。盖、拆、指挥单位不算在内（源码 Administration.java 的 addActionFilter）。
- `player.team().data().plans`（被毁待重建的名单）客户端也有一份。
