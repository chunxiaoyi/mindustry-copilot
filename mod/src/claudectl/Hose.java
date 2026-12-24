package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** Finds the place where a turret that puts out fires covers the most, with water: pumps on open water beside it, a pipe that is there already, or a short new one. */
public class Hose{
    /** One turret with everything it needs, in the order it should be built. */
    static class Spot{
        final Seq<BuildPlan> plans = new Seq<>();
        LiquidTurret block;
        int x, y;
        /** seconds until it shoots, the share of the weights it covers, and what that is worth compared with the others */
        float secs, covers, value;
        /** how often it burnt down before it was finished */
        int failed;
        final double since = state.tick;
        /** since when every piece stands, -1 while one is missing */
        private double up = -1;

        /** What the builder may still do. A piece that somebody turned or set differently is theirs now: it isn't turned back. */
        Seq<BuildPlan> open(){
            return plans.select(q -> !changed(q));
        }

        boolean complete(){
            return !plans.contains(Hose::missing);
        }

        /** The turret stands and holds something to put a fire out with: only then is the job done. */
        boolean wet(){
            return world.build(x, y) instanceof LiquidTurret.LiquidTurretBuild t && t.block == block && good(t.liquids.current()) && t.hasAmmo();
        }

        /** What is wrong although everything stands; null while it is being built, fills up or works. */
        @Nullable String fault(){
            if(!complete()){
                up = -1;
                return null;
            }
            if(up < 0) up = state.tick;
            if(wet() || state.tick - up < 300 + 30 * plans.size) return null;
            BuildPlan odd = plans.find(Hose::changed);
            return odd == null ? "no water comes to it" : "no water comes to it since somebody turned or changed the " + odd.block.name + " at " + odd.x + "," + odd.y;
        }
    }

    static boolean missing(BuildPlan q){
        Building b = world.build(q.x, q.y);
        return b == null || b.block != q.block || b.team != player.team();
    }

    /** It stands, but not the way we planned it. */
    static boolean changed(BuildPlan q){
        return !missing(q) && (q.block.rotate && !(q.block instanceof BaseTurret) && world.build(q.x, q.y).rotation != q.rotation || q.config != null && !same(q.config, world.build(q.x, q.y).config()));
    }

    /** Whether two settings of a block mean the same; links of a node come in any order. */
    static boolean same(@Nullable Object a, @Nullable Object b){
        if(a instanceof Object[] p && b instanceof Object[] q) return p.length == q.length && Seq.with(p).containsAll(Seq.with(q));
        return java.util.Objects.deepEquals(a, b);
    }

    /** about the last search: whether there was any place at all, also one that wasn't worth it, and why nothing came out of it */
    static boolean fits;
    static String why = "";
    /** Longest new pipe, in a hurry and with time. */
    static int pipeHurry = 14, pipeCalm = 45;
    /** a fire is about twice as big after this many seconds; share of its thirst that a turret must get at least */
    static final float haste = 8f, flowShare = 0.6f;
    /** what a bridge costs more than the pipes it stands for, in pieces of pipe */
    private static final int HOP = 5;
    /** in a hurry: what a place that touches something hot is worth, compared with one that doesn't; a building site has ten health points */
    private static final float NEAR = 0.5f;

    /** Seconds until a unit has built what is still missing before this turret shoots. */
    static float left(Spot s, Unit u){
        float work = 0;
        for(BuildPlan p : s.plans){
            Slice.breathe();
            Building b = world.build(p.x, p.y);
            if(b == null || b.block != p.block) work += p.block.buildTime * (b instanceof ConstructBlock.ConstructBuild c && c.current == p.block ? 1f - c.progress : 1f);
            if(p.block == s.block) break;
        }
        float way = u.dst(s.x * tilesize, s.y * tilesize) - u.type.buildRange * 0.9f;
        return work / speed(u) / 60f + Math.max(0, way) / Math.max(u.speed(), 0.1f) / 60f;
    }

    private static float speed(Unit u){
        return Math.max(u.type.buildSpeed * u.buildSpeedMultiplier, 0.1f) * state.rules.buildSpeed(u.team);
    }

    /** Turrets that put out fires with one of the liquids at hand, cheapest first. */
    static Seq<LiquidTurret> kinds(){
        Seq<LiquidTurret> l = new Seq<>();
        for(Block b : content.blocks()) if(b instanceof LiquidTurret t && t.extinguish && Plan.available(t) == null && t.ammoTypes.keys().toSeq().contains(Liquid::canExtinguish)) l.add(t);
        return l.sort(t -> t.buildTime);
    }

