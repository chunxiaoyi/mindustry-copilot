//选址走线
package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * Stays with a set of orders until it stands and runs. Says which pieces have to be ordered again and which settings
 * are wrong, then waits until the belts are full, watches the machines for a while and names the reason for each one
 * that doesn't run. It only looks and answers, orders are up to whoever asks.
 */
public class Check{
    /** Something that is wanted somewhere, for whoever hands out work. */
    static class Need{
        String what;
        int x, y;
        /** 0 can wait, 1 at once */
        float urgency;
        /** who waits for it */
        String waiting;
        /** game tick after which this is out of date */
        float until;

        @Override
        public String toString(){
            return what + " @ " + x + "," + y + " for " + waiting;
        }
    }

    private static class Piece{
        final BuildPlan plan;
        boolean stands, stood, begun;
        /** times it was ordered again, lost, and lost with nobody around who did it */
        int asked, lost, vain;
        float last = -10000f, done;
        /** why it isn't there, null while it is being worked on */
        @Nullable String why;
        @Nullable String gone;
        /** who took it away on purpose, it isn't built again then */
        @Nullable String off;

        Piece(BuildPlan p){
            plan = p;
        }
    }

    private static class Watched{
        final Building b;
        float work, n;
        /** own: only the blueprint's own machines feed it and they do all they can */
        boolean began, own;
        final ObjectIntMap<String> lacks = new ObjectIntMap<>();
        /** what has been in it since it stands, for those that collect a lot before they do anything, and what of that was new last time */
        long seen, known;
        /** the same as work and n, of the second half of the watch */
        float late, ln;

        Watched(Building b){
            this.b = b;
        }

        /** What a unit has to be made of and that never came. */
        long never(){
            return units(b.block) ? Print.bits(parts(b)) & ~seen : 0;
        }

        float share(){
            return n == 0 ? 0 : work / n;
        }

        /** What it waited for most. */
        String kind(){
            String kind = "?";
            int most = 0;
            for(var e : lacks) if(e.value > most && !e.key.equals("?") || most == 0){
                most = e.value;
                kind = e.key;
            }
            return kind;
        }
    }

    static final int building = 0, filling = 1, watching = 2, judged = 3;
    /** seconds of watching, seconds of every further look while it still gets better, and how much of the time a machine has to work */
    static final float watch = 15f, more = 10f, enough = 0.8f;
    /** seconds it may take from the first goods on until all runs, as long as more and more does */
    static final float patience = 300f;

    final String name;
    final Seq<Piece> pieces = new Seq<>();
    private final Seq<BuildPlan> beside = new Seq<>();
    private final float grace;
    private final Seq<Watched> machines = new Seq<>();
    private final ObjectMap<String, float[]> tried = new ObjectMap<>();
    int phase = building;
    boolean good;
    private float start = -1, moved, since, until, filled, wet, hit = -100000f, ended, before;
    private int looks;
    /** share of the full output that was planned, there is nothing to wait for once that is reached */
    float expect = 1f;
    private int standing;
    private String report = "";
    private final Seq<Need> needs = new Seq<>();
    private Flow flow;
    private Drip drip;

    /** @param grace seconds without any progress after which it judges what is there */
    Check(String name, Seq<BuildPlan> plans, float grace){
        this.name = name;
        this.grace = grace;
        for(BuildPlan p : plans) if(!p.breaking && p.block != null){
            //a later order for the same place counts
            pieces.removeAll(o -> o.plan.x == p.x && o.plan.y == p.y);
            pieces.add(new Piece(p));
        }
        //what a program sets is its business, setting it back would only fight with it
        for(BuildPlan p : plans) if(!p.breaking && p.block instanceof LogicBlock && p.config instanceof byte[] b){
            Wits w = Wits.of(b);
            for(var l : w.links) if(w.sets(l.key)) driven.add(Point2.pack(p.x + l.value.x, p.y + l.value.y));
        }
    }

    /** what processors of the blueprint set to something else all the time */
    private final IntSet driven = new IntSet();

    /** Machines that stand already and are to be judged too, like the turrets a line was laid for. */
    Check also(Seq<BuildPlan> l){
        beside.addAll(l);
        return this;
    }

    boolean built(){
        return standing == pieces.size;
    }

    boolean done(){
        return phase == judged;
    }

    /** Starts over, for when something was repaired after the verdict. */
    void again(){
        phase = building;
        start = -1;
        good = false;
        report = "";
        machines.clear();
        needs.clear();
        for(Piece p : pieces) p.asked = p.vain = 0;
    }

    /** Somebody took this down with his own hands. */
    void off(int x, int y, String who){
        if(phase == judged && built()) return;
        //what never stood there was something else, like a wall that was in the way
        for(Piece p : pieces) if(p.plan.x == x && p.plan.y == y && (p.stood || p.begun)) p.off = "taken away by " + who;
    }

    /**
     * After a verdict with pieces missing: whether what kept them from being built is gone. Then it is on its way again.
     * @param go gets what has to be ordered now
     */
    boolean wakes(Seq<BuildPlan> go){
        if(phase != judged || built() || now() - ended > 60 * 60 * 30) return false;
        boolean free = false;
        for(Piece p : pieces) if(!p.stands){
            look(p, go);
            free |= p.stands || p.why == null;
        }
        if(!free && go.isEmpty()) return false;
        phase = building;
        good = false;
        moved = now();
        machines.clear();
        needs.clear();
        return true;
    }

    /** Whether it goes on by itself once what is in the way is gone. */
    boolean hopes(){
        return phase == judged && pieces.contains(p -> !p.stands && p.off == null && p.asked < 5 && p.vain < 3);
    }

    /** What has gone since the verdict, or an empty string. */
    String since(){
        if(phase != judged) return "";
        int n = pieces.count(p -> p.stands && !there(p.plan));
        return n == 0 ? "" : n + " of its " + pieces.size + " pieces are gone since then, put them back with: rebuild";
    }

    private static float now(){
        return (float)state.tick;
    }

    // ---- what stands ----

    private static boolean queued(BuildPlan p){
        for(BuildPlan q : Pilot.waiting) if(same(q, p)) return true;
        for(BuildPlan q : Pilot.held) if(same(q, p)) return true;
        //the game keeps them until there is a new unit
        if(player.dead() && control != null) for(BuildPlan q : control.input.lastPlans) if(same(q, p)) return true;
        if(!player.dead()) for(BuildPlan q : player.unit().plans) if(same(q, p)) return true;
        return false;
    }

    private static boolean same(BuildPlan a, BuildPlan b){
        return !a.breaking && a.x == b.x && a.y == b.y && a.block == b.block;
    }

    /** Whether one block does the other's job, like a faster belt somebody put there. */
    private static boolean equal(Block is, Block wanted){
        return is == wanted || is.size == wanted.size && (is instanceof Conveyor && wanted instanceof Conveyor || is instanceof Conduit && wanted instanceof Conduit);
    }

    /** a crossing somebody put into one of our belts is his business */
    private static boolean crossing(Block is, Block wanted){
        return is instanceof Junction && wanted instanceof Conveyor || is instanceof LiquidJunction && wanted instanceof Conduit;
    }

    private static boolean there(BuildPlan w){
        Tile t = world.tile(w.x, w.y);
        Building b = t == null ? null : t.build;
        return b != null && b.team == player.team() && b.tile == t && !(b instanceof ConstructBuild) && (equal(b.block, w.block) || crossing(b.block, w.block));
    }

    /** Whether it is there, being built or at least ordered. */
    static boolean known(BuildPlan w){
        return there(w) || world.build(w.x, w.y) instanceof ConstructBuild c && c.team == player.team() && c.current == w.block || queued(w);
    }

    /** An enemy that is about to shoot at whatever is built there. */
    private static @Nullable Unit foe(BuildPlan w){
        return mindustry.entities.Units.closestEnemy(player.team(), w.drawx(), w.drawy(), 240f, u -> u.type.weapons.any());
    }

    /** A unit on the ground keeps walls and machines from being built where it stands. */
    private static @Nullable String under(BuildPlan w){
        Block k = w.block;
        if(!k.solid && !k.solidifes) return null;
        float s = k.size * tilesize, x = w.x * tilesize + k.offset - s / 2f, y = w.y * tilesize + k.offset - s / 2f;
        if(!mindustry.entities.Units.anyEntities(x, y, s, s)) return null;
        Unit[] on = {null};
        mindustry.entities.Units.nearby(null, x - 8f, y - 8f, s + 16f, s + 16f, u -> {
            if(u.isGrounded() && on[0] == null) on[0] = u;
        });
        if(on[0] == null) return "a unit stands there";
        return (on[0].isPlayer() ? on[0].getPlayer().plainName() + "'s " : on[0].team == player.team() ? "your " : "an enemy ") + on[0].type.name + " stands there, move it";
    }

