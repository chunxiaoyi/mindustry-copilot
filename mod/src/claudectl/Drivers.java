//选址走线
package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.storage.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Mass drivers for long ways. A chain starts at a driver of the blueprint, at one right beside a store with unloaders
 * between them, or at one that belts lead to; it ends at a driver of the blueprint, at one that touches a store, or at
 * one that belts lead away from. Further than one shot it goes over relays: a single driver where little is carried,
 * two side by side, one that receives and one that sends, where a single one would lose time turning around.
 */
public class Drivers{
    /** belt tiles from which on drivers are looked at */
    static final int longWay = 70;
    /** share of a pair's speed that is left when one driver has to receive and send in turns, measured (see DriveRate) */
    static final float turns = 0.58f;

    static boolean can(){
        return Plan.available(Blocks.massDriver) == null;
    }

    private static MassDriver kind(){
        return (MassDriver)Blocks.massDriver;
    }

    /** items per second one driver shoots; measured the same in the running game (see HaulTest) */
    static float speed(){
        return kind().itemCapacity * 60f / kind().reload;
    }

    /** items per second a driver hands to what stands around it, one a tick */
    static float gives(){
        return 60f;
    }

    /** centre to centre in tiles */
    static float reach(){
        return kind().range / 8f - 0.05f;
    }

    /** Where a chain starts or ends. */
    private static class Stop{
        final int x, y;
        /** what the place costs, in tiles of belt */
        float cost;
        /** items per second it can take in or give out */
        float rate;
        /** unloaders between a store and the driver */
        final Seq<BuildPlan> with = new Seq<>(0);
        /** a driver of the blueprint / needs belts to its port */
        boolean own, belts;

        Stop(int x, int y, float cost, float rate){
            this.x = x;
            this.y = y;
            this.cost = cost;
            this.rate = rate;
        }

        float dst(Stop o){
            return Mathf.dst(x, y, o.x, o.y);
        }
    }

    // ---- where one may stand ----

