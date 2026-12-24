package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;

/**
 * Mass drivers for long ways: a short belt into the first one, relays when it is further than one shot, and a short
 * belt out of the last one. The receiver gives to every side, so it only stands where nothing but that belt takes it.
 */
public class Haul{
    /** items per second that arrive over one pair, measured in the running game (see HaulTest) */
    static final float speed = 36f;
    /** power per second each of them needs */
    static final float power = 105f;
    /** centre to centre in tiles, a little less than the game allows */
    static final float reach = 54.9f;
    /** belt tiles from which on drivers are looked at */
    static final int longWay = 70;

    static boolean can(){
        return Plan.available(Blocks.massDriver) == null;
    }

    private static class Spot{
        final int x, y;
        final float d;

        Spot(int x, int y, float d){
            this.x = x;
            this.y = y;
            this.d = d;
        }
    }

    /** Places for a driver around the ends of a port, closest first, no more than anybody looks at. */
    private static Seq<Spot> spots(Grid g, Port p, boolean receives, long bits){
        Seq<Spot> l = new Seq<>();
        IntSet seen = new IntSet();
        IntSeq now = new IntSeq(), next = new IntSeq();
        for(Port.End e : p.ends) if(g.in(e.x, e.y) && seen.add(e.x + e.y * g.w)) now.add(e.x + e.y * g.w);
        for(int d = 0; d <= 14 && l.size < most; d++){
            Slice.check();
            for(int k = 0; k < now.size; k++){
                int x = now.items[k] % g.w, y = now.items[k] / g.w;
                //room for a belt between, so that its ends keep their free tiles
                if(d >= 4 && fits(g, x, y, receives, bits)) l.add(new Spot(x, y, d));
                for(Point2 o : Geometry.d4) if(g.in(x + o.x, y + o.y) && seen.add(x + o.x + (y + o.y) * g.w)) next.add(x + o.x + (y + o.y) * g.w);
            }
            IntSeq t = now;
            now = next;
            next = t;
            next.clear();
        }
        return l;
    }

    /** pairs of every third place are tried, up to the 24th */
    private static final int most = 72;

    /** Whether a driver may stand there: nothing foreign runs into it, and it gives to nobody but its belt. */
    static boolean fits(Grid g, int x, int y, boolean receives, long bits){
        if(!g.fits(Blocks.massDriver, x, y)) return false;
        for(int cx = x - 1; cx <= x + 1; cx++) for(int cy = y - 1; cy <= y + 1; cy++) if((g.push(cx, cy, -1) & ~bits) != 0) return false;
        //one tile of air all around
        for(int i = -1; i <= 1; i++) for(int d = 0; d < 4; d++){
            int ex = x + Geometry.d4x(d) * 2 + (d % 2 == 0 ? 0 : i), ey = y + Geometry.d4y(d) * 2 + (d % 2 == 0 ? i : 0);
            if(g.at(ex, ey) != null && Flow.moves(g.at(ex, ey))) return false;
        }
        return true;
    }

    /** @return a line over drivers from a to b; its plans hold the drivers too */
    static Wire.Line far(Grid g, Port a, Port b, Block belt){
        if(!can()) throw new CmdError(Plan.available(Blocks.massDriver));
        var item = b.item != null ? b.item : a.item;
        if(item == null) throw new CmdError("mass drivers carry no liquids");
        long bits = Flow.bit(item) | a.also;
        Seq<Spot> from = spots(g, a, false, bits), to = spots(g, b, true, bits);
        if(from.isEmpty()) throw new CmdError("no room for a mass driver near " + a.name);
        if(to.isEmpty()) throw new CmdError("no room for a mass driver near " + b.name);
        CmdError no = null;
        //the closest pairs first; the belts to them have to work out too
        int tries = 0;
        for(int sum = 0; sum < 24 && tries < 6; sum++) for(int i = 0; i <= sum && tries < 6; i++){
            int fi = i * 3, ti = (sum - i) * 3;
            if(fi >= from.size || ti >= to.size) continue;
            Spot s = from.get(fi), t = to.get(ti);
            if(Math.abs(s.x - t.x) < 5 && Math.abs(s.y - t.y) < 5) continue;
            Seq<Point2> way = relays(g, s, t, bits);
            if(way == null){
                no = new CmdError("no room for relay drivers between " + a.name + " and " + b.name);
                tries++;
                continue;
            }
            tries++;
            try{
                return lay(g, a, b, belt, way);
            }catch(CmdError e){
                no = e;
            }
        }
        throw no != null ? no : new CmdError("no two places for mass drivers between " + a.name + " and " + b.name);
    }

