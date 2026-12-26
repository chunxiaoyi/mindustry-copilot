package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;

/**
 * A grid that was shot apart: one half may have all the generators and the other all the reactors, and nothing the processors
 * do gets the dark half going again. This remembers what was one grid, and when one part has no power while another has as much
 * to spare as the first needs, it hooks them together again: by a laser between two buildings that stand, or with a few new nodes.
 * What somebody took apart by hand, and what was never one, stays apart, unless nobody else is here to ask.
 */
class Rejoin{
    /** the part that has power must have this much more than the other one needs */
    static final float over = 1.02f;
    /** ticks without power before parts that were never seen as one are joined, with nobody else in the game */
    static final int patience = 60 * 60;
    static final int maxNodes = 6;

    /** by building: the family of grids it belongs to; families that turned out to be one point to each other */
    private final IntIntMap family = new IntIntMap(), up = new IntIntMap();
    private final IntIntMap roots = new IntIntMap();
    private final Seq<PowerGraph> graphs = new Seq<>();
    private int families;
    private double darkSince = -1, next;
    /** where and when parts were joined, to wait longer each time when it doesn't last there */
    private final Seq<double[]> joined = new Seq<>();
    /** parts that couldn't be joined: a building of each, until when to leave it alone, how long that was, so that the others get their turn */
    private final IntMap<double[]> vain = new IntMap<>();
    private @Nullable Building from, to;
    private @Nullable String key;

    void reset(){
        family.clear();
        up.clear();
        roots.clear();
        graphs.clear();
        joined.clear();
        families = 0;
        darkSince = -1;
        next = 0;
        from = to = null;
        key = null;
        vain.clear();
        guns.clear();
        gunsAt = -1e9;
    }

    /** Somebody took a line down or cut a laser: from here on, what is apart is meant to be. */
    private void parted(){
        family.clear();
        up.clear();
        families = 0;
    }

    void listen(){
        Events.on(ConfigEvent.class, e -> {
            if(player==null || e.player == null || e.tile == null || e.tile.team != player.team() || !(e.tile.block instanceof PowerNode) || !(e.value instanceof Integer i)) return;
            Building o = world.build(i);
            if(o != null && !Wire.linked(e.tile, o)) parted();
        });
        Events.on(BlockBuildBeginEvent.class, e -> {
            if(player==null || !e.breaking || e.team != player.team() || e.unit == null || !e.unit.isPlayer() || !(e.tile.build instanceof ConstructBlock.ConstructBuild c)) return;
            Block b = c.current;
            if(b != null && b.hasPower && (b instanceof PowerNode || b.outputsPower || b.conductivePower || b instanceof PowerDiode)) parted();
        });
    }

    private int top(int f){
        for(int o; (o = up.get(f, 0)) != 0; ) f = o;
        return f;
    }

    /** Which grids there are and which of them were one. In one go, a grid must not change halfway. */
    void look(){
        roots.clear();
        graphs.clear();
        for(Building b : player.team().data().buildings){
            if(b.power == null || b.power.graph == null || !b.isValid() || !b.block.connectedPower) continue;
            int g = b.power.graph.getID(), f = family.get(b.id, 0), r = roots.get(g, 0);
            if(f != 0) f = top(f);
            if(r != 0) r = top(r);
            if(r == 0){
                graphs.add(b.power.graph);
                r = f == 0 ? ++families : f;
                roots.put(g, r);
            }else if(f != 0 && f != r) up.put(f, r);
            if(f != r) family.put(b.id, r);
        }
    }

    private static float need(PowerGraph g){
        return g.getLastScaledPowerOut() * 60f;
    }

    private static float made(PowerGraph g){
        return g.getLastScaledPowerIn() * 60f;
    }

    private static boolean dark(PowerGraph g){
        return need(g) > 60f && made(g) < need(g) * 0.9f && g.getLastPowerStored() <= g.getLastCapacity() * 0.1f + 1f;
    }

    /** Whether something is asked for under this key, so that it isn't taken off the board as a processor nobody wants. */
    boolean asks(String k){
        return k.equals(key);
    }