    /** Whether a driver may stand there: nothing foreign runs into it, and nothing beside it would take from it. @param docks stores that may */
    static boolean fits(Grid g, int x, int y, long bits, @Nullable Seq<Building> docks){
        MassDriver k = kind();
        if(!g.fits(k, x, y)) return false;
        for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++) if((g.push(cx, cy, -1) & ~bits) != 0) return false;
        for(Point2 e : Edges.getEdges(k.size)){
            Block b = g.at(x + e.x, y + e.y);
            if(b == null || !Flow.moves(b)) continue;
            if(docks != null && docks.contains(world.build(x + e.x, y + e.y))) continue;
            return false;
        }
        return true;
    }

    /** Ground that something hostile reaches is no place for a relay. */
    private static boolean exposed(int x, int y){
        return View.foes().contains(b -> b.block instanceof Turret t && b.within(x * 8f, y * 8f, t.range + 16f));
    }

    /** Places right beside a store, with one tile between for as many unloaders as the rate needs. */
    private static void docked(Grid g, Port a, Item item, float rate, long bits, Seq<Stop> out){
        MassDriver k = kind();
        if(Plan.available(Blocks.unloader) != null) return;
        float each = 60f / ((Unloader)Blocks.unloader).speed;
        int want = Math.max(1, Mathf.ceil(Math.min(rate, speed()) / each - 0.05f)), s = k.size;
        for(Building b : a.docks){
            int x0 = Plan.lo(b.block, b.tile.x), x1 = Plan.hi(b.block, b.tile.x), y0 = Plan.lo(b.block, b.tile.y), y1 = Plan.hi(b.block, b.tile.y);
            for(int d = 0; d < 4; d++) for(int o = 1 - s; o < b.block.size; o++){
                //the lower left tile of the driver, then its middle
                int lx = d == 0 ? x1 + 2 : d == 2 ? x0 - 1 - s : x0 + o, ly = d == 1 ? y1 + 2 : d == 3 ? y0 - 1 - s : y0 + o;
                int x = lx + (s - 1) / 2, y = ly + (s - 1) / 2;
                Stop p = new Stop(x, y, 0, 0);
                for(int i = Math.max(0, o); i < Math.min(b.block.size, o + s) && p.with.size < want; i++){
                    int ux = d == 0 ? x1 + 1 : d == 2 ? x0 - 1 : x0 + i, uy = d == 1 ? y1 + 1 : d == 3 ? y0 - 1 : y0 + i;
                    if(!g.free(ux, uy) || !alone(g, ux, uy, d, Flow.bit(item))) continue;
                    p.with.add(new BuildPlan(ux, uy, 0, Blocks.unloader, item));
                }
                if(p.with.isEmpty() || !fits(g, x, y, bits, null)) continue;
                p.rate = Math.min(speed(), p.with.size * each);
                out.add(p);
            }
        }
    }

    /** Whether an unloader there would only serve the driver: it gives to everything beside it and takes from everything that holds the item. */
    private static boolean alone(Grid g, int x, int y, int d, long bit){
        for(int o = 0; o < 4; o++){
            if(o == d || o == (d + 2) % 4) continue;
            Flow.Node n = g.flow().at(x + Geometry.d4x(o), y + Geometry.d4y(o));
            if(n == null || n.block instanceof StorageBlock || n.block instanceof Unloader) continue;
            if(g.takes(Blocks.unloader, x, y, o, bit) || (n.holds & bit) != 0) return false;
        }
        return true;
    }

    /** Places where a driver touches a store and hands everything right in. */
    private static void against(Grid g, Port b, long bits, Seq<Stop> out){
        MassDriver k = kind();
        int s = k.size;
        for(Building v : b.docks){
            int x0 = Plan.lo(v.block, v.tile.x), x1 = Plan.hi(v.block, v.tile.x), y0 = Plan.lo(v.block, v.tile.y), y1 = Plan.hi(v.block, v.tile.y);
            for(int d = 0; d < 4; d++) for(int o = 1 - s; o < v.block.size; o++){
                int x = (d == 0 ? x1 + 1 : d == 2 ? x0 - s : x0 + o) + (s - 1) / 2, y = (d == 1 ? y1 + 1 : d == 3 ? y0 - s : y0 + o) + (s - 1) / 2;
                if(fits(g, x, y, bits, b.docks)) out.add(new Stop(x, y, 0, gives()));
            }
        }
    }

    /** Places for a driver around the ends of a port that belts reach. */
    private static void around(Grid g, Port p, float rate, long bits, Seq<Stop> out){
        if(p.ends.isEmpty()) return;
        int x0 = Integer.MAX_VALUE, y0 = x0, x1 = -1, y1 = -1;
        for(Port.End e : p.ends){
            x0 = Math.min(x0, e.x);
            y0 = Math.min(y0, e.y);
            x1 = Math.max(x1, e.x);
            y1 = Math.max(y1, e.y);
        }
        int r = 14;
        for(int x = Math.max(1, x0 - r); x <= Math.min(g.w - 2, x1 + r); x++) for(int y = Math.max(1, y0 - r); y <= Math.min(g.h - 2, y1 + r); y++){
            float d = Float.MAX_VALUE;
            for(Port.End e : p.ends) d = Math.min(d, Math.abs(e.x - x) + Math.abs(e.y - y));
            //room for a belt between, so that its ends keep their free tiles
            if(d > r || d < 4 || !fits(g, x, y, bits, null)) continue;
            Stop s = new Stop(x, y, 8f + d, Math.min(rate, Track.best()));
            s.belts = true;
            out.add(s);
        }
    }

    /** The best few places, not all of them in one heap. */
    private static Seq<Stop> best(Seq<Stop> l, float rate, float tx, float ty){
        for(Stop s : l) s.cost += Math.max(0f, 1f - s.rate / rate) * 40f + Mathf.dst(s.x, s.y, tx, ty) * 0.4f;
        l.sort(s -> s.cost);
        Seq<Stop> few = new Seq<>();
        for(Stop s : l){
            if(few.contains(o -> o.belts == s.belts && Math.abs(o.x - s.x) < 3 && Math.abs(o.y - s.y) < 3)) continue;
            few.add(s);
            if(few.size >= 10) break;
        }
        return few;
    }

    // ---- the chain ----

    /** @return a line over drivers from a to b; its plans hold the drivers too */
    static Track.Line far(Grid g, Port a, Port b, Block belt){
        return far(g, a, b, belt, null, null);
    }

    /** @param from what is taken from a already  @param to what b gets already; both are told what this line adds */
    static Track.Line far(Grid g, Port a, Port b, Block belt, @Nullable Port.Room from, @Nullable Port.Room to){
        if(!can()) throw new CmdError(Plan.available(Blocks.massDriver));
        Item item = b.item != null ? b.item : a.item;
        if(item == null) throw new CmdError("mass drivers carry no liquids");
        long bits = Flow.bit(item) | a.also;
        float want = to != null && b.rate > 0 ? b.rate : from != null && a.rate > 0 ? a.rate : Track.best();
        want = Math.min(want, speed());
        Seq<Stop> starts = new Seq<>(), ends = new Seq<>();
        if(a.driver != null){
            Stop s = new Stop(a.driver.x, a.driver.y, 0, speed());
            s.own = true;
            starts.add(s);
        }else{
            docked(g, a, item, want, bits, starts);
            around(g, a, want, bits, starts);
        }
        if(b.driver != null){
            Stop s = new Stop(b.driver.x, b.driver.y, 0, gives());
            s.own = true;
            ends.add(s);
        }else{
            against(g, b, bits, ends);
            around(g, b, want, bits, ends);
        }
        if(starts.isEmpty()) throw new CmdError("no room for a mass driver near " + a.name);
        if(ends.isEmpty()) throw new CmdError("no room for a mass driver near " + b.name);
        Point2 am = a.middle(), bm = b.middle();
        starts = best(starts, want, bm.x, bm.y);
        ends = best(ends, want, am.x, am.y);
        Seq<Object[]> pairs = new Seq<>();
        for(Stop s : starts) for(Stop t : ends){
            if(Math.abs(s.x - t.x) < kind().size && Math.abs(s.y - t.y) < kind().size) continue;
            pairs.add(new Object[]{s, t, s.cost + t.cost + 30f * Mathf.ceil(s.dst(t) / reach())});
        }
        pairs.sort(p -> (Float)p[2]);
        CmdError no = null;
        int tries = 0, deaf = 0;
        for(Object[] p : pairs){
            if(tries >= 8 || deaf >= 3) break;
            Stop s = (Stop)p[0], t = (Stop)p[1];
            Seq<Point2[]> way = relays(g, s, t, want > speed() * turns, bits);
            if(way == null){
                no = new CmdError("no room for relay drivers between " + a.name + " and " + b.name);
                deaf++;
                continue;
            }
            tries++;
            Port.Room f = from == null ? null : from.copy(), r = to == null ? null : to.copy();
            try{
                return lay(g, a, b, belt, item, bits, s, t, way, want, from, to);
            }catch(CmdError e){
                no = e;
                if(f != null) from.set(f);
                if(r != null) to.set(r);
            }
        }
        throw no != null ? no : new CmdError("no two places for mass drivers between " + a.name + " and " + b.name);
    }

    private static class Hop{
        /** where it receives and where it sends from, the same for a single one */
        final Point2 in, out;
        final @Nullable Hop back;
        final float left;
        final int shots;

        Hop(Point2 in, Point2 out, @Nullable Hop back, float left){
            this.in = in;
            this.out = out;
            this.back = back;
            this.left = left;
            shots = back == null ? 0 : back.shots + 1;
        }
    }

    /**
     * The relays between two stops, as few as possible.
     * @param two whether they come in pairs  @return empty when one shot is enough, null when there is no way
     */
    private static @Nullable Seq<Point2[]> relays(Grid g, Stop s, Stop t, boolean two, long bits){
        float reach = reach();
        if(s.dst(t) <= reach) return new Seq<>();
        int r = (int)reach, size = kind().size;
        IntMap<Boolean> can = new IntMap<>();
        //the one that has come furthest for its number of shots goes on first; where that leads nowhere, the next one
        PriorityQueue<Hop> open = new PriorityQueue<>(Comparator.comparingDouble(h -> h.shots + h.left / reach));
        open.add(new Hop(null, new Point2(s.x, s.y), null, s.dst(t)));
        IntSet seen = new IntSet();
        IntSet looked = new IntSet();
        for(int n = 0; n < 300 && !open.isEmpty(); ){
            Hop h = open.poll();
            if(h.back != null && h.left <= reach){
                Seq<Point2[]> way = new Seq<>();
                for(; h.back != null; h = h.back) way.add(h.in.equals(h.out) ? new Point2[]{h.in} : new Point2[]{h.in, h.out});
                way.reverse();
                return way;
            }
            //from close by it looks the same
            if(h.shots >= 14 || !looked.add(Point2.pack(h.out.x / 6, h.out.y / 6))) continue;
            n++;
            for(int x = h.out.x - r; x <= h.out.x + r; x += 2) for(int y = h.out.y - r; y <= h.out.y + r; y += 2){
                //on one lattice for all of them, so that nobody looks at the same place twice
                int cx = x - Math.floorMod(x, 2), cy = y - Math.floorMod(y, 2), k = Point2.pack(cx, cy);
                float left = Mathf.dst(cx, cy, t.x, t.y);
                if(!g.in(cx, cy) || seen.contains(k) || Mathf.dst(cx, cy, h.out.x, h.out.y) > reach || left > h.left + reach / 3f) continue;
                if(!clear(g, can, cx, cy, s, t, bits)) continue;
                seen.add(k);
                if(!two){
                    open.add(new Hop(new Point2(cx, cy), new Point2(cx, cy), h, left));
                    continue;
                }
                //the sender of the pair stands on the far side
                for(int d = 0; d < 4; d++){
                    int ox = cx + Geometry.d4x(d) * size, oy = cy + Geometry.d4y(d) * size;
                    float l = Mathf.dst(ox, oy, t.x, t.y);
                    if(l < left && clear(g, can, ox, oy, s, t, bits)) open.add(new Hop(new Point2(cx, cy), new Point2(ox, oy), h, l));
                }
            }
        }
        return null;
    }

    private static boolean clear(Grid g, IntMap<Boolean> can, int x, int y, Stop s, Stop t, long bits){
        int k = Point2.pack(x, y);
        Boolean b = can.get(k);
        if(b == null) can.put(k, b = apart(x, y, s) && apart(x, y, t) && fits(g, x, y, bits, null) && !exposed(x, y));
        return b;
    }

    private static boolean apart(int x, int y, Stop s){
        return Math.max(Math.abs(x - s.x), Math.abs(y - s.y)) > kind().size + 1;
    }

    private static Track.Line lay(Grid g, Port a, Port b, Block belt, Item item, long bits, Stop s, Stop t, Seq<Point2[]> way, float want, @Nullable Port.Room from, @Nullable Port.Room to){
        Grid try1 = new Grid(g);
        //from the far end: every driver, and what it is aimed at
        Seq<BuildPlan> drivers = new Seq<>();
        Point2 aim = new Point2(t.x, t.y);
        if(!t.own) drivers.add(new BuildPlan(t.x, t.y, 0, kind()));
        for(int i = way.size - 1; i >= 0; i--){
            Point2[] p = way.get(i);
            Point2 out = p[p.length - 1];
            if(p.length > 1) drivers.add(new BuildPlan(p[0].x, p[0].y, 0, kind()));
            drivers.add(new BuildPlan(out.x, out.y, 0, kind(), new Point2(aim.x - out.x, aim.y - out.y)));
            aim = p[0];
        }
        drivers.add(new BuildPlan(s.x, s.y, 0, kind(), new Point2(aim.x - s.x, aim.y - s.y)));
        for(BuildPlan p : drivers) try1.carried.put(Point2.pack(p.x, p.y), bits);
        for(BuildPlan p : s.with) try1.carried.put(Point2.pack(p.x, p.y), bits);
        try1.add(drivers);
        try1.add(s.with);

        Track.Line l = new Track.Line();
        l.item = item;
        l.also = a.also;
        l.drivers = drivers.size;
        float chain = speed() * (way.contains(p -> p.length == 1) ? turns : 1f);
        Seq<BuildPlan> out = new Seq<>(), in = new Seq<>();
        //belts out of the last one, as many as it takes
        float gave = t.belts ? 0f : gives();
        if(t.belts){
            Port.Room room = to != null ? to : new Port.Room(b);
            float before = room.got;
            for(int i = 0; i < 5 && (i == 0 || gave < Math.min(want, chain) * 0.92f); i++){
                Port open = room.open(try1);
                if(open.ends.isEmpty()) break;
                Port near = new Port("the mass driver at " + t.x + "," + t.y).item(item, 0).around(try1, Plan.lo(kind(), t.x), Plan.lo(kind(), t.y), Plan.hi(kind(), t.x), Plan.hi(kind(), t.y), false, false);
                near.also = a.also;
                Track.Line w;
                try{
                    w = Track.find(try1, near, open, belt);
                }catch(CmdError e){
                    if(i == 0) throw e;
                    break;
                }
                add(l, w, out);
                Track.commit(try1, w);
                l.to = w.to;
                if(to == null) gave += w.limit;
                else{
                    room.took(w.to, w);
                    gave = room.got - before;
                }
            }
        }
        float got = s.belts ? 0f : s.own ? chain : s.rate;
        if(s.belts){
            Port.Room room = from != null ? from : new Port.Room(a);
            for(int i = 0; i < 4 && (i == 0 || got < Math.min(want, chain) * 0.92f); i++){
                Port open = i == 0 ? a : room.open(try1);
                if(open.ends.isEmpty() || i > 0 && a.docks.isEmpty() && from == null) break;
                Port near = new Port("the mass driver at " + s.x + "," + s.y).item(item, 0).around(try1, Plan.lo(kind(), s.x), Plan.lo(kind(), s.y), Plan.hi(kind(), s.x), Plan.hi(kind(), s.y), true, false);
                Track.Line w;
                try{
                    w = Track.find(try1, open, near, belt);
                }catch(CmdError e){
                    if(i == 0) throw e;
                    break;
                }
                add(l, w, in);
                Track.commit(try1, w);
                l.from = w.from;
                got += w.limit;
                room.took(w.from, w);
            }
        }
        if(l.from == null) l.from = new Port.End(s.x, s.y, 0);
        if(l.to == null) l.to = new Port.End(t.x, t.y, 0);
        //whatever the last one touches now has to be those belts or the store it stands at
        if(!t.own){
            Flow f = try1.flow();
            Flow.Node rn = f.at(t.x, t.y);
            for(Flow.Node o : f.targets(rn)) if(!out.contains(p -> p.x == o.x && p.y == o.y) && !(b.docks.contains(o.build) && !t.belts)) throw new CmdError("the receiving driver would also give to " + o);
        }
        l.plans.addAll(out).addAll(drivers).addAll(in).addAll(s.with);
        l.cost += 25f * drivers.size + 1f * s.with.size;
        l.limit = Math.min(Math.min(got, gave), chain);
        if(!t.belts && to != null) to.took(l.limit);
        if(!s.belts && from != null) from.took(l.limit);
        return l;
    }

    private static void add(Track.Line l, Track.Line w, Seq<BuildPlan> to){
        to.addAll(w.plans);
        l.tiles += w.tiles;
        l.bridges += w.bridges;
        l.beside += w.beside;
        l.cost += w.cost;
    }
}
