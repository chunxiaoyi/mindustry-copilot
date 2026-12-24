//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.distribution.*;

/** A place where a line starts or ends: free tiles beside a machine, a belt's head, a store, and which way things go there. */
public class Port{
    /** a tile the line lies on. In: the line leaves it towards d. Out: things enter it moving towards d. */
    static class End{
        final int x, y, d;
        /** what has to be built to use this end, like an unloader */
        final Seq<BuildPlan> with = new Seq<>(0);
        float cost;
        /** the piece behind it that things run through, so that two lines don't share one; 0 = none that would matter */
        int piece;
        /** what that piece carries per second, 0 = no limit worth a thought */
        float limit;
        /** the piece is the start or the end of a plastanium line, where nothing moves for a moment after every load */
        @Nullable StackConveyor start;

        End(int x, int y, int d){
            this.x = x;
            this.y = y;
            this.d = d;
        }

        End with(BuildPlan p, float cost){
            with.add(p);
            this.cost += cost;
            return this;
        }

        /** what gets through of all that belts and bridges could bring to its piece or take away from it */
        float takes(float belts, float bridges){
            float m = start != null ? Print.loads(start, belts, bridges) : belts + bridges;
            return limit > 0 ? Math.min(limit, m) : m;
        }

        @Override
        public String toString(){
            return x + "," + y + Plan.arrows[d];
        }
    }

    final String name;
    final Seq<End> ends = new Seq<>();
    @Nullable Item item;
    @Nullable Liquid liquid;
    /** wanted or given at full speed, per second */
    float rate;
    /** what the blueprint's own belt behind it can carry per second, 0 when that isn't a belt */
    float limit;
    /** what else may come out of it together with the item, as Flow.bit */
    long also;
    /** how many machines hang on it */
    int machines;
    /** the middle of a mass driver of the blueprint: things come in or leave through the air there */
    @Nullable Point2 driver;
    /** more room for lines than the blueprint's own ends have: pieces to add, and the ends that come with them */
    final Seq<Yard> yards = new Seq<>(0);
    /** containers and vaults that stand for this end, where drivers can be put right beside */
    final Seq<Building> docks = new Seq<>(0);
    /** works without it too, only slower */
    boolean optional;

    Port(String name){
        this.name = name;
    }

    Port item(Item i, float rate){
        item = i;
        this.rate = rate;
        return this;
    }

    Port liquid(Liquid l, float rate){
        liquid = l;
        this.rate = rate;
        return this;
    }

    Port end(int x, int y, int d){
        ends.add(new End(x, y, d));
        return this;
    }

    /** Every free tile around a footprint as an end. @param in whether things go into the block */
    Port around(Grid g, int x0, int y0, int x1, int y1, boolean in, boolean floats){
        for(int x = x0; x <= x1; x++){
            if(g.free(x, y0 - 1, floats)) end(x, y0 - 1, in ? 1 : 3);
            if(g.free(x, y1 + 1, floats)) end(x, y1 + 1, in ? 3 : 1);
        }
        for(int y = y0; y <= y1; y++){
            if(g.free(x0 - 1, y, floats)) end(x0 - 1, y, in ? 0 : 2);
            if(g.free(x1 + 1, y, floats)) end(x1 + 1, y, in ? 2 : 0);
        }
        return this;
    }

    Port moved(int dx, int dy){
        Port p = new Port(name);
        p.item = item;
        p.liquid = liquid;
        p.rate = rate;
        p.machines = machines;
        p.limit = limit;
        p.also = also;
        p.optional = optional;
        p.docks.addAll(docks);
        for(Yard y : yards){
            Yard n = new Yard();
            for(BuildPlan b : y.base) n.base.add(shift(b, dx, dy));
            for(Gate t : y.gates) n.gates.add(new Gate(t.plan == null ? null : shift(t.plan, dx, dy), t.ends.map(e -> shift(e, dx, dy))));
            p.yards.add(n);
        }
        if(driver != null) p.driver = new Point2(driver.x + dx, driver.y + dy);
        for(End e : ends) p.ends.add(shift(e, dx, dy));
        return p;
    }

    private static End shift(End e, int dx, int dy){
        End n = new End(e.x + dx, e.y + dy, e.d);
        n.cost = e.cost;
        n.piece = e.piece;
        n.limit = e.limit;
        n.start = e.start;
        for(BuildPlan b : e.with) n.with.add(shift(b, dx, dy));
        return n;
    }

    private static BuildPlan shift(BuildPlan b, int dx, int dy){
        BuildPlan c = b.copy();
        c.x += dx;
        c.y += dy;
        return c;
    }

    /** A piece that takes or gives for the blueprint, and the ends it has. */
    static class Gate{
        final @Nullable BuildPlan plan;
        final Seq<End> ends;

        Gate(@Nullable BuildPlan plan, Seq<End> ends){
            this.plan = plan;
            this.ends = ends;
        }
    }

    /** A few more pieces at an end of the blueprint, so that several lines fit where there was room for one. */
    static class Yard{
        final Seq<BuildPlan> base = new Seq<>();
        final Seq<Gate> gates = new Seq<>();
    }

    /** The one free end, null when there are several or none. */
    @Nullable End only(Grid g){
        End one = null;
        for(End e : ends) if(g.free(e.x, e.y, liquid != null)){
            if(one != null && (one.x != e.x || one.y != e.y)) return null;
            one = e;
        }
        return one;
    }

    /** What belts could bring to these ends, or take from them, all together. */
    private static float capacity(Grid g, Seq<End> ends){
        IntFloatMap by = new IntFloatMap();
        IntMap<End> one = new IntMap<>();
        for(End e : ends) if(g.free(e.x, e.y)){
            int k = e.piece == 0 ? -1 - Point2.pack(e.x, e.y) : e.piece;
            by.increment(k, 0f, Track.best());
            one.put(k, e);
        }
        float sum = 0;
        for(var e : by) sum += one.get(e.key).takes(e.value, 0f);
        return sum;
    }