    /** Why an order that is still in the queue doesn't get done. */
    private static @Nullable String idle(BuildPlan w){
        String u = under(w);
        if(u != null) return u;
        if(player.dead()) return "your unit is dead";
        if(!player.unit().canBuild()) return "the " + player.unit().type.name + " you control can't build";
        return player.within(w, player.unit().type.buildRange) ? null : "your unit doesn't come close enough to build it, it is at " + player.tileX() + "," + player.tileY();
    }

    private void look(Piece p, Seq<BuildPlan> again){
        BuildPlan w = p.plan;
        Tile t = world.tile(w.x, w.y);
        Building b = t == null ? null : t.build;
        p.stands = there(w);
        boolean turned = p.stands && w.block.rotate && b.block.rotate && b.rotation != w.rotation;
        if(p.stands && !turned){
            p.stood = true;
            p.begun = false;
            p.why = null;
            p.off = null;
            return;
        }
        p.stands = false;
        if((p.stood || p.begun) && !turned && b == null && p.off == null){
            if(p.stood) p.lost++;
            p.stood = p.begun = false;
            p.gone = lost(w);
            hit = now();
            if(foe(w) == null) p.vain++;
        }
        if(b instanceof ConstructBuild c && c.current == w.block){
            p.begun = true;
            p.off = null;
            p.why = missing(w) != null ? "short of " + missing(w) : null;
            //started, but whoever built it has dropped the order
            if(c.progress != p.done || queued(w)) p.last = Math.max(p.last, now());
            else if(now() - p.last >= 180 && p.asked < 5){
                p.asked++;
                p.last = now();
                again.add(w.copy());
            }
            p.done = c.progress;
            return;
        }
        if(queued(w)){
            p.off = null;
            p.why = missing(w) != null ? "short of " + missing(w) : now() - moved > 600 ? idle(w) : null;
            return;
        }
        p.begun = false;
        if(p.off != null){
            p.why = p.off;
            return;
        }
        String no = Plan.whyNot(w.block, w.x, w.y, w.rotation, null);
        if(no == null) no = under(w);
        if(no == null && now() - hit < 900){
            //what is built now only gets shot again
            Unit u = foe(w);
            if(u != null) no = "under attack by " + u.type.name;
        }
        p.why = p.vain >= 3 ? "gets destroyed again and again (" + p.gone + ")" : no != null ? no : missing(w) != null ? "short of " + missing(w) : p.asked >= 5 ? "ordered " + p.asked + " times, never built" : null;
        if(p.vain >= 3 || no != null || p.asked >= 5 || now() - p.last < 180) return;
        //the first round belongs to whoever gave the orders
        if(p.asked == 0 && !p.stood && p.lost == 0 && phase == building && now() - start < 120) return;
        p.asked++;
        p.last = now();
        again.add(w.copy());
    }

    private static @Nullable String missing(BuildPlan p){
        Building core = player.team().core();
        if(core == null || state.rules.infiniteResources) return null;
        Seq<String> l = new Seq<>();
        for(ItemStack s : p.block.requirements) if(core.items.get(s.item) < Math.min(s.amount * state.rules.buildCostMultiplier, 15)) l.add(s.item.name);
        return l.isEmpty() ? null : l.toString("+");
    }

    private static String lost(BuildPlan p){
        for(int i = Watch.losses.size - 1; i >= 0; i--){
            Watch.Loss l = Watch.losses.get(i);
            if(l.x == p.x && l.y == p.y && now() - l.at < 60 * 60) return l.cause;
        }
        for(int x = p.x - 2; x <= p.x + 2; x++) for(int y = p.y - 2; y <= p.y + 2; y++) if(mindustry.entities.Fires.has(x, y)) return "fire";
        Unit u = mindustry.entities.Units.closestEnemy(player.team(), p.drawx(), p.drawy(), 240f, z -> true);
        return u != null ? u.type.name : "unknown";
    }

    /** @return pieces that have to be ordered (again) */
    Seq<BuildPlan> tick(){
        Seq<BuildPlan> again = new Seq<>();
        if(phase == judged) return again;
        if(start < 0) start = moved = now();
        int n = 0, open = 0;
        for(Piece p : pieces){
            look(p, again);
            if(p.stands) n++;
            else if(p.why == null) open++;
        }
        if(n != standing || again.any()) moved = now();
        standing = n;
        switch(phase){
            case building -> {
                if(built()) fill();
                else if(now() - moved > grace * (open == 0 ? 60f : 180f)){
                    fill();
                    //with most of it missing there is nothing to be learned from watching it
                    int all = pieces.count(p -> counts(p.plan.block));
                    if(all > 0 && machines.size - beside.size < all / 2f){
                        machines.clear();
                        judge();
                    }
                }
            }
            case filling -> {
                sample(false);
                if(now() > until || !machines.contains(w -> !w.began) && now() - since > 180) begin();
            }
            case watching -> {
                if(!built()){
                    //something fell out meanwhile, what is seen now says nothing
                    if(again.any() || pieces.contains(p -> !p.stands && p.why == null) && now() - moved < grace * 180f){
                        phase = building;
                        break;
                    }
                }
                sample(true);
                if(now() - since > (looks == 0 ? watch : more) * 60f && !better()){
                    if(rising()) begin();
                    else judge();
                }
            }
        }
        return again;
    }

    // ---- settings ----

    /** Settings that aren't what was ordered: the building and the value to set. */
    Seq<Object[]> fixes(){
        return fixes(Integer.MAX_VALUE);
    }

    /** @param max how many at once, the others wait for the next time */
    Seq<Object[]> fixes(int max){
        Seq<Object[]> l = new Seq<>();
        for(Piece p : pieces){
            if(!p.stands) continue;
            Building b = world.build(p.plan.x, p.plan.y);
            if(b == null) continue;
            for(Object v : wrong(p.plan, b)){
                float[] t = tried.get(p.plan.x + "," + p.plan.y + ":" + v, () -> new float[]{0, -10000f});
                if(t[0] >= 3 || now() - t[1] < 120) continue;
                if(l.size >= max) return l;
                t[0]++;
                t[1] = now();
                l.add(new Object[]{b, v instanceof String ? null : v});
            }
        }
        return l;
    }

    /** What would have to be set, the word "none" stands for nothing. */
    private Seq<Object> wrong(BuildPlan p, Building b){
        Seq<Object> l = new Seq<>();
        if(b.block != p.block || driven.contains(b.pos())) return l;
        if(b instanceof ItemBridge.ItemBridgeBuild i){
            int want = p.config instanceof Point2 c ? Point2.pack(p.x + c.x, p.y + c.y) : p.config instanceof Integer k ? k : -1;
            if(i.link != want && (want != -1 || world.build(i.link) != null)) l.add(want);
        }else if(b instanceof MassDriver.MassDriverBuild i){
            int want = p.config instanceof Point2 c ? Point2.pack(p.x + c.x, p.y + c.y) : p.config instanceof Integer k ? k : -1;
            if(i.link != want) l.add(want);
        }else if(b.block instanceof PowerNode node){
            if(p.config instanceof Point2[] links) for(Point2 c : links){
                int to = Point2.pack(p.x + c.x, p.y + c.y);
                Building o = world.build(to);
                if(o != null && !b.power.links.contains(o.pos()) && node.linkValid(b, o) && b.power.links.size < node.maxNodes && !(o.block instanceof PowerNode && b.power.graph == o.power.graph)) l.add(o.pos());
            }
        }else if(b instanceof Unloader.UnloaderBuild || b.block instanceof Sorter || b.block instanceof mindustry.world.blocks.sandbox.ItemSource || b.block instanceof mindustry.world.blocks.units.UnitFactory){
            Object is = b.config();
            if(b instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild f && p.config instanceof UnitType u) is = f.currentPlan < 0 ? null : ((mindustry.world.blocks.units.UnitFactory)b.block).plans.get(f.currentPlan).unit;
            if(b.block instanceof mindustry.world.blocks.units.UnitFactory && !(p.config instanceof UnitType)) return l;
            if(is != p.config) l.add(p.config == null ? "none" : p.config);
        }
        return l;
    }

