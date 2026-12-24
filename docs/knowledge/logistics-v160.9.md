# Mindustry v160.9｜核心送料核查

供 Claude 对照访谈 3.2、8.5。数据来自 GPT 在官方 v160.9 无界面服务端程序包上搭建的独立微型实验。玩家记得双布桥技巧，没有给出原图。下文坐标是一种已测接法。

**两条满供布桥可以只占一个贴仓库的终点，合计实收 60 个/秒。** 重点在合流的位置。两路直接进最终卸货桥可以叠加，提前合到一座还要继续发送的桥就降回 30。只有一个塑钢打包口时，本次实收确实是 20。质驱的 60 指接收端主动卸货能力，单发射端满载长时平均只有 36。

## 1　从核心库存看实际吞吐

每个工况以固定步长 Δ=1 运行，每秒 60 个游戏时间单位。无超速、持续供电、仓库与终代核心共享库存。统计预热后连续 300 游戏秒的核心入库，避免满仓。结果不代表现实服务器每秒表现。

| 布局 | 300 秒入库 | 个/游戏秒 | 数据行 |
|---|---:|---:|---|
| 单条钛带直入仓库 | 3,375 | 11.25 | blue |
| 一条钛带喂一条布桥 | 3,375 | 11.25 | feeder |
| 单条布桥，入口饱和 | 9,000 | 30 | bridge |
| 两路共用一个终点，各一条钛带供料 | 6,750 | 22.5 | duo1 |
| 同上，各两条钛带 | 13,500 | 45 | duo2 |
| 同上，各三条钛带 | 18,000 | 60 | duo3 |
| 两条交错布桥链共用最后一个终点 | 18,000 | 60 | dualchain |
| 同一终点分收铜、铅 | 各 9,000 | 各 30 | mixed |
| 三路共用一个终点 | 18,000 | 60 | triple |
| 两路提前汇合，再经单桥入库 | 9,000 | 30 | serial |
| 单个塑钢打包口，单源或三面供货 | 6,000 | 20 | stack1、stack1multi |
| 两个独立塑钢打包口并入同一条干线 | 11,250 | 37.5 | stack2 |
| 三个独立塑钢打包口，同一条干线 | 11,250 | 37.5 | stack3 |
| 一发一收的质量驱动器 | 10,800 | 36 | mass1 |
| 两发一收、三发一收的质量驱动器 | 18,000 | 60 | mass2、mass3 |

## 2　怎么摆，差别在哪里

**同一直线的两条布桥链**　以终点为相对坐标 0，所有桥同一行，仓库紧贴终点右侧。A 路从 −24 连到 −12，再连到 0。B 路从 −18 连到 −6，再连到同一个 0。两条线路的桥墩交错，终点不再向外连桥，直接向仓库卸货。每路入口都要有足够供料。实际游戏还要供电。

**反例**　两路先汇到 −6，再由 −6 单独发到 0。这段只剩一条发送链，最终只有 30。多加第三个入口也不能让同一终点靠自身卸货超过本次的 60。以上未测试外置装卸器额外抽取。

**为什么会这样**　布桥的 transportTime 为 2，常速每个发送端每两个时间单位传一件。没有有效下游桥的终点执行 dumpAccumulate，常速每个时间单位尝试卸一件。两种节奏不同。强制让所有物品经过同一个发送端，就重新受发送速度限制。

**塑钢的 20、37.5 和 40**　每包 10 件，speed 为 4/60，标称干线每秒 4 包。打包端送出后冷却值为 2，本次 Δ=1 下需 30 步，单口每秒两包。给同一个口多接几路原料仍然是一个打包口。干线接到一包后冷却值为 1，按 Java 单精度每步扣 4/60，15 步后还剩约 4.47×10⁻⁸，下一步才能通过大于零的判断。这个机制与本次双口每 16 步一包、实收 37.5 相符。固定 Δ=3 时同布局测到 40。不要将某个固定步长的数字写成所有环境的硬上限。

**质驱的 36 和 60**　常速每次最多 120 件，装填 200 时间单位，满载单发射端的理论平均值为 120 × 60 ÷ 200 = 36。接收端在空闲或接收状态下用 dumpAccumulate 卸货。两台发送器喂一台接收器，本次能把终点喂到 60。转向、距离、供料和下游背压都会影响实际值。