    /** Puts a few pieces down where that gives room for as many lines as it needs, as few as will do. */
    void widen(Grid g, float need, Seq<Port> others){
        //the only way into something else stays free
        IntSet taboo = new IntSet();
        for(Port p : others) if(p != this && !p.optional && p.driver == null){
            End e = p.only(g);
            if(e != null) taboo.add(Point2.pack(e.x, e.y));
        }
        ends.removeAll(e -> taboo.contains(Point2.pack(e.x, e.y)));
        float most = capacity(g, ends);
        if(most >= need) return;
        Yard best = null;
        Seq<Gate> pick = null;
        for(Yard y : yards){
            if(y.base.contains(b -> !g.fits(b.block, b.x, b.y) || taboo.contains(Point2.pack(b.x, b.y)))) continue;
            Seq<Gate> open = new Seq<>();
            for(Gate t : y.gates) if(t.plan == null || g.fits(t.plan.block, t.plan.x, t.plan.y) && !taboo.contains(Point2.pack(t.plan.x, t.plan.y))){
                Seq<End> some = t.ends.select(e -> g.free(e.x, e.y) && !taboo.contains(Point2.pack(e.x, e.y)));
                if(some.any()) open.add(new Gate(t.plan, some));
            }
            open.sort(t -> -capacity(g, t.ends));
            for(int n = 1; n <= open.size; n++){
                Seq<Gate> some = new Seq<>(open);
                some.truncate(n);
                if(some.first().plan != null && n < 2) continue;
                float c = 0;
                for(Gate t : some) c += capacity(g, t.ends);
                if(c < most + 1f || most >= need) continue;
                most = c;
                best = y;
                pick = some;
            }
        }
        if(best == null) return;
        Seq<BuildPlan> l = new Seq<>(best.base);
        for(Gate t : pick) if(t.plan != null) l.add(t.plan);
        for(BuildPlan b : l) g.carried.put(Point2.pack(b.x, b.y), Flow.bit(item) | also);
        g.add(l);
        ends.clear();
        for(Gate t : pick) ends.addAll(t.ends);
    }

    /** What lines have already brought to a port or taken from it, and where another one could still go. */
    static class Room{
        final Port port;
        /** items per second that lines of this port carry by now */
        float got;
        private final IntFloatMap load = new IntFloatMap(), hops = new IntFloatMap();
        private final IntSet used = new IntSet();

        /** share of the port's rate that is really needed */
        private final float pace;

        Room(Port port){
            this(port, 1f);
        }

        Room(Port port, float pace){
            this.port = port;
            this.pace = pace;
        }

        float left(){
            return port.rate * pace - got;
        }

        Room copy(){
            Room r = new Room(port, pace);
            r.set(this);
            return r;
        }

        /** back to what it was, for a line that came to nothing */
        void set(Room o){
            got = o.got;
            even = o.even;
            load.clear();
            load.putAll(o.load);
            hops.clear();
            hops.putAll(o.hops);
            used.clear();
            for(var it = o.used.iterator(); it.hasNext; ) used.add(it.next());
        }

        /** Something that belts don't bring. */
        void took(float rate){
            got += rate;
        }

        void took(End e, Track.Line l){
            if(port.driver != null){
                got += l.limit;
                return;
            }
            used.add(Point2.pack(e.x, e.y));
            float before = now(e);
            (l.plans.contains(p -> p.x == e.x && p.y == e.y && p.block instanceof ItemBridge) ? hops : load).increment(e.piece, 0f, l.limit);
            got += now(e) - before;
        }

        private float now(End e){
            return e.takes(load.get(e.piece, 0f), hops.get(e.piece, 0f));
        }

        /** The port with only those ends another line can use. */
        Port open(Grid g){
            if(got == 0f && used.size == 0) return port;
            Port p = port.moved(0, 0);
            p.rate = left();
            p.ends.clear();
            if(port.driver != null) return p;
            for(End e : port.ends) if(!used.contains(Point2.pack(e.x, e.y)) && g.free(e.x, e.y) && !e.with.contains(b -> !g.free(b.x, b.y)) && gain(e) > 1.5f) p.ends.add(e);
            //the starts of a plastanium line do better when each gets the same
            float most = 0;
            for(End e : p.ends) most = Math.max(most, gain(e));
            final float top = most;
            if(even) p.ends.removeAll(e -> e.start != null && gain(e) < top - 0.5f);
            return p;
        }

        /** set to false when the end that needs a line most can't be reached */
        boolean even = true;

        private float gain(End e){
            return e.takes(load.get(e.piece, 0f) + Track.best(), hops.get(e.piece, 0f)) - now(e);
        }
    }

    Point2 middle(){
        if(ends.isEmpty()) return driver != null ? new Point2(driver.x, driver.y) : new Point2(0, 0);
        long x = 0, y = 0;
        for(End e : ends){
            x += e.x;
            y += e.y;
        }
        return new Point2((int)(x / ends.size), (int)(y / ends.size));
    }

    String what(){
        return item != null ? item.name : liquid != null ? liquid.name : "?";
    }

    @Override
    public String toString(){
        return name + " " + what() + (rate > 0 ? " " + Budget.amount(rate) + "/s" : "") + " @ " + (driver != null ? "driver " + driver.x + "," + driver.y + (ends.any() ? " or by belt" : "") : ends.isEmpty() ? "nowhere" : ends.size == 1 ? ends.first().toString() : ends.first() + " (+" + (ends.size - 1) + ")");
    }
}
