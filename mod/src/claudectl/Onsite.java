package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * A small plant right beside its ore: drills on both sides of a belt, the machine at the belt's end, and one belt that
 * brings the product home. As many drills as the machine eats, neither more nor less, and what comes home is half as much
 * as what was dug, so the long way needs one belt where the ore would need two.
 */
final class Onsite{
    final Seq<BuildPlan> plans = new Seq<>();
    final GenericCrafter machine;
    final Item in, out;
    final Drill drill;
    /** a minute: what the drills dig, what the machine eats, what comes home */
    final float dug, eaten, made;
    final int drills, x, y, home;

    /** What a machine takes of its one ore a minute, 0 when it needs anything else. */
    static float eats(GenericCrafter m){
        ItemStack q = ore(m);
        return q == null ? 0 : q.amount * 3600f / m.craftTime;
    }

    static @Nullable ItemStack ore(GenericCrafter m){
        ItemStack one = null;
        for(Consume c : m.consumers){
            if(c.optional) continue;
            if(!(c instanceof ConsumeItems i) || i.items.length != 1 || one != null) return null;
            one = i.items[0];
        }
        return one;
    }

    /** How many drills with all their tiles on ore keep one machine busy. */
    static int balanced(GenericCrafter m, Drill d){
        ItemStack q = ore(m);
        return q == null ? 0 : Math.max(1, Mathf.ceil(eats(m) / full(d, q.item) - 0.12f));
    }

    static float full(Drill d, Item i){
        return 3600f / d.getDrillTime(i) * d.size * d.size;
    }

    Onsite(GenericCrafter m, @Nullable Drill d, int nearX, int nearY, int radius, int tx, int ty, float least){
        ItemStack q = ore(m);
        if(q == null || m.outputItems == null || m.outputItems.length != 1) throw new CmdError(m.name + " needs more than one ore, use a blueprint for it");
        String av = Plan.available(m);
        if(av != null) throw new CmdError(av);
        machine = m;
        in = q.item;
        out = m.outputItems[0].item;
        if(d == null) for(Block b : content.blocks()) if(b instanceof Drill k && k.consPower == null && k.tier >= in.hardness && Plan.available(k) == null && Plan.pays(k, balanced(m, k)) && (d == null || k.tier > d.tier)) d = k;
        if(d == null) throw new CmdError("no drill that needs no power and that the core can pay digs " + in.name);
        drill = d;
        eaten = eats(m);
        float tile = 3600f / d.getDrillTime(in);

        //poor places need a drill or two more for the same
        int n = balanced(m, d);
        Plan.Mine mine = null;
        for(int more = 0; more <= 3; more++){
            Plan.Mine k = Plan.mine(in, d, Blocks.conveyor, n + more, nearX, nearY, radius, tx, ty);
            if(mine == null || k.ore > mine.ore) mine = k;
            if(mine.ore * tile >= eaten * 0.9f) break;
        }
        if(mine.ore * tile < eaten * least) throw new CmdError("the " + in.name + " there would keep " + m.name + " busy only " + Math.round(100 * mine.ore * tile / eaten) + "% of the time (least=" + least + ")");

        Best best = null;
        String err = null;
        for(int flip = 0; flip < 2; flip++) for(int far = 0; far <= 4; far++){
            if(best != null && far > 0) break;
            for(int side = 0; side < m.size; side++){
                try{
                    Best b = lay(mine, flip == 0, far, side, tx, ty);
                    if(b != null && (best == null || b.cost < best.cost)) best = b;
                }catch(CmdError e){
                    err = e.getMessage();
                }
            }
        }
        if(best == null) throw new CmdError("no room for " + m.name + " beside the " + in.name + " at " + mine.bx1 + "," + mine.by1 + (err == null ? "" : ": " + err));
        plans.addAll(best.plans);
        x = best.x;
        y = best.y;
        home = best.home;
        drills = mine.drills.size;
        dug = mine.ore * tile;
        made = Math.min(1f, dug / eaten) * m.outputItems[0].amount * 3600f / m.craftTime;
    }

    private static final class Best{
        final Seq<BuildPlan> plans = new Seq<>();
        float cost;
        int x, y, home;
    }