    void round(Algo by, Board board){
        if(key != null){
            Board.Need n = board.get(key);
            boolean gone = from == null || to == null || !from.isValid() || !to.isValid();
            if(!gone && from.power.graph == to.power.graph){
                Auto.log(by.name, "the grids at " + at(from) + " and " + at(to), "are one again");
                note(from, to);
                Works.withdraw(n);
                key = null;
            }else if(gone || n == null || !n.plans.contains(p -> world.build(p.x, p.y) == null || world.build(p.x, p.y).block != p.block)){
                //one end was shot, or the nodes stand and don't hold what they should: look again
                Works.withdraw(n);
                key = null;
                next = state.tick + 300;
            }
            return;
        }
        if(state.tick < next) return;
        next = state.tick + 60;
        PowerGraph low = null, high = null;
        boolean own = false;
        for(PowerGraph g : graphs) if(dark(g) && (low == null || need(g) > need(low)) && !waits(g)){
            PowerGraph best = null;
            boolean kin = false;
            for(PowerGraph o : graphs){
                if(o == g || made(o) - need(o) + made(g) < need(g) * over || made(o) < need(o)) continue;
                boolean same = top(roots.get(o.getID(), 0)) == top(roots.get(g.getID(), 0));
                if(best == null || same && !kin || same == kin && made(o) - need(o) > made(best) - need(best)){
                    best = o;
                    kin = same;
                }
            }
            if(best == null) continue;
            low = g;
            high = best;
            own = kin;
        }
        if(low == null){
            darkSince = -1;
            return;
        }
        if(darkSince < 0) darkSince = state.tick;
        if(!own && (Role.now != Role.ALONE || state.tick - darkSince < patience)) return;
        joined.removeAll(t -> state.tick - t[2] > 60 * 60 * 5);
        String what = "no power at " + at(low.all.first()) + ", short " + (int)(need(low) - made(low)) + "/s, and " + (int)(made(high) - need(high)) + "/s to spare on the grid at " + at(high.all.first());
        if(laser(by, low, high, what)) return;
        if(row(by, board, low, high, what)) return;
        if(!low.all.isEmpty() && vain(low, 20)) Auto.log(by.name, what, "no way found to join them");
    }

    /** Leaves this one alone for a while, twice as long each time, at most five minutes. @return true the first time */
    private boolean vain(PowerGraph g, double seconds){
        double[] v = null;
        for(Building b : g.all) if((v = vain.get(b.id)) != null) break;
        double wait = v == null ? seconds * 60 : Math.min(v[1] * 2, 60 * 300);
        for(var i = vain.entries().iterator(); i.hasNext(); ) if(state.tick - i.next().value[0] > 60 * 600) i.remove();
        vain.put(g.all.first().id, new double[]{state.tick + wait, wait});
        return v == null;
    }

    private boolean waits(PowerGraph g){
        if(vain.isEmpty()) return false;
        for(Building b : g.all){
            double[] v = vain.get(b.id);
            if(v != null && state.tick < v[0]) return true;
        }
        return false;
    }

    private void note(Building a, Building b){
        joined.add(new double[]{(a.x + b.x) / 2f, (a.y + b.y) / 2f, state.tick});
    }

    /** Joined around there before and it didn't hold: they are shooting at it. Twenty seconds the first time, then twice as long each time. */
    private boolean early(Building a, Building b){
        return early(a, b, state.tick);
    }

    private boolean early(Building a, Building b, double when){
        int n = 0;
        double last = 0;
        for(double[] t : joined) if(Mathf.dst((float)t[0], (float)t[1], (a.x + b.x) / 2f, (a.y + b.y) / 2f) < 20 * tilesize){
            n++;
            last = Math.max(last, t[2]);
        }
        return n > 0 && when - last < (20 << Math.min(n - 1, 3)) * 60;
    }

    /** Until it may be tried there again the others have their turn. */
    private void pause(PowerGraph g, Building a, Building b){
        double until = state.tick + 60;
        while(until < state.tick + 60 * 160 && early(a, b, until)) until += 300;
        vain.put(g.all.first().id, new double[]{until, 60 * 10});
    }

    private static String at(Building b){
        return b.tile.x + "," + b.tile.y;
    }

    /** Whether a laser may end there. */
    private static boolean hook(Building b){
        return b.isValid() && b.block.connectedPower && !b.block.insulated && !(b.block instanceof PowerDiode)
            && (b.block instanceof PowerNode n ? b.power.links.size < n.maxNodes : b.block.consumesPower || b.block.outputsPower);
    }

    /** Whether it is over while we were looking: an end is gone or they are one already. Then it is looked at anew. */
    private static boolean settled(PowerGraph low, Building a, Building b){
        return low.all.isEmpty() || !hook(a) || !hook(b) || a.power.graph == b.power.graph;
    }