    // ---- running ----

    private static boolean source(Building b){
        return b.block instanceof Drill || b.block instanceof SolidPump;
    }

    /** Things that make something, or that have to hold ammunition. */
    private static boolean counts(Block k){
        return k instanceof GenericCrafter || k instanceof Separator || k instanceof Drill || k instanceof SolidPump || k instanceof ItemTurret
            || k instanceof PowerGenerator && k.consumers.length > 0
            || k instanceof UnitFactory || k instanceof Reconstructor || k instanceof OverdriveProjector && has(k);
    }

    /** Whether it can't do anything without items. */
    private static boolean has(Block k){
        for(Consume c : k.consumers) if(!c.optional && !c.booster && (c instanceof ConsumeItems || c instanceof ConsumeItemFilter)) return true;
        return false;
    }

    /** What a unit has to be made of here right now. */
    private static ItemStack[] parts(Building b){
        if(b instanceof UnitFactory.UnitFactoryBuild f) return f.currentPlan < 0 ? ItemStack.empty : ((UnitFactory)b.block).plans.get(f.currentPlan).requirements;
        for(Consume c : b.block.consumers) if(!c.optional && c instanceof ConsumeItems i) return i.items;
        return ItemStack.empty;
    }

    /** Whether what stands before the open side of a unit block takes the finished unit sooner or later. */
    private static boolean passes(Building b){
        Building f = b.front();
        return f != null && f.team == b.team && f.block.acceptsPayload;
    }

    static boolean units(Block k){
        return k instanceof UnitFactory || k instanceof Reconstructor;
    }