    /** Pumps that run without power, one tile big. */
    private static @Nullable Block pump(){
        Block best = null;
        for(Block b : content.blocks()) if(b instanceof Pump p && !(b instanceof SolidPump) && b.size == 1 && b.consPower == null && Plan.available(b) == null && (best == null || p.pumpAmount > ((Pump)best).pumpAmount)) best = b;
        return best;
    }

    /** Gets water out of dry ground, with power. */
    private static @Nullable SolidPump well(){
        SolidPump best = null;
        for(Block b : content.blocks()) if(b instanceof SolidPump p && good(p.result) && p.consPower != null && p.consumers.length == 1 && Plan.available(b) == null && (best == null || b.buildTime < best.buildTime)) best = p;
        return best;
    }

    private static @Nullable Block pipe(){
        Block best = null;
        for(Block b : content.blocks()) if(b instanceof Conduit && !(b instanceof ArmoredConduit) && Plan.available(b) == null && (best == null || b.buildTime < best.buildTime)) best = b;
        return best;
    }

    /** Carries a pipe over belts and whatever else is in the way, without power. */
    private static @Nullable LiquidBridge bridge(){
        LiquidBridge best = null;
        for(Block b : content.blocks()) if(b instanceof LiquidBridge l && l.size == 1 && l.consPower == null && Plan.available(b) == null && (best == null || b.buildTime < best.buildTime)) best = l;
        return best;
    }

    static boolean good(@Nullable Liquid l){
        return l != null && l.canExtinguish();
    }

    /** Liquid per second that a turret uses while it shoots. */
    static float use(LiquidTurret t){
        float per = 1f;
        for(var e : t.ammoTypes) if(good(e.key)) per = e.value.ammoMultiplier;
        return 60f / Math.max(t.reload, 1f) / per;
    }

    private static String lacks(Seq<BuildPlan> plans, float share){
        Building core = player.team().core();
        for(ItemStack s : Plan.cost(plans).toSeq()) if(core != null && (core.items.get(s.item) + spent(s.item)) * share < s.amount + spent(s.item)){
            return spent(s.item) > 0f ? "what may go into this of the " + s.item.name + " in the core is spent for now" : "the core has too little " + s.item.name;
        }
        return "the core has too little";
    }

    /** the largest part that a block takes of anything the core has */
    private static float rare(Block b){
        Building core = player.team().core();
        float most = 0f;
        if(core != null && !state.rules.isInfiniteResources(player.team())) for(ItemStack i : b.requirements) most = Math.max(most, i.amount * state.rules.buildCostMultiplier / Math.max(core.items.get(i.item), 1));
        return most;
    }