    /** Two that stand and reach each other. */
    private boolean laser(Algo by, PowerGraph low, PowerGraph high, String what){
        Building a = null, b = null;
        float best = Float.MAX_VALUE;
        //every node against everything on the other side is a lot on a big base: spread over frames, on lists that don't change meanwhile
        Seq<Building> l = low.all.select(Rejoin::hook), h = high.all.select(Rejoin::hook);
        for(int side = 0; side < 2; side++){
            Seq<Building> from = side == 0 ? l : h, to = side == 0 ? h : l;
            for(int i = 0; i < from.size; i++){
                Building n = from.get(i);
                if(!(n.block instanceof PowerNode k)) continue;
                Slice.breathe();
                if(!hook(n)) continue;
                for(int j = 0; j < to.size; j++){
                    Building o = to.get(j);
                    float d = n.dst2(o);
                    if(d >= best || !Mathf.within(n.x, n.y, o.x, o.y, (k.laserRange + o.block.size + k.size) * tilesize) || !hook(o) || !k.linkValid(n, o, true) || PowerNode.insulated(n, o)) continue;
                    best = d;
                    a = n;
                    b = o;
                }
            }
        }
        if(a == null) return false;
        if(settled(low, a, b)) return true;
        if(early(a, b)){
            pause(low, a, b);
            return true;
        }
        next = state.tick + 300;
        if(Wire.want(a, b, true)) Auto.log(by.name, what, "linked " + a.block.name + "@" + at(a) + " and " + b.block.name + "@" + at(b));
        note(a, b);
        return true;
    }

    private static class Row{
        PowerNode block;
        final Seq<BuildPlan> plans = new Seq<>();
        float price = Float.MAX_VALUE;
    }

    /** New nodes from one to the other, the cheapest kind that does it. */
    private boolean row(Algo by, Board board, PowerGraph low, PowerGraph high, String what){
        Seq<Building> l = low.all.select(Rejoin::hook), h = high.all.select(Rejoin::hook);
        //the nearest pairs, each end once
        Seq<Building[]> pairs = new Seq<>();
        for(int i = 0; i < l.size; i++){
            Building a = l.get(i), near = null;
            Slice.breathe();
            float d = Float.MAX_VALUE;
            for(int j = 0; j < h.size; j++){
                Building b = h.get(j);
                float to = a.dst2(b);
                if(to >= d) continue;
                d = to;
                near = b;
            }
            if(near != null) pairs.add(new Building[]{a, near});
        }
        if(pairs.isEmpty()) return false;
        pairs.sort(p -> p[0].dst2(p[1]));
        Row best = null;
        Building[] ends = null;
        //never more than what gets its power back is worth
        float worth = low.all.sumf(b -> Power.price(b.block));
        for(int i = 0, tried = 0; i < pairs.size && tried < 12; i += Math.max(1, i / 3), tried++){
            Slice.breathe();
            Building[] p = pairs.get(i);
            if(!p[0].isValid() || !p[1].isValid()) continue;
            for(Block k : content.blocks()) if(k instanceof PowerNode n && n.laserRange > 0 && Plan.available(k) == null){
                Row r = row(n, p[0], p[1], best == null ? worth : best.price);
                if(r == null) continue;
                best = r;
                ends = p;
            }
        }
        if(best == null) return false;
        if(settled(low, ends[0], ends[1])) return true;
        if(early(ends[0], ends[1])){
            pause(low, ends[0], ends[1]);
            return true;
        }
        next = state.tick + 300;
        from = ends[0];
        to = ends[1];
        BuildPlan first = best.plans.first();
        key = "power:join " + first.x + "," + first.y;
        //the dark half may hold what everything else hangs on
        Board.Need n = board.post(by.name, key, Board.Kind.BUILD, first.x, first.y, 90, 120, best.plans.size + " " + best.block.name + " to join two grids that were shot apart: " + what);
        n.plans.addAll(best.plans);
        Auto.log(by.name, what, "asked for " + best.plans.size + " " + best.block.name + " between " + at(from) + " and " + at(to));
        return true;
    }

    /** One kind of node along the straight line; null when it can't be done or costs more than that. */
    private static @Nullable Row row(PowerNode k, Building a, Building b, float most){
        float reach = k.laserRange * tilesize, len = Math.max(0f, a.dst(b) - (a.block.size + b.block.size) * tilesize / 2f);
        for(int n = Math.max(1, Mathf.ceil(len / (reach * 0.9f)) - 1); n <= maxNodes; n++){
            float price = Power.price(k) * n;
            if(price >= most || !paid(k, n)) return null;
            Row r = new Row();
            r.block = k;
            r.price = price;
            for(int i = 1; i <= n; i++){
                float f = i / (n + 1f);
                BuildPlan p = near(k, Mathf.lerp(a.x, b.x, f), Mathf.lerp(a.y, b.y, f), i == 1 ? a : null, i == n ? b : null, r.plans);
                if(p == null) break;
                r.plans.add(p);
            }
            if(r.plans.size < n) continue;
            //both ends of every laser are written down: the one that is built first can't point at the other yet
            for(int i = 0; i < n; i++){
                BuildPlan p = r.plans.get(i);
                Seq<Point2> to = new Seq<>();
                to.add(i == 0 ? new Point2(a.tile.x - p.x, a.tile.y - p.y) : new Point2(r.plans.get(i - 1).x - p.x, r.plans.get(i - 1).y - p.y));
                to.add(i == n - 1 ? new Point2(b.tile.x - p.x, b.tile.y - p.y) : new Point2(r.plans.get(i + 1).x - p.x, r.plans.get(i + 1).y - p.y));
                p.config = to.toArray(Point2.class);
            }
            return r;
        }
        return null;
    }

