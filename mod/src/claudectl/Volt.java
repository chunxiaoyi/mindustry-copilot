//选址走线
package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import java.util.*;

import static mindustry.Vars.*;

/** Hooks planned machines up to the grid: works out who ends up connected to whom by the game's own rules, then closes the gaps with as few nodes as it can. */
public class Volt{
    /** Tiles nodes stay away from, like the places where belts and pipes are still to come in. Packed positions. */
    static IntSet keep = new IntSet();

    static class Result{
        Seq<BuildPlan> plans = new Seq<>();
        /** power per second left in the grid this hooks into, before this plant */
        float spare;
        /** power units its batteries hold right now */
        float stored;
        String grid = "";
        final Seq<String> notes = new Seq<>(), problems = new Seq<>();

        @Override
        public String toString(){
            return "power from " + (grid.isEmpty() ? "nowhere" : grid) + ", " + (int)spare + "/s to spare, " + plans.size + " nodes" + (notes.any() ? "; " + notes.toString("; ") : "") + (problems.any() ? "; ⚠ " + problems.toString("; ⚠ ") : "");
        }
    }

    /** Something with power, standing or planned. */
    private static class Unit{
        final Block block;
        final int x, y;
        final @Nullable Building build;
        final @Nullable BuildPlan plan;
        /** laser connections, both ways */
        final Seq<Unit> links = new Seq<>(false, 2);
        int group;
        boolean mine;

        Unit(Block block, int x, int y, @Nullable Building build, @Nullable BuildPlan plan){
            this.block = block;
            this.x = x;
            this.y = y;
            this.build = build;
            this.plan = plan;
        }

        float cx(){
            return x * 8f + block.offset;
        }

        float cy(){
            return y * 8f + block.offset;
        }

        int slots(){
            return block instanceof PowerNode n ? n.maxNodes - links.size : 999;
        }

        boolean node(){
            return block instanceof PowerNode;
        }

        boolean eats(){
            return block.consPower != null && block.consumesPower;
        }

        @Override
        public String toString(){
            return block.name + "@" + x + "," + y;
        }
    }

    private final Grid g;
    private final Seq<Unit> units = new Seq<>();
    private final Unit[] at;
    private final IntSeq root = new IntSeq();
    /** nodes in buckets of 16 tiles, to find those in reach */
    private final IntMap<Seq<Unit>> near = new IntMap<>();
    private final ObjectMap<PowerGraph, Integer> graphs = new ObjectMap<>();
    /** what the new things cover, whether g knows them already or not */
    private final IntSet full = new IntSet();

    /**
     * Power units a generator that runs on power itself takes out of the grid before it makes as much as it uses.
     * Such a reactor warms up by the game's own curve, and falls back as soon as the grid can't give it everything.
     */
    static float start(Block b){
        if(!(b instanceof ImpactReactor r) || r.consPower == null || r.powerProduction <= r.consPower.usage) return 0f;
        double w = 0, sum = 0;
        for(int t = 0; t < 1000000; t++){
            w += (1 - w) * r.warmupSpeed;
            double net = r.consPower.usage - r.powerProduction * Math.pow(w, 5);
            if(net <= 0) break;
            sum += net;
        }
        return (float)sum;
    }

    private Volt(Grid g){
        this.g = g;
        at = new Unit[g.w * g.h];
    }

    /** Commits its plans to g. @param uses power per second the new things want at full speed */
    static Result connect(Grid g, Seq<BuildPlan> built, float uses){
        Result r = new Result();
        Volt v = new Volt(g);
        v.standing();
        IntSet seen = new IntSet();
        Seq<BuildPlan> all = new Seq<>();
        for(BuildPlan p : g.plans) if(!p.breaking && p.block != null && seen.add(Point2.pack(p.x, p.y))) all.add(p);
        for(BuildPlan p : built) if(!p.breaking && p.block != null && seen.add(Point2.pack(p.x, p.y))) all.add(p);
        for(BuildPlan p : all) v.place(p);
        IntSet ours = new IntSet();
        for(BuildPlan p : built){
            ours.add(Point2.pack(p.x, p.y));
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) v.full.add(Point2.pack(x, y));
        }

