package claudectl;

import arc.func.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * Lets in-game processors aim groups of turrets, so it runs on the server and goes on without this client.
 * The stock turret looks for a target every 20 ticks and always takes the closest one, whoever else already shoots at it.
 * This code takes the next one as soon as the last is dead and leaves targets alone that enough neighbours already kill.
 * When a processor is lost, its turrets go back to the stock behaviour after two seconds.
 * Everything about turrets, ammo and processors is read from the game's content; no map, no coordinates, no block names.
 */
public class AimCode{
    /** first line of every program written here; that is how they are found again after a restart */
    static final String SIGN = "set claude \"aim3\"", ANY = "set claude \"aim";
    /** turrets per processor by its speed: at 8 instructions a tick five of them get a new target within a few ticks */
    static final int most = 5;
    /** plans per call */
    public static int batch = 2;
    /** how far the turrets of one group may stand from its first one, in ranges of the processor */
    public static float gap = 0.7f;

    /** Turrets this makes better. The rest have their own way of choosing (ripple, foreshadow), charge up first (lancer) or only shoot at aircraft (scatter): there it lost or drew against stock. */
    public static boolean fits(Block b){
        return b instanceof Turret t && (b instanceof ItemTurret || b instanceof PowerTurret) && !(b instanceof LaserTurret) && !(b instanceof ContinuousTurret)
            && t.targetGround && t.unitSort == UnitSorts.closest && t.shoot.firstShotDelay <= 0f && t.minRange <= 0f && t.reload <= 45f && t.size > 1 && !t.alwaysShooting && t.heatRequirement <= 0f;
    }

    public static boolean ours(Building b){
        return b instanceof LogicBuild l && l.code.startsWith(ANY);
    }

    static Seq<LogicBuild> all(Team team){
        Seq<LogicBuild> s = new Seq<>();
        for(Building b : team.data().buildings){
            Slice.breathe();
            if(ours(b)) s.add((LogicBuild)b);
        }
        return s;
    }

    /** Whether it runs a program from an older version of this mod. */
    static boolean old(LogicBuild l){
        return !l.code.startsWith(SIGN);
    }

    /** Whether it carries our name but aims nothing: it was switched off, or stands there empty. */
    static boolean idle(LogicBuild l){
        return !aims(l);
    }

    /** The configuration that makes one of our processors let go of its turrets; it stays linked to them. */
    static byte[] nothing(LogicBuild l){
        Seq<LogicLink> links = new Seq<>();
        for(LogicLink k : l.links) links.add(new LogicLink(k.x - l.tileX(), k.y - l.tileY(), k.name, true));
        return LogicBlock.compress(SIGN + "\n", links);
    }

    /** The turrets one of our processors aims at the moment. */
    static Seq<TurretBuild> crew(LogicBuild l){
        Seq<TurretBuild> s = new Seq<>();
        for(LogicLink k : l.links) if(world.build(k.x, k.y) instanceof TurretBuild t && t.team == l.team) s.add(t);
        return s;
    }

    /** One of our processors that has a seat left for this turret: same kind, close enough. */
    static @Nullable LogicBuild seat(Team team, TurretBuild t, Seq<LogicBuild> ours){
        LogicBuild best = null;
        for(LogicBuild l : ours){
            Slice.breathe();
            LogicBlock p = (LogicBlock)l.block;
            if(p.instructionsPerTick < 5 || !t.within(l, p.range + t.block.size * tilesize / 2f - 1f)) continue;
            Seq<TurretBuild> c = crew(l);
            //what was shot down and waits to be put up again keeps its seat
            int away = l.links.count(k -> world.build(k.x, k.y) == null && team.data().plans.indexOf(q -> q.x == k.x && q.y == k.y) >= 0);
            if(c.isEmpty() || c.size + away >= per(p) || c.contains(o -> o.block != t.block) || t.dst(c.first()) > p.range * gap) continue;
            if(best == null || t.dst2(l) < t.dst2(best)) best = l;
        }
        return best;
    }

