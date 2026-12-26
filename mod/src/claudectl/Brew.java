package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * A machine that takes two ores, right beside the scarcer one: silicon out of coal and sand, glass out of lead and sand. One strip
 * of drills runs straight into it, a second belt brings the other ore in by another side, so nothing is ever mixed and one that runs
 * over cannot hold up the other. A generator between the drills of the strip feeds it when the ore burns. As many drills as one
 * machine eats, not more: more ore means another site, not idle machines.
 */
final class Brew{
    final Seq<BuildPlan> plans = new Seq<>();
    final GenericCrafter machine;
    final Item out;
    Item a, b;
    float eatA, eatB, dugA, dugB, burns, made, cost = Float.MAX_VALUE;
    int x, y, home, far, drillsA, drillsB;
    /** how far off the other ore may lie */
    private int reach = 22;

    static @Nullable ItemStack[] ores(GenericCrafter m){
        ItemStack[] two = null;
        for(Consume c : m.consumers){
            if(c.optional || c instanceof ConsumePower) continue;
            if(!(c instanceof ConsumeItems i) || i.items.length != 2 || two != null) return null;
            two = i.items;
        }
        return two;
    }

    private static Drill drill(Item i, float need, @Nullable Drill want){
        if(want != null && want.tier >= i.hardness) return want;
        Drill d = null;
        for(Block x : content.blocks()) if(x instanceof Drill k && k.consPower == null && k.size <= 3 && k.tier >= i.hardness && Plan.available(k) == null
            && Plan.pays(k, Mathf.ceil(need / Onsite.full(k, i)) + 1) && (d == null || k.tier > d.tier)) d = k;
        if(d == null) throw new CmdError("no drill that needs no power and that the core can pay digs " + i.name);
        return d;
    }

    /** Enough of it with as few drills as possible; a poor place needs a few more. */
    private static Plan.Mine dig(Item i, Drill d, float need, float least, int nx, int ny, int r, int tx, int ty, @Nullable Seq<BuildPlan> not){
        int n = Math.max(1, Mathf.ceil(need / Onsite.full(d, i) - 0.12f));
        float tile = 3600f / d.getDrillTime(i);
        Plan.Mine best = null;
        for(int more = 0; more <= 4; more += 2){
            Plan.Mine k = Plan.mine(i, d, Blocks.conveyor, n + more, nx, ny, r, tx, ty, not);
            if(best == null || k.ore > best.ore) best = k;
            if(best.ore * tile >= need * 0.9f) break;
        }
        if(best.ore * tile < need * least) throw new CmdError("too little " + i.name + " there: " + Math.round(best.ore * tile) + " of " + Math.round(need) + " a minute");
        return best;
    }

    private static void rim(Seq<BuildPlan> of, IntSet into){
        for(BuildPlan p : of) for(Point2 e : Edges.getEdges(p.block.size)) if(world.tile(p.x + e.x, p.y + e.y) != null) into.add(Point2.pack(p.x + e.x, p.y + e.y));
    }

    private static Seq<BuildPlan> walls(IntSet tiles, Seq<BuildPlan> and, int but){
        Seq<BuildPlan> l = new Seq<>(and);
        for(var it = tiles.iterator(); it.hasNext; ){
            int p = it.next();
            if(p != but) l.add(new BuildPlan(Point2.x(p), Point2.y(p), 0, Blocks.conveyor));
        }
        return l;
    }

    Brew(GenericCrafter m, @Nullable Drill want, int nearX, int nearY, int radius, int tx, int ty){
        this(m, want, nearX, nearY, radius, tx, ty, false);
    }