    /** Whether it takes no more than this share of anything in the core, together with what was spent for the same purpose already. */
    static boolean affordable(Seq<BuildPlan> plans, float share){
        Building core = player.team().core();
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) return true;
        if(core == null) return false;
        for(ItemStack s : Plan.cost(plans).toSeq()) if((core.items.get(s.item) + spent(s.item)) * share < s.amount + spent(s.item)) return false;
        return true;
    }

    /** What precautions have cost lately, by item id; empty while a fire is fought, then everything may go. */
    static float[] spent = {};

    private static float spent(Item i){
        return i.id < spent.length ? spent[i.id] : 0f;
    }

    /**
     * What a tile is good for. FREE: nothing in the way. WATER: a pump would get something that puts out fires. FOUL: whatever
     * stands here is given another liquid. TAINT: whatever gives water off to all sides here would give it to something that
     * must not get it. KEEP: better left free. TAP: part of a building that gives water to its neighbours. POWER: a node in
     * reach would link to a machine that stands here.
     */
    private static final int FREE = 1, WATER = 2, FOUL = 4, KEEP = 8, TAP = 16, TAINT = 32, POWER = 64;

    /** A piece of the map around what has to be covered. */
    private static class Window{
        int x0, y0, w, h;
        byte[] f;
        /** summed from the lower left corner: tiles where nothing can stand, and tiles that give water */
        int[] shut, wet;
        /** tiles of pipe to the closest water and the way there, -1 where there is none */
        short[] far;
        int[] from;
        /** power nodes that could feed a well */
        final Seq<Building> nodes = new Seq<>();

        int i(int x, int y){
            return x < x0 || y < y0 || x >= x0 + w || y >= y0 + h ? -1 : x - x0 + (y - y0) * w;
        }

        boolean is(int x, int y, int flag){
            int i = i(x, y);
            return i >= 0 && (f[i] & flag) != 0;
        }

        /** a pipe could lie here */
        boolean open(int x, int y){
            int i = i(x, y);
            return i >= 0 && (f[i] & (FREE | KEEP | FOUL)) == FREE;
        }

        void sum(){
            shut = new int[(w + 1) * (h + 1)];
            wet = new int[shut.length];
            for(int y = 0; y < h; y++) for(int x = 0; x < w; x++){
                int k = f[x + y * w], i = x + 1 + (y + 1) * (w + 1), l = i - 1, d = i - w - 1;
                shut[i] = shut[l] + shut[d] - shut[d - 1] + ((k & (FREE | KEEP | FOUL)) == FREE ? 0 : 1);
                wet[i] = wet[l] + wet[d] - wet[d - 1] + ((k & (WATER | TAINT | KEEP)) == WATER || (k & TAP) != 0 ? 1 : 0);
            }
        }

        /** how many of them lie in this rectangle, which is cut off at the edges */
        int count(int[] of, int ax, int ay, int bx, int by){
            ax = Math.max(ax - x0, 0);
            ay = Math.max(ay - y0, 0);
            bx = Math.min(bx - x0 + 1, w);
            by = Math.min(by - y0 + 1, h);
            return ax >= bx || ay >= by ? 0 : of[bx + by * (w + 1)] - of[ax + by * (w + 1)] - of[bx + ay * (w + 1)] + of[ax + ay * (w + 1)];
        }
    }

    /** How much of the weights lies in a circle, added up row by row: the same time however much there is to cover. */
    private static class Cover{
        final Window v;
        final float[] row;
        /** summed like the window: tiles that have to be covered */
        final int[] hot;
        float total;
        int[] left, right;
        int reach;

        Cover(Window v, IntSeq at, FloatSeq weight){
            this.v = v;
            row = new float[(v.w + 1) * v.h];
            int w = world.width();
            for(int i = 0; i < at.size; i++){
                Slice.breathe();
                total += weight.get(i);
                int k = v.i(at.get(i) % w, at.get(i) / w);
                if(k >= 0) row[k % v.w + 1 + k / v.w * (v.w + 1)] += weight.get(i);
            }
            hot = new int[(v.w + 1) * (v.h + 1)];
            for(int y = 0; y < v.h; y++) for(int x = 0; x < v.w; x++){
                int i = x + 1 + (y + 1) * (v.w + 1), l = i - 1, d = i - v.w - 1;
                hot[i] = hot[l] + hot[d] - hot[d - 1] + (row[x + 1 + y * (v.w + 1)] > 0 ? 1 : 0);
            }
            for(int y = 0; y < v.h; y++) for(int x = 0; x < v.w; x++) row[x + 1 + y * (v.w + 1)] += row[x + y * (v.w + 1)];
        }

        void circle(float range, float offset){
            reach = (int)(range / tilesize) + 1;
            left = new int[reach * 2 + 1];
            right = new int[reach * 2 + 1];
            for(int j = -reach; j <= reach; j++){
                float dy = j * tilesize - offset, half = range * range - dy * dy;
                left[j + reach] = half < 0 ? 1 : Mathf.ceil((offset - Mathf.sqrt(half)) / tilesize);
                right[j + reach] = half < 0 ? 0 : Mathf.floor((offset + Mathf.sqrt(half)) / tilesize);
            }
        }

        float at(int x, int y){
            float sum = 0;
            x -= v.x0;
            y -= v.y0;
            for(int j = Math.max(-reach, -y); j <= reach && y + j < v.h; j++){
                int a = Math.max(x + left[j + reach], 0), b = Math.min(x + right[j + reach] + 1, v.w), r = (y + j) * (v.w + 1);
                if(a < b) sum += row[b + r] - row[a + r];
            }
            return sum;
        }
    }

    /** what cools reactors is not for turrets: a reactor that runs dry does more harm than the fire */
    private static final Bits coolant = new Bits();

    /** A building that already holds an extinguishing liquid and gives it to whatever stands beside it. */
    private static boolean tap(@Nullable Building b){
        if(b == null || b.team != player.team() || b.liquids == null || !good(b.liquids.current()) || coolant.get(b.liquids.current().id)) return false;
        if(b.block instanceof LiquidRouter) return b.liquids.currentAmount() > b.block.liquidCapacity * 0.3f;
        return b.block instanceof Pump p && b.efficiency > 0 && b.liquids.currentAmount() > p.liquidCapacity * 0.3f;
    }

    /** Liquid per second that a tap can spare: what a pump makes less what stands around it uses, or what a tank could give for a quarter of a minute. */
    private static float spare(Building b){
        if(b.block instanceof LiquidRouter) return b.liquids.currentAmount() / 15f;
        float f = b instanceof SolidPump.SolidPumpBuild p ? (p.validTiles + p.boost) * b.efficiency * ((Pump)b.block).pumpAmount * 60f : b instanceof Pump.PumpBuild p ? p.amount * ((Pump)b.block).pumpAmount * 60f : 0f;
        Liquid q = b.liquids.current();
        for(Building o : b.proximity) if(o.block.consumesLiquid(q)) for(var c : o.block.consumers) if(c instanceof ConsumeLiquid l && l.liquid == q) f -= l.amount * 60f / Math.max(1, o.proximity.count(x -> x.block instanceof Pump));
        return Math.max(f, 0f);
    }

    /** Holds no water, or nothing yet: nobody knows what is meant to flow there. */
    private static boolean strange(Building b){
        return b.liquids != null && b.block.hasLiquids && !(b.liquids.currentAmount() > 0.1f && good(b.liquids.current()));
    }

    /** Takes in water that a pump or an open end beside it spills, although it is not there for it. */
    private static boolean drinks(Building b){
        if(b.block instanceof LiquidTurret) return false;
        if(b.block instanceof Conduit || b.block instanceof LiquidRouter || b.block instanceof LiquidBridge || b.block instanceof LiquidJunction) return strange(b);
        return b.liquids != null && b.block.hasLiquids && !(b.block instanceof Pump) && content.liquids().contains(l -> good(l) && b.block.liquidFilter[l.id]);
    }

    private static void mark(Window v, Block b, int x, int y, int flag){
        for(Point2 e : Edges.getEdges(b.size)){
            int i = v.i(x + e.x, y + e.y);
            if(i >= 0) v.f[i] |= flag;
        }
    }

    private static Window look(int x0, int y0, int x1, int y1, Seq<BuildPlan> others){
        Window v = new Window();
        v.x0 = Math.max(0, x0);
        v.y0 = Math.max(0, y0);
        v.w = Math.min(world.width() - 1, x1) - v.x0 + 1;
        v.h = Math.min(world.height() - 1, y1) - v.y0 + 1;
        v.f = new byte[v.w * v.h];
        for(int y = v.y0; y < v.y0 + v.h; y++) for(int x = v.x0; x < v.x0 + v.w; x++){
            if(x == v.x0) Slice.breathe();
            Tile t = world.rawTile(x, y);
            int f = 0;
            if(t.build == null && (t.block().alwaysReplace || t.block().isAir()) && t.floor().placeableOn && !t.floor().isDeep() && !Blaze.burns(x, y)) f |= FREE;
            //pumps stand on deep water too
            if(good(t.floor().liquidDrop) && t.build == null && (t.block().alwaysReplace || t.block().isAir()) && t.floor().placeableOn) f |= WATER;
            //ore stays free for drills
            if(t.overlay().itemDrop != null) f |= KEEP;
            v.f[x - v.x0 + (y - v.y0) * v.w] |= f;
            Building b = t.build;
            if(b == null || b.tile != t) continue;
            if(tap(b)) for(int cx = Plan.lo(b.block, x); cx <= Plan.hi(b.block, x); cx++) for(int cy = Plan.lo(b.block, y); cy <= Plan.hi(b.block, y); cy++){
                int i = v.i(cx, cy);
                if(i >= 0) v.f[i] |= TAP;
            }
            if(Blaze.core(b)) mark(v, b.block, x, y, KEEP);
            if(drinks(b)) mark(v, b.block, x, y, TAINT);
            if(b.block instanceof Conduit){
                //a pipe gives only to the tile it points to
                int i = v.i(x + Geometry.d4x(b.rotation), y + Geometry.d4y(b.rotation));
                if(i >= 0 && strange(b)) v.f[i] |= FOUL;
            }else if((b.block.outputsLiquid || b.block instanceof LiquidRouter || b.block instanceof LiquidBridge || b.block instanceof LiquidJunction) && strange(b)) mark(v, b.block, x, y, FOUL);
            //where a belt or pipe ends somebody wants to go on
            if((b.block instanceof Conveyor || b.block instanceof Conduit || b.block instanceof Duct) && b.front() == null){
                int i = v.i(b.tile.x + Geometry.d4x(b.rotation), b.tile.y + Geometry.d4y(b.rotation));
                if(i >= 0) v.f[i] |= KEEP;
            }
        }
        if(others != null) for(BuildPlan p : others) if(p.block != null && !p.breaking) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
            Slice.breathe();
            int i = v.i(x, y);
            if(i >= 0) v.f[i] = 0;
        }
        v.sum();
        return v;
    }

    /** Spreads out from everything that could give water, over tiles where a pipe could lie. */
    private static void spread(Window v, int most, @Nullable LiquidBridge bridge){
        v.far = new short[v.w * v.h];
        v.from = new int[v.w * v.h];
        java.util.Arrays.fill(v.far, (short)-1);
        IntSeq[] open = new IntSeq[most + 2];
        for(int k = 0; k < open.length; k++) open[k] = new IntSeq();
        for(int y = v.y0; y < v.y0 + v.h; y++) for(int x = v.x0; x < v.x0 + v.w; x++){
            int i = v.i(x, y);
            if((v.f[i] & (FREE | KEEP | FOUL)) != FREE) continue;
            int src = -1, wet = 0;
            for(int d = 0; d < 4; d++){
                int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
                if(v.is(nx, ny, TAP)) src = nx + ny * world.width();
                else if(v.is(nx, ny, WATER) && !v.is(nx, ny, TAINT | KEEP)) wet++;
            }
            //pumps don't hand on to each other, so the pipe has to start where two of them can touch it
            if(src < 0 && wet == 0) continue;
            v.far[i] = (short)(src >= 0 || wet > 1 ? 1 : 4);
            v.from[i] = src >= 0 ? -2 - src : -1;
            open[v.far[i]].add(i);
        }
        for(int k = 1; k < most; k++) for(int m = 0; m < open[k].size; m++){
            if(m == 0) Slice.breathe();
            int i = open[k].get(m), x = i % v.w + v.x0, y = i / v.w + v.y0;
            if(v.far[i] < k) continue;
            for(int d = 0; d < 4; d++){
                int n = v.i(x + Geometry.d4x(d), y + Geometry.d4y(d));
                if(n < 0 || v.far[n] >= 0 && v.far[n] <= v.far[i] + 1 || (v.f[n] & (FREE | KEEP | FOUL)) != FREE) continue;
                v.far[n] = (short)(v.far[i] + 1);
                v.from[n] = i;
                open[k + 1].add(n);
            }
            //over something in the way
            if(bridge != null) for(int d = 0; d < 4; d++) if(!v.open(x + Geometry.d4x(d), y + Geometry.d4y(d))) for(int j = 2; j <= bridge.range; j++){
                int n = v.i(x + Geometry.d4x(d) * j, y + Geometry.d4y(d) * j), c = v.far[i] + j + HOP;
                if(n < 0 || c > most || v.far[n] >= 0 && v.far[n] <= c || (v.f[n] & (FREE | KEEP | FOUL | TAINT)) != FREE) continue;
                v.far[n] = (short)c;
                v.from[n] = i;
                open[c].add(n);
            }
        }
    }

    /** Marks where a machine would be linked to a grid that can feed some more of them; the game links it by itself. */
    private static void power(Window v, SolidPump well){
        float more = well.consPower.usage * 3f;
        ObjectMap<PowerGraph, Boolean> strong = new ObjectMap<>();
        for(Block k : content.blocks()) if(k instanceof PowerNode n && n.autolink) for(Building b : player.team().data().getBuildings(k)){
            Slice.breathe();
            float reach = (n.laserRange + well.size / 2f) * tilesize;
            int r = (int)(reach / tilesize) + 1;
            if(b.tile.x < v.x0 - r || b.tile.y < v.y0 - r || b.tile.x > v.x0 + v.w + r || b.tile.y > v.y0 + v.h + r || b.power.links.size >= n.maxNodes) continue;
            //adding up a grid with hundreds of machines takes long, once is enough
            if(!strong.get(b.power.graph, () -> b.power.graph.getPowerProduced() >= b.power.graph.getPowerNeeded() + more || b.power.graph.getBatteryStored() >= more * 60f * 60f)) continue;
            v.nodes.add(b);
            for(int y = Math.max(b.tile.y - r, v.y0); y <= Math.min(b.tile.y + r, v.y0 + v.h - 1); y++){
                float dy = y * tilesize + well.offset - b.y, half = reach * reach - dy * dy;
                if(half < 0) continue;
                half = Mathf.sqrt(half);
                int x0 = Math.max(Mathf.ceil((b.x - half - well.offset) / tilesize), v.x0), x1 = Math.min(Mathf.floor((b.x + half - well.offset) / tilesize), v.x0 + v.w - 1);
                for(int x = x0, i = v.i(x0, y); x <= x1; x++, i++) v.f[i] |= POWER;
            }
        }
    }

    /** The same exactly, for one place: walls that insulate count too. */
    private static boolean linked(Window v, Block b, int x, int y){
        for(Building n : v.nodes) if(Intersector.overlaps(Tmp.cr1.set(n.x, n.y, ((PowerNode)n.block).laserRange * tilesize), b.bounds(x, y, Tmp.r1)) && !PowerNode.insulated(n.tile.x, n.tile.y, x, y)) return true;
        return false;
    }

    /** Places for wells that touch a turret at x,y, as many as wanted, x and y in turn. */
    private static IntSeq ring(Window v, Block t, SolidPump well, int x, int y, int want){
        IntSeq l = new IntSeq();
        int ax = Plan.lo(t, x) - well.size, ay = Plan.lo(t, y) - well.size, bx = Plan.hi(t, x) + 1, by = Plan.hi(t, y) + 1, o = (well.size - 1) / 2;
        //lower left corners around it, without those that touch only at a corner
        for(int px = ax; px <= bx; px++) for(int py = ay; py <= by && l.size < want * 2; py++){
            boolean side = px == ax || px == bx, end = py == ay || py == by;
            if(side == end) continue;
            int cx = px + o, cy = py + o, i = v.i(cx, cy);
            if(i < 0 || (v.f[i] & POWER) == 0 || world.rawTile(cx, cy).floor().isLiquid || !clear(v, well, cx, cy)) continue;
            boolean over = false;
            for(int k = 0; k < l.size && !over; k += 2) over = Plan.overlap(well, cx, cy, well, l.get(k), l.get(k + 1));
            if(!over) l.add(cx, cy);
        }
        return l;
    }

    /**
     * The best place for one more turret.
     * @param tx tile positions x + y * width of what has to be in reach
     * @param weight how much each of them counts
     * @param from the unit that builds, null when time doesn't matter
     * @param others plans that are meant to stand already
     * @param share of the core's stock that it may cost
     * @param worth with time: what all of it is worth, in build time like the price; nothing is suggested that costs more than it protects
     * @param bare with time: how much of the place needs one at all; the less, the less may the turret take of what is rare in the core
     */
    static @Nullable Spot best(IntSeq tx, FloatSeq weight, @Nullable Unit from, Seq<BuildPlan> others, float share, float worth, float bare){
        Block pump = pump(), pipe = pipe();
        SolidPump well = well();
        coolant.clear();
        for(Block b : content.blocks()) if(b instanceof NuclearReactor) for(Liquid q : content.liquids()) if(b.consumesLiquid(q)) coolant.set(q.id);
        fits = false;
        why = "no water in reach, and no room or no power for a well";
        if(tx.isEmpty()) return null;
        int w = world.width(), lx = w, ly = world.height(), hx = 0, hy = 0;
        for(int i = 0; i < tx.size; i++){
            Slice.breathe();
            int x = tx.get(i) % w, y = tx.get(i) / w;
            lx = Math.min(lx, x);
            ly = Math.min(ly, y);
            hx = Math.max(hx, x);
            hy = Math.max(hy, y);
        }

        Spot best = null;
        float bestScore = 0;
        boolean hurry = from != null;
        float speed = hurry ? speed(from) : 1f;
        Seq<LiquidTurret> all = kinds(), kinds = all.select(t -> affordable(Seq.with(new BuildPlan(0, 0, 0, t)), share));
        if(kinds.isEmpty()){
            why = all.isEmpty() ? "no turret that shoots water is allowed or researched here" : lacks(Seq.with(new BuildPlan(0, 0, 0, all.first())), share);
            return null;
        }
        int far = Math.min((int)(kinds.max(t -> t.range).range / tilesize), 30) + 2;
        Window v = look(lx - far, ly - far, hx + far, hy + far, others);
        Cover sum = new Cover(v, tx, weight);
        boolean lit = false;
        String dear = null;
        for(LiquidTurret t : kinds){
            float range = t.range - 4f;
            int r = Math.min((int)(range / tilesize), 30) + 1;
            sum.circle(range, t.offset);
            float rare = hurry ? 0f : rare(t);
            int want = pump == null ? 0 : Mathf.clamp(Mathf.ceil(use(t) * flowShare / (((Pump)pump).pumpAmount * 60f)), 1, 6);
            Seq<float[]> found = new Seq<>();
            int step = v.w * v.h > 12000 ? 2 : 1;
            float give = well == null ? 0f : well.pumpAmount * well.baseEfficiency * 60f;
            int wells = well == null ? 0 : Mathf.clamp(Mathf.ceil(use(t) * flowShare / give), 1, 6);
            //pipes are only worked out where nothing with water beside it reaches enough, wells only where pipes don't either
            for(int pass = 0; pass < 3 && (pass == 0 || best == null && !found.contains(q -> q[5] > 0.6f && (!hurry || q[4] < haste))); pass++){
            if(pass == 2 && well == null) break;
            if(pass == 2 && !lit){
                power(v, well);
                lit = true;
            }
            if(pass == 1 && v.far == null) spread(v, hurry ? pipeHurry : pipeCalm, bridge());
            for(int y = Math.max(ly - r, v.y0); y <= Math.min(hy + r, v.y0 + v.h - 1); y += step) for(int x = Math.max(lx - r, v.x0); x <= Math.min(hx + r, v.x0 + v.w - 1); x += step){
                if(x == Math.max(lx - r, v.x0)) Slice.breathe();
                if(!clear(v, t, x, y) || pass == 0 && v.count(v.wet, Plan.lo(t, x) - 1, Plan.lo(t, y) - 1, Plan.hi(t, x) + 1, Plan.hi(t, y) + 1) == 0) continue;
                //water: 0 a tap beside it, 1 pumps beside it, 2 a pipe
                int wet = 0, away = Short.MAX_VALUE;
                float beside = 0;
                Building last = null;
                for(Point2 e : Edges.getEdges(t.size)){
                    int ex = x + e.x, ey = y + e.y, i = v.i(ex, ey);
                    if(i < 0) continue;
                    if((v.f[i] & (WATER | TAINT | KEEP)) == WATER) wet++;
                    if(pass == 1 && v.far[i] > 0) away = Math.min(away, v.far[i]);
                    Building o = world.build(ex, ey);
                    if(o != last && tap(o)) beside += spare(o);
                    last = o;
                }
                float work, use = use(t), each = pump == null ? 1f : ((Pump)pump).pumpAmount * 60f, flow;
                int mode, more = 0;
                if(pass == 2){
                    more = ring(v, t, well, x, y, wells).size / 2;
                    if(more == 0) continue;
                    work = more * well.buildTime;
                    mode = 3;
                    flow = beside + more * give;
                }
                else if(beside >= use * 0.5f){ work = 0; mode = 0; flow = beside; }
                else if(wet > 0 && pump != null){
                    more = Math.min(wet, Mathf.clamp(Mathf.ceil((use * flowShare - beside) / each), 1, 6));
                    work = more * pump.buildTime;
                    mode = 1;
                    flow = beside + more * each;
                }
                else if(away < Short.MAX_VALUE && pipe != null && pump != null){ work = want * pump.buildTime + away * pipe.buildTime; mode = 2; flow = want * each; }
                else continue;
                float wx = x * tilesize + t.offset, wy = y * tilesize + t.offset, cover = sum.at(x, y);
                if(cover <= 0) continue;
                float secs = (work + t.buildTime) / speed / 60f + (hurry ? Math.max(0, from.dst(wx, wy) - from.type.buildRange * 0.9f) / Math.max(from.speed(), 0.1f) / 60f : 0f) + (mode == 2 ? away * 0.1f : 0.3f);
                fits = true;
                //a fire that has been burning for eight more seconds is twice the fire; with time it is what it saves less what it costs
                float part = cover / sum.total * (0.4f + 0.6f * Math.min(1f, flow / (use * flowShare)));
                //right beside what burns it catches fire itself before it is finished
                if(hurry && v.count(sum.hot, Plan.lo(t, x) - 1, Plan.lo(t, y) - 1, Plan.hi(t, x) + 1, Plan.hi(t, y) + 1) > 0) part *= NEAR;
                float score = hurry ? part / (1f + secs / haste) : part - (work + t.buildTime) / worth - rare / bare;
                if(score > 0f && (mode >= 2 ? pass == mode - 1 : pass == 0) && (best == null || score > bestScore)) found.add(new float[]{score, x, y, mode, secs, cover / sum.total, mode == 2 ? want : more});
            }
            }
            found.sort(f -> -f[0]);
            IntSet bad = new IntSet();
            for(int i = 0; i < found.size && bad.size < 40; i++){
                Slice.breathe();
                float[] f = found.get(i);
                if(best != null && f[0] <= bestScore) break;
                //where the game refuses one it mostly refuses the next one too
                int cell = (int)f[1] / 3 + (int)f[2] / 3 * w;
                if(bad.contains(cell)) continue;
                Spot s = lay(v, t, f[3] == 3 ? well : pump, pipe, (int)f[1], (int)f[2], (int)f[3], (int)f[6], others);
                if(s == null || !affordable(s.plans, share)){
                    if(s != null) dear = lacks(s.plans, share);
                    bad.add(cell);
                    continue;
                }
                s.secs = f[4];
                s.covers = f[5];
                best = s;
                bestScore = f[0];
                break;
            }
        }
        if(best == null && dear != null){
            why = dear;
            fits = false;
        }
        return best;
    }

    private static boolean clear(Window v, Block b, int x, int y){
        int ax = Plan.lo(b, x), ay = Plan.lo(b, y), bx = Plan.hi(b, x), by = Plan.hi(b, y);
        return v.i(ax, ay) >= 0 && v.i(bx, by) >= 0 && v.count(v.shut, ax, ay, bx, by) == 0;
    }

    /** Writes the pieces down and lets the game check each one. */
    private static @Nullable Spot lay(Window v, LiquidTurret t, Block pump, Block pipe, int x, int y, int mode, int want, Seq<BuildPlan> others){
        Spot s = new Spot();
        s.block = t;
        s.x = x;
        s.y = y;
        Seq<BuildPlan> all = others == null ? new Seq<>() : others.copy();
        BuildPlan turret = new BuildPlan(x, y, 0, t);
        if(Plan.whyNot(t, x, y, 0, all) != null || !Build.checkNoUnitOverlap(t, x, y)) return null;
        all.add(turret);
        Seq<BuildPlan> pumps = new Seq<>(), pipes = new Seq<>();
        if(mode == 1){
            for(Point2 e : Edges.getEdges(t.size)){
                int px = x + e.x, py = y + e.y;
                if(pumps.size >= want || v.i(px, py) < 0 || (v.f[v.i(px, py)] & (WATER | TAINT | KEEP)) != WATER || Plan.whyNot(pump, px, py, 0, all) != null) continue;
                BuildPlan p = new BuildPlan(px, py, 0, pump);
                pumps.add(p);
                all.add(p);
            }
            if(pumps.isEmpty()) return null;
        }else if(mode == 3){
            IntSeq at = ring(v, t, (SolidPump)pump, x, y, want);
            for(int i = 0; i < at.size; i += 2) if(Plan.whyNot(pump, at.get(i), at.get(i + 1), 0, all) == null && linked(v, pump, at.get(i), at.get(i + 1))){
                Slice.breathe();
                BuildPlan p = new BuildPlan(at.get(i), at.get(i + 1), 0, pump);
                pumps.add(p);
                all.add(p);
            }
            if(pumps.isEmpty()) return null;
        }else if(mode == 2){
            int at = -1;
            for(Point2 e : Edges.getEdges(t.size)){
                int i = v.i(x + e.x, y + e.y);
                if(i >= 0 && v.far[i] > 0 && (at < 0 || v.far[i] < v.far[at])) at = i;
            }
            if(at < 0) return null;
            //from the turret back to the source; every piece leads to the one before it
            int nx = Mathf.clamp(at % v.w + v.x0, Plan.lo(t, x), Plan.hi(t, x)), ny = Mathf.clamp(at / v.w + v.y0, Plan.lo(t, y), Plan.hi(t, y));
            LiquidBridge bridge = bridge();
            while(true){
                int px = at % v.w + v.x0, py = at / v.w + v.y0, dx = nx - px, dy = ny - py;
                //the turret itself lies on the way
                if(px >= Plan.lo(t, x) && px <= Plan.hi(t, x) && py >= Plan.lo(t, y) && py <= Plan.hi(t, y) || dx != 0 && dy != 0) return null;
                int up = v.from[at];
                boolean starts = Math.abs(dx + dy) > 1, ends = up >= 0 && Math.abs(up % v.w - at % v.w) + Math.abs(up / v.w - at / v.w) > 1;
                Block b = starts || ends ? bridge : pipe;
                int rot = dx > 0 ? 0 : dy > 0 ? 1 : dx < 0 ? 2 : 3;
                BuildPlan p = starts ? new BuildPlan(px, py, 0, b, new Point2(dx, dy)) : new BuildPlan(px, py, ends ? 0 : rot, b);
                if(Plan.whyNot(b, px, py, p.rotation, all) != null) return null;
                pipes.add(p);
                all.add(p);
                nx = px;
                ny = py;
                if(up < 0) break;
                at = up;
            }
            if(v.from[at] == -1){
                //pumps around the first pieces of the pipe; the far end of a bridge takes nothing from its neighbours
                for(int i = pipes.size - 1; i >= Math.max(0, pipes.size - 3) && (pipes.get(i).block == pipe || pipes.get(i).config != null); i--) for(Point2 d : Geometry.d4){
                    int px = pipes.get(i).x + d.x, py = pipes.get(i).y + d.y;
                    if(pumps.size >= want || !v.is(px, py, WATER) || v.is(px, py, TAINT | KEEP) || Plan.whyNot(pump, px, py, 0, all) != null) continue;
                    BuildPlan p = new BuildPlan(px, py, 0, pump);
                    pumps.add(p);
                    all.add(p);
                }
                if(pumps.isEmpty()) return null;
            }
            pipes.reverse();
        }
        //one pump first, then the turret: it shoots as soon as both stand
        if(pumps.any()) s.plans.add(pumps.first());
        s.plans.addAll(pipes);
        s.plans.add(turret);
        for(int i = 1; i < pumps.size; i++) s.plans.add(pumps.get(i));
        return s;
    }
}