    /** The configuration of a processor that stands already, for these turrets. */
    static byte[] config(LogicBuild l, Seq<TurretBuild> g){
        return config(l.tileX(), l.tileY(), g, (LogicBlock)l.block);
    }

    /** Buildings that some processor of the team aims, ours or a friend's. */
    public static IntSet linked(Team team){
        return linked(team, AimCode::aims);
    }

    /** What processors that others programmed aim: they go first. */
    static IntSet theirs(Team team){
        return linked(team, b -> !ours(b) && aims(b));
    }

    /** Many programs are linked to turrets only to look how much ammo they have; those that shoot say so. */
    private static boolean aims(Building b){
        return b instanceof LogicBuild l && l.code.contains("control shoot");
    }

    private static IntSet linked(Team team, Boolf<Building> by){
        IntSet s = new IntSet();
        for(Building b : team.data().buildings){
            Slice.breathe();
            if(b instanceof LogicBuild l && by.get(l)) for(LogicLink k : l.links){
                Building o = world.build(k.x, k.y);
                if(o != null) s.add(o.pos());
            }
        }
        return s;
    }

    /** The fastest processor that runs without cooling and can be built here. Null when there is none (Erekir). */
    public static @Nullable LogicBlock processor(Boolf<Block> can){
        LogicBlock best = null;
        for(Block b : content.blocks()) if(usable(b) && can.get(b) && (best == null || ((LogicBlock)b).instructionsPerTick > best.instructionsPerTick)) best = (LogicBlock)b;
        return best;
    }

    /** For a turret that stands alone the slowest one does as well (-8% against -11% losses), at a third of the price. Turrets with a short arm need the fast one: their targets come and go too quickly. */
    static LogicBlock lone(TurretBuild t, LogicBlock proc, Boolf<Block> can){
        LogicBlock best = proc;
        if(t.range() < 100f) return proc;
        for(Block b : content.blocks()) if(usable(b) && can.get(b) && ((LogicBlock)b).instructionsPerTick < best.instructionsPerTick) best = (LogicBlock)b;
        return best;
    }

    private static boolean usable(Block b){
        return b instanceof LogicBlock l && !l.privileged && !l.hasLiquids;
    }

    static int per(LogicBlock p){
        return Mathf.clamp(p.instructionsPerTick * 5 / 8, 1, most);
    }

    /**
     * Plans for processors that take over these turrets.
     * At most a few at a time, the search for a spot takes a moment; ask again for the rest once these stand.
     * @param proc from {@link #processor}
     * @param can whether a kind of processor can be built and paid
     * @param free whether a plan can be placed (the caller knows what is reserved)
     */
    public static Seq<BuildPlan> plan(Team team, Seq<? extends Building> turrets, LogicBlock proc, Boolf<Block> can, Boolf<BuildPlan> free){
        Seq<BuildPlan> out = new Seq<>();
        IntSet taken = linked(team);
        ObjectMap<Block, Seq<TurretBuild>> kinds = new OrderedMap<>();
        for(Building b : turrets) if(b instanceof TurretBuild t && b.isValid() && b.team == team && fits(b.block) && !taken.contains(b.pos())) kinds.get(b.block, Seq::new).add(t);
        for(var e : kinds) for(Seq<TurretBuild> g : groups(e.value, per(proc), proc.range)){
            LogicBlock use = g.size == 1 ? lone(g.first(), proc, can) : proc;
            BuildPlan p = place(team, g, use, free, out);
            //the small one doesn't reach as far
            if(p == null && use != proc) p = place(team, g, proc, free, out);
            if(p != null) out.add(p);
            if(out.size >= batch) return out;
        }
        return out;
    }