    Brew(GenericCrafter m, @Nullable Drill want, int nearX, int nearY, int radius, int tx, int ty, boolean separatePower){
        ItemStack[] two = ores(m);
        if(two == null || m.outputItems == null || m.outputItems.length != 1) throw new CmdError(m.name + " doesn't live on two ores, use a blueprint for it");
        String av = Plan.available(m);
        if(av != null) throw new CmdError(av);
        machine = m;
        out = m.outputItems[0].item;
        //the one that lies in veins decides where it stands, sand is nearly everywhere
        int[] lies = new int[2];
        for(int k = 0; k < 2; k++) for(int dx = -radius * 2; dx <= radius * 2; dx++) for(int dy = -radius * 2; dy <= radius * 2; dy++){
            Tile t = world.tile(nearX + dx, nearY + dy);
            if(t != null && t.build == null && t.drop() == two[k].item) lies[k]++;
        }
        int first = two[0].item == Items.sand ? 1 : two[1].item == Items.sand ? 0 : lies[0] <= lies[1] ? 0 : 1;
        a = two[first].item;
        b = two[1 - first].item;
        eatA = two[first].amount * 3600f / m.craftTime;
        eatB = two[1 - first].amount * 3600f / m.craftTime;
        float power = m.consPower == null ? 0 : m.consPower.usage * 60f;
        ConsumeGenerator gen = (ConsumeGenerator)Blocks.combustionGenerator;
        boolean own = power > 0 && !separatePower;
        if(own && (a.flammability < 0.2f || Plan.available(gen) != null || gen.powerProduction * 60f < power * 0.95f)) throw new CmdError("nothing beside it makes the " + (int)power + " power/s that " + m.name + " needs");
        burns = own ? 3600f / gen.itemDuration : 0;
        Drill da = drill(a, eatA + burns, want), db = drill(b, eatB, want);
        float ta = 3600f / da.getDrillTime(a), tb = 3600f / db.getDrillTime(b);
        Plan.Mine strip = dig(a, da, eatA + burns, 0.5f, nearX, nearY, radius, tx, ty, null);

        String err = null;
        for(int round = 0; round < 2 && plans.isEmpty(); round++, reach = 55){
        int tries = 0;
        for(int flip = 0; flip < 2; flip++) for(int gap = 0; gap <= 3 && tries < 10; gap++) for(int side = 0; side < m.size && tries < 10; side++){
            Slow.breath();
            try{
                if(lay(strip, flip == 0, gap, side, own ? gen : null, db, tb, tx, ty)) tries++;
            }catch(CmdError e){
                tries++;
                err = e.getMessage();
            }
            if(cost < Float.MAX_VALUE && gap > 0) break;
        }
        }
        if(plans.isEmpty()) throw new CmdError("no room for " + m.name + " beside the " + a.name + " at " + strip.bx1 + "," + strip.by1 + (err == null ? "" : ": " + err));
        dugA = strip.ore * ta;
        drillsA = strip.drills.size;
        made = Mathf.clamp(Math.min((dugA - burns) / eatA, dugB / eatB)) * m.outputItems[0].amount * 3600f / m.craftTime;
    }

