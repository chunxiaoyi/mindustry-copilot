package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;

import static mindustry.Vars.*;

/** Finds places: rows of drills beside a belt, blueprints where every tile fits, wires to the grid. All of it in slices. */
public class EconSite{
    /** a point and how far something may be from it */
    record Danger(float x, float y, float r){}

    /** Where nothing should be put: under enemy guns and where waves come down. */
    static Seq<Danger> dangers(){
        Seq<Danger> l = new Seq<>();
        for(var d : state.teams.active) if(d.team != player.team() && d.team != Team.derelict) for(Building t : View.turrets(d)) l.add(new Danger(t.x, t.y, ((Turret.TurretBuild)t).range() + 24f));
        if(state.rules.waves) for(Tile t : spawner.getSpawns()) l.add(new Danger(t.worldx(), t.worldy(), state.rules.dropZoneRadius + 24f));
        return l;
    }

    static boolean safe(Seq<Danger> l, float tx, float ty, float half){
        for(Danger d : l) if(Mathf.within(d.x, d.y, tx * tilesize, ty * tilesize, d.r + half * tilesize)) return false;
        return true;
    }

    // ---- drills ----

    /** Drills on both sides of a straight belt. The belt ends at x,y and goes on in direction d. */
    static final class Row{
        final Seq<BuildPlan> plans = new Seq<>();
        /** the belt tile things leave at, still free to turn */
        BuildPlan last;
        int ores, drills;
        float rate, score;
        int ax, ay, bx, by;
        boolean vertical;

        float cx(){
            return (ax + bx) / 2f;
        }

        float cy(){
            return (ay + by) / 2f;
        }

        /** The same drills with the belt running the other way. */
        void flow(boolean up, Conveyor belt){
            plans.removeAll(p -> p.block instanceof Conveyor);
            int d = vertical ? up ? 1 : 3 : up ? 0 : 2;
            for(int x = ax; x <= bx; x++) for(int y = ay; y <= by; y++){
                BuildPlan p = new BuildPlan(x, y, d, belt);
                if(up ? x == bx && y == by : x == ax && y == ay) last = p;
                plans.add(p);
            }
        }
    }

    /** Looks over the whole map for the best rows for one item and one kind of drill. */
    static final class Dig{
        final EconGround g;
        final Item item;
        final Drill drill;
        final Conveyor belt;
        final float need;
        /** where it should go, in tiles */
        final Seq<Point2> ends;
        final Seq<Danger> dangers;
        final int[] mine, other;
        final Seq<Row> rows = new Seq<>();
        boolean alternatives;
        private int stage, at;
        private final int s, ow;

        Dig(EconGround g, Item item, Drill drill, Conveyor belt, float need, Seq<Point2> ends, Seq<Danger> dangers){
            this.g = g;
            this.item = item;
            this.drill = drill;
            this.belt = belt;
            this.need = need;
            this.ends = ends;
            this.dangers = dangers;
            s = drill.size;
            ow = g.w + 1;
            mine = new int[ow * (g.h + 1)];
            other = new int[ow * (g.h + 1)];
        }

        private static int box(int[] sum, int ow, int x0, int y0, int x1, int y1){
            return sum[x1 + 1 + (y1 + 1) * ow] - sum[x0 + (y1 + 1) * ow] - sum[x1 + 1 + y0 * ow] + sum[x0 + y0 * ow];
        }

        /** Tiles of the ore under a drill with its lowest corner there, 0 when it can't stand or would dig something else. */
        private int ores(int x0, int y0){
            int x1 = x0 + s - 1, y1 = y0 + s - 1;
            if(x0 < 1 || y0 < 1 || x1 >= g.w - 1 || y1 >= g.h - 1) return 0;
            int n = box(mine, ow, x0, y0, x1, y1);
            if(n * 2 < s * s || g.count(x0, y0, x1, y1) < s * s) return 0;
            int o = box(other, ow, x0, y0, x1, y1);
            if(o > 0 && (item.lowPriority || o >= n)) return 0;
            //it would fill whatever stands beside it
            for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) if(g.beside[x + y * g.w] != 0) return 0;
            return n;
        }

