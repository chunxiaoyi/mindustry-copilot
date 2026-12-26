//全厂配平
package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Single machines that touch the core and hand it what they make by themselves: the way into silicon and glass while a
 * factory from a blueprint can't be paid yet. What burns coal gets it from a router that feeds two generators as well; what
 * the core has plenty of comes back out of it by an unloader between the two.
 */
class CoreSide{
    static class Place{
        Block block;
        /** the machine, and the router that takes fuel for it and the generators; -1 when it has none */
        int x, y, rx = -1, ry = -1;
        /** things its lines still have to bring */
        final Seq<Item> wants = new Seq<>();
        @Nullable Item unloaded;
        final Seq<BuildPlan> plans = new Seq<>();

        @Nullable Building build(){
            Building b = world.build(x, y);
            return b != null && b.block == block && b.team == player.team() ? b : null;
        }
    }

    static boolean touches(Building b, Block p, int x, int y){
        int l = Plan.lo(b.block, b.tile.x), r = Plan.hi(b.block, b.tile.x), d = Plan.lo(b.block, b.tile.y), u = Plan.hi(b.block, b.tile.y);
        int pl = Plan.lo(p, x), pr = Plan.hi(p, x), pd = Plan.lo(p, y), pu = Plan.hi(p, y);
        return (pr == l - 1 || pl == r + 1) && pu >= d && pd <= u || (pu == d - 1 || pd == u + 1) && pr >= l && pl <= r;
    }

    private static boolean free(int x, int y){
        Tile t = world.tile(x, y);
        return t != null && t.build == null && Plan.whyNot(Blocks.router, x, y, 0, null) == null;
    }

    private static boolean beside(Building b, int x, int y){
        for(int s = 0; s < 4; s++) if(world.build(x + Geometry.d4x(s), y + Geometry.d4y(s)) == b) return true;
        return false;
    }

    /**
     * @param near where each thing comes from, as far as that is known
     * @param out  taken from the core instead of being brought
     * @return the best place, null when there is none
     */
    static @Nullable Place find(GenericCrafter m, CoreBuild core, ObjectMap<Item, Tile> near, @Nullable Item out){
        Item coal = content.item("coal");
        Block gen = Blocks.combustionGenerator;
        boolean burns = m.consPower != null && near.containsKey(coal) && eats(m, coal);
        Place best = null;
        float value = Float.MAX_VALUE;
        int reach = core.block.size / 2 + m.size + 1;
        for(int x = core.tile.x - reach; x <= core.tile.x + reach; x++) for(int y = core.tile.y - reach; y <= core.tile.y + reach; y++){
            if(!touches(core, m, x, y) || Plan.whyNot(m, x, y, 0, null) != null) continue;
            boolean covers = false;
            for(int cx = Plan.lo(m, x); cx <= Plan.hi(m, x); cx++) for(int cy = Plan.lo(m, y); cy <= Plan.hi(m, y); cy++) covers |= world.build(cx, cy) != null;
            if(covers) continue;
            Seq<Point2> ring = new Seq<>();
            for(Point2 e : Edges.getEdges(m.size)) if(free(x + e.x, y + e.y)) ring.add(new Point2(x + e.x, y + e.y));
            float v = 0;
            for(var e : near) v += e.value.dst(x * tilesize, y * tilesize) / tilesize * 0.5f;
            Place p = new Place();
            p.block = m;
            p.x = x;
            p.y = y;
            if(out != null){
                //between the core and the machine, and beside nothing else that would take or lose something
                Point2 u = ring.find(e -> beside(core, e.x, e.y) && alone(e.x, e.y, core));
                if(u == null) continue;
                ring.remove(u);
                p.unloaded = out;
                p.plans.add(new BuildPlan(u.x, u.y, 0, Blocks.unloader, out));
            }
            if(burns){
                Tile field = near.get(coal);
                //a belt between the router and the machine: whatever the machine makes goes into everything beside it that
                //takes things, and a router full of that lets no coal through any more
                Point2 r = null, step = null;
                int side = -1, into = -1;
                float dist = Float.MAX_VALUE;
                for(Point2 e : ring){
                    if(beside(core, e.x, e.y)) continue;
                    for(int o = 0; o < 4; o++){
                        if(!in(m, x, y, e.x - Geometry.d4x(o), e.y - Geometry.d4y(o))) continue;
                        int qx = e.x + Geometry.d4x(o), qy = e.y + Geometry.d4y(o);
                        if(!free(qx, qy) || beside(core, qx, qy) || !alone(qx, qy, null)) continue;
                        int open = 0, to = -1;
                        float d = Float.MAX_VALUE;
                        for(int s = 0; s < 4; s++){
                            int nx = qx + Geometry.d4x(s), ny = qy + Geometry.d4y(s);
                            if(s == (o + 2) % 4 || in(m, x, y, nx, ny) || !free(nx, ny)) continue;
                            open++;
                            float k = field.dst(nx * tilesize, ny * tilesize);
                            if(k < d){
                                d = k;
                                to = s;
                            }
                        }
                        if(open < 2) continue;
                        d -= open * 16f;
                        if(d < dist){
                            dist = d;
                            step = e;
                            into = (o + 2) % 4;
                            r = new Point2(qx, qy);
                            side = to;
                        }
                    }
                }
                if(r == null) continue;
                p.rx = r.x;
                p.ry = r.y;
                p.plans.add(new BuildPlan(r.x, r.y, 0, Blocks.router));
                p.plans.add(new BuildPlan(step.x, step.y, into, Blocks.conveyor));
                Point2 first = step, last = r;
                ring.removeAll(o -> o.x == first.x && o.y == first.y || o.x == last.x && o.y == last.y);
                //no more of them than it takes, they burn the coal the machine is waiting for
                int gens = Math.max(1, Mathf.ceil(m.consPower.usage / Math.max(0.01f, ((PowerGenerator)gen).powerProduction)));
                for(int s = 0; s < 4 && gens > 0; s++){
                    int nx = r.x + Geometry.d4x(s), ny = r.y + Geometry.d4y(s);
                    if(s == side || s == into || in(m, x, y, nx, ny) || !free(nx, ny)) continue;
                    p.plans.add(new BuildPlan(nx, ny, 0, gen));
                    gens--;
                    ring.removeAll(o -> o.x == nx && o.y == ny);
                }
                int way = side;
                ring.removeAll(o -> o.x == last.x + Geometry.d4x(way) && o.y == last.y + Geometry.d4y(way));
                v += dist / tilesize * 0.5f;
            }
            for(var e : near) if(!burns || e.key != coal) p.wants.add(e.key);
            if(burns) p.wants.insert(0, coal);
            if(ring.size < p.wants.size - (burns ? 1 : 0)) continue;
            if(v < value){
                value = v;
                best = p;
            }
        }
        if(best != null) best.plans.insert(0, new BuildPlan(best.x, best.y, 0, m));
        return best;
    }