    /** The places from the first driver to the last, with as few in between as possible. */
    private static Seq<Point2> relays(Grid g, Spot s, Spot t, long bits){
        Seq<Point2> way = Seq.with(new Point2(s.x, s.y));
        for(int hop = 0; hop < 8; hop++){
            Point2 at = way.peek();
            if(Mathf.dst(at.x, at.y, t.x, t.y) <= reach){
                way.add(new Point2(t.x, t.y));
                return way;
            }
            Point2 best = null;
            float left = Mathf.dst(at.x, at.y, t.x, t.y) - 8f;
            for(int x = at.x - 55; x <= at.x + 55; x++, Slice.check()) for(int y = at.y - 55; y <= at.y + 55; y++){
                float d = Mathf.dst(x, y, t.x, t.y);
                if(d >= left || Mathf.dst(at.x, at.y, x, y) > reach || Math.max(Math.abs(x - t.x), Math.abs(y - t.y)) < 5 || !fits(g, x, y, true, bits)) continue;
                left = d;
                best = new Point2(x, y);
            }
            if(best == null) return null;
            way.add(best);
        }
        return null;
    }

    private static Wire.Line lay(Grid g, Port a, Port b, Block belt, Seq<Point2> way){
        Grid t = new Grid(g);
        Seq<BuildPlan> drivers = new Seq<>();
        for(int i = way.size - 1; i >= 0; i--){
            Point2 p = way.get(i), n = i + 1 < way.size ? way.get(i + 1) : null;
            BuildPlan d = new BuildPlan(p.x, p.y, 0, Blocks.massDriver);
            if(n != null) d.config = new Point2(n.x - p.x, n.y - p.y);
            drivers.add(d);
            t.carried.put(Point2.pack(p.x, p.y), Flow.bit(b.item != null ? b.item : a.item) | a.also);
        }
        t.add(drivers);
        Point2 s = way.first(), r = way.peek();
        var item = b.item != null ? b.item : a.item;
        Port in = new Port("the mass driver at " + s.x + "," + s.y).item(item, 0).around(t, s.x - 1, s.y - 1, s.x + 1, s.y + 1, true, false);
        Wire.Line first = Wire.find(t, a, in, belt);
        Wire.commit(t, first);
        Port out = new Port("the mass driver at " + r.x + "," + r.y).item(item, 0).around(t, r.x - 1, r.y - 1, r.x + 1, r.y + 1, false, false);
        out.also = a.also;
        Wire.Line last = Wire.find(t, out, b, belt);
        Wire.commit(t, last);
        //whatever the receiver touches now has to be that one belt
        Flow f = t.flow();
        Flow.Node rn = f.at(r.x, r.y);
        for(Flow.Node o : f.targets(rn)) if(!last.plans.contains(p -> p.x == o.x && p.y == o.y)) throw new CmdError("the receiving driver would also give to " + o);
        Wire.Line l = new Wire.Line();
        l.item = item;
        l.also = a.also;
        l.from = first.from;
        l.to = last.to;
        l.plans.addAll(last.plans).addAll(drivers).addAll(first.plans);
        l.tiles = first.tiles + last.tiles;
        l.bridges = first.bridges + last.bridges;
        l.drivers = way.size;
        l.beside = first.beside + last.beside;
        l.cost = first.cost + last.cost + 25f * way.size;
        l.limit = Math.min(Math.min(first.limit, last.limit), speed);
        return l;
    }
}