    static Seq<Seq<TurretBuild>> groups(Seq<TurretBuild> all, int size, float range){
        Seq<Seq<TurretBuild>> out = new Seq<>();
        Seq<TurretBuild> left = all.copy();
        while(left.any()){
            Slice.breathe();
            //start at an end of the row, so that no single turret is left over in the middle
            float cx = left.sumf(t -> t.x) / left.size, cy = left.sumf(t -> t.y) / left.size;
            TurretBuild first = left.max(t -> t.dst2(cx, cy));
            Seq<TurretBuild> g = Seq.with(first);
            left.remove(first);
            while(g.size < size && left.any()){
                TurretBuild q = left.min(t -> t.dst2(first));
                if(q.dst(first) > range * gap) break;
                left.remove(q);
                g.add(q);
            }
            out.add(g);
        }
        return out;
    }

    /** Next to the group, on the side of the own core, in reach of all its turrets. */
    static @Nullable BuildPlan place(Team team, Seq<TurretBuild> g, LogicBlock proc, Boolf<BuildPlan> free, Seq<BuildPlan> others){
        float cx = g.sumf(t -> t.x) / g.size, cy = g.sumf(t -> t.y) / g.size;
        Building core = nearest(team, cx, cy);
        float ax = cx, ay = cy;
        if(core != null && core.dst(cx, cy) > 1f){
            float back = (g.first().block.size + proc.size) * tilesize / 2f + tilesize;
            ax += (core.x - cx) / core.dst(cx, cy) * back;
            ay += (core.y - cy) / core.dst(cx, cy) * back;
        }
        int far = (int)(proc.range / tilesize) + 2;
        BuildPlan best = spot(g, proc, free, others, ax, ay, Math.min(far, 9));
        if(best == null) best = spot(g, proc, free, others, ax, ay, far);
        if(best != null) best.config = config(best.x, best.y, g, proc);
        return best;
    }

    /** The free spot closest to ax,ay within r tiles that reaches every turret of the group. */
    private static @Nullable BuildPlan spot(Seq<TurretBuild> g, LogicBlock proc, Boolf<BuildPlan> free, Seq<BuildPlan> others, float ax, float ay, int r){
        int mx = (int)(ax / tilesize), my = (int)(ay / tilesize);
        //the closest first, so that the costly question whether it can stand there is asked only a few times
        Seq<float[]> spots = new Seq<>();
        for(int x = mx - r; x <= mx + r; x++) for(int y = my - r; y <= my + r; y++){
            Slice.breathe();
            Tile t = world.tile(x, y);
            if(t == null || t.build != null || t.solid()) continue;
            float wx = x * tilesize + proc.offset, wy = y * tilesize + proc.offset, d = Mathf.dst2(wx, wy, ax, ay);
            if(g.contains(q -> !q.within(wx, wy, proc.range + q.block.size * tilesize / 2f - 1f))) continue;
            spots.add(new float[]{t.drop() != null ? d * 1.5f + 200f : d, x, y}); //ore is worth more than this spot
        }
        spots.sort(q -> q[0]);
        for(float[] q : spots){
            Slice.breathe();
            BuildPlan p = new BuildPlan((int)q[1], (int)q[2], 0, proc);
            if(!others.contains(o -> Math.abs(o.drawx() - p.drawx()) < (o.block.size + proc.size) * tilesize / 2f && Math.abs(o.drawy() - p.drawy()) < (o.block.size + proc.size) * tilesize / 2f) && free.get(p)) return p;
        }
        return null;
    }

    private static Building nearest(Team team, float x, float y){
        return arc.math.geom.Geometry.findClosest(x, y, team.cores());
    }

    /** What the processor at x,y has to be configured with: program and links, in the form schematics use. */
    static byte[] config(int x, int y, Seq<TurretBuild> g, LogicBlock proc){
        String name = LogicBlock.getLinkName(g.first().block);
        Seq<LogicLink> links = new Seq<>();
        for(int i = 0; i < g.size; i++) links.add(new LogicLink(g.get(i).tileX() - x, g.get(i).tileY() - y, name + (i + 1), true));
        return LogicBlock.compress(code((Turret)g.first().block, g.size, volley(g.first()), proc), links);
    }

