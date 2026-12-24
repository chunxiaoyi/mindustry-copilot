package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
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
        /** seconds until it shoots, and the share of the weights it covers */
        float secs, covers;
    }

    /** Longest new pipe, in a hurry and with time. */
    static int pipeHurry = 14, pipeCalm = 45;
    /** a fire is about twice as big after this many seconds; share of its thirst that a turret must get at least */
    static final float haste = 8f, flowShare = 0.6f;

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

    private static @Nullable Block pipe(){
        Block best = null;
        for(Block b : content.blocks()) if(b instanceof Conduit && !(b instanceof ArmoredConduit) && Plan.available(b) == null && (best == null || b.buildTime < best.buildTime)) best = b;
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

    static boolean affordable(Seq<BuildPlan> plans, float share){
        Building core = player.team().core();
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) return true;
        if(core == null) return false;
        for(ItemStack s : Plan.cost(plans).toSeq()) if(core.items.get(s.item) * share < s.amount) return false;
        return true;
    }

    private static final int FREE = 1, WATER = 2, FOUL = 4, KEEP = 8;

    /** A piece of the map around what has to be covered. */
    private static class Window{
        int x0, y0, w, h;
        byte[] f;
        /** tiles of pipe to the closest water and the way there, -1 where there is none */
        short[] far;
        int[] from;

        int i(int x, int y){
            return x < x0 || y < y0 || x >= x0 + w || y >= y0 + h ? -1 : x - x0 + (y - y0) * w;
        }

        boolean is(int x, int y, int flag){
            int i = i(x, y);
            return i >= 0 && (f[i] & flag) != 0;
        }
    }

    /** A building that already holds an extinguishing liquid and gives it to whatever stands beside it. */
    private static boolean tap(@Nullable Building b){
        if(b == null || b.team != player.team() || b.liquids == null || !good(b.liquids.current())) return false;
        if(b.block instanceof LiquidRouter) return b.liquids.currentAmount() > b.block.liquidCapacity * 0.3f;
        return b.block instanceof Pump p && b.efficiency > 0 && b.liquids.currentAmount() > p.liquidCapacity * 0.3f;
    }

    /** Liquid per second that a tap can spare: what a pump makes less what stands around it uses, or what a tank could give for a quarter of a minute. */
    private static float spare(Building b){
        if(b.block instanceof LiquidRouter) return b.liquids.currentAmount() / 15f;
        float f = b instanceof Pump.PumpBuild p ? p.amount * ((Pump)b.block).pumpAmount * 60f : 0f;
        Liquid q = b.liquids.current();
        for(Building o : b.proximity) if(o.block.consumesLiquid(q)) for(var c : o.block.consumers) if(c instanceof ConsumeLiquid l && l.liquid == q) f -= l.amount * 60f / Math.max(1, o.proximity.count(x -> x.block instanceof Pump));
        return Math.max(f, 0f);
    }

    /** Beside this, a new pump or pipe would mix liquids or get something else than water. */
    private static boolean foul(Building b){
        if(b.liquids == null || !b.block.hasLiquids) return false;
        boolean carries = b.block instanceof Conduit || b.block instanceof LiquidRouter || b.block instanceof LiquidBridge || b.block instanceof LiquidJunction;
        if(b.liquids.currentAmount() > 0.1f && good(b.liquids.current())) return false;
        return carries || b.block.outputsLiquid;
    }

    private static Window look(int x0, int y0, int x1, int y1, Seq<BuildPlan> others){
        Window v = new Window();
        v.x0 = Math.max(0, x0);
        v.y0 = Math.max(0, y0);
        v.w = Math.min(world.width() - 1, x1) - v.x0 + 1;
        v.h = Math.min(world.height() - 1, y1) - v.y0 + 1;
        v.f = new byte[v.w * v.h];
        for(int y = v.y0; y < v.y0 + v.h; y++) for(int x = v.x0; x < v.x0 + v.w; x++){
            Tile t = world.rawTile(x, y);
            int f = 0;
            if(t.build == null && (t.block().alwaysReplace || t.block().isAir()) && t.floor().placeableOn && !t.floor().isDeep() && !Blaze.burns(x, y)) f |= FREE;
            //pumps stand on deep water too
            if(good(t.floor().liquidDrop) && t.build == null && t.floor().placeableOn) f |= WATER;
            //ore stays free for drills
            if(t.overlay().itemDrop != null) f |= KEEP;
            v.f[x - v.x0 + (y - v.y0) * v.w] |= f;
            Building b = t.build;
            if(b == null || b.tile != t) continue;
            boolean foul = foul(b), core = Blaze.core(b);
            if(foul || core) for(Point2 e : Edges.getEdges(b.block.size)){
                int i = v.i(b.tile.x + e.x, b.tile.y + e.y);
                if(i >= 0) v.f[i] |= foul ? FOUL : KEEP;
            }
            //where a belt or pipe ends somebody wants to go on
            if((b.block instanceof Conveyor || b.block instanceof Conduit) && b.front() == null){
                int i = v.i(b.tile.x + Geometry.d4x(b.rotation), b.tile.y + Geometry.d4y(b.rotation));
                if(i >= 0) v.f[i] |= KEEP;
            }
        }
        if(others != null) for(BuildPlan p : others) if(p.block != null && !p.breaking) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
            int i = v.i(x, y);
            if(i >= 0) v.f[i] = 0;
        }
        return v;
    }

    /** Spreads out from everything that could give water, over tiles where a pipe could lie. */
    private static void spread(Window v, int most){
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
                if(tap(world.build(nx, ny))) src = nx + ny * world.width();
                else if(v.is(nx, ny, WATER) && !v.is(nx, ny, FOUL)) wet++;
            }
            //pumps don't hand on to each other, so the pipe has to start where two of them can touch it
            if(src < 0 && wet == 0) continue;
            v.far[i] = (short)(src >= 0 || wet > 1 ? 1 : 4);
            v.from[i] = src >= 0 ? -2 - src : -1;
            open[v.far[i]].add(i);
        }
        for(int k = 1; k < most; k++) for(int m = 0; m < open[k].size; m++){
            int i = open[k].get(m), x = i % v.w + v.x0, y = i / v.w + v.y0;
            if(v.far[i] < k) continue;
            for(int d = 0; d < 4; d++){
                int n = v.i(x + Geometry.d4x(d), y + Geometry.d4y(d));
                if(n < 0 || v.far[n] >= 0 && v.far[n] <= v.far[i] + 1 || (v.f[n] & (FREE | KEEP | FOUL)) != FREE) continue;
                v.far[n] = (short)(v.far[i] + 1);
                v.from[n] = i;
                open[k + 1].add(n);
            }
        }
    }

    /**
     * The best place for one more turret.
     * @param tx tile positions x + y * width of what has to be in reach
     * @param weight how much each of them counts
     * @param from the unit that builds, null when time doesn't matter
     * @param others plans that are meant to stand already
     */
    static @Nullable Spot best(IntSeq tx, FloatSeq weight, @Nullable Unit from, Seq<BuildPlan> others, float share){
        Block pump = pump(), pipe = pipe();
        if(tx.isEmpty()) return null;
        int w = world.width();
        //many tiles close together count as one point, that is exact enough and a lot faster
        IntFloatMap cells = new IntFloatMap();
        float total = 0;
        int lx = w, ly = world.height(), hx = 0, hy = 0;
        for(int i = 0; i < tx.size; i++){
            int x = tx.get(i) % w, y = tx.get(i) / w;
            cells.increment(x / 2 + y / 2 * w, 0, weight.get(i));
            total += weight.get(i);
            lx = Math.min(lx, x);
            ly = Math.min(ly, y);
            hx = Math.max(hx, x);
            hy = Math.max(hy, y);
        }
        int n = 0;
        float[] cx = new float[cells.size], cy = new float[cells.size], cw = new float[cells.size];
        for(var e : cells.entries()){
            cx[n] = (e.key % w * 2 + 0.5f) * tilesize;
            cy[n] = (e.key / w * 2 + 0.5f) * tilesize;
            cw[n++] = e.value;
        }

        Spot best = null;
        float bestScore = 0;
        Window v = null;
        boolean hurry = from != null;
        float speed = hurry ? Math.max(from.type.buildSpeed * from.buildSpeedMultiplier, 0.1f) * state.rules.buildSpeed(from.team) : 1f;
        for(LiquidTurret t : kinds()){
            if(!affordable(Seq.with(new BuildPlan(0, 0, 0, t)), share)) continue;
            float range = t.range - 4f;
            int r = Math.min((int)(range / tilesize), 30);
            if(v == null || v.x0 > Math.max(0, lx - r - 2)){
                //a factory as big as half the map is looked at in parts anyway: around where the weight is
                v = look(lx - r - 2, ly - r - 2, hx + r + 2, hy + r + 2, others);
            }
            int want = pump == null ? 0 : Mathf.clamp(Mathf.ceil(use(t) * flowShare / (((Pump)pump).pumpAmount * 60f)), 1, 6);
            Seq<float[]> found = new Seq<>();
            int step = v.w * v.h > 12000 ? 2 : 1;
            //pipes are only worked out where nothing with water beside it reaches enough
            for(int pass = 0; pass < 2 && (pass == 0 || best == null && !found.contains(q -> q[5] > 0.6f)); pass++){
            if(pass == 1 && v.far == null) spread(v, hurry ? pipeHurry : pipeCalm);
            for(int y = v.y0; y < v.y0 + v.h; y += step) for(int x = v.x0; x < v.x0 + v.w; x += step){
                if(!clear(v, t, x, y)) continue;
                //water: 0 a tap beside it, 1 pumps beside it, 2 a pipe
                int wet = 0, far = Short.MAX_VALUE;
                float beside = 0;
                Building last = null;
                for(Point2 e : Edges.getEdges(t.size)){
                    int ex = x + e.x, ey = y + e.y, i = v.i(ex, ey);
                    if(i < 0) continue;
                    if((v.f[i] & (WATER | FOUL)) == WATER) wet++;
                    if(pass == 1 && v.far[i] > 0) far = Math.min(far, v.far[i]);
                    Building o = world.build(ex, ey);
                    if(o != last && tap(o)) beside += spare(o);
                    last = o;
                }
                float work, use = use(t), each = pump == null ? 1f : ((Pump)pump).pumpAmount * 60f, flow;
                int mode, more = 0;
                if(beside >= use * 0.5f){ work = 0; mode = 0; flow = beside; }
                else if(wet > 0 && pump != null){
                    more = Math.min(wet, Mathf.clamp(Mathf.ceil((use * flowShare - beside) / each), 1, 6));
                    work = more * pump.buildTime;
                    mode = 1;
                    flow = beside + more * each;
                }
                else if(far < Short.MAX_VALUE && pipe != null && pump != null){ work = want * pump.buildTime + far * pipe.buildTime; mode = 2; flow = want * each; }
                else continue;
                float wx = x * tilesize + t.offset, wy = y * tilesize + t.offset, cover = 0;
                for(int i = 0; i < n; i++) if(Mathf.dst2(cx[i], cy[i], wx, wy) < range * range) cover += cw[i];
                if(cover <= 0) continue;
                float secs = (work + t.buildTime) / speed / 60f + (hurry ? Math.max(0, from.dst(wx, wy) - from.type.buildRange * 0.9f) / Math.max(from.speed(), 0.1f) / 60f : 0f) + (mode == 2 ? far * 0.1f : 0.3f);
                //a fire that has been burning for eight more seconds is twice the fire; with time only the price counts
                float score = cover / total / (hurry ? 1f + secs / haste : 1f + secs / 60f) * (0.4f + 0.6f * Math.min(1f, flow / (use * flowShare)));
                if((pass == 0 || mode == 2) && (best == null || score > bestScore)) found.add(new float[]{score, x, y, mode, secs, cover / total, mode == 1 ? more : want});
            }
            }
            found.sort(f -> -f[0]);
            for(int i = 0; i < Math.min(found.size, 40); i++){
                float[] f = found.get(i);
                if(best != null && f[0] <= bestScore) break;
                Spot s = lay(v, t, pump, pipe, (int)f[1], (int)f[2], (int)f[3], (int)f[6], others);
                if(s == null || !affordable(s.plans, share)) continue;
                s.secs = f[4];
                s.covers = f[5];
                best = s;
                bestScore = f[0];
                break;
            }
        }
        return best;
    }

    private static boolean clear(Window v, Block b, int x, int y){
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++){
            int i = v.i(cx, cy);
            if(i < 0 || (v.f[i] & (FREE | KEEP)) != FREE) return false;
        }
        return true;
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
                if(pumps.size >= want || (v.f[Math.max(0, v.i(px, py))] & (WATER | FOUL)) != WATER || v.i(px, py) < 0 || Plan.whyNot(pump, px, py, 0, all) != null) continue;
                BuildPlan p = new BuildPlan(px, py, 0, pump);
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
            //from the turret back to the source; every pipe points to the one before it
            int nx = Mathf.clamp(at % v.w + v.x0, Plan.lo(t, x), Plan.hi(t, x)), ny = Mathf.clamp(at / v.w + v.y0, Plan.lo(t, y), Plan.hi(t, y));
            while(true){
                int px = at % v.w + v.x0, py = at / v.w + v.y0, rot = Structs.indexOf(Geometry.d4, new Point2(nx - px, ny - py));
                //the turret itself lies on the way
                if(px >= Plan.lo(t, x) && px <= Plan.hi(t, x) && py >= Plan.lo(t, y) && py <= Plan.hi(t, y) || rot < 0) return null;
                BuildPlan p = new BuildPlan(px, py, rot, pipe);
                if(Plan.whyNot(pipe, px, py, rot, all) != null) return null;
                pipes.add(p);
                all.add(p);
                nx = px;
                ny = py;
                if(v.from[at] < 0) break;
                at = v.from[at];
            }
            if(v.from[at] == -1){
                //pumps around the first pieces of the pipe
                for(int i = pipes.size - 1; i >= Math.max(0, pipes.size - 3); i--) for(Point2 d : Geometry.d4){
                    int px = pipes.get(i).x + d.x, py = pipes.get(i).y + d.y;
                    if(pumps.size >= want || !v.is(px, py, WATER) || v.is(px, py, FOUL) || Plan.whyNot(pump, px, py, 0, all) != null) continue;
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