## 3　给运输规划器的建议

- 先算上游实际输入，再算打包口、干线、最后一跳和仓库接口。只有末端带宽提高，整条线未必提速。
- 核心边长紧张且有布、有电时，可以考虑两路共用一个贴仓库的布桥终点。前期蓝图不必为此强行引入布桥。
- 混料检查要看目的地。铜、铅两路共用核心入口本次可行。换成只吃某种原料的工厂，或某种物料已满仓时，仍需另判。
- 质驱接收端的主动卸货和单台发射器运力分开建模。塑钢要数独立打包格，不能数喂进同一格的支线。
- 本实验只统计运输。没有测建造成本回收时间、断电恢复、满仓堵塞、移动单位、插件、真实掉帧或冲击堆稳定性。Δ=2、3 是固定时间步长敏感性检查，不能据此换算成特定客户端 FPS 下的表现。

## 4　版本与依据

[官方 v160.9 发布页](https://github.com/Anuken/Mindustry/releases/tag/v160.9) · [对应 server-release.jar](https://github.com/Anuken/Mindustry/releases/download/v160.9/server-release.jar)

- [Blocks.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/content/Blocks.java#L2078-L2176) 给出各运输建筑参数。
- [ItemBridge.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/world/blocks/distribution/ItemBridge.java#L346-L380) 与 [BuildingComp.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/entities/comp/BuildingComp.java#L1053-L1118) 给出桥发送、终点卸货与单次转移逻辑。
- [StackConveyor.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/world/blocks/distribution/StackConveyor.java#L268-L315) 见整包转移与两种冷却值，同文件第 379 行起检查入口接收条件。
- [MassDriver.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/world/blocks/distribution/MassDriver.java#L140-L226) 见装填、转向、接收及卸货。
- [CoreBlock.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/world/blocks/storage/CoreBlock.java#L774-L806) 和 [StorageBlock.java](https://github.com/Anuken/Mindustry/blob/v160.9/core/src/mindustry/world/blocks/storage/StorageBlock.java#L50-L78) 见共享库存与转交。

## 5　实验方法与原始计数

使用 OpenJDK 21，在空白世界放置实际游戏建筑，以沙盒物品源供货。每步显式设定电力状态，推进建筑、质驱弹体和计时器，读出并清空核心库存。代码检查仓库与核心是否共用物品容器。每组预热 1,800 游戏时间单位，统计 18,000 单位。同一布局每个步长一次，共 25 种布局、75 组。没有运行完整服务器对局。

不同方向共用布桥终点为 offset，两个独立终点为 split。stack2long 延长干线，stack2rev 倒序放置干线，stack2a/b/c 改变侧支线长度。后三列为铜、铅的入库总量及合计速率。

<details>
<summary>展开查看 75 组计数（CSV）</summary>

```csv
delta,layout,copper,lead,items_per_game_second
1,blue,3375,0,11.2500
1,feeder,3375,0,11.2500
1,duo1,6750,0,22.5000
1,duo2,13500,0,45.0000
1,duo3,18000,0,60.0000
1,dualchain,18000,0,60.0000
1,bridge,9000,0,30.0000
1,double,18000,0,60.0000
1,mixed,9000,9000,60.0000
1,offset,18000,0,60.0000
1,triple,18000,0,60.0000
1,serial,9000,0,30.0000
1,split,18000,0,60.0000
1,stack1,6000,0,20.0000
1,stack2,11250,0,37.5000
1,stack3,11250,0,37.5000
1,stack2long,11250,0,37.5000
1,stack2rev,11250,0,37.5000
1,stack2a,11250,0,37.5000
1,stack2b,11250,0,37.5000
1,stack2c,11250,0,37.5000
1,stack1multi,6000,0,20.0000
1,mass1,10800,0,36.0000
1,mass2,18000,0,60.0000
1,mass3,18000,0,60.0000
2,blue,3000,0,10.0000
2,feeder,3000,0,10.0000
2,duo1,6000,0,20.0000
2,duo2,12000,0,40.0000
2,duo3,18000,0,60.0000
2,dualchain,18000,0,60.0000
2,bridge,9000,0,30.0000
2,double,18000,0,60.0000
2,mixed,9000,9000,60.0000
2,offset,18000,0,60.0000
2,triple,18000,0,60.0000
2,serial,9000,0,30.0000
2,split,18000,0,60.0000
2,stack1,5630,0,18.7667
2,stack2,11250,0,37.5000
2,stack3,11250,0,37.5000
2,stack2long,11250,0,37.5000
2,stack2rev,11250,0,37.5000
2,stack2a,11250,0,37.5000
2,stack2b,11250,0,37.5000
2,stack2c,11250,0,37.5000
2,stack1multi,5630,0,18.7667
2,mass1,10800,0,36.0000
2,mass2,18000,0,60.0000
2,mass3,18000,0,60.0000
3,blue,3000,0,10.0000
3,feeder,3000,0,10.0000
3,duo1,6000,0,20.0000
3,duo2,12000,0,40.0000
3,duo3,18000,0,60.0000
3,dualchain,18000,0,60.0000
3,bridge,9000,0,30.0000
3,double,18000,0,60.0000
3,mixed,9000,9000,60.0000
3,offset,18000,0,60.0000
3,triple,18000,0,60.0000
3,serial,9000,0,30.0000
3,split,18000,0,60.0000
3,stack1,6000,0,20.0000
3,stack2,12000,0,40.0000
3,stack3,12000,0,40.0000
3,stack2long,12000,0,40.0000
3,stack2rev,12000,0,40.0000
3,stack2a,12000,0,40.0000
3,stack2b,12000,0,40.0000
3,stack2c,12000,0,40.0000
3,stack1multi,6000,0,20.0000
3,mass1,10710,0,35.7000
3,mass2,18000,0,60.0000
3,mass3,18000,0,60.0000
```

</details>

<details>
<summary>展开查看独立复现代码（Bench.java）</summary>

将下方代码与官方程序包放入单独的空目录，程序包命名为 server.jar。用 JDK 21 执行 `java --class-path server.jar Bench.java`。程序使用相对路径 testconfig，完成后会退出当前 Java 进程。请独立执行，勿嵌入正在运行的游戏服。

```java
import arc.*;
import arc.backend.headless.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.distribution.MassDriver.MassDriverBuild;
import static mindustry.content.Items.lead;
import mindustry.world.blocks.sandbox.ItemSource.ItemSourceBuild;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.copper;
public class Bench implements ApplicationListener{
 static Building core,v;
 static int step=1;
 static int ticks=18000;
 public static void main(String[] a){
  new HeadlessApplication(new Bench(),e->{e.printStackTrace();System.exit(1);});
 }
 public void init(){
  Core.settings.setDataDirectory(Core.files.local("testconfig"));
  headless=true; loadLocales=false; net=new Net(null);tree=new FileTree(); Vars.init();
  content.createBaseContent(); mods.loadScripts(); content.createModContent();
  logic=new Logic();netServer=new NetServer();content.init();
  Time.setDeltaProvider(()->step);
  for(step=1;step<=3;step++){
   for(String name:"blue feeder duo1 duo2 duo3 dualchain bridge double mixed offset triple serial split stack1 stack2 stack3 stack2long stack2rev stack2a stack2b stack2c stack1multi mass1 mass2 mass3".split(" "))run(name);
  }
  System.exit(0);
 }
 static Building put(int x,int y,Block b,int r){
  world.tile(x,y).setBlock(b,Team.sharded,r);return world.build(x,y);
 }
 static void source(int x,int y){((ItemSourceBuild)put(x,y,itemSource,0)).outputItem=copper;}
 static void bridge(int x,int y,Building dest){
  var b=(ItemBridgeBuild)put(x,y,phaseConveyor,0);b.link=dest.pos();source(x-1,y);
 }
 static void mass(int x,int y,Building dest){
  var b=(MassDriverBuild)put(x,y,massDriver,0);b.link=dest.pos();source(x-2,y);source(x-2,y-1);
 }
 static void stack(int x,int y,int r){put(x,y,plastaniumConveyor,r);}
 static void run(String name){
  logic.reset();world.beginMapLoad();world.resize(80,80).fill();world.endMapLoad();
  state.rules.coreIncinerates=false;
  core=put(60,40,coreNucleus,0); v=put(56,40,vault,0); 
  if(core.items!=v.items)throw new Error("not linked");
  if(name.equals("blue")){
    source(42,40);for(int x=43;x<=54;x++)put(x,40,titaniumConveyor,0);
  }else if(name.equals("feeder")){
    source(34,40);for(int x=35;x<=41;x++)put(x,40,titaniumConveyor,0);
    Building b=put(54,40,phaseConveyor,0);((ItemBridgeBuild)put(42,40,phaseConveyor,0)).link=b.pos();
  }else if(name.startsWith("duo")){
    int n=name.charAt(3)-'0';
    Building b=put(54,40,phaseConveyor,0);
    for(int x:new int[]{42,48}){
     ((ItemBridgeBuild)put(x,40,phaseConveyor,0)).link=b.pos();
     source(x-4,40); for(int a=x-3;a<x;a++)put(a,40,titaniumConveyor,0);
     if(n>=2){source(x,36); for(int y=37;y<40;y++)put(x,y,titaniumConveyor,1);}
     if(n>=3){source(x,44); for(int y=43;y>40;y--)put(x,y,titaniumConveyor,3);}
    }
  }else if(name.equals("dualchain")){
    Building b=put(54,40,phaseConveyor,0);
    var l=(ItemBridgeBuild)put(42,40,phaseConveyor,0);l.link=b.pos();
    var r=(ItemBridgeBuild)put(48,40,phaseConveyor,0);r.link=b.pos();
    bridge(30,40,l);bridge(36,40,r);
  }else if(name.startsWith("stack")){
   int k=name.contains("long")?36:49;
   source(k-1,40);
   if(name.equals("stack2rev")){for(int x=54;x>=k;x--)stack(x,40,0);}
   else{for(int x=k;x<=54;x++)stack(x,40,0);}
   if(name.equals("stack1multi")){source(k,41);source(k,39);}
   if(!name.startsWith("stack1")){
    int d=name.equals("stack2a")?1:name.equals("stack2b")?3:name.equals("stack2c")?4:2;
    source(k+1,39-d);for(int z=40-d;z<40;z++)stack(k+1,z,1);
   }
   if(name.equals("stack3")){source(k+1,43);stack(k+1,42,3);stack(k+1,41,3);}
  }else if(name.startsWith("mass")){
    Building b=put(53,40,massDriver,0);mass(25,40,b);
    if(!name.equals("mass1"))mass(25,45,b);
    if(name.equals("mass3"))mass(25,35,b);
  }else{
    Building b=put(54,40,phaseConveyor,0);
    if(name.equals("serial")){
      var mid=(ItemBridgeBuild)put(48,40,phaseConveyor,0);mid.link=b.pos();
      bridge(36,40,mid);bridge(42,40,mid);
    }else{
      bridge(42,40,b);
      if(name.equals("double")||name.equals("triple"))bridge(48,40,b);
      if(name.equals("mixed")){bridge(48,40,b);((ItemSourceBuild)world.build(47,40)).outputItem=lead;}
      if(name.equals("offset"))bridge(54,30,b);
      if(name.equals("triple"))bridge(54,30,b);
      if(name.equals("split"))bridge(44,41,put(54,41,phaseConveyor,0));
    }
  }
  int sum=0, other=0;
  for(int i=-1800;i<ticks;i+=step){
    Time.delta = step; Time.update(); if(Time.delta!=step) throw new Error();
    Groups.build.each(b->{if(b.power!=null)b.power.status=1;});
    Groups.build.update(); Groups.bullet.update(); Groups.updatePooling();
    if(i>=0){sum+=core.items.get(copper);other+=core.items.get(lead);}
    core.items.clear();
  }
  System.out.printf(java.util.Locale.ROOT,"%d,%s,%d,%d,%.4f%n",step,name,sum,other,60.0*(sum+other)/ticks);
 }
}
```

</details>