        boolean step(long until){
            if(stage == 0){
                for(; at < g.h; at++){
                    if((at & 15) == 15 && System.nanoTime() > until) return false;
                    int a = 0, b = 0;
                    for(int x = 0; x < g.w; x++){
                        int o = g.ore[x + at * g.w] - 1;
                        if(o == item.id) a++;
                        else if(o >= 0 && content.item(o).hardness <= drill.tier && !content.item(o).lowPriority) b++;
                        mine[x + 1 + (at + 1) * ow] = mine[x + 1 + at * ow] + a;
                        other[x + 1 + (at + 1) * ow] = other[x + 1 + at * ow] + b;
                    }
                }
                stage = 1;
                at = 0;
            }
            for(; stage <= 2; stage++, at = 0){
                boolean vert = stage == 1;
                int A = vert ? g.w : g.h;
                for(; at < A; at++){
                    if((at & 1) == 1 && System.nanoTime() > until) return false;
                    across(vert, at);
                }
            }
            return true;
        }

        private void across(boolean vert, int a){
            int L = vert ? g.h : g.w;
            Row best = null;
            float per = EconRate.digs(drill, item, 1, false);
            for(int st = 1; st < L - s; st++){
                //lowest corners of the drills right and left of the belt
                if(first(vert, a, st) == 0) continue;
                int ores = 0, n = 0, end = st;
                Seq<BuildPlan> drills = null;
                for(int row = 0; row < 14; row++){
                    int lo = st + row * s;
                    if(lo + s >= L) break;
                    boolean ok = true;
                    for(int b = lo; b < lo + s && ok; b++) ok = belt(vert ? a : b, vert ? b : a);
                    if(!ok) break;
                    int r = vert ? ores(a + 1, lo) : ores(lo, a + 1), l = vert ? ores(a - s, lo) : ores(lo, a - s);
                    if(r + l == 0) break;
                    if(drills == null) drills = new Seq<>();
                    int o = (s - 1) / 2;
                    if(r > 0) drills.add(new BuildPlan((vert ? a + 1 : lo) + o, (vert ? lo : a + 1) + o, 0, drill));
                    if(l > 0) drills.add(new BuildPlan((vert ? a - s : lo) + o, (vert ? lo : a - s) + o, 0, drill));
                    ores += r + l;
                    n = drills.size;
                    end = lo + s - 1;
                    if(ores * per >= need) break;
                }
                if(n == 0) continue;
                float rate = ores * per, cx = vert ? a : (st + end) / 2f, cy = vert ? (st + end) / 2f : a;
                //nothing gets out of a pocket
                if(!leaves(vert, a, st, end)) continue;
                float far = Float.MAX_VALUE;
                for(Point2 e : ends) far = Math.min(far, Math.abs(cx - e.x) + Math.abs(cy - e.y));
                //what it gives for the work: a belt tile costs little, a drill much
                float work = n * drill.buildTime + (end - st + far) * belt.buildTime + 600f;
                float score = Math.min(rate, need) / work * Math.min(1f, 0.3f + rate / need);
                if(best != null && score <= best.score || !safe(dangers, cx, cy, (end - st) / 2f + s)) continue;
                Row m = new Row();
                m.plans.addAll(drills);
                m.ores = ores;
                m.drills = n;
                m.rate = rate;
                m.score = score;
                m.vertical = vert;
                m.ax = vert ? a : st;
                m.ay = vert ? st : a;
                m.bx = vert ? a : end;
                m.by = vert ? end : a;
                best = m;
            }
            if(best == null) return;
            //the best few, not five times the same patch
            for(int i = 0; i < rows.size; i++){
                Row o = rows.get(i);
                if(Math.abs(o.cx() - best.cx()) + Math.abs(o.cy() - best.cy()) > 10) continue;
                if(o.score >= best.score) return;
                rows.remove(i--);
            }
            rows.add(best);
            rows.sort(r -> -r.score);
            if(rows.size > 16) rows.truncate(16);
        }