    /** The first turret a plan is linked to, and how many. */
    static @Nullable Building first(BuildPlan p){
        int[] at = {Integer.MIN_VALUE, 0};
        p.block.pointConfig(p.config, q -> { if(at[0] == Integer.MIN_VALUE){ at[0] = q.x; at[1] = q.y; } });
        return at[0] == Integer.MIN_VALUE ? null : world.build(p.x + at[0], p.y + at[1]);
    }

    static int count(BuildPlan p){
        int[] n = {0};
        p.block.pointConfig(p.config, q -> n[0]++);
        return n[0];
    }

    /** Damage of one salvo with the ammo that is in the turret now, or the weakest it takes when it is empty. */
    static float volley(TurretBuild t){
        Turret b = (Turret)t.block;
        BulletType a = t.peekAmmo();
        if(a == null && b instanceof ItemTurret i) for(BulletType q : i.ammoTypes.values()) if(a == null || hit(q) < hit(a)) a = q;
        return a == null ? 100f : salvo(b, a);
    }

    private static float salvo(Turret b, BulletType a){
        return Math.max(1f, hit(a) * b.shoot.shots);
    }

    private static float hit(BulletType b){
        //flak only hurts when it bursts
        return b instanceof FlakBulletType && b.splashDamage > 0 ? b.splashDamage : b.damage + b.splashDamage;
    }

    static String code(Turret b, int n, float volley, LogicBlock proc){
        return proc.instructionsPerTick >= 5 ? group(b, n, volley) : single(b);
    }

    /**
     * Several turrets. Every round looks whether each target still lives (two instructions each); what is left of the round goes to one turret in turn.
     * Two traps in the game's radar: it scans only every 30 ticks per instruction, so three copies take turns; and it also reports aircraft that are already falling, so every answer is checked for being dead.
     */
    static String group(Turret b, int n, float volley){
        Asm a = new Asm();
        String any = b.targetAir ? "any" : "ground", near = " any distance ", big = " any health ", r = "radar enemy " + any, name = LogicBlock.getLinkName(b);
        a.a(SIGN);
        for(int k = 1; k <= n; k++) a.a("set t" + k + " " + name + k, "set p" + k + " {c" + k + "_0}");
        a.a("set vol " + volley, "set bg {b1}", "top:");
        for(int k = 1; k <= n; k++) a.a("sensor d t" + k + " @dead", "jump r" + k + " notEqual d 0", "s" + k + ":");
        a.a("set @counter bg");
        for(int k = 1; k <= n; k++){
            Slice.breathe();
            String T = name + k, t = "t" + k;
            //in turn: aim again, look whether something is closer
            a.a("b" + k + ":");
            if(k == 1 && n > 1) shells(a, b, name + 1);
            a.a("set bg {b" + (k % n + 1) + "}", "jump i" + k + " equal a" + k + " 0", "control shootp " + T + " " + t + " 1", "i" + k + ":", r + near + T + " 1 u",
                "jump top equal u " + t, "sensor d u @dead", "jump j" + k + " equal d 0", "jump top notEqual a" + k + " 0", "set b null", "jump n" + k + " always");
            //the target died: closest, unless enough others are on it
            a.a("r" + k + ":", "set " + t + " null", "set @counter p" + k);
            for(int q = 0; q < 3; q++) a.a("c" + k + "_" + q + ":", r + near + T + " 1 u", "set p" + k + " {c" + k + "_" + (q + 1) % 3 + "}", "jump q" + k + " always");
            a.a("q" + k + ":", "set b null", "sensor d u @dead", "jump n" + k + " notEqual d 0", "j" + k + ":", "set b u");
            enough(a, k, n);
            a.a("n" + k + ":");
            //else what a neighbour finds closest, then the healthiest around the processor, then the healthiest in range
            String[] more = {n > 1 ? r + near + name + (k % n + 1) + " 1 u" : null, r + big + "@this 1 u", r + big + T + " 1 u"};
            for(int q = 0; q < more.length; q++){
                Slice.breathe();
                if(more[q] == null) continue;
                String no = "e" + k + "_" + q;
                a.a(more[q], "sensor d u @dead", "jump " + no + " notEqual d 0", "select b strictEqual b null u b");
                enough(a, k, n);
                a.a(no + ":");
            }
            a.a("set u b", "jump y" + k + " notEqual b null");
            //nobody left: stop, and after two seconds the turret is its own master again and may shoot at buildings
            a.a("jump s" + k + " equal a" + k + " 0", "set a" + k + " 0", "control shootp " + T + " null 0", "set " + t + " " + T, "jump s" + k + " always");
            a.a("y" + k + ":", "set " + t + " u", "set a" + k + " 1", "control shootp " + T + " u 1", "jump s" + k + " always");
        }
        return a.link();
    }