    /**
     * Factories for units and what makes them bigger work in rounds, and collect for minutes before a round begins: one
     * that waits for a unit or for more of what it gets already is no fault. One whose unit can't leave stands still for good.
     */
    private static float unit(Building b){
        if(!b.enabled || b instanceof UnitFactory.UnitFactoryBuild f && f.currentPlan < 0) return 0;
        if(b instanceof PayloadBlock.PayloadBlockBuild<?> p && p.payload != null && !b.shouldConsume()) return passes(b) || Mathf.zero(p.payVector.len(), 0.1f) ? 1 : 0;
        for(Consume c : b.block.consumers){
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeLiquid l && b.liquids.get(l.liquid) < 0.01f) return 0;
            if(c instanceof ConsumePower w && !w.buffered && b.shouldConsume() && b.power.status < 0.5f) return 0;
        }
        return 1;
    }

    private void fill(){
        phase = filling;
        since = filled = now();
        machines.clear();
        IntSet seen = new IntSet();
        Seq<BuildPlan> all = new Seq<>(beside);
        for(Piece p : pieces) all.add(p.plan);
        for(BuildPlan p : all){
            Building b = world.build(p.x, p.y);
            if(b != null && b.team == player.team() && counts(b.block) && seen.add(b.pos())) machines.add(new Watched(b));
        }
        until = now() + Mathf.clamp(way() * 1.3f + 10f, 12f, 200f) * 60f;
        if(machines.isEmpty()) until = now();
    }

    /** Seconds until the first item from the sources has reached the last machine. */
    private float way(){
        Flow f = new Flow(null, null);
        ObjectFloatMap<Flow.Node> at = new ObjectFloatMap<>();
        Seq<Flow.Node> open = new Seq<>();
        for(Flow.Node n : f.nodes) if(n.from.isEmpty() && n.items != 0 || n.block instanceof Unloader){
            at.put(n, 0f);
            open.add(n);
        }
        ObjectMap<Flow.Node, Seq<Flow.Node>> on = new ObjectMap<>();
        for(Flow.Node n : f.nodes) for(Flow.Node s : n.from) on.get(s, () -> new Seq<>(false, 2)).add(n);
        for(Flow.Node n : f.nodes) if(!Flow.carrier(n.block) && !(n.block instanceof Unloader) && on.containsKey(n) && !at.containsKey(n)){
            at.put(n, 3f);
            open.add(n);
        }
        for(int i = 0; i < open.size && i < 400000; i++){
            Flow.Node n = open.get(i);
            Seq<Flow.Node> to = on.get(n);
            if(to == null) continue;
            float t = at.get(n, 0f) + pass(n.block);
            for(Flow.Node o : to) if(t < at.get(o, Float.MAX_VALUE)){
                at.put(o, t);
                open.add(o);
            }
        }
        float most = 0;
        boolean wet = false;
        for(Watched w : machines){
            Flow.Node n = f.at(w.b.tile.x, w.b.tile.y);
            if(n != null) for(Flow.Node s : n.from) most = Math.max(most, at.get(s, 0f) + pass(s.block));
            for(Consume c : w.b.block.consumers) wet |= !c.optional && !c.booster && (c instanceof ConsumeLiquid || c instanceof ConsumeLiquids);
            //shells have to pile up first
            if(w.b.block instanceof ItemTurret) most = Math.max(most, 20f);
        }
        return most + (wet ? 15f : 0f);
    }

    private static float pass(Block b){
        if(b instanceof Conveyor c) return 1f / (c.speed * 60f);
        if(b instanceof BufferedItemBridge i) return i.speed / 60f;
        if(b instanceof Junction j) return j.speed / 60f;
        if(b instanceof MassDriver) return 6f;
        if(b instanceof Router || b instanceof Unloader) return 0.2f;
        return Flow.carrier(b) ? 0.3f : 3f;
    }

    /** The belts are often still filling up at the first look, so as long as it gets better it is too early for a verdict. */
    private boolean better(){
        float sum = 0;
        boolean all = true;
        for(Watched w : machines) if(w.b.isValid()){
            sum += w.share();
            all &= w.share() >= enough;
        }
        if(all || output() >= expect * 0.97f || looks > 0 && sum < before + Math.max(0.15f, before * 0.03f) || looks >= 8) return false;
        before = sum;
        looks++;
        since = now();
        for(Watched w : machines){
            w.work = w.n = w.late = w.ln = 0;
            w.lacks.clear();
        }
        return true;
    }

    private void begin(){
        phase = watching;
        looks = 0;
        since = now();
        for(Watched w : machines){
            w.work = w.n = w.late = w.ln = 0;
            w.known = w.seen;
            w.lacks.clear();
        }
        press.clear();
        wet = tanks();
        if(machines.isEmpty()) judge();
    }

    /** How full the tanks of everything are, and what units are made of, each at most 1. */
    private float tanks(){
        float sum = 0;
        for(Watched w : machines) if(w.b.isValid() && units(w.b.block)) for(ItemStack i : parts(w.b)) sum += Math.min(1f, w.b.items.get(i.item) / (float)Math.max(1, i.amount));
        for(Watched w : machines) if(w.b.isValid() && w.b.liquids != null) for(Consume c : w.b.block.consumers) if(!c.optional && c instanceof ConsumeLiquid l) sum += w.b.liquids.get(l.liquid) / w.b.block.liquidCapacity;
        return sum;
    }

    /**
     * Whether what doesn't run yet is on its way: more ran in the second half of the watch than in the first, a unit got
     * something it had never had, or tanks fill. A long chain or one that feeds itself takes minutes to get going.
     */
    private boolean rising(){
        if(now() - filled > patience * 60f || !machines.contains(w -> w.b.isValid() && (w.share() < enough || w.never() != 0))) return false;
        float more = tanks() - wet;
        for(Watched w : machines){
            if(!w.b.isValid()) continue;
            if(w.never() != 0 && w.seen != w.known) return true;
            if(w.share() < enough && w.n > w.ln && w.ln > 0) more += w.late / w.ln - (w.work - w.late) / (w.n - w.ln);
        }
        return more > 0.1f;
    }

    private void sample(boolean count){
        if(count) queues();
        for(Watched w : machines){
            if(!w.b.isValid()) continue;
            if(units(w.b.block)) for(Item i : content.items()) if(w.b.items.has(i)) w.seen |= Flow.bit(i);
            float e = working(w.b);
            if(e > 0.05f) w.began = true;
            if(!count) continue;
            w.n++;
            w.work += e;
            if(now() - since > watch * 30f){
                w.ln++;
                w.late += e;
            }
            if(e < 0.95f) w.lacks.increment(lack(w.b));
        }
    }

    private static float working(Building b){
        if(b instanceof ItemTurret.ItemTurretBuild t) return Mathf.clamp(Watch.filled(t) / 0.5f);
        if(units(b.block)) return unit(b);
        if(!b.enabled || !b.shouldConsume()) return 0;
        if(b instanceof Drill.DrillBuild d && d.dominantItem == null) return 0;
        //a reactor that warms up is on its way, only one that falls back again isn't
        if(b instanceof ImpactReactor.ImpactReactorBuild r) return r.productionEfficiency > 0.01f || r.warmup > 0.001f && r.efficiency >= 0.9999f && r.power.status >= 0.99f ? 1 : 0;
        if(b instanceof PowerGenerator.GeneratorBuild g) return g.productionEfficiency > 0.01f ? 1 : 0;
        return Mathf.clamp(b.efficiency);
    }

    /** The first thing that keeps a machine from working right now, as kind and name. */
    private static String lack(Building b){
        if(!b.enabled) return "off";
        if(b.block instanceof ItemTurret) return "shells";
        if(b instanceof UnitFactory.UnitFactoryBuild f && f.currentPlan < 0) return "unit";
        if(b instanceof PayloadBlock.PayloadBlockBuild<?> p && p.payload != null && !b.shouldConsume()) return "exit";
        if(b instanceof Drill.DrillBuild d && d.dominantItem == null) return "ore";
        for(Consume c : b.block.consumers){
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeItems i && !units(b.block)){
                for(ItemStack s : i.items) if(b.items.get(s.item) < s.amount) return "item " + s.item.name;
            }else if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode)){
                if(!content.items().contains(i -> f.filter.get(i) && b.items.has(i))) return "fuel";
            }
        }
        for(Consume c : b.block.consumers){
            if(c.optional || c.booster || !(c instanceof ConsumeLiquid || c instanceof ConsumeLiquids)) continue;
            Liquid l = null;
            if(c instanceof ConsumeLiquid o && b.liquids.get(o.liquid) < o.amount * 2f) l = o.liquid;
            else if(c instanceof ConsumeLiquids o) for(LiquidStack s : o.liquids) if(b.liquids.get(s.liquid) < s.amount * 2f) l = s.liquid;
            if(l != null) return "liquid " + l.name;
        }
        if(b.block.consPower != null && !b.block.consPower.buffered && b.power.status < (b.block instanceof ImpactReactor ? 0.99f : 0.95f) && b.shouldConsume()) return "power";
        if(!b.shouldConsume()) return "full";
        return "?";
    }

    // ---- the verdict ----

    /** Pieces of a blueprint among the pieces, and the places where something comes into it from outside, with how full those are: sum and number. */
    private final IntSet own = new IntSet();
    private final ObjectMap<UnlockableContent, Seq<Port.End>> outer = new OrderedMap<>();
    private final ObjectMap<UnlockableContent, float[]> press = new ObjectMap<>();

    /** Tells which of the pieces are a blueprint: what that one can't do by itself is no fault of the building. */
    void drawn(Site.Spot at){
        for(BuildPlan p : at.print.at(at.x, at.y, true)) own.add(Point2.pack(p.x, p.y));
        for(var e : at.print.stock) outer.get(e.key, Seq::new);
        for(Port p : at.print.in) outer.get(p.liquid != null ? p.liquid : p.item, Seq::new).addAll(at.print.move(p, at.x, at.y).ends);
    }

    /** Looks how full the ends of the lines are: a queue there means that the blueprint takes no more. */
    private void queues(){
        for(var o : outer) for(Port.End e : o.value){
            Building b = world.build(e.x, e.y);
            if(b == null || b.team != player.team()) continue;
            float[] f = press.get(o.key, () -> new float[2]);
            f[1]++;
            f[0] += o.key instanceof Liquid l ? b.liquids == null ? 0f : b.liquids.get(l) / b.block.liquidCapacity
                : b instanceof Conveyor.ConveyorBuild c ? c.len / 3f
                : b.items == null ? 0f : b.items.total() / (float)Math.max(1, b.block.itemCapacity);
        }
    }

    /** Whether more of this lies ready than the blueprint takes. */
    private boolean ready(UnlockableContent x){
        float[] f = press.get(x);
        return f != null ? f[0] / f[1] > 0.7f : outer.get(x).isEmpty() && x instanceof Item i && player.team().items().has(i);
    }

    /** The machines that do what they should. */
    private ObjectSet<Watched> fine(){
        ObjectSet<Watched> l = new ObjectSet<>();
        ObjectSet<Block> well = new ObjectSet<>();
        for(Watched w : machines) if(!well.contains(w.b.block) && machines.count(o -> o.b.block == w.b.block) > 2 && machines.sumf(o -> o.b.block == w.b.block ? o.share() - 0.9f : 0f) >= 0) well.add(w.b.block);
        for(Watched w : machines){
            if(!w.b.isValid() || w.never() != 0) continue;
            //the last one of many on a belt gets a little less, that is no fault either
            if(w.share() >= enough || w.share() > 0.4f && well.contains(w.b.block)) l.add(w);
            //more ore or water than the machines behind it can use isn't one
            else if(w.kind().equals("full") && source(w.b) && machines.contains(o -> !source(o.b))){
                Flow.Node n = flow.at(w.b.tile.x, w.b.tile.y);
                if(w.b.block instanceof SolidPump || n != null && content.items().contains(i -> (makes(n) & Flow.bit(i)) != 0 && leaves(n, i))) l.add(w);
            }
        }
        return l;
    }

    /** What runs slower only because the machines and belts of its own blueprint don't bring it more. */
    private ObjectSet<Watched> drawn(ObjectSet<Watched> fine){
        ObjectSet<Watched> l = new ObjectSet<>();
        for(boolean more = true; more; ){
            more = false;
            for(Watched w : machines){
                if(fine.contains(w) || l.contains(w) || w.share() < 0.3f || !w.b.isValid() || !own.contains(w.b.pos())) continue;
                String[] k = w.kind().split(" ");
                UnlockableContent x = k.length < 2 ? null : k[0].equals("item") ? content.item(k[1]) : content.liquid(k[1]);
                if(x == null || outer.containsKey(x) && !ready(x)) continue;
                Seq<Watched> from = machines.select(o -> o != w && own.contains(o.b.pos()) && gives(o.b, x));
                if((from.any() || outer.containsKey(x)) && !from.contains(o -> !fine.contains(o) && !l.contains(o))) more |= l.add(w);
            }
        }
        return l;
    }

    private boolean gives(Building b, UnlockableContent x){
        if(x instanceof Item i) return (makes(flow.at(b.tile.x, b.tile.y)) & Flow.bit(i)) != 0;
        if(b.block instanceof SolidPump p) return p.result == x;
        if(b.block instanceof GenericCrafter g && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) if(s.liquid == x) return true;
        return false;
    }

    private void judge(){
        phase = judged;
        ended = now();
        flow = new Flow(null, null);
        drip = new Drip(new Seq<>());
        needs.clear();
        StringBuilder s = new StringBuilder();
        Seq<Piece> open = pieces.select(p -> !p.stands);
        int run = 0;
        ObjectMap<String, Seq<Watched>> why = new OrderedMap<>();
        ObjectSet<Watched> fine = fine(), slow = open.isEmpty() ? drawn(fine) : new ObjectSet<>();
        for(Watched w : machines){
            if(fine.contains(w) || slow.contains(w)){
                run++;
                continue;
            }
            if(w.b.isValid() && w.never() != 0 && w.b.enabled){
                Item i = content.items().find(x -> (w.never() & Flow.bit(x)) != 0);
                why.get(items(w, Flow.bit(i), i.name), Seq::new).add(w);
                continue;
            }
            String text = w.b.isValid() ? cause(w, w.kind()) : "it is gone";
            why.get(text, Seq::new).add(w);
        }
        //what still runs, but only until its belt is full
        ObjectMap<String, Seq<Watched>> soon = new OrderedMap<>();
        for(Watched w : machines) if(w.b.isValid() && w.share() >= enough && makes(flow.at(w.b.tile.x, w.b.tile.y)) != 0){
            String t = way(w.b, false);
            if(t != null) soon.get(t, Seq::new).add(w);
        }
        good = open.isEmpty() && soon.isEmpty() && run >= machines.size / 2f && run + machines.count(w -> w.own) == machines.size;
        if(machines.isEmpty()) s.append(open.isEmpty() ? "" : "⚠ ").append(name).append(open.isEmpty() ? ": all " + pieces.size + " pieces stand" : ": " + (pieces.size - open.size) + " of " + pieces.size + " pieces stand");
        else s.append(good ? "✓ " : "⚠ ").append(name).append(": ").append(run == machines.size ? "all " + run + " run" : run + " of " + machines.size + " run");
        if(good && machines.any()){
            float sum = 0;
            for(Watched w : machines) sum += w.share();
            s.append(", ").append((int)(sum / machines.size * 100)).append("% of the time");
        }
        s.append('\n');
        ObjectMap<String, Seq<Piece>> miss = new OrderedMap<>();
        for(Piece p : open){
            String no = p.why == null ? "still not built" : p.why;
            miss.get(open.size > 1 ? no.replaceAll(" at \\d+,\\d+$", "") : no, Seq::new).add(p);
            need(p.why != null && p.why.startsWith("short of ") ? p.why.substring(9) : p.plan.block.name, p.plan.x, p.plan.y, 0.6f);
        }
        for(var e : miss) s.append("   missing ").append(some(e.value.map(p -> p.plan.block.name + "@" + p.plan.x + "," + p.plan.y), 5)).append(": ").append(e.key).append('\n');
        Seq<Piece> back = pieces.select(p -> p.lost > 0 && p.stands);
        if(back.size > 4) s.append("   ").append(back.size).append(" pieces were lost (").append(back.map(p -> p.gone).asSet().toSeq().toString(", ")).append(") and built again\n");
        else for(Piece p : back) s.append("   ").append(p.plan.block.name).append('@').append(p.plan.x).append(',').append(p.plan.y).append(" was lost ").append(p.lost).append("× (").append(p.gone).append(") and built again\n");
        for(var e : why){
            ObjectIntMap<String> kinds = new ObjectIntMap<>();
            float sum = 0;
            for(Watched w : e.value){
                kinds.increment(w.b.block.name);
                sum += w.share();
            }
            sum /= e.value.size;
            s.append("   ").append(Ctl.counts(kinds)).append(" @ ").append(some(e.value.map(w -> w.b.tile.x + "," + w.b.tile.y), 4))
                .append(e.value.first().b.block instanceof ItemTurret ? "" : sum < 0.02f ? " don't run" : " run " + (int)(sum * 100) + "% of the time").append(": ").append(e.key).append('\n');
        }
        if(slow.size > 0){
            ObjectMap<Block, Seq<Watched>> of = new OrderedMap<>();
            for(Watched w : machines) if(slow.contains(w)) of.get(w.b.block, Seq::new).add(w);
            s.append("   drawn that way: ");
            for(var e : of) s.append(e.key.name).append(e.value.size > 1 ? "×" + e.value.size : "").append(" at ").append(Math.round(e.value.sumf(Watched::share) / e.value.size * 100)).append("%, ");
            s.append("the blueprint itself brings them no more\n");
        }
        for(var e : soon) s.append("   ").append(e.value.first().b.block.name).append('×').append(e.value.size).append(" @ ").append(some(e.value.map(w -> w.b.tile.x + "," + w.b.tile.y), 4)).append(" still run, but not for long: ").append(e.key).append('\n');
        for(Piece p : pieces) if(p.stands && world.build(p.plan.x, p.plan.y) != null && wrong(p.plan, world.build(p.plan.x, p.plan.y)).any()){
            String l = "   " + p.plan.block.name + "@" + p.plan.x + "," + p.plan.y + " isn't set as ordered\n";
            if(s.indexOf(l) < 0) s.append(l);
        }
        report = s.toString().trim();
        flow = null;
        drip = null;
    }

    private static String some(Seq<String> l, int max){
        Seq<String> k = l.copy();
        k.truncate(max);
        return k.toString(" ") + (l.size > max ? " … (" + l.size + ")" : "");
    }

    private void need(String what, int x, int y, float urgency){
        if(needs.contains(n -> n.what.equals(what) && Math.abs(n.x - x) + Math.abs(n.y - y) < 12)) return;
        Need n = new Need();
        n.what = what;
        n.x = x;
        n.y = y;
        n.urgency = urgency;
        n.waiting = name;
        n.until = now() + 60 * 120;
        needs.add(n);
    }

    private String cause(Watched w, String kind){
        Building b = w.b;
        if(kind.equals("off")) return "switched off" + by(b);
        if(kind.equals("unit")) return "no unit is chosen in it";
        if(kind.equals("exit")) return "its finished unit can't get out, the place in front of it has to be free";
        if(kind.equals("ore")) return "no ore under it";
        if(kind.equals("power")) return power(b);
        if(kind.equals("full")) return full(b);
        if(kind.equals("fuel") || kind.equals("shells")){
            long any = Flow.wants(flow.at(b.tile.x, b.tile.y));
            return items(w, any, kind.equals("fuel") ? "fuel" : "shells (" + Flow.names(any).replace('+', '/') + ")");
        }
        if(kind.startsWith("item ")){
            Item i = content.item(kind.substring(5));
            return items(w, Flow.bit(i), i.name);
        }
        if(kind.startsWith("liquid ")) return liquid(w, content.liquid(kind.substring(7)));
        return "no reason found";
    }

    /** Who switched something off, and what that program waits for. */
    private static String by(Building b){
        if(!(b.lastDisabler instanceof LogicBlock.LogicBuild l) || !l.isValid()) return "";
        Wits w = Wits.of(l);
        return " by " + at(l) + (w.units.any() ? ", whose program looks for a " + w.units.toString(", ", u -> u.name) + " of yours" : ", ask its program why");
    }

    private static String at(Building b){
        return b.block.name + "@" + b.tile.x + "," + b.tile.y;
    }

    // ---- power ----

    private String power(Building b){
        PowerGraph g = b.power.graph;
        float once = Volt.start(b.block);
        if(once > 0 && g.producers.any()){
            need("power", b.tile.x, b.tile.y, 0.8f);
            return "not enough power to start it: that takes about " + Math.round(once / 1000f) + "k stored units with nothing left out, its grid holds " + Budget.amount(g.getBatteryStored());
        }
        Seq<String> cut = new Seq<>();
        for(Piece p : pieces) if(p.plan.block instanceof PowerNode){
            Building n = world.build(p.plan.x, p.plan.y);
            if(!p.stands) cut.add(p.plan.block.name + "@" + p.plan.x + "," + p.plan.y + " is missing");
            else if(n != null && wrong(p.plan, n).any()) cut.add(at(n) + " isn't linked as ordered");
        }
        need("power", b.tile.x, b.tile.y, 0.8f);
        if(g.producers.isEmpty() && g.batteries.isEmpty()){
            Building near = null;
            float best = Float.MAX_VALUE;
            for(Building o : player.team().data().buildings) if(o.power != null && o.power.graph != g && o.power.graph.producers.any() && o.dst2(b) < best){
                best = o.dst2(b);
                near = o;
            }
            return "no power, it isn't connected to any generator" + (cut.any() ? ": " + cut.first() : near == null ? ", there is none" : ", the nearest thing with power is " + at(near));
        }
        float made = 0, used = 0;
        for(Building p : g.producers) made += p.getPowerProduction() * 60f * p.timeScale();
        for(Building c : g.consumers) if(c.block.consPower != null && !c.block.consPower.buffered && c.shouldConsume()) used += c.block.consPower.usage * 60f * c.timeScale();
        return "only " + (int)(b.power.status * 100) + "% power, its grid makes " + Budget.amount(made) + "/s and needs " + Budget.amount(used) + "/s" + (cut.any() ? "; " + cut.first() : "");
    }

    // ---- items, against the stream ----

    /** Everything that is built to hand items to this one, whether it does right now or not. */
    private Seq<Flow.Node> feeders(Flow.Node n, long bits){
        Seq<Flow.Node> l = new Seq<>(4);
        if(n.incoming != null) for(Flow.Node i : n.incoming) l.addUnique(i);
        if(n.block instanceof Unloader) return l;
        for(Flow.Node o : flow.near(n)){
            Block k = o.block;
            boolean gives;
            if(k instanceof Conveyor || k instanceof Duct) gives = flow.next(o, o.rot) == n;
            else if(k instanceof StackConveyor){
                //the last piece of a plastanium line gives to all sides
                Flow.Node f = flow.next(o, o.rot);
                gives = f == n || (f == null || !(f.block instanceof StackConveyor)) && Flow.dir(o, n) != (o.rot + 2) % 4;
            }            else if(k instanceof ItemBridge) gives = k.hasItems && o.link < 0 && flow.spills(o, n);
            else if(k instanceof MassDriver) gives = o.link < 0 || o.incoming != null;
            else if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate) gives = !(n.block instanceof Conveyor && Flow.dir(o, n) == (n.rot + 2) % 4);
            else if(k instanceof Junction){
                Flow.Node back = flow.next(o, Flow.dir(n, o));
                gives = back != null && back != n;
            }else if(k instanceof Unloader) gives = true;
            else gives = (makes(o) & bits) != 0;
            if(gives && flow.accepts(o, n, -1L) != 0) l.addUnique(o);
        }
        return l;
    }

    private static long makes(@Nullable Flow.Node n){
        if(n == null) return 0;
        if(n.build instanceof Drill.DrillBuild d) return d.dominantItem == null ? 0 : Flow.bit(d.dominantItem);
        long m = 0;
        if(n.block instanceof GenericCrafter g && g.outputItems != null) for(ItemStack s : g.outputItems) m |= Flow.bit(s.item);
        if(n.block instanceof Separator s) for(ItemStack r : s.results) m |= Flow.bit(r.item);
        return m;
    }

    /** An item at the head of this carrier that what comes next will never take. */
    private @Nullable String jam(Flow.Node n){
        if(n.build instanceof Conveyor.ConveyorBuild c){
            if(c.len == 0 || c.ys[c.len - 1] < 0.9f) return null;
            Item head = c.ids[c.len - 1];
            Flow.Node f = flow.next(n, n.rot);
            if(f == null || head == null || flow.accepts(n, f, -1L) == 0 || flow.through(n, f, Flow.bit(head), 0) != 0) return null;
            return head.name + " blocks " + n + ", " + f + " only takes " + Flow.names(Flow.wants(f));
        }
        if(n.build != null && (n.block instanceof Router || n.block instanceof ItemBridge && n.link < 0) && n.build.items != null && n.build.items.any()){
            Item head = n.build.items.first();
            for(Flow.Node o : flow.near(n)) if((!(n.block instanceof ItemBridge) || flow.spills(n, o)) && flow.accepts(n, o, Flow.bit(head)) != 0) return null;
            return head.name + " blocks " + n + ", nothing beside it takes that";
        }
        return null;
    }

    private String items(Watched w, long bits, String what){
        Building m = w.b;
        Flow.Node first = flow.at(m.tile.x, m.tile.y);
        needItem(bits, what, m);
        Seq<Flow.Node> open = Seq.with(first);
        ObjectSet<Flow.Node> seen = ObjectSet.with(first);
        ObjectMap<Flow.Node, Flow.Node> to = new ObjectMap<>();
        Seq<String> cut = new Seq<>(), dry = new Seq<>(), other = new Seq<>();
        Seq<Flow.Node> live = new Seq<>();
        String jammed = null;
        int belts = 0;
        for(int k = 0; k < open.size && k < 3000; k++){
            Flow.Node n = open.get(k);
            if(n != first && Flow.carrier(n.block)){
                belts++;
                if(jammed == null) jammed = jam(n);
            }
            if(n.block instanceof Unloader){
                Item only = Flow.unloads(n);
                if(n.build != null && !n.build.enabled && (Flow.hands(n) & bits) != 0){
                    dry.add(n + " is switched off" + by(n.build));
                    continue;
                }
                if((n.set & bits) != 0) only = null;
                if(only != null && (bits & Flow.bit(only)) == 0){
                    other.add(n + " hands out " + only.name);
                    continue;
                }
                final Item give = only;
                Flow.Node store = flow.near(n).find(o -> o.block instanceof StorageBlock);
                if(store == null) store = flow.near(n).find(o -> o.build != null && o.build.items != null && content.items().contains(i -> (bits & Flow.bit(i)) != 0 && o.build.items.has(i)));
                if(store == null) cut.add(n + " touches no store");
                else{
                    Flow.Node s = store;
                    boolean has = s.build != null && s.build.items != null && content.items().contains(i -> (bits & Flow.bit(i)) != 0 && (give == null || give == i) && s.build.items.get(i) > 0);
                    if(has) live.add(n);
                    else dry.add((s.build instanceof CoreBuild || s.build instanceof StorageBlock.StorageBuild b && b.linkedCore != null ? "the core" : s.toString()) + " has no " + what + " left");
                }
                continue;
            }
            if(n != first && !Flow.carrier(n.block)){
                //a drill or factory that makes it: does it?
                String stops = n.build == null ? "unfinished" : View.why(n.build);
                if(stops == null) live.add(n);
                else dry.add(n + ", which makes it, " + (stops.startsWith("needs") ? stops : "stands still: " + stops));
                continue;
            }
            Seq<Flow.Node> from = feeders(n, bits);
            //the end of a bridge or a router of another line beside it, whose goods go on elsewhere
            if(n == first) from.removeAll(o -> Flow.carrier(o.block) && !(o.block instanceof Conveyor || o.block instanceof Duct) && o.items != 0 && (o.items & bits) == 0
                && flow.near(o).contains(q -> q != n && flow.accepts(o, q, o.items) != 0 && (!(o.block instanceof ItemBridge) || flow.spills(o, q))));
            if(from.isEmpty() && n != first) cut.add(gap(n.x, n.y, n.toString()));
            for(Flow.Node o : from) if(seen.add(o)){
                to.put(o, n);
                open.add(o);
            }
        }
        if(jammed != null) return "no " + what + ": " + jammed + entry(jammed);
        if(live.any()){
            Flow.Node src = live.first();
            if(w.share() < 0.05f && cut.any()) return "no " + what + ": " + cut.first();
            if(w.share() < 0.05f && !(m.block instanceof ItemTurret) && !machines.contains(o -> o != w && o.share() >= 0.05f && o.b.block == m.block)){
                //the way looks whole, so find where the stuff stops
                Flow.Node last = null;
                for(Flow.Node n = src; n != null && n != first; n = to.get(n)) if(Flow.carrier(n.block) && n.build != null && (Flow.present(n.build) & bits) != 0) last = n;
                return "no " + what + ": " + (last == null ? "nothing comes out of " + src : "it only gets as far as " + last);
            }
            //enough machines on one source share what it brings
            float use = 0, got = 0, cap = Float.MAX_VALUE;
            for(Flow.Node n = src; n != null && n != first; n = to.get(n)) if(n.block instanceof Conveyor c) cap = Math.min(cap, c.displayedSpeed);
            if(!(m.block instanceof ItemTurret) && Long.bitCount(bits) == 1) for(Watched o : machines) for(Item i : content.items()) if((bits & Flow.bit(i)) != 0){
                float e = Print.eats(o.b.block, i) * o.b.timeScale();
                use += e;
                got += e * o.share();
            }
            //nothing that was laid is at fault when its own machines do all they can
            w.own = dry.isEmpty() && cut.isEmpty() && !live.contains(n -> n.block instanceof Unloader || !machines.contains(o -> o.b == n.build && o.share() >= 0.9f && pieces.contains(p -> p.plan.x == o.b.tile.x && p.plan.y == o.b.tile.y)));
            if(w.own && use > 0) return "too little " + what + ": the blueprint's own " + live.first().block.name + (live.size > 1 ? "×" + live.size : "") + " work all the time and make about " + Budget.amount(got) + "/s, it needs " + Budget.amount(use) + "/s";
            if(use > 0) return "too little " + what + ": about " + Budget.amount(got) + "/s arrives, all of them together use " + Budget.amount(use) + "/s" + (cap < use ? ", one belt carries " + Budget.amount(cap) + "/s" : "");
            return "too little " + what + " comes from " + src;
        }
        if(dry.any()) return "no " + what + ": " + dry.first();
        if(other.any()) return "no " + what + ": " + other.first();
        if(cut.any()) return "no " + what + ": " + cut.first();
        String last = before(m);
        if(last != null) return "no " + what + ": " + last;
        return "nothing brings " + what + " to it" + (belts > 0 ? "" : ", no belt leads there");
    }

    private void needItem(long bits, String what, Building m){
        need(Long.bitCount(bits) == 1 ? Flow.names(bits) : what, m.tile.x, m.tile.y, 0.7f);
    }

    /** Who let the foreign item in, when that still stands. */
    private String entry(String jam){
        Item i = content.item(jam.substring(0, jam.indexOf(' ')));
        String at = jam.replaceAll("^.*?@(\\d+,\\d+).*$", "$1");
        String[] xy = at.split(",");
        Flow.Node n = flow.at(Integer.parseInt(xy[0]), Integer.parseInt(xy[1]));
        if(i == null || n == null) return "";
        ObjectSet<Flow.Node> seen = new ObjectSet<>();
        Seq<Flow.Node> open = Seq.with(n);
        for(int k = 0; k < open.size && k < 2000; k++){
            Flow.Node c = open.get(k);
            if(!seen.add(c)) continue;
            for(Flow.Node o : feeders(c, Flow.bit(i))){
                if(Flow.carrier(o.block)) open.add(o);
                else if(o.block instanceof Unloader ? Flow.unloads(o) == i || Flow.unloads(o) == null && (o.items & Flow.bit(i)) != 0 : (makes(o) & Flow.bit(i)) != 0) return "; it comes from " + o;
            }
        }
        return "; nothing brings it in any more, clearing that tile is enough";
    }

    /** Why nothing leads into a piece of ours: the piece before it is missing or points elsewhere. */
    private String gap(int x, int y, String n){
        String s = before(x, y);
        return s != null ? s : "the line is cut, nothing leads into " + n;
    }

    /** The same for a machine, any of its tiles. */
    private @Nullable String before(Building b){
        for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
            String s = before(x, y);
            if(s != null) return s;
        }
        return null;
    }

    private @Nullable String before(int x, int y){
        for(Piece p : pieces){
            BuildPlan q = p.plan;
            int o = (q.block.size - 1) / 2;
            boolean leads = q.config instanceof Point2 c && !(q.block instanceof PowerNode) ? q.x + c.x == x && q.y + c.y == y
                : q.block.rotate ? q.x + Geometry.d4x(q.rotation) == x && q.y + Geometry.d4y(q.rotation) == y
                : (q.block instanceof Unloader || q.block instanceof Router || q.block instanceof OverflowGate || q.block instanceof LiquidRouter || q.block instanceof Pump || (q.block instanceof ItemBridge && q.config == null))
                    && Math.max(q.x - o - x, x - (q.x + q.block.size / 2)) + Math.max(q.y - o - y, y - (q.y + q.block.size / 2)) == 1 && (x < q.x - o || x > q.x + q.block.size / 2) != (y < q.y - o || y > q.y + q.block.size / 2);
            if(!leads) continue;
            if(!p.stands) return "the line is cut, " + q.block.name + "@" + q.x + "," + q.y + " is missing" + (p.why == null ? "" : " (" + p.why + ")");
            Building b = world.build(q.x, q.y);
            if(b != null && wrong(q, b).any()) return at(b) + " doesn't lead to " + x + "," + y + " as ordered";
        }
        return null;
    }

    // ---- liquids, against the stream ----

    private Seq<Drip.Pipe> wells(Drip.Pipe n, long bit){
        Seq<Drip.Pipe> l = new Seq<>(4);
        for(Drip.Pipe o : drip.pipes) if(o.link >= 0 && o.link == Point2.pack(n.x, n.y)) l.addUnique(o);
        Drip.edges(n, (x, y, d) -> {
            Drip.Pipe o = drip.at(x + Geometry.d4x(d), y + Geometry.d4y(d));
            if(o == null || o == n) return;
            int into = (d + 2) % 4;
            Block k = o.block;
            boolean gives;
            if(k instanceof Conduit) gives = o.rot == into;
            else if(k instanceof ItemBridge) gives = o.link < 0 && (o.back & 1 << into) == 0;
            else if(k instanceof LiquidRouter || k instanceof LiquidJunction) gives = true;
            else gives = (Drip.makes(o) & bit) != 0;
            if(gives && drip.accepts(x + Geometry.d4x(d), y + Geometry.d4y(d), into, k, n, -1L) != 0) l.addUnique(o);
        });
        return l;
    }

    private String liquid(Watched w, Liquid l){
        Building m = w.b;
        long bit = Grid.bit(l);
        need(l.name, m.tile.x, m.tile.y, 0.7f);
        Drip.Pipe first = drip.at(m.tile.x, m.tile.y);
        Seq<Drip.Pipe> open = Seq.with(first), live = new Seq<>();
        ObjectSet<Drip.Pipe> seen = ObjectSet.with(first);
        Seq<String> cut = new Seq<>(), dry = new Seq<>();
        String wrong = null;
        for(int k = 0; k < open.size && k < 3000; k++){
            Drip.Pipe n = open.get(k);
            if(n != first && Drip.carrier(n.block)){
                if(wrong == null && n.build != null && n.build.liquids != null && n.build.liquids.current() != l && n.build.liquids.currentAmount() > 1f) wrong = n + " holds " + n.build.liquids.current().name;
            }else if(n != first){
                String stops = n.build == null ? "unfinished" : n.build.efficiency <= 0.01f ? Strings.stripColors(View.why(n.build) == null ? "it doesn't work" : View.why(n.build)) : null;
                if(stops == null) live.add(n);
                else dry.add(n + " stands still" + (stops.isEmpty() ? "" : ", it " + stops));
                continue;
            }
            Seq<Drip.Pipe> from = wells(n, bit);
            if(from.isEmpty() && n != first) cut.add(gap(n.x, n.y, n.toString()).replace("line", "pipe"));
            for(Drip.Pipe o : from) if(seen.add(o)) open.add(o);
        }
        if(wrong != null) return "no " + l.name + ": " + wrong;
        if(live.any()){
            Piece hole = pieces.find(p -> !p.stands && Drip.carrier(p.plan.block));
            if(hole != null) cut.add(hole.plan.block.name + "@" + hole.plan.x + "," + hole.plan.y + " is missing");
            if(w.share() < 0.05f && cut.any()) return "no " + l.name + ": " + cut.first();
            float made = 0, use = 0;
            for(Drip.Pipe p : live) made += pours(p.build, l) * p.build.timeScale();
            for(Watched o : machines) use += Math.max(0f, Print.drinks(o.b.block, l)) * o.b.timeScale();
            if(made < use * 0.95f) return "too little " + l.name + ": " + Budget.amount(made) + "/s is made, they use " + Budget.amount(use) + "/s";
            return "too little " + l.name + " arrives through the pipe, although " + Budget.amount(made) + "/s is made" + (cut.any() ? "; " + cut.first() : "");
        }
        if(dry.any()) return "no " + l.name + ": " + dry.first();
        if(cut.any()) return "no " + l.name + ": " + cut.first();
        String last = before(m);
        return last != null ? "no " + l.name + ": " + last.replace("the line", "the pipe") : "no " + l.name + ", no pipe leads there";
    }

    /** per second right now */
    private static float pours(Building b, Liquid l){
        if(b.block instanceof mindustry.world.blocks.sandbox.LiquidSource) return 6000f;
        if(b.block instanceof SolidPump s) return s.pumpAmount * 60f * b.efficiency;
        if(b.block instanceof Pump p && b instanceof Pump.PumpBuild a) return p.pumpAmount * a.amount * 60f * b.efficiency;
        if(b.block instanceof GenericCrafter g && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) if(s.liquid == l) return s.amount * 60f * b.efficiency;
        if(b.block instanceof ConsumeGenerator g && g.outputLiquid != null && g.outputLiquid.liquid == l) return g.outputLiquid.amount * 60f * b.efficiency;
        return 0;
    }

    // ---- products, with the stream ----

    private String full(Building b){
        return way(b, true);
    }

    /** Whether any of the ways out of this machine ends at something that takes the item. Dead ends just fill up. */
    private boolean leaves(Flow.Node n, Item item){
        long bit = Flow.bit(item);
        Seq<Flow.Node[]> open = new Seq<>();
        ObjectSet<String> seen = new ObjectSet<>();
        for(Flow.Node o : flow.near(n)) if(o.block instanceof Unloader || flow.accepts(n, o, bit) != 0) open.add(new Flow.Node[]{n, o});
        while(open.any()){
            Flow.Node[] e = open.pop();
            Flow.Node from = e[0], c = e[1];
            if(!Flow.carrier(c.block)){
                if(c.block instanceof Unloader || c.build == null || c.build.items == null || !(c.block instanceof StorageBlock) || c.build.items.get(item) < c.build.getMaximumAccepted(item)) return true;
                continue;
            }
            if(!seen.add(c.x + "," + c.y + (c.block instanceof Junction ? "/" + Flow.dir(from, c) : "")) || jam(c) != null) continue;
            if(c.block instanceof Conveyor || c.block instanceof Duct){
                Flow.Node t = flow.next(c, c.rot);
                if(t != null && flow.accepts(c, t, bit) != 0) open.add(new Flow.Node[]{c, t});
            }else if(c.link >= 0){
                Flow.Node t = flow.at(Point2.x(c.link), Point2.y(c.link));
                if(t != null) open.add(new Flow.Node[]{c, t});
            }else if(c.block instanceof Junction){
                int d = Flow.dir(from, c);
                Flow.Node t = d < 0 ? null : flow.next(c, d);
                if(t != null && flow.accepts(c, t, bit) != 0) open.add(new Flow.Node[]{c, t});
            }else for(Flow.Node t : flow.near(c)) if(t != from && flow.spills(c, t) && flow.accepts(c, t, bit) != 0) open.add(new Flow.Node[]{c, t});
        }
        return false;
    }

    /**
     * Follows what a machine makes to where it goes.
     * @param full whether it is known to be stuck  @return what is in its way, null when it gets somewhere
     */
    private @Nullable String way(Building b, boolean full){
        Flow.Node n = flow.at(b.tile.x, b.tile.y);
        long out = makes(n);
        if(b instanceof GenericCrafter.GenericCrafterBuild && ((GenericCrafter)b.block).outputLiquids != null && ((GenericCrafter)b.block).outputItems == null) return "its liquid has nowhere to go";
        Item item = null;
        for(Item i : content.items()) if((out & Flow.bit(i)) != 0 && (item == null || b.items.get(i) > b.items.get(item))) item = i;
        if(item == null) return "full, nothing takes what it makes";
        long bit = Flow.bit(item);
        if(!full && leaves(n, item)) return null;
        Flow.Node c = flow.near(n).find(o -> flow.accepts(n, o, bit) != 0 && Flow.carrier(o.block));
        if(c == null){
            if(!full && flow.near(n).contains(o -> o.block instanceof Unloader)) return null;
            Flow.Node u = flow.near(n).find(o -> flow.accepts(n, o, bit) != 0);
            if(u != null && !full) return null;
            if(u != null) return "its " + item.name + " can't leave, " + u + " is full";
            return "its " + item.name + " can't leave, nothing beside it takes that" + leaving(n);
        }
        ObjectSet<Flow.Node> seen = new ObjectSet<>();
        Flow.Node from = n;
        while(c != null && seen.add(c)){
            Flow.Node at = c;
            if(c.link < 0 && (c.block instanceof ItemBridge || c.block instanceof MassDriver)){
                Piece on = pieces.find(p -> p.plan.x == at.x && p.plan.y == at.y && p.plan.config instanceof Point2);
                if(on != null){
                    Point2 to = (Point2)on.plan.config;
                    Piece end = pieces.find(p -> !p.stands && p.plan.x == at.x + to.x && p.plan.y == at.y + to.y);
                    if(end != null) return "its " + item.name + " can't leave, the belt ends at " + c.x + "," + c.y + ", " + end.plan.block.name + "@" + end.plan.x + "," + end.plan.y + " is missing" + (end.why == null ? "" : " (" + end.why + ")");
                }
            }
            if(c.build != null && pieces.contains(p -> p.stands && p.plan.x == at.x && p.plan.y == at.y && wrong(p.plan, at.build).any())) return "its " + item.name + " can't leave, " + c + " doesn't lead on as ordered";
            String j = jam(c);
            if(j != null && j.startsWith(item.name + " ")){
                //its own goods pile up at the end: what should come next isn't there
                Piece next = pieces.find(p -> !p.stands && Plan.lo(p.plan.block, p.plan.x) <= at.x + 1 && Plan.hi(p.plan.block, p.plan.x) >= at.x - 1 && Plan.lo(p.plan.block, p.plan.y) <= at.y + 1 && Plan.hi(p.plan.block, p.plan.y) >= at.y - 1);
                if(next != null) return "its " + item.name + " can't leave, the belt ends at " + c.x + "," + c.y + ", " + next.plan.block.name + "@" + next.plan.x + "," + next.plan.y + " is missing" + (next.why == null ? "" : " (" + next.why + ")");
            }
            if(j != null) return "its " + item.name + " can't leave: " + j + entry(j);
            Flow.Node next;
            if(c.block instanceof Conveyor || c.block instanceof Duct) next = flow.next(c, c.rot);
            else if(c.link >= 0) next = flow.at(Point2.x(c.link), Point2.y(c.link));
            else if(c.block instanceof Junction){
                int d = Flow.dir(from, c);
                next = d < 0 ? null : flow.next(c, d);
            }else{
                Flow.Node here = c, came = from;
                next = flow.near(c).find(o -> o != came && !seen.contains(o) && flow.spills(here, o) && flow.accepts(here, o, bit) != 0);
            }
            if(next == null) return "its " + item.name + " can't leave, the belt ends at " + c.x + "," + c.y + after(c);
            if(flow.accepts(c, next, bit) == 0) return "its " + item.name + " can't leave, " + next + " at the end of the belt doesn't take it";
            if(!Flow.carrier(next.block)){
                boolean brim = next.build != null && next.build.items != null && next.build.items.get(item) >= next.build.getMaximumAccepted(item);
                if(!full && !(brim && next.block instanceof StorageBlock)) return null;
                return "its " + item.name + " can't leave fast enough, " + next + (brim ? " is full" : " takes it too slowly");
            }
            from = c;
            c = next;
        }
        return full ? "its " + item.name + " can't leave, the belt runs in a circle" : null;
    }

    /** A missing piece of ours right behind the last one. */
    private String after(Flow.Node c){
        int x = c.x + Geometry.d4x(c.rot), y = c.y + Geometry.d4y(c.rot);
        for(Piece p : pieces) if(!p.stands && (x == p.plan.x && y == p.plan.y || Plan.overlap(p.plan.block, p.plan.x, p.plan.y, c.block, x, y))) return ", " + p.plan.block.name + "@" + p.plan.x + "," + p.plan.y + " is missing" + (p.why == null ? "" : " (" + p.why + ")");
        for(Piece p : pieces) if(p.stands && p.plan.x == c.x && p.plan.y == c.y && wrong(p.plan, c.build).any()) return ", " + c + " isn't set as ordered";
        return "";
    }

    private String leaving(Flow.Node n){
        int x0 = Plan.lo(n.block, n.x) - 1, x1 = Plan.hi(n.block, n.x) + 1, y0 = Plan.lo(n.block, n.y) - 1, y1 = Plan.hi(n.block, n.y) + 1;
        for(Piece p : pieces) if(!p.stands && p.plan.x >= x0 && p.plan.x <= x1 && p.plan.y >= y0 && p.plan.y <= y1) return ", " + p.plan.block.name + "@" + p.plan.x + "," + p.plan.y + " is missing";
        return "";
    }

    // ---- answers ----

    String report(){
        if(phase == judged) return report;
        String s = name + ": " + standing + " of " + pieces.size + " pieces stand";
        if(phase == filling) return s + ", waiting for the first goods to arrive, up to " + (int)Math.max(0, (until - now()) / 60f) + " s";
        if(phase == watching) return s + ", watching the machines for " + (int)Math.max(0, (looks == 0 ? watch : more) - (now() - since) / 60f) + " s more";
        ObjectMap<String, Seq<Piece>> miss = new OrderedMap<>();
        for(Piece p : pieces) if(!p.stands && p.why != null) miss.get(p.why, Seq::new).add(p);
        StringBuilder b = new StringBuilder(s);
        for(var e : miss) b.append("\n   ").append(some(e.value.map(p -> p.plan.block.name + "@" + p.plan.x + "," + p.plan.y), 5)).append(": ").append(e.key);
        return b.toString();
    }

    /** How much of the time the machines that make items ran, all of them together. */
    float output(){
        float sum = 0;
        int n = 0;
        for(Watched w : machines) if(w.b.block instanceof GenericCrafter g && g.outputItems != null || w.b.block instanceof Separator){
            sum += w.share();
            n++;
        }
        return n == 0 ? good ? 1f : 0f : sum / n;
    }

    /** What is wanted now; while it is being built that is the material that is short. */
    Seq<Need> needs(){
        if(phase == building){
            needs.clear();
            for(Piece p : pieces) if(!p.stands && p.why != null && p.why.startsWith("short of ")) for(String i : p.why.substring(9).split("\\+")) need(i, p.plan.x, p.plan.y, 0.5f);
        }
        return needs.select(n -> n.until > now());
    }
}
