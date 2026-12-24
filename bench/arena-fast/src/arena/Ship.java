package arena;

import arc.struct.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.logic.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/** 要交出去的那一份：AimCode 排处理器，照蓝图那样放下去。 ship 用逻辑处理器，ship:micro 用微型 */
public class Ship implements Policy{
    final String kind; public static int last;
    public Ship(String k){ kind = k; }
    public void start(Seq<TurretBuild> turrets, Battle b){
        AimCode.gap = 0.7f; AimCode.batch = 1000; for(String w : kind.split(":")) if(w.startsWith("gap")) AimCode.gap = Float.parseFloat(w.substring(3));
        if(kind.startsWith("naive")){ naive(turrets, b); return; }
        LogicBlock p = kind.contains("micro") ? (LogicBlock)Blocks.microProcessor : AimCode.processor(q -> q.buildVisibility.visible());
        if(System.getenv("TIMED") != null){ //一次最多排 4 组，看游戏线程上要花多久
            for(int w = 0; w < 3; w++){ AimCode.batch = 4; long t0 = System.nanoTime(); AimCode.linked(Team.sharded); AimCode.linked(Team.sharded); Team.sharded.data().buildings.count(AimCode::ours); long t1 = System.nanoTime(); int k = AimCode.plan(Team.sharded, turrets, p, z -> z.buildVisibility.visible(), z -> free(z) && Build.validPlace(z.block, Team.sharded, z.x, z.y, 0)).size; long t2 = System.nanoTime(); System.err.println("图 " + world.width() + "x" + world.height() + " 建筑 " + Groups.build.size() + " 炮 " + turrets.size + "：扫一遍 " + (t1 - t0) / 1000 + " µs，排 " + k + " 组 " + (t2 - t1) / 1000 + " µs"); }
            AimCode.batch = 1000;
        }
        Seq<BuildPlan> plans = new Seq<>();
        if(kind.contains("solo")) for(TurretBuild t : turrets) plans.addAll(AimCode.plan(Team.sharded, Seq.with(t), p, k -> kind.contains("micro") || k == p, q -> free(q) && !plans.contains(o -> Math.abs(o.drawx() - q.drawx()) < p.size * 8 && Math.abs(o.drawy() - q.drawy()) < p.size * 8)));
        else plans.addAll(AimCode.plan(Team.sharded, turrets, p, k -> k.buildVisibility.visible() && (!kind.contains("big") || k == p), q -> free(q)));
        last = plans.size;
        for(BuildPlan q : plans){
            LogicBuild l = (LogicBuild)b.place(q.block, q.x, q.y, 0); l.configureAny(q.config);
            for(var s : LAssembler.read(l.code, false)) if(s.getClass().getSimpleName().contains("Invalid")) throw new RuntimeException("不认识的指令");
            if(l.executor.instructions.length < 10) throw new RuntimeException("代码没编译过");
            if(Proc.dump) System.err.println(q.block.name + "@" + q.x + "," + q.y + " 连 " + l.links.size + " 门，" + l.executor.instructions.length + " 条，配置 " + ((byte[])q.config).length + " 字节\n" + (System.getenv("CODE") != null ? l.code : ""));
        }
    }
    /** 笨办法：每门炮一个微型处理器，网上最常见的三行写法。naive:logic 换成逻辑处理器 */
    void naive(Seq<TurretBuild> turrets, Battle b){
        LogicBlock p = (LogicBlock)(kind.contains("logic") ? Blocks.logicProcessor : Blocks.microProcessor);
        for(TurretBuild t : turrets){
            if(!AimCode.fits(t.block)) continue;
            String T = LogicBlock.getLinkName(t.block) + 1;
            String code = "radar enemy any any distance " + T + " 1 t\ncontrol shootp " + T + " t 1 0 0\n";
            BuildPlan q = null; float bd = 1e9f; int r = (int)(p.range / 8);
            for(int x = t.tileX() - r; x <= t.tileX() + r; x++) for(int y = t.tileY() - r; y <= t.tileY() + r; y++){ BuildPlan c = new BuildPlan(x, y, 0, p); float d = c.dst(t); if(d < bd && d < p.range && free(c)){ bd = d; q = c; } }
            if(q == null) continue;
            LogicBuild l = (LogicBuild)b.place(p, q.x, q.y, 0);
            l.configureAny(LogicBlock.compress(code, Seq.with(new LogicLink(t.tileX() - q.x, t.tileY() - q.y, T, true))));
            if(l.executor.instructions.length != 2) throw new RuntimeException("笨办法没编译过");
        }
    }
    static boolean free(BuildPlan q){
        int o = (q.block.size - 1) / 2; for(int dx = 0; dx < q.block.size; dx++) for(int dy = 0; dy < q.block.size; dy++){ Tile z = world.tile(q.x + dx - o, q.y + dy - o); if(z == null || z.block() != Blocks.air || z.build != null || z.floor().isDeep()) return false; } return true;
    }

    // ---- 反应延迟（LAT=1）：目标死了以后，隔多少 tick 处理器给出新目标，只算射程里还有别的敌人的时候
    static final boolean lat = System.getenv("LAT") != null; static final java.util.concurrent.ConcurrentLinkedQueue<Integer> lats = new java.util.concurrent.ConcurrentLinkedQueue<>();
    ObjectIntMap<Object> since = new ObjectIntMap<>(); Seq<LogicBuild> procs = new Seq<>(); IntIntMap waited = new IntIntMap();
    public void tick(){
        if(!lat) return;
        for(Building q : Team.sharded.data().buildings) if(q instanceof LogicBuild l && l.code.startsWith("set claude")) for(LogicLink k : l.links){
            if(!(world.build(k.x, k.y) instanceof TurretBuild t) || !t.hasAmmo()) continue;
            boolean one = l.code.contains("jump idle always") || ((LogicBlock)l.block).instructionsPerTick < 5; String n = k.name.replaceAll("^[a-z]+", "");
            var v = l.executor.optionalVar(one ? "t" : "t" + n); if(v == null) continue;
            boolean dead = v.isobj && v.objval instanceof mindustry.gen.Unit u && (u.dead || !u.isValid());
            boolean more = mindustry.entities.Units.closestTarget(Team.sharded, t.x, t.y, t.range() - 8f, u -> !u.dead && u.checkTarget(((mindustry.world.blocks.defense.turrets.Turret)t.block).targetAir, true), z -> false) != null;
            int w = waited.get(t.pos(), 0);
            if(dead && more) waited.put(t.pos(), w + 1); else { if(w > 0) lats.add(w); waited.put(t.pos(), 0); }
        }
    }
    static { if(lat) Runtime.getRuntime().addShutdownHook(new Thread(() -> { var a = new java.util.ArrayList<>(lats); if(a.isEmpty()) return; java.util.Collections.sort(a); System.err.println("延迟 tick：次数 " + a.size() + " 中位 " + a.get(a.size() / 2) + " 九成五 " + a.get((int)(a.size() * 0.95)) + " 最坏 " + a.get(a.size() - 1)); })); }
}
