package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.type.*;

/** A place where a line starts or ends: free tiles beside a machine, a belt's head, a store, and which way things go there. */
public class Port{
    /** a tile the line lies on. In: the line leaves it towards d. Out: things enter it moving towards d. */
    static class End{
        final int x, y, d;
        /** what has to be built to use this end, like an unloader */
        final Seq<BuildPlan> with = new Seq<>(0);
        float cost;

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
        for(End e : ends){
            End n = new End(e.x + dx, e.y + dy, e.d);
            n.cost = e.cost;
            for(BuildPlan b : e.with){
                BuildPlan c = b.copy();
                c.x += dx;
                c.y += dy;
                n.with.add(c);
            }
            p.ends.add(n);
        }
        return p;
    }

    Point2 middle(){
        if(ends.isEmpty()) return new Point2(0, 0);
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
        return name + " " + what() + (rate > 0 ? " " + Budget.amount(rate) + "/s" : "") + " @ " + (ends.isEmpty() ? "nowhere" : ends.size == 1 ? ends.first().toString() : ends.first() + " (+" + (ends.size - 1) + ")");
    }
}