        private int first(boolean vert, int a, int st){
            return vert ? ores(a + 1, st) + ores(a - s, st) : ores(st, a + 1) + ores(st, a - s);
        }

        private boolean leaves(boolean vert, int a, int st, int end){
            for(int b = st - 1; b <= end + 1; b += end - st + 2){
                int x = vert ? a : b, y = vert ? b : a;
                if(g.in(x, y) && g.home[x + y * g.w] != EconGround.lost) return true;
            }
            return false;
        }

        private boolean belt(int x, int y){
            if(!g.in(x, y)) return false;
            int i = x + y * g.w;
            return g.free[i] && (g.beside[i] & (EconGround.BELT | EconGround.CORE)) == 0 && (g.dumps[i] & ~EconFlow.bit(item)) == 0;
        }
    }

    // ---- blueprints ----

    /** A blueprint turned one way, with its ports. */
    static final class Turned{
        final EconPrint p;
        final int rot, w, h, tiles;
        final Seq<BuildPlan> plans = new Seq<>();
        final Seq<EconPrint.Port> in = new Seq<>(), out = new Seq<>();
        /** what drills in it have to find, by the turned plan */
        final ObjectMap<BuildPlan, Item> digging = new ObjectMap<>();

        Turned(EconPrint p, int rot){
            this.p = p;
            this.rot = rot;
            Seq<Schematic.Stile> l = new Seq<>();
            for(BuildPlan b : p.plans) l.add(new Schematic.Stile(b.block, b.x, b.y, b.config, (byte)b.rotation));
            Seq<EconPrint.Port> ports = new Seq<>(p.in);
            ports.addAll(p.out);
            for(EconPrint.Port q : ports) l.add(new Schematic.Stile(q.at.block, q.at.x, q.at.y, null, (byte)q.at.rotation));
            for(EconPrint.Port q : ports) for(BuildPlan b : q.run) l.add(new Schematic.Stile(b.block, b.x, b.y, null, (byte)b.rotation));
            Schematic s = Schematics.rotate(new Schematic(l, new StringMap(), p.w, p.h), rot);
            w = s.width;
            h = s.height;
            int n = 0, owner = 0, left = ports.isEmpty() ? 0 : ports.first().run.size;
            for(int i = 0; i < s.tiles.size; i++){
                var t = s.tiles.get(i);
                BuildPlan b = new BuildPlan(t.x, t.y, t.rotation, t.block, t.config instanceof Point2 q ? q.cpy() : t.config);
                if(i < p.plans.size){
                    plans.add(b);
                    n += b.block.size * b.block.size;
                    Item d = p.digging.get(p.plans.get(i));
                    if(d != null) digging.put(b, d);
                }else if(i >= p.plans.size + ports.size){
                    while(left == 0) left = ports.get(++owner).run.size;
                    left--;
                    (owner < p.in.size ? in.get(owner) : out.get(owner - p.in.size)).run.add(b);
                }else{
                    EconPrint.Port q = ports.get(i - p.plans.size), k = new EconPrint.Port(b, q.item, q.liquid, q.rate);
                    k.share = q.share;
                    (i - p.plans.size < p.in.size ? in : out).add(k);
                }
            }
            tiles = n;
        }
    }

    static final class Spot{
        final Turned t;
        final int x, y;
        float score, dug = 1;

        Spot(Turned t, int x, int y){
            this.t = t;
            this.x = x;
            this.y = y;
        }

        Seq<BuildPlan> plans(){
            return EconPrint.shifted(t.plans, x, y);
        }
    }

    /** All places for one blueprint in all four directions, the nearest to its ends first. */
    static final class Fit{
        int noRoute;
        final EconGround g;
        final Seq<Turned> turned = new Seq<>();
        final arc.func.Func<Spot, Float> far;
        final Seq<Danger> dangers;
        final Seq<Spot> spots = new Seq<>();
        /** how many places had every tile free */
        int fits;
        private int k, at;

        /** @param far how far this place is from everything it has to be tied to, in tiles */
        Fit(EconGround g, EconPrint p, Seq<Danger> dangers, arc.func.Func<Spot, Float> far){
            this.g = g;
            this.far = far;
            this.dangers = dangers;
            for(int r = 0; r < 4; r++) turned.add(new Turned(p, r));
        }

        boolean step(long until){
            for(; k < turned.size; k++, at = 0){
                Turned t = turned.get(k);
                for(; at < g.h - t.h; at++){
                    if(System.nanoTime() > until) return false;
                    for(int x = 1; x < g.w - t.w; x++){
                        if(g.count(x, at, x + t.w - 1, at + t.h - 1) < t.tiles) continue;
                        Slice.breathe();
                        Spot s = new Spot(t, x, at);
                        if(!stands(s) || !leaves(s)) continue;
                        fits++;
                        s.score = far.get(s) / Math.max(0.1f, s.dug);
                        if(!Float.isFinite(s.score)){noRoute++;continue;}
                        if(spots.size >= 10 && s.score >= spots.peek().score || !safe(dangers, x + t.w / 2f, at + t.h / 2f, Math.max(t.w, t.h) / 2f)) continue;
                        Spot near = spots.find(o -> Math.abs(o.x - s.x) + Math.abs(o.y - s.y) < 5);
                        if(near != null){
                            if(near.score <= s.score) continue;
                            spots.remove(near, true);
                        }
                        spots.add(s);
                        spots.sort(o -> o.score);
                        if(spots.size > 10) spots.pop();
                    }
                }
            }
            return true;
        }

        /** Whether belts can get to all of its ports. */
        private boolean leaves(Spot s){
            for(int k = 0; k < 2; k++) for(EconPrint.Port q : k == 0 ? s.t.in : s.t.out){
                int x = q.at.x + s.x, y = q.at.y + s.y, d = q.at.rotation;
                if(!g.in(x, y) || !g.free[x + y * g.w] || (g.beside[x + y * g.w] & (EconGround.BELT | EconGround.CORE)) != 0) return false;
                //an input is reached from behind, an output goes on in front
                int nx = x + Geometry.d4x(d) * (k == 0 ? -1 : 1), ny = y + Geometry.d4y(d) * (k == 0 ? -1 : 1);
                if(!g.in(nx, ny) || g.home[nx + ny * g.w] == EconGround.lost) return false;
            }
            return true;
        }

        private boolean stands(Spot s){
            float want = 0, got = 0;
            for(BuildPlan p : s.t.plans){
                int px = p.x + s.x, py = p.y + s.y;
                if(!g.fits(p.block, px, py)) return false;
                if(Auto.board.managed && (p.block instanceof GenericCrafter ||
                    p.block instanceof mindustry.world.blocks.power.PowerGenerator)){
                    for(int x=Plan.lo(p.block,px);x<=Plan.hi(p.block,px);x++)
                        for(int y=Plan.lo(p.block,py);y<=Plan.hi(p.block,py);y++)
                            if(SeaLanes.exposed(x,y)) return false;
                }
                int x0 = Plan.lo(p.block, px), x1 = Plan.hi(p.block, px), y0 = Plan.lo(p.block, py), y1 = Plan.hi(p.block, py);
                if(p.block instanceof Pump && !(p.block instanceof SolidPump)){
                    int l = g.wet[px + py * g.w];
                    for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) if(g.wet[x + y * g.w] == 0 || g.wet[x + y * g.w] != l) return false;
                }
                if(EconFlow.moves(p.block)) for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) if(g.beside[x + y * g.w] != 0) return false;
                Item d = s.t.digging.get(p);
                if(d != null){
                    int n = 0;
                    for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
                        int o = g.ore[x + y * g.w] - 1;
                        if(o == d.id) n++;
                        else if(o >= 0 && content.item(o).hardness <= ((Drill)p.block).tier && !content.item(o).lowPriority) n -= d.lowPriority ? 99 : 1;
                    }
                    if(n <= 0) return false;
                    want += p.block.size * p.block.size;
                    got += n;
                }
            }
            if(want > 0) s.dug = got / want;
            return s.dug > 0.5f;
        }
    }

    // ---- wires ----

    /** Machines of an order that already share their power, by the settings of its nodes and by touching each other. */
    static Seq<Seq<BuildPlan>> tied(Seq<BuildPlan> plans){
        Seq<BuildPlan> l = plans.select(p -> p.block.hasPower && p.block.connectedPower && (p.block.consPower != null || p.block.outputsPower || p.block instanceof PowerNode));
        int[] r = new int[l.size];
        for(int i = 0; i < r.length; i++) r[i] = i;
        IntIntMap at = new IntIntMap();
        for(int i = 0; i < l.size; i++){
            BuildPlan p = l.get(i);
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) at.put(Point2.pack(x, y), i);
        }
        for(int i = 0; i < l.size; i++){
            BuildPlan p = l.get(i);
            if(p.config instanceof Point2[] c) for(Point2 q : c) join(r, i, at.get(Point2.pack(p.x + q.x, p.y + q.y), i));
            int x0 = Plan.lo(p.block, p.x) - 1, x1 = Plan.hi(p.block, p.x) + 1, y0 = Plan.lo(p.block, p.y) - 1, y1 = Plan.hi(p.block, p.y) + 1;
            for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
                if((x == x0 || x == x1) == (y == y0 || y == y1)) continue;
                int o = at.get(Point2.pack(x, y), i);
                Block q = l.get(o).block;
                //two that only eat don't pass it on to each other
                if(o != i && !(p.block.consumesPower && q.consumesPower && !p.block.outputsPower && !q.outputsPower)) join(r, i, o);
            }
        }
        IntMap<Seq<BuildPlan>> by = new IntMap<>();
        for(int i = 0; i < l.size; i++) by.get(find(r, i), Seq::new).add(l.get(i));
        return by.values().toArray().select(g -> g.contains(p -> p.block.consPower != null || p.block instanceof PowerGenerator));
    }

    private static int find(int[] r, int i){
        while(r[i] != i) i = r[i] = r[r[i]];
        return i;
    }

    private static void join(int[] r, int a, int b){
        r[find(r, a)] = find(r, b);
    }

    /** Whether a new node can be tied to it: any machine will do, a node only while it has a free end. */
    private static boolean takes(Building b){
        return b.power != null && b.block.connectedPower && (b.block instanceof PowerNode k ? b.power.links.size < k.maxNodes : b.block.consPower != null || b.block.outputsPower);
    }

    /** The grid that can bear this much more and has a node or generator nearest to these plans. */
    static @Nullable Building grid(Seq<Seq<BuildPlan>> to, float need, @Nullable PowerGraph main){
        Building from = null;
        float near = Float.MAX_VALUE;
        ObjectMap<PowerGraph, Boolean> can = new ObjectMap<>();
        for(Building b : player.team().data().buildings){
            if(!takes(b)) continue;
            if(!can.get(b.power.graph, () -> b.power.graph == main || need > 0 && spare(b.power.graph) >= need)) continue;
            for(var g : to) for(BuildPlan p : g){
                float d = Mathf.dst(b.x, b.y, p.drawx(), p.drawy());
                if(d < near){
                    near = d;
                    from = b;
                }
            }
        }
        return from;
    }

    /**
     * Nodes that tie groups of machines to the main grid or to a nearer one that has enough to spare. They get no settings: the game links a new node to everything in reach.
     * @return null when it can't be done
     */
    static @Nullable Seq<BuildPlan> wire(EconGround g, EconGround.Over over, Seq<Seq<BuildPlan>> to, float need, @Nullable PowerGraph main){
        if(to.isEmpty()) return new Seq<>();
        Building from = grid(to, need, main);
        if(from == null) return null;
        Seq<PowerNode> kinds = new Seq<>();
        for(Block b : content.blocks()) if(b instanceof PowerNode n && b.size <= 2 && n.laserRange < 30 && n.maxNodes > 3 && Plan.available(b) == null) kinds.add(n);
        kinds.sort(n -> n.buildTime);
        //the small ones first, the others reach over water and walls
        for(PowerNode n : kinds){
            EconGround.Over o = new EconGround.Over();
            o.taken.addAll(over.taken);
            o.beside.addAll(over.beside);
            Seq<BuildPlan> l = wire(g, o, to, n, from.power.graph);
            if(l == null) continue;
            over.taken.addAll(o.taken);
            return l;
        }
        return null;
    }

    private static @Nullable Seq<BuildPlan> wire(EconGround g, EconGround.Over over, Seq<Seq<BuildPlan>> to, PowerNode node, PowerGraph graph){
        Seq<BuildPlan> nodes = new Seq<>();
        float reach = node.laserRange - 0.3f, half = node.size / 2f, off = (node.size + 1) % 2 / 2f;
        Seq<Seq<BuildPlan>> left = new Seq<>(to);
        //between the machines and the nearest of the grid, with some room to get around things: the whole map takes far too long
        int[] in = {99999, 99999, -1, -1};
        Seq<Building> sources = player.team().data().buildings.select(b -> takes(b) && b.power.graph == graph);
        for(Seq<BuildPlan> l : to){
            BuildPlan p = l.first();
            Building b = sources.min(o -> Mathf.dst2(o.tile.x, o.tile.y, p.x, p.y));
            if(b == null) return null;
            for(int k = 0; k < 2; k++){
                int x = k == 0 ? p.x : b.tile.x, y = k == 0 ? p.y : b.tile.y;
                in[0] = Math.min(in[0], x - 16);
                in[1] = Math.min(in[1], y - 16);
                in[2] = Math.max(in[2], x + 16);
                in[3] = Math.max(in[3], y + 16);
            }
        }
        while(left.any()){
            //hop by hop over every second tile, from all there is of the grid
            IntIntMap back = new IntIntMap();
            IntSeq open = new IntSeq();
            for(BuildPlan p : nodes) around(g, over, back, open, node, p.x + off, p.y + off, half, Point2.pack(p.x, p.y), in);
            for(Building b : sources){
                Slice.breathe();
                if(b.tile.x > in[0] - 40 && b.tile.x < in[2] + 40 && b.tile.y > in[1] - 40 && b.tile.y < in[3] + 40) around(g, over, back, open, node, b.x / tilesize, b.y / tilesize, b.block.size / 2f, -1, in);
            }
            Seq<BuildPlan> got = null;
            int end = -1;
            //the fewest nodes, those that lead towards the machines first
            IntIntMap hops = new IntIntMap();
            java.util.PriorityQueue<long[]> next = new java.util.PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
            for(int fresh = 0, seen = 0, from = -1; got == null && seen < 6000; seen++){
                Slice.breathe();
                for(; fresh < open.size; fresh++){
                    int k = open.get(fresh), h = hops.get(from, 0) + 1;
                    hops.put(k, h);
                    float far = Float.MAX_VALUE;
                    for(Seq<BuildPlan> l : left) far = Math.min(far, Mathf.dst(l.first().x, l.first().y, Point2.x(k), Point2.y(k)));
                    //in the way of the ports: only when nothing else is left
                    next.add(new long[]{(long)((h + 1.1f * far / reach + (over.beside.contains(k) ? 60 : 0)) * 1024f), k});
                }
                long[] o = next.poll();
                if(o == null) break;
                int k = (int)o[1], x = Point2.x(k), y = Point2.y(k);
                got = left.find(l -> l.contains(p -> Math.abs(p.x - x) < reach + 8 && Math.abs(p.y - y) < reach + 8 && dist(x + off, y + off, p) - half + 0.5f <= reach));
                if(got != null) end = k;
                else around(g, over, back, open, node, x + off, y + off, half, from = k, in);
            }
            if(got == null){
                if(Econ.trace != null) Econ.trace.get("no wire: " + open.size + " places from " + graph.all.size + " of the grid, " + graph.all.count(b -> b.block instanceof PowerNode k && b.power.links.size < k.maxNodes) + " with a free end, " + left.size + " groups left at " + left.first().first().x + "," + left.first().first().y);
                return null;
            }
            left.remove(got, true);
            for(int k = end; k != -1 && !nodes.contains(at(k)); k = back.get(k, -1)){
                BuildPlan p = new BuildPlan(Point2.x(k), Point2.y(k), 0, node);
                nodes.add(p);
                over.add(Seq.with(p));
            }
            if(nodes.size > 40){
                if(Econ.trace != null) Econ.trace.get("no wire: too far");
                return null;
            }
        }
        return nodes;
    }

    private static Boolf<BuildPlan> at(int k){
        return p -> p.x == Point2.x(k) && p.y == Point2.y(k);
    }

    private static void around(EconGround g, EconGround.Over over, IntIntMap back, IntSeq open, PowerNode node, float ox, float oy, float half, int from, int[] in){
        float reach = node.laserRange - 0.3f, own = node.size / 2f, off = (node.size + 1) % 2 / 2f;
        int r = (int)(reach + half + own);
        for(int x = Math.max(in[0], (int)ox - r); x <= Math.min(in[2], ox + r); x++) for(int y = Math.max(in[1], (int)oy - r); y <= Math.min(in[3], oy + r); y++){
            if((x & 1) != 0 || (y & 1) != 0 || !g.in(x, y) || !g.free[x + y * g.w] || (g.beside[x + y * g.w] & EconGround.CORE) != 0) continue;
            int k = Point2.pack(x, y);
            if(back.containsKey(k) || over.taken.contains(k)) continue;
            float away = Mathf.dst(x + off, y + off, ox, oy);
            if(away > reach + half - 0.5f || away < half + own) continue;
            if(node.size > 1 && (!g.fits(node, x, y) || over.taken.contains(Point2.pack(x + 1, y)) || over.taken.contains(Point2.pack(x, y + 1)) || over.taken.contains(Point2.pack(x + 1, y + 1)))) continue;
            back.put(k, from);
            open.add(k);
        }
    }

    private static float dist(float x, float y, BuildPlan p){
        float h = p.block.size / 2f, px = p.drawx() / tilesize, py = p.drawy() / tilesize;
        return Mathf.dst(Math.max(0, Math.abs(x - px) - h), Math.max(0, Math.abs(y - py) - h));
    }

    private static final ObjectMap<PowerGraph, float[]> grids = new ObjectMap<>();
    private static double gridsAt = -1;

    /** What the generators of this one grid make a second. The graph's own last numbers count what batteries give as made, and grow with the length of a frame. */
    static float made(PowerGraph g){
        return sums(g)[0];
    }

    /** Power a second that this one grid makes and doesn't need. What batteries hold is none of it. */
    static float spare(PowerGraph g){
        float[] s = sums(g);
        return Math.min(s[0]-s[1],Power.surplus(g)*60f);
    }

    private static float[] sums(PowerGraph g){
        if(gridsAt != state.tick){
            gridsAt = state.tick;
            grids.clear();
        }
        float[] s = grids.get(g);
        if(s == null) grids.put(g, s = g.consumers.any() && g.consumers.first().cheating() ? new float[]{1e9f, 0} : new float[]{g.getPowerProduced() / Time.delta * 60f, g.getPowerNeeded() / Time.delta * 60f});
        return s;
    }
}