    /** @param far tiles between the last drill and the machine  @param side how far the machine sticks out to one side */
    private @Nullable Best lay(Plan.Mine mine, boolean up, int far, int side, int tx, int ty){
        int dir = mine.vertical ? (up ? 1 : 3) : (up ? 0 : 2), dx = Geometry.d4x(dir), dy = Geometry.d4y(dir);
        int ex = up ? mine.bx2 : mine.bx1, ey = up ? mine.by2 : mine.by1;
        Best b = new Best();
        for(int px = mine.bx1; px <= mine.bx2; px++) for(int py = mine.by1; py <= mine.by2; py++) b.plans.add(new BuildPlan(px, py, dir, Blocks.conveyor));
        for(int i = 0; i < far; i++){
            ex += dx;
            ey += dy;
            if(world.tile(ex, ey) == null || world.build(ex, ey) != null || Plan.whyNot(Blocks.conveyor, ex, ey, 0, null) != null) return null;
            b.plans.add(new BuildPlan(ex, ey, dir, Blocks.conveyor));
        }
        //the square of the machine: its near edge right in front of the belt
        int s = machine.size, fx = ex + dx, fy = ey + dy;
        int x0 = dx > 0 ? fx : dx < 0 ? fx - s + 1 : fx - side, y0 = dy > 0 ? fy : dy < 0 ? fy - s + 1 : fy - side;
        b.x = x0 + (s - 1) / 2;
        b.y = y0 + (s - 1) / 2;
        for(BuildPlan p : mine.drills) if(Plan.lo(p.block, p.x) < x0 + s && Plan.hi(p.block, p.x) >= x0 && Plan.lo(p.block, p.y) < y0 + s && Plan.hi(p.block, p.y) >= y0) return null;
        if(Plan.whyNot(machine, b.x, b.y, 0, null) != null) return null;
        if(Plan.pushes(machine, b.x, b.y)) return null;
        b.plans.addAll(mine.drills);
        b.plans.add(new BuildPlan(b.x, b.y, 0, machine));

        //the way home must not pass a drill, it would take ore along
        Seq<BuildPlan> avoid = new Seq<>(b.plans);
        IntSet rim = new IntSet();
        for(BuildPlan p : mine.drills) for(Point2 e : Edges.getEdges(p.block.size)){
            int rx = p.x + e.x, ry = p.y + e.y;
            if(world.tile(rx, ry) != null && rim.add(Point2.pack(rx, ry))) avoid.add(new BuildPlan(rx, ry, 0, Blocks.conveyor));
        }
        Seq<Point2> doors = new Seq<>();
        for(Point2 e : Edges.getEdges(s)){
            int rx = b.x + e.x, ry = b.y + e.y;
            if(rx == ex && ry == ey || rim.contains(Point2.pack(rx, ry)) || world.tile(rx, ry) == null || world.build(rx, ry) != null) continue;
            doors.add(new Point2(rx, ry));
        }
        doors.sort(p -> Mathf.dst2(p.x, p.y, tx, ty));
        Plan.Route way = null;
        Point2 door = null;
        String err = null;
        for(int i = 0; i < Math.min(5, doors.size); i++){
            Point2 p = doors.get(i);
            try{
                Plan.Route r = Plan.route(Blocks.conveyor, p.x, p.y, tx, ty, avoid, out, (Math.abs(p.x - tx) + Math.abs(p.y - ty)) * 3f + 60f);
                if(way == null || r.cost < way.cost){
                    way = r;
                    door = p;
                }
            }catch(CmdError e){
                err = e.getMessage();
            }
        }
        if(way == null) throw new CmdError(err == null ? "its product has no way out" : err);
        way = Plan.neat(Blocks.conveyor, door.x, door.y, tx, ty, avoid, out, way);
        b.plans.addAll(way.plans);
        b.home = way.length;
        b.cost = way.cost + far;
        return b;
    }

    @Override public String toString(){
        return machine.name + " at " + x + "," + y + " with " + drills + " " + drill.name + " on " + in.name + ": digs " + Mathf.round(dug) + ", eats " + Mathf.round(eaten) + ", brings home "
            + Mathf.round(made) + " " + out.name + " a minute over " + home + " tiles";
    }
}