    /** Another kind of ammunition hits harder or softer: what one salvo does is looked up again whenever it changes. */
    private static void shells(Asm a, Turret b, String name){
        if(!(b instanceof ItemTurret i) || i.ammoTypes.size < 2) return;
        a.a("sensor m " + name + " @currentAmmoType", "jump same equal m was", "jump same equal m null", "set was m");
        for(var e : i.ammoTypes) a.a("jump z" + e.key.id + " notEqual m @" + e.key.name, "set vol " + salvo(b, e.value), "z" + e.key.id + ":");
        a.a("same:");
    }

    /** Goes to y when the others don't already kill u with one salvo each, else falls through. */
    private static void enough(Asm a, int k, int n){
        a.a("sensor h u @health", "sensor s u @shield", "op add h h s", "op div h h vol", "set c 0");
        for(int j = 1; j <= n; j++) if(j != k) a.a("op strictEqual e t" + j + " u", "op add c c e");
        a.a("jump y" + k + " lessThan c h");
    }

    /** One turret on a slow, cheap processor: only the quick change of target. */
    static String single(Turret b){
        Asm a = new Asm();
        String T = LogicBlock.getLinkName(b) + 1, r = "radar enemy " + (b.targetAir ? "any" : "ground"), near = r + " any distance " + T + " 1 ", dead = "sensor d t @dead", go = "control shootp " + T + " t 1";
        String[] more = {b.targetAir ? "radar enemy ground any distance " + T + " 1 t" : null, r + " any health @this 1 t", r + " any health " + T + " 1 t"};
        a.a(SIGN, "set p {c0}", "jump idle always");
        a.a("top:", dead, "jump re notEqual d 0", go, dead, "jump re notEqual d 0", near + "u", "sensor e u @dead", dead, "jump re notEqual d 0", "select t equal e 0 u t", "jump top always", "re:", "set @counter p");
        for(int q = 0; q < 3; q++) a.a("c" + q + ":", near + "t", go, "set p {c" + (q + 1) % 3 + "}", "jump q always");
        a.a("q:", dead, "jump top equal d 0");
        for(String m : more) if(m != null) a.a(m, dead, "jump got equal d 0");
        a.a("control shootp " + T + " null 0", "idle:", near + "t", dead, "jump got equal d 0");
        for(String m : more) if(m != null && !m.contains("@this")) a.a(m, dead, "jump got equal d 0");
        a.a("jump idle always", "got:", go, "jump top always");
        return a.link();
    }

    /** Collects lines; "x:" is a label, {x} its line number. */
    static class Asm{
        final Seq<String> lines = new Seq<>();

        void a(String... l){
            lines.addAll(l);
        }

        String link(){
            ObjectIntMap<String> at = new ObjectIntMap<>();
            int n = 0;
            for(String l : lines) if(l.endsWith(":")) at.put(l.substring(0, l.length() - 1), n); else n++;
            Slice.breathe();
            if(n > mindustry.logic.LExecutor.maxInstructions) throw new IllegalStateException("aim program too long: " + n);
            StringBuilder s = new StringBuilder();
            for(String l : lines){
                Slice.breathe();
                int o = l.indexOf('{');
                if(o >= 0) l = l.substring(0, o) + at.get(l.substring(o + 1, l.length() - 1), -1);
                s.append(l).append('\n');
            }
            return s.toString();
        }
    }
}