    /** @return whether it was worth a real try */
    private boolean lay(Plan.Mine strip, boolean up, int gap, int side, @Nullable ConsumeGenerator gen, Drill db, float tb, int tx, int ty){
        int dir = strip.vertical ? (up ? 1 : 3) : (up ? 0 : 2), dx = Geometry.d4x(dir), dy = Geometry.d4y(dir);
        int ex = up ? strip.bx2 : strip.bx1, ey = up ? strip.by2 : strip.by1, s = machine.size;
        Seq<BuildPlan> belt = new Seq<>(), all = new Seq<>();
        for(int px = strip.bx1; px <= strip.bx2; px++) for(int py = strip.by1; py <= strip.by2; py++) belt.add(new BuildPlan(px, py, dir, Blocks.conveyor));
        for(int i = 0; i < gap; i++){
            ex += dx;
            ey += dy;
            if(world.tile(ex, ey) == null || world.build(ex, ey) != null || Plan.whyNot(Blocks.conveyor, ex, ey, 0, null) != null) return false;
            belt.add(new BuildPlan(ex, ey, dir, Blocks.conveyor));
        }
        int fx = ex + dx, fy = ey + dy;
        int x0 = dx > 0 ? fx : dx < 0 ? fx - s + 1 : fx - side, y0 = dy > 0 ? fy : dy < 0 ? fy - s + 1 : fy - side;
        int mx = x0 + (s - 1) / 2, my = y0 + (s - 1) / 2;
        for(BuildPlan p : strip.drills) if(Plan.lo(p.block, p.x) < x0 + s && Plan.hi(p.block, p.x) >= x0 && Plan.lo(p.block, p.y) < y0 + s && Plan.hi(p.block, p.y) >= y0) return false;
        if(Plan.whyNot(machine, mx, my, 0, null) != null || Plan.pushes(machine, mx, my)) return false;
        BuildPlan it = new BuildPlan(mx, my, 0, machine);
        all.addAll(belt);
        all.addAll(strip.drills);
        all.add(it);

        //nothing else may lie beside the drills of the strip, its belt or the machine: it would take what isn't meant for it
        IntSet dirty = new IntSet();
        rim(strip.drills, dirty);
        rim(belt, dirty);
        IntSet sides = new IntSet();
        rim(Seq.with(it), sides);

        if(gen != null){
            BuildPlan fire = null, node = null;
            float near = Float.MAX_VALUE;
            PowerNode k = (PowerNode)Blocks.powerNode;
            boolean nodes = Plan.available(k) == null;
            for(BuildPlan p : strip.drills) for(Point2 e : Edges.getEdges(p.block.size)){
                int gx = p.x + e.x, gy = p.y + e.y;
                if(world.tile(gx, gy) == null || world.build(gx, gy) != null || Plan.whyNot(gen, gx, gy, 0, all) != null) continue;
                boolean touches = sides.contains(Point2.pack(gx, gy));
                //a generator beside the machine is on its grid by itself
                //the drills beside it share out between it and the belt: from a single one it would go out every few seconds
                float fed = 0;
                for(BuildPlan q : strip.drills) for(Point2 f : Edges.getEdges(q.block.size)) if(q.x + f.x == gx && q.y + f.y == gy) fed += Plan.oreCount((Drill)q.block, q.x, q.y, a) * 3600f / ((Drill)q.block).getDrillTime(a);
                float d = Mathf.dst(gx, gy, mx, my) + (touches ? -12 : 0) + Math.max(0, burns * 1.6f - fed) * 0.5f;
                if(d >= near || !touches && !nodes) continue;
                BuildPlan plug = null;
                if(!touches){
                    float best = Float.MAX_VALUE;
                    int r = (int)k.laserRange;
                    Seq<BuildPlan> with = new Seq<>(all);
                    with.add(new BuildPlan(gx, gy, 0, gen));
                    for(int ox = -r; ox <= r; ox++) for(int oy = -r; oy <= r; oy++){
                        int nx = gx + ox, ny = gy + oy;
                        Tile t = world.tile(nx, ny);
                        if(t == null || t.build != null || sides.contains(Point2.pack(nx, ny)) || !Volt.reaches(k, nx * 8f, ny * 8f, gen, gx, gy) || !Volt.reaches(k, nx * 8f, ny * 8f, machine, mx, my) || Plan.whyNot(k, nx, ny, 0, with) != null) continue;
                        float v = Mathf.dst(nx, ny, mx, my) + (t.drop() != null ? 6 : 0);
                        if(v < best){
                            best = v;
                            plug = new BuildPlan(nx, ny, 0, k, new Point2[]{new Point2(gx - nx, gy - ny), new Point2(mx - nx, my - ny)});
                        }
                    }
                    if(plug == null) continue;
                }
                near = d;
                fire = new BuildPlan(gx, gy, 0, gen);
                node = plug;
            }
            if(fire == null) throw new CmdError("no room for a generator between the drills");
            all.add(fire);
            if(node != null) all.add(node);
        }

        //a side for the other ore: in the middle of each free side, the last belt points into the machine
        Plan.Mine sand = null;
        int in = 0;
        String err = null;
        for(int d = 0; d < 4; d++){
            if(d == (dir + 2) % 4) continue; //that is where the strip comes in
            int ox = d == 0 ? x0 + s : d == 2 ? x0 - 1 : x0 + s / 2, oy = d == 1 ? y0 + s : d == 3 ? y0 - 1 : y0 + s / 2, door = Point2.pack(ox, oy);
            if(world.tile(ox, oy) == null || world.build(ox, oy) != null || dirty.contains(door) || all.contains(p -> p.x == ox && p.y == oy)) continue;
            IntSet shut = new IntSet();
            shut.addAll(dirty);
            shut.addAll(sides);
            try{
                Plan.Mine k = dig(b, db, eatB, 0.45f, mx, my, reach, ox, oy, walls(shut, all, door));
                BuildPlan last = k.route.plans.isEmpty() ? null : k.route.plans.find(p -> p.x == ox && p.y == oy);
                if(last == null || last.block != Blocks.conveyor){
                    err = "the " + b.name + " doesn't end in a belt";
                    continue;
                }
                last.rotation = (d + 2) % 4;
                if(sand == null || k.route.cost - k.ore < sand.route.cost - sand.ore){
                    sand = k;
                    in = door;
                }
            }catch(CmdError e){
                err = e.getMessage();
            }
        }
        if(sand == null) throw new CmdError(err == null ? "no side left for the " + b.name : err);
        Seq<BuildPlan> second = new Seq<>(sand.belt);
        second.addAll(sand.route.plans);
        all.addAll(sand.drills);
        all.addAll(second);
        rim(sand.drills, dirty);
        //the far end of a bridge gives to three sides
        rim(second.select(p -> p.block instanceof ItemBridge), dirty);

        //the way home from any side that is left
        Seq<Point2> doors = new Seq<>();
        for(var i = sides.iterator(); i.hasNext; ){
            int p = i.next(), px = Point2.x(p), py = Point2.y(p);
            if(p == in || dirty.contains(p) || world.build(px, py) != null || all.contains(q -> q.x == px && q.y == py)) continue;
            doors.add(new Point2(px, py));
        }
        doors.sort(p -> Mathf.dst2(p.x, p.y, tx, ty));
        Plan.Route way = null;
        Point2 door = null;
        Seq<BuildPlan> avoid = walls(dirty, all, -1);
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
        //what the generator makes too much carries over the moments when it has nothing to burn
        if(gen != null && Plan.available(Blocks.battery) == null){
            Seq<BuildPlan> now = new Seq<>(all);
            now.addAll(way.plans);
            BuildPlan store = null;
            for(BuildPlan p : Seq.with(it, all.find(q -> q.block == gen))) for(Point2 e : Edges.getEdges(p.block.size)){
                int bx = p.x + e.x, by = p.y + e.y;
                if(store == null && world.tile(bx, by) != null && world.build(bx, by) == null && Plan.whyNot(Blocks.battery, bx, by, 0, now) == null) store = new BuildPlan(bx, by, 0, Blocks.battery);
            }
            if(store != null) all.add(store);
        }
        float c = way.cost + sand.route.cost + gap - sand.ore;
        if(c >= cost) return true;
        cost = c;
        plans.clear();
        plans.addAll(all);
        plans.addAll(way.plans);
        x = mx;
        y = my;
        home = way.length;
        far = sand.route.length;
        dugB = sand.ore * tb;
        drillsB = sand.drills.size;
        return true;
    }

    @Override public String toString(){
        return machine.name + " at " + x + "," + y + ": " + drillsA + " drills on " + a.name + " " + Mathf.round(dugA) + " of " + Mathf.round(eatA + burns) + " a minute" + (burns > 0 ? " (its generator burns " + Mathf.round(burns) + ")" : "")
            + ", " + drillsB + " on " + b.name + " " + Mathf.round(dugB) + " of " + Mathf.round(eatB) + " over " + far + " tiles, brings home " + Mathf.round(made) + " " + out.name + " a minute over " + home + " tiles";
    }
}