    private static boolean paid(Block k, int n){
        if(state.rules.infiniteResources) return true;
        if(player.team().core() == null) return false;
        for(ItemStack i : k.requirements) if(player.team().core().items.get(i.item) < i.amount * n * state.rules.buildCostMultiplier) return false;
        return true;
    }

    /** Free ground close to a point from which the last node, or the ends, can be reached. */
    private static @Nullable BuildPlan near(PowerNode k, float wx, float wy, @Nullable Building a, @Nullable Building b, Seq<BuildPlan> before){
        int cx = World.toTile(wx - k.offset), cy = World.toTile(wy - k.offset), r = Mathf.ceil(k.laserRange * 0.4f) + 1;
        BuildPlan best = null;
        float cost = Float.MAX_VALUE;
        for(int d = 0; d <= r && d * 0.1f < cost; d++) for(int x = cx - d; x <= cx + d; x++) for(int y = cy - d; y <= cy + d; y++){
            if(Math.max(Math.abs(x - cx), Math.abs(y - cy)) != d) continue;
            Slice.breathe();
            Tile t = world.tile(x, y);
            if(t == null || t.build != null || Plan.whyNot(k, x, y, 0, before) != null) continue;
            float px = x * tilesize + k.offset, py = y * tilesize + k.offset;
            if(a != null && !Volt.reaches(k, px, py, a.block, a.tile.x, a.tile.y) || b != null && !Volt.reaches(k, px, py, b.block, b.tile.x, b.tile.y)) continue;
            if(a != null && PowerNode.insulated(x, y, a.tile.x, a.tile.y) || b != null && PowerNode.insulated(x, y, b.tile.x, b.tile.y)) continue;
            BuildPlan l = before.isEmpty() ? null : before.peek();
            if(l != null && (!Volt.reaches(k, px, py, k, l.x, l.y) || PowerNode.insulated(x, y, l.x, l.y))) continue;
            float v = Power.land(k, x, y, none) + d * 0.1f;
            if(v >= cost || v >= Power.dear || Role.busy(k, x, y) || Auto.board.claimed(k, x, y, "power") != null) continue;
            cost = v;
            best = new BuildPlan(x, y, 0, k);
        }
        return best;
    }

    private static final Power.Grid none = new Power.Grid();

    /** turrets of enemy bases that shoot at buildings: where they are, how far they reach, looked up every two seconds */
    private static final Seq<float[]> guns = new Seq<>();
    private static double gunsAt = -1e9;

    /** Where a turret of an enemy base would break it again, or the blast that comes with every wave. What bursts reaches further than the turret. */
    static boolean shot(Block k, float x, float y){
        if(state.rules.waves && state.hasSpawns()) for(Tile t : spawner.getSpawns()) if(Mathf.within(x, y, t.worldx(), t.worldy(), state.rules.dropZoneRadius + k.size * tilesize)) return true;
        if(state.tick < gunsAt || state.tick - gunsAt > 120){
            gunsAt = state.tick;
            guns.clear();
            for(var d : state.teams.present) if(d.team != player.team() && d.team != Team.derelict)
                for(Building g : d.buildings) if(g.block instanceof Turret t && t.targetGround && t.targetBlocks && !(state.rules.fog && g.inFogTo(player.team()))) guns.add(new float[]{g.x, g.y, reach(t)});
        }
        for(float[] g : guns) if(Mathf.within(x, y, g[0], g[1], g[2] + k.size * tilesize / 2f)) return true;
        return false;
    }

    /** as far as it hurts with the best it can be loaded with */
    private static float reach(Turret t){
        var ammo = t instanceof ItemTurret i ? i.ammoTypes.values() : t instanceof LiquidTurret i ? i.ammoTypes.values() : t instanceof ContinuousLiquidTurret i ? i.ammoTypes.values() : null;
        float more = 0f;
        if(ammo != null) for(BulletType a : ammo) more = Math.max(more, a.rangeChange + (a.splashDamage > 0f && a.collidesGround ? a.splashDamageRadius + tilesize : 0f));
        return t.range + more;
    }
}