        Seq<Unit> want = v.units.select(u -> u.plan != null && ours.contains(Point2.pack(u.x, u.y)) && u.block.connectedPower && (u.eats() || u.block.outputsPower));
        if(want.isEmpty()){
            r.grid = "nothing here needs power";
            return r;
        }
        PowerGraph main = v.strongest(want, uses, r);
        if(main == null){
            //a plant with generators of its own only has to be one piece
            v.loose(want, r);
            return r;
        }
        int home = v.graphs.get(main);
        v.join(want, home, r);
        return r;
    }

    // ---- what is connected ----

    private int find(int i){
        while(root.get(i) != i){
            root.set(i, root.get(root.get(i)));
            i = root.get(i);
        }
        return i;
    }

    private void union(Unit a, Unit b){
        root.set(find(b.group), find(a.group));
    }

    private boolean same(Unit a, Unit b){
        return find(a.group) == find(b.group);
    }

    private int group(){
        root.add(root.size);
        return root.size - 1;
    }

    private void enter(Unit u){
        units.add(u);
        for(int x = Plan.lo(u.block, u.x); x <= Plan.hi(u.block, u.x); x++) for(int y = Plan.lo(u.block, u.y); y <= Plan.hi(u.block, u.y); y++) if(g.in(x, y)) at[x + y * g.w] = u;
        near.get(bucket(u.x, u.y), Seq::new).add(u);
    }

    private static int bucket(int x, int y){
        return Point2.pack(x >> 4, y >> 4);
    }

    private void around(int x, int y, float tiles, arc.func.Cons<Unit> c){
        int r = (int)tiles + 3;
        for(int bx = x - r >> 4; bx <= x + r >> 4; bx++) for(int by = y - r >> 4; by <= y + r >> 4; by++){
            Seq<Unit> l = near.get(Point2.pack(bx, by));
            if(l != null) for(int i = 0; i < l.size; i++) c.get(l.get(i));
        }
    }

    private void standing(){
        for(Building b : player.team().data().buildings){
            if(b.power == null || !b.block.hasPower || b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild) continue;
            //what is going to be replaced doesn't count
            if(g.at(b.tile.x, b.tile.y) != b.block) continue;
            Unit u = new Unit(b.block, b.tile.x, b.tile.y, b, null);
            Integer id = graphs.get(b.power.graph);
            if(id == null) graphs.put(b.power.graph, id = group());
            u.group = id;
            enter(u);
        }
        for(Unit u : units) for(int i = 0; i < u.build.power.links.size; i++){
            Building o = world.build(u.build.power.links.get(i));
            Unit t = o == null ? null : at[o.tile.x + o.tile.y * g.w];
            if(t != null) u.links.addUnique(t);
        }
    }

    /** Puts a planned block down the way the game does: its own links, its neighbours, then the links the game adds. */
    private void place(BuildPlan p){
        Block k = p.block;
        if(!k.hasPower || !k.connectedPower) return;
        Unit u = new Unit(k, p.x, p.y, null, p);
        u.group = group();
        enter(u);
        for(Point2 e : Edges.getEdges(k.size)){
            Unit o = unit(p.x + e.x, p.y + e.y);
            if(o != null && touch(u, o)) union(u, o);
        }
        if(k instanceof PowerNode && p.config instanceof Point2[] l) for(Point2 t : l){
            Unit o = unit(p.x + t.x, p.y + t.y);
            if(o != null) link(u, o);
        }
        //a node that hasn't been built when this one points at it stays unlinked, unless it points back
        if(k instanceof PowerNode n){
            if(u.links.isEmpty() && n.autolink) auto(u, n);
        }else if(k.consumesPower || k.outputsPower){
            Seq<Unit> l = new Seq<>();
            around(u.x, u.y, 42, o -> {
                if(o.block instanceof PowerNode m && m.autolink && reaches(m, o.cx(), o.cy(), u.block, u.x, u.y)) l.add(o);
            });
            l.sort(o -> Mathf.dst2(o.cx(), o.cy(), u.cx(), u.cy()));
            for(Unit o : l) if(!same(o, u) && o.slots() > 0 && !insulated(o.x, o.y, u.x, u.y)) link(o, u);
        }
    }

    private void auto(Unit u, PowerNode n){
        Seq<Unit> l = new Seq<>();
        around(u.x, u.y, n.laserRange, o -> {
            if(o != u && (o.block.outputsPower || o.block.consumesPower || o.node()) && reaches(n, u.cx(), u.cy(), o.block, o.x, o.y)) l.add(o);
        });
        l.sort(o -> (o.node() ? 0 : 1e9f) + Mathf.dst2(o.cx(), o.cy(), u.cx(), u.cy()));
        for(Unit o : l) if(u.slots() > 0 && !same(o, u) && o.slots() > 0 && !insulated(o.x, o.y, u.x, u.y)) link(u, o);
    }

    private @Nullable Unit unit(int x, int y){
        return g.in(x, y) ? at[x + y * g.w] : null;
    }

    /** Neighbours share power unless both only use it. */
    private static boolean touch(Unit a, Unit b){
        Block k = a.block, o = b.block;
        return o.connectedPower && !k.insulated && !o.insulated
            && !(k.consumesPower && o.consumesPower && !k.outputsPower && !o.outputsPower && !k.conductivePower && !o.conductivePower);
    }

    private void link(Unit a, Unit b){
        if(a == b || !b.block.connectedPower || a.links.contains(b, true) || a.slots() <= 0 || b.slots() <= 0) return;
        boolean ok = a.block instanceof PowerNode n && reaches(n, a.cx(), a.cy(), b.block, b.x, b.y) || b.block instanceof PowerNode m && reaches(m, b.cx(), b.cy(), a.block, a.x, a.y);
        if(!ok) return;
        a.links.add(b);
        b.links.add(a);
        union(a, b);
    }

    /** Lasers reach from the middle of the node to the nearest edge of the other block. */
    static boolean reaches(PowerNode n, float cx, float cy, Block o, int x, int y){
        float half = o.size * 4f, ox = x * 8f + o.offset, oy = y * 8f + o.offset;
        float dx = Math.max(Math.abs(cx - ox) - half, 0), dy = Math.max(Math.abs(cy - oy) - half, 0), r = n.laserRange * 8f;
        //a hair less than the game allows, rounding must not decide
        return dx * dx + dy * dy < r * r - 1f;
    }

    private boolean insulated(int x, int y, int x2, int y2){
        return World.raycast(x, y, x2, y2, (wx, wy) -> {
            Block b = g.at(wx, wy);
            return b != null && b.insulated;
        });
    }

    // ---- which grid ----

    private @Nullable PowerGraph strongest(Seq<Unit> want, float uses, Result r){
        PowerGraph best = null;
        float top = Float.NEGATIVE_INFINITY, dist = 0;
        float frame = Time.delta;
        Time.delta = 1f;
        Unit first = want.first();
        for(PowerGraph p : graphs.keys()){
            if(p.producers.isEmpty()) continue;
            float made = p.getPowerProduced() * 60f, spare = made - p.getPowerNeeded() * 60f;
            if(made <= 0.01f) continue;
            float d = Float.MAX_VALUE;
            for(Building b : p.all) d = Math.min(d, Math.abs(b.tile.x - first.x) + Math.abs(b.tile.y - first.y));
            //whoever can carry it all: the nearest of them; otherwise the one with the most to spare
            float score = spare >= uses ? 1e9f - d * 1000f : spare;
            if(score > top){
                top = score;
                best = p;
                dist = d;
                r.spare = spare;
                r.stored = p.getBatteryStored();
                r.grid = "the grid of " + p.producers.first().block.name + "@" + p.producers.first().tile.x + "," + p.producers.first().tile.y + " (makes " + (int)made + "/s)";
            }
        }
        Time.delta = frame;
        if(best != null && r.spare < uses) r.problems.add("that grid has " + (int)r.spare + " power/s to spare, this needs " + (int)uses + ": " + (int)(uses - r.spare) + "/s short");
        return best;
    }

    /** No grid that makes anything: at least hold the plant together when it has generators of its own. */
    private void loose(Seq<Unit> want, Result r){
        Unit gen = want.find(u -> u.block instanceof PowerGenerator);
        if(gen == null){
            r.problems.add("there is no grid that makes power");
            return;
        }
        r.grid = "its own " + gen.block.name;
        join(want, gen.group, r);
    }

    // ---- closing gaps ----

    private void join(Seq<Unit> want, int home, Result r){
        Seq<Unit> left = want.select(u -> find(u.group) != find(home) && !feeds(u, want));
        int guard = 0;
        while(left.any() && guard++ < 60){
            Slow.breath();
            //a node of ours that already hangs on the grid may only have to point there
            boolean cheap = false;
            for(int i = 0; i < left.size && !cheap; i++) cheap = point(left.get(i), home, r);
            if(!cheap){
                Way w = way(left, home, Blocks.powerNodeLarge);
                if(w == null) w = way(left, home, Blocks.powerNode);
                if(w == null) w = way(left, home, Blocks.surgeTower);
                if(w == null) break;
                build(w, r);
            }
            left.removeAll(u -> find(u.group) == find(home));
        }
        if(left.any()){
            ObjectSet<Integer> groups = new ObjectSet<>();
            for(Unit u : left) groups.add(find(u.group));
            r.problems.add("no way to bring power to " + left.toString(", ", u -> u.toString()));
        }
        if(r.plans.any()) r.notes.add(r.plans.size + " × " + r.plans.first().block.name);
    }

    /** Generators that nobody planned to hook up, and machines that hang on enough of their own power, stay as they are. */
    private boolean feeds(Unit u, Seq<Unit> want){
        float make = 0, eat = 0;
        for(Unit o : want) if(same(o, u)){
            if(o.block instanceof PowerGenerator p) make += p.powerProduction * 60f;
            if(o.eats() && !o.block.consPower.buffered) eat += o.block.consPower.usage * 60f;
        }
        return make > 0 && make >= eat;
    }

    private boolean point(Unit u, int home, Result r){
        PowerNode[] n = {null};
        Unit[] pick = {null};
        float[] best = {Float.MAX_VALUE};
        around(u.x, u.y, 16, o -> {
            if(o.plan == null || !(o.block instanceof PowerNode k) || find(o.group) != find(home) || o.slots() < 1 || u.slots() < 1) return;
            //only nodes whose plan is still ours to change
            if(!o.mine && !g.plans.contains(o.plan, true)) return;
            if(!reaches(k, o.cx(), o.cy(), u.block, u.x, u.y) || insulated(o.x, o.y, u.x, u.y)) return;
            float d = Mathf.dst2(o.cx(), o.cy(), u.cx(), u.cy());
            if(d < best[0]){
                best[0] = d;
                pick[0] = o;
                n[0] = k;
            }
        });
        if(pick[0] == null) return false;
        Unit o = pick[0];
        both(o, u);
        link(o, u);
        return same(o, u);
    }

    /** Writes a link down at both ends, because the one that gets built first can't point at the other yet. */
    private void both(Unit a, Unit b){
        point(a, b);
        point(b, a);
    }

    private void point(Unit a, Unit b){
        if(!a.node() || a.plan == null || !a.mine && !g.plans.contains(a.plan, true)) return;
        Point2 to = new Point2(b.x - a.x, b.y - a.y);
        Seq<Point2> l = new Seq<>();
        if(a.plan.config instanceof Point2[] old) l.addAll(old);
        if(l.contains(to)) return;
        l.add(to);
        a.plan.config = l.toArray(Point2.class);
    }

    /** A row of new nodes, the first one hangs on the grid, the last one on what needs power. */
    private static class Way{
        Block block;
        Unit from, to;
        final Seq<Point2> spots = new Seq<>();
    }

    /** Places for nodes are looked at on a coarse net, a laser is long enough to find another one a tile further. */
    private @Nullable Way way(Seq<Unit> left, int home, Block k){
        //a node that the core can't pay leaves the machine dark for good
        if(Plan.available(k) != null || !(k instanceof PowerNode n) || !Plan.pays(k, 1)) return null;
        float reach = n.laserRange;
        int step = reach > 10 ? 2 : 1, room = (int)(reach > 10 ? 60 : 25);
        //the part of the map between what needs power and the nearest bits of the grid
        Unit near = null, end = null;
        float d = Float.MAX_VALUE;
        for(Unit u : units) if(find(u.group) == find(home)) for(int i = 0; i < left.size; i += Math.max(1, left.size / 12)){
            Unit l = left.get(i);
            float s = Mathf.dst(u.x, u.y, l.x, l.y);
            if(s < d){
                d = s;
                near = u;
                end = l;
            }
        }
        if(near == null) return null;
        int x0 = Math.max(1, Math.min(near.x, end.x) - room), x1 = Math.min(g.w - 3, Math.max(near.x, end.x) + room);
        int y0 = Math.max(1, Math.min(near.y, end.y) - room), y1 = Math.min(g.h - 3, Math.max(near.y, end.y) + room);
        int W = (x1 - x0) / step + 1, H = (y1 - y0) / step + 1;
        byte[] ok = new byte[W * H];
        float[] cost = new float[W * H];
        int[] from = new int[W * H];
        Unit[] hook = new Unit[W * H];
        Arrays.fill(cost, Float.MAX_VALUE);
        PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        //start wherever the grid is in reach
        ObjectSet<Integer> done = new ObjectSet<>();
        IntSet dirty = new IntSet();
        for(Unit u : units) if(find(u.group) == find(home) && u.block.connectedPower && u.slots() >= 1){
            if(u.x < x0 - reach - 3 || u.x > x1 + reach + 3 || u.y < y0 - reach - 3 || u.y > y1 + reach + 3) continue;
            float fee = fee(u);
            int r = (int)reach + 2;
            for(int i = Math.max(0, (u.x - r - x0) / step); i <= Math.min(W - 1, (u.x + r - x0) / step); i++) for(int j = Math.max(0, (u.y - r - y0) / step); j <= Math.min(H - 1, (u.y + r - y0) / step); j++){
                int c = i + j * W, x = x0 + i * step, y = y0 + j * step;
                float v = 1f + fee + (Math.abs(x - u.x) + Math.abs(y - u.y)) * 0.004f;
                if(v >= cost[c]) continue;
                if(!spot(ok, c, k, x, y) || !reaches(n, x * 8f + k.offset, y * 8f + k.offset, u.block, u.x, u.y) || insulated(x, y, u.x, u.y)) continue;
                cost[c] = v;
                from[c] = -1;
                hook[c] = u;
                dirty.add(c);
            }
        }
        for(var it = dirty.iterator(); it.hasNext; ){
            int c = it.next();
            open.add(new long[]{(long)(cost[c] * 1000), c});
        }
        int goal = -1;
        Unit to = null;
        while(!open.isEmpty()){
            long[] top = open.poll();
            int c = (int)top[1];
            if((long)(cost[c] * 1000) < top[0]) continue;
            int x = x0 + c % W * step, y = y0 + c / W * step;
            Unit t = target(left, n, k, x, y);
            if(t != null){
                goal = c;
                to = t;
                break;
            }
            int r = (int)reach / step + 1;
            for(int i = -r; i <= r; i++) for(int j = -r; j <= r; j++){
                int a = c % W + i, b = c / W + j;
                if(a < 0 || b < 0 || a >= W || b >= H) continue;
                int o = a + b * W, ox = x0 + a * step, oy = y0 + b * step;
                float len = Mathf.dst(i, j) * step;
                if(len > reach) continue;
                float v = cost[c] + 1f + len * 0.004f;
                if(v >= cost[o] || !spot(ok, o, k, ox, oy) || insulated(x, y, ox, oy)) continue;
                cost[o] = v;
                from[o] = c;
                open.add(new long[]{(long)(v * 1000), o});
            }
        }
        if(goal < 0) return null;
        Way w = new Way();
        w.block = k;
        w.to = to;
        for(int c = goal; ; c = from[c]){
            w.spots.add(new Point2(x0 + c % W * step, y0 + c / W * step));
            if(from[c] < 0){
                w.from = hook[c];
                break;
            }
        }
        w.spots.reverse();
        return w;
    }

    /** Hanging on somebody's last free slot is worse than hanging on a generator. */
    private float fee(Unit u){
        if(!u.node()) return u.block instanceof PowerGenerator || u.block instanceof Battery ? 0.1f : 0.3f;
        return u.slots() >= 3 ? 0f : u.slots() == 2 ? 0.2f : 0.6f;
    }

    private boolean spot(byte[] ok, int c, Block k, int x, int y){
        if(ok[c] == 0){
            boolean fits = g.fits(k, x, y);
            if(fits) for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++) if(keep.contains(Point2.pack(cx, cy)) || full.contains(Point2.pack(cx, cy)) || (g.ground[cx + cy * g.w] & Grid.ore) != 0) fits = false;
            ok[c] = (byte)(fits ? 1 : 2);
        }
        return ok[c] == 1;
    }

    private @Nullable Unit target(Seq<Unit> left, PowerNode n, Block k, int x, int y){
        Unit best = null;
        float d = Float.MAX_VALUE;
        for(Unit u : left){
            if(Math.abs(u.x - x) > n.laserRange + 4 || Math.abs(u.y - y) > n.laserRange + 4) continue;
            if(u.slots() < 1 || !reaches(n, x * 8f + k.offset, y * 8f + k.offset, u.block, u.x, u.y) || insulated(x, y, u.x, u.y)) continue;
            float s = Mathf.dst2(x, y, u.x, u.y) - (u.node() ? 1e6f : 0);
            if(s < d){
                d = s;
                best = u;
            }
        }
        return best;
    }

    private void build(Way w, Result r){
        Unit last = w.from;
        Seq<BuildPlan> l = new Seq<>();
        for(int i = 0; i < w.spots.size; i++){
            Point2 s = w.spots.get(i);
            Seq<Point2> to = Seq.with(new Point2(last.x - s.x, last.y - s.y));
            if(i == w.spots.size - 1) to.add(new Point2(w.to.x - s.x, w.to.y - s.y));
            BuildPlan p = new BuildPlan(s.x, s.y, 0, w.block, to.toArray(Point2.class));
            l.add(p);
            place(p);
            Unit now = at[s.x + s.y * g.w];
            now.mine = true;
            both(last, now);
            if(i == w.spots.size - 1) both(now, w.to);
            last = now;
        }
        r.plans.addAll(l);
        g.add(l);
    }
}