    /** ground kept for machines still to come, the belts of the first minutes would take every side of the core */
    private static final IntSet held = new IntSet();
    private static Object map;

    static boolean holds(int x, int y){
        return !held.isEmpty() && map == world.tiles && held.contains(Point2.pack(x, y));
    }

    static void reset(){
        held.clear();
        map = world.tiles;
    }

    private static void each(Place p, Intc2 c){
        for(BuildPlan b : p.plans) for(int x = Plan.lo(b.block, b.x); x <= Plan.hi(b.block, b.x); x++) for(int y = Plan.lo(b.block, b.y); y <= Plan.hi(b.block, b.y); y++) c.get(x, y);
    }

    static void hold(Place p){
        if(map != world.tiles) reset();
        each(p, (x, y) -> held.add(Point2.pack(x, y)));
    }

    static void release(Place p){
        each(p, (x, y) -> held.remove(Point2.pack(x, y)));
    }

    /** Everything it takes, wires included. Its ground is open from now on. */
    static Seq<BuildPlan> all(Place p){
        release(p);
        Seq<BuildPlan> l = new Seq<>(p.plans);
        if(p.block.consPower != null){
            Grid g = new Grid();
            g.add(l);
            l.addAll(Volt.connect(g, p.plans, p.block.consPower.usage * 60f).plans);
        }
        return l;
    }

    /** what the order `side` builds */
    static @Nullable Place next;

    static boolean eats(Block m, Item i){
        for(var c : m.consumers) if(c instanceof mindustry.world.consumers.ConsumeItems k) for(ItemStack s : k.items) if(s.item == i) return true;
        return false;
    }

    private static boolean in(Block m, int x, int y, int tx, int ty){
        return tx >= Plan.lo(m, x) && tx <= Plan.hi(m, x) && ty >= Plan.lo(m, y) && ty <= Plan.hi(m, y);
    }

    /** Nothing else stands beside it that would take from it or be emptied by it. */
    private static boolean alone(int x, int y, @Nullable Building but){
        for(int s = 0; s < 4; s++){
            Building b = world.build(x + Geometry.d4x(s), y + Geometry.d4y(s));
            if(b != null && b != but) return false;
        }
        return true;
    }
}
