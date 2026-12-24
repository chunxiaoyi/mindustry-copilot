package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * Raw ore into the core: which patch, which drills, which way home. Thinks up steps that can be built as they are, builds
 * nothing itself and remembers nothing. One kind of ore per belt, new belts keep clear of all others, and a new line takes
 * one tile of core edge at most; most steps take none, because they join a line of ours that still has room.
 */
public class Dig{
    /** Something to build, and what it brings. */
    public static class Step{
        /** more: drills beside a belt that runs already; branch: a new belt into such a line; line: a new way into the core; better: stronger drills in place of weak ones */
        public final String name;
        public final Item item;
        /** in the order in which they go up: from the core outwards, a drill as soon as its belt is there */
        public final Seq<BuildPlan> plans;
        public final ItemSeq cost;
        /** so many more a minute that really get into the core */
        public float gain;
        /** seconds until the first one arrives, and how many of them our unit is busy */
        public float seconds, hands;
        /** core edge tiles it takes */
        public int edge;
        public int x, y;

        Step(String name, Item item, Seq<BuildPlan> plans){
            this.name = name;
            this.item = item;
            this.plans = plans;
            cost = Plan.cost(plans);
        }

        @Override
        public String toString(){
            int n = plans.count(p -> p.block instanceof Drill);
            return name + ", " + n + " drill" + (n == 1 ? "" : "s") + " on " + item.name + " and " + (plans.size - n) + " belts, +" + Math.round(gain) + "/min @ " + x + "," + y;
        }
    }

    /** tiles around a core that are looked at */
    static final int reach = 200;
    /** minutes in which a drill has to pay for itself, or it isn't put beside a new belt */
    private static final float quick = 2f;

    // ---- what may be dug ----

    /** Nothing that only clutters the core: sand, and what no machine is built of. Coal and the like are for whoever asks for them. */
    static boolean wanted(Item i){
        return Spot.fromCore(i) && Book.rawItem(i) && (!i.buildable || content.blocks().contains(b -> !(b instanceof Wall) && b.environmentBuildable() && b.isPlaceable() && Structs.contains(b.requirements, s -> s.item == i)));
    }

    /** Drills that need nothing but the ground, and that can be paid with what may be spent. */
    static Seq<Drill> drills(Item i, Func<Item, Integer> purse){
        Seq<Drill> l = new Seq<>();
        for(Block b : content.blocks()){
            if(!(b instanceof Drill d) || Plan.available(b) != null || d.tier < i.hardness || d.blockedItems != null && d.blockedItems.contains(i)) continue;
            if(Structs.contains(d.consumers, c -> !c.optional) || Structs.contains(d.requirements, s -> purse.get(s.item) < s.amount * state.rules.buildCostMultiplier && !dug(s.item))) continue;
            l.add(d);
        }
        //of two that dig alike the cheaper one
        return l.select(d -> !l.contains(o -> o != d && o.size == d.size && o.getDrillTime(i) <= d.getDrillTime(i) && Book.value(o) < Book.value(d)));
    }

    /** What our unit can fetch by itself needn't lie there yet. */
    private static boolean dug(Item i){
        return !player.dead() && player.unit().type.mineFloor && player.unit().canMine(i) && indexer.hasOre(i);
    }

    static float perMinute(Drill d, Item i, int ore){
        return 3600f / d.getDrillTime(i) * ore;
    }

    /** What a belt with drills on both sides brings when there are too many of them: a tenth more than the game says of it, measured in 160.9 (338 to 343 a minute where it says 300). */
    static float carries(Conveyor c){
        return c.displayedSpeed * 66f;
    }

    /** The plain belt: the cheapest there is. */
    static @Nullable Conveyor belt(){
        Conveyor best = null;
        for(Block b : content.blocks()) if(b instanceof Conveyor c && !(b instanceof ArmoredConveyor) && Plan.available(b) == null && (best == null || base(c) < base(best))) best = c;
        return best;
    }

    private static float base(Block b){
        float v = 0;
        for(ItemStack s : b.requirements) v += s.amount * Book.base(s.item);
        return v;
    }

    // ---- what runs already ----

    /** One piece of a line into a core. */
    static class Pipe{
        Flow.Node n;
        @Nullable Pipe next;
        /** carried now, carried at most, and how much more could be put on here */
        float load, cap, room;
        /** tiles from here to the core */
        int down;
        /** all the way to the core it is ours and carries nothing else */
        boolean ours;
        final Seq<Flow.Node> drills = new Seq<>(false, 2);
    }

    /** All that is the same for every ore: lines, what is in the way, where enemies shoot. */
    static class Net{
        final Flow flow = new Flow(null, null);
        final String by;
        final ObjectMap<Flow.Node, Pipe> pipes = new OrderedMap<>();
        final Seq<CoreBuild> cores = player.team().cores();
        final CoreBuild core = player.team().core();
        final int x0 = Math.max(0, core.tile.x - reach), y0 = Math.max(0, core.tile.y - reach), w = Math.min(world.width() - 1, core.tile.x + reach) - x0 + 1, h = Math.min(world.height() - 1, core.tile.y + reach) - y0 + 1;
        /** 0 not looked at, 1 free ground, 2 not */
        final byte[] open = new byte[w * h];
        /** tiles somebody wants to keep, places that proved bad (x, y, radius), and guns (x, y, range) */
        final IntSet kept = new IntSet();
        /** the tiles around the cores: only for what goes in there */
        final IntSet rim = new IntSet();
        final Seq<float[]> bad = new Seq<>(), guns = new Seq<>();
        /** core edge tiles our lines take, and how many they may take: half of them, the rest is for what is made from the ore */
        int edges, most;
        final @Nullable Conveyor belt = belt();

        Net(String by){
            this.by = by;
            for(var t : state.teams.active) if(t.team != player.team() && t.team != Team.derelict) for(Building b : View.turrets(t)) guns.add(new float[]{b.x / 8f, b.y / 8f, ((Turret)b.block).range / 8f + 4f});
            if(!player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block != null) keep(p);
            for(CoreBuild c : cores){
                lines(flow.at(c.tile.x, c.tile.y));
                for(Point2 e : Edges.getEdges(c.block.size)) rim.add(c.tile.x + e.x + (c.tile.y + e.y) * world.width());
            }
            for(CoreBuild c : cores) most += c.block.size * 2;
        }

        void keep(BuildPlan p){
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) kept.add(x + y * world.width());
        }

        /** Whether we may build on to it: put up for this algorithm or for {@link Grow}, and unchanged since. */
        boolean joins(@Nullable Building b){
            return b != null && (Deed.holds(b, by) || Deed.holds(b, "grow"));
        }

        /** Follows every line from the core outwards. */
        private void lines(@Nullable Flow.Node core){
            if(core == null) return;
            Seq<Pipe> all = new Seq<>();
            //a drill touches several belts, but digs only once
            ObjectSet<Flow.Node> seen = new ObjectSet<>();
            for(Flow.Node n : core.from) if(Flow.carrier(n.block)) all.add(pipe(n, null));
            for(int i = 0; i < all.size; i++){
                Slice.breathe();
                Pipe p = all.get(i);
                if(p.next == null && p.ours) edges++;
                for(Flow.Node f : p.n.from){
                    if(pipes.containsKey(f)) continue;
                    if(Flow.carrier(f.block)) all.add(pipe(f, p));
                    else if(f.block instanceof Drill d){
                        if(!seen.add(f)) continue;
                        p.drills.add(f);
                        float g = rate(d, f);
                        for(Pipe q = p; q != null; q = q.next) q.load += g;
                    }else for(Pipe q = p; q != null; q = q.next) q.ours = false;
                }
            }
            for(Pipe p : all){
                if(p.next != null) p.ours &= p.next.ours;
                p.room = Math.min(p.next == null ? Float.MAX_VALUE : p.next.room, p.cap - p.load);
            }
        }

        private Pipe pipe(Flow.Node n, @Nullable Pipe next){
            Pipe p = new Pipe();
            p.n = n;
            p.next = next;
            p.down = next == null ? 1 : next.down + 1;
            p.ours = joins(n.build) && Long.bitCount(n.items) <= 1;
            p.cap = n.block instanceof Conveyor c ? carries(c) : n.block instanceof BufferedItemBridge b ? b.displayedSpeed * 60f : 600f;
            pipes.put(n, p);
            return p;
        }

        static float rate(Drill d, Flow.Node n){
            Item i = Flow.digs(d, n.x, n.y);
            if(i == null) return 0f;
            float wet = n.build instanceof Drill.DrillBuild b && b.optionalEfficiency > 0 ? d.liquidBoostIntensity * d.liquidBoostIntensity : 1f;
            return perMinute(d, i, Flow.ores(d, n.x, n.y).get(i)) * wet;
        }

        @Nullable Pipe at(int x, int y){
            Flow.Node n = flow.at(x, y);
            return n == null ? null : pipes.get(n);
        }

        /** Whether anything could be built there, never mind what stands next to it. */
        boolean open(int x, int y){
            if(x < x0 || y < y0 || x >= x0 + w || y >= y0 + h) return false;
            int i = x - x0 + (y - y0) * w;
            if(open[i] == 0) open[i] = (byte)(ground(x, y) ? 1 : 2);
            return open[i] == 1;
        }

        private boolean ground(int x, int y){
            Tile t = world.rawTile(x, y);
            if(t.build != null || t.block() != Blocks.air && !t.block().alwaysReplace || !t.floor().placeableOn || t.floor().isDeep() || kept.contains(x + y * world.width())) return false;
            for(float[] g : guns) if(Mathf.within(x, y, g[0], g[1], g[2])) return false;
            return Build.validPlaceIgnoreUnits(belt, player.team(), x, y, 0, true, true);
        }
    }

    // ---- one kind of ore ----

    /** Where the way from a tile ends: in a core, or in a line that carries the same. */
    private static class Sink{
        @Nullable Pipe pipe;
        float room;
    }

    /** A straight belt with drills on both sides, as it was first found. */
    private static class Lane{
        int x, y, dir, length, ore, drills;
        Drill drill;
        float score;
    }

    /** The search for one ore. Belts are laid from the ore to the nearest place that takes it, so the ways are found from there outwards. */
    private static class Ground{
        final Net net;
        final Item item;
        final Conveyor belt;
        final int w, h, x0, y0;
        /** twice the cost of the way home from here, the next tile on it (or -1 - direction where it ends), its length and its end */
        final int[] far, to, length;
        final short[] end;
        final Seq<Sink> sinks = new Seq<>();
        /** 0 not looked at, 1 a belt may lie here, 2 not */
        final byte[] lay;
        final boolean[] ore;
        final IntSeq ores = new IntSeq();
        final @Nullable ItemBridge bridge;
        static final int none = Integer.MAX_VALUE;
        /** what a tile of core edge counts for, in belts */
        static final int edgePrice = 15;
        final int edgeCost;

        Ground(Net net, Item item){
            this.net = net;
            this.item = item;
            //the fewer are left the dearer they get
            edgeCost = edgePrice * (1 + 3 * net.edges / Math.max(1, net.most));
            belt = net.belt;
            w = net.w;
            h = net.h;
            x0 = net.x0;
            y0 = net.y0;
            far = new int[w * h];
            to = new int[w * h];
            length = new int[w * h];
            end = new short[w * h];
            lay = new byte[w * h];
            ore = new boolean[w * h];
            java.util.Arrays.fill(far, none);
            bridge = Plan.bridgeOf(belt) instanceof ItemBridge b && Plan.available(b) == null ? b : null;
            for(int y = 0; y < h; y++){
                Slice.breathe();
                for(int x = 0; x < w; x++){
                    Tile t = world.rawTile(x + x0, y + y0);
                    if(t.drop() != item || t.build != null || t.block() != Blocks.air) continue;
                    ore[x + y * w] = true;
                    ores.add(x + y * w);
                }
            }
        }

        /** Whether a belt of ours can lie there without anything running into it, and without touching a line it has nothing to do with. */
        boolean lay(int x, int y){
            if(!net.open(x, y)) return false;
            int i = x - x0 + (y - y0) * w;
            if(lay[i] == 0) lay[i] = (byte)(!net.rim.contains(x + y * world.width()) && clear(x, y) ? 1 : 2);
            return lay[i] == 1;
        }

        private boolean clear(int x, int y){
            for(Point2 p : Geometry.d4){
                Building b = world.build(x + p.x, y + p.y);
                if(b == null || b.team != player.team() || b instanceof CoreBuild) continue;
                Flow.Node n = net.flow.at(b.tile.x, b.tile.y);
                if(n == null) continue;
                Pipe q = net.pipes.get(n);
                if(q != null && q.ours && same(q)) continue;
                if(Flow.carrier(b.block) || b.block instanceof Unloader || b.block instanceof GenericCrafter || b.block instanceof Separator || b.block instanceof Drill && (n.items | bits(n)) != Flow.bit(item)) return false;
            }
            return true;
        }

        private static long bits(Flow.Node n){
            Item i = n.block instanceof Drill d ? Flow.digs(d, n.x, n.y) : null;
            return i == null ? 0 : Flow.bit(i);
        }

        boolean same(Pipe p){
            return (p.n.items & ~Flow.bit(item)) == 0;
        }

        // ---- the ways home ----

        void ways(boolean edge, float least){
            int most = 2 * 300;
            IntSeq[] open = new IntSeq[most + 1];
            for(Pipe p : net.pipes.values()){
                if(!p.ours || !same(p) || p.room < least || !(p.n.block instanceof Conveyor)) continue;
                Sink s = new Sink();
                s.pipe = p;
                s.room = p.room;
                sinks.add(s);
                for(int d = 0; d < 4; d++) if(d != p.n.rot && lay(p.n.x + Geometry.d4x(d), p.n.y + Geometry.d4y(d))) begin(open, p.n.x + Geometry.d4x(d), p.n.y + Geometry.d4y(d), (d + 2) % 4, 0, p.down, sinks.size - 1);
            }
            if(edge) for(CoreBuild c : net.cores){
                Sink s = new Sink();
                s.room = carries(belt);
                sinks.add(s);
                int a = Plan.lo(c.block, c.tile.x) - 1, b = Plan.hi(c.block, c.tile.x) + 1, l = Plan.lo(c.block, c.tile.y) - 1, m = Plan.hi(c.block, c.tile.y) + 1;
                for(int k = a + 1; k < b; k++){
                    begin(open, k, l, 1, edgeCost * 2, 0, sinks.size - 1);
                    begin(open, k, m, 3, edgeCost * 2, 0, sinks.size - 1);
                }
                for(int k = l + 1; k < m; k++){
                    begin(open, a, k, 0, edgeCost * 2, 0, sinks.size - 1);
                    begin(open, b, k, 2, edgeCost * 2, 0, sinks.size - 1);
                }
            }
            int hop = bridge == null ? 0 : Math.max(8, Math.round(base(bridge) * 2 / base(belt) * 2));
            for(int c = 0; c <= most; c++){
                if(open[c] == null) continue;
                for(int k = 0; k < open[c].size; k++){
                    int i = open[c].items[k];
                    if(far[i] != c) continue;
                    if((k & 31) == 0) Slice.breathe();
                    int x = i % w + x0, y = i / w + y0;
                    for(int d = 0; d < 4; d++){
                        int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
                        if(lay(nx, ny)){
                            push(open, nx, ny, c + price(nx, ny), i, length[i] + 1, end[i]);
                            continue;
                        }
                        //over what is in the way
                        if(hop > 0) for(int r = 2; r <= bridge.range; r++){
                            int bx = x + Geometry.d4x(d) * r, by = y + Geometry.d4y(d) * r;
                            if(lay(bx, by)){
                                push(open, bx, by, c + hop, i, length[i] + r, end[i]);
                                break;
                            }
                        }
                    }
                }
                open[c] = null;
            }
        }

        /** A belt on ore is a drill less some day. */
        private int price(int x, int y){
            Item i = world.rawTile(x, y).drop();
            return i != null && !i.lowPriority ? 6 : 2;
        }

        private void begin(IntSeq[] open, int x, int y, int dir, int cost, int down, int sink){
            if(net.open(x, y) && clear(x, y)) push(open, x, y, cost + price(x, y), -1 - dir, down + 1, sink);
        }

        private void push(IntSeq[] open, int x, int y, int cost, int next, int len, int sink){
            int i = x - x0 + (y - y0) * w;
            if(cost >= far[i] || cost >= open.length) return;
            far[i] = cost;
            to[i] = next;
            length[i] = len;
            end[i] = (short)sink;
            if(open[cost] == null) open[cost] = new IntSeq();
            open[cost].add(i);
        }

        /** The pieces from the core (or the line that is joined) out to this tile. */
        Seq<BuildPlan> way(int i){
            Seq<BuildPlan> l = new Seq<>();
            boolean landed = false;
            while(true){
                int x = i % w + x0, y = i / w + y0, n = to[i];
                if(n < 0){
                    l.add(landed ? new BuildPlan(x, y, -1 - n, bridge) : new BuildPlan(x, y, -1 - n, belt));
                    break;
                }
                int dx = n % w + x0 - x, dy = n / w + y0 - y, d = dx > 0 ? 0 : dy > 0 ? 1 : dx < 0 ? 2 : 3;
                boolean hop = Math.abs(dx) + Math.abs(dy) > 1;
                l.add(hop ? new BuildPlan(x, y, d, bridge, new Point2(dx, dy)) : landed ? new BuildPlan(x, y, d, bridge) : new BuildPlan(x, y, d, belt));
                landed = hop;
                i = n;
            }
            l.reverse();
            return l;
        }

        // ---- drills ----

        /** Ore tiles under such a drill, 0 where it can't stand or would dig something else. */
        short[] under(Drill d){
            short[] v = new short[w * h];
            for(int k = 0; k < ores.size; k++){
                if((k & 15) == 0) Slice.breathe();
                int ox = ores.items[k] % w + x0, oy = ores.items[k] / w + y0;
                for(int x = ox - d.size / 2; x <= ox + (d.size - 1) / 2; x++) for(int y = oy - d.size / 2; y <= oy + (d.size - 1) / 2; y++){
                    if(x < x0 || y < y0 || x >= x0 + w || y >= y0 + h) continue;
                    int i = x - x0 + (y - y0) * w;
                    if(v[i] == 0) v[i] = (short)(stands(d, x, y) ? Plan.oreCount(d, x, y, item) : -1);
                }
            }
            return v;
        }

        private boolean stands(Drill d, int x, int y){
            for(int cx = Plan.lo(d, x); cx <= Plan.hi(d, x); cx++) for(int cy = Plan.lo(d, y); cy <= Plan.hi(d, y); cy++) if(!net.open(cx, cy)) return false;
            for(float[] b : net.bad) if(Mathf.within(x, y, b[0], b[1], b[2])) return false;
            //it hands its ore to everything it touches
            int a = Plan.lo(d, x) - 1, b = Plan.hi(d, x) + 1, l = Plan.lo(d, y) - 1, m = Plan.hi(d, y) + 1;
            for(int k = a + 1; k < b; k++) if(leaks(k, l) || leaks(k, m)) return false;
            for(int k = l + 1; k < m; k++) if(leaks(a, k) || leaks(b, k)) return false;
            return true;
        }

        private boolean leaks(int x, int y){
            Building b = world.build(x, y);
            if(b == null || b.team != player.team() || b instanceof CoreBuild) return false;
            Pipe p = net.at(x, y);
            if(p != null) return !p.ours || !same(p);
            return Flow.carrier(b.block) || b.block.consumesItem(item) || b.block instanceof ItemTurret t && t.ammoTypes.containsKey(item);
        }

        /** Beside belts that run already: no belt, no core edge, the best thing there is as long as there is ore and room. */
        void more(Drill d, short[] v, Seq<Step> out){
            Seq<Object[]> l = new Seq<>();
            for(int i = 0; i < v.length; i++){
                if(v[i] <= 0) continue;
                int x = i % w + x0, y = i / w + y0;
                Pipe p = beside(d, x, y);
                if(p != null) l.add(new Object[]{x, y, (int)v[i], p});
            }
            if(l.isEmpty()) return;
            l.sort(Structs.comps(Structs.comparingInt(o -> -(int)o[2]), Structs.comparingInt(o -> ((Pipe)o[3]).down)));
            ObjectFloatMap<Pipe> room = new ObjectFloatMap<>();
            Seq<BuildPlan> plans = new Seq<>();
            float gain = 0;
            int down = 0, next = 1;
            for(int k = 0; k <= l.size; k++){
                Slice.breathe();
                boolean over = k == l.size;
                if(!over){
                    Object[] o = l.get(k);
                    int x = (int)o[0], y = (int)o[1];
                    Pipe p = (Pipe)o[3], mouth = p;
                    if(plans.contains(q -> Plan.overlap(d, x, y, q.block, q.x, q.y))) continue;
                    while(mouth.next != null) mouth = mouth.next;
                    float left = Math.min(p.room, room.get(mouth, mouth.room)), g = perMinute(d, item, (int)o[2]);
                    if(left < g * 0.6f) continue;
                    room.put(mouth, left - g);
                    plans.add(new BuildPlan(x, y, 0, d));
                    gain += Math.min(g, left);
                    down = Math.max(down, p.down);
                }
                if(plans.any() && (plans.size == next || over && plans.size > next / 2)){
                    Step s = new Step("more", item, plans.copy());
                    s.gain = gain;
                    time(s, plans.first().x, plans.first().y, down);
                    out.add(s);
                    next *= 2;
                }
            }
        }

        private @Nullable Pipe beside(Drill d, int x, int y){
            Pipe best = null;
            int a = Plan.lo(d, x) - 1, b = Plan.hi(d, x) + 1, l = Plan.lo(d, y) - 1, m = Plan.hi(d, y) + 1;
            for(int k = 0; k < d.size * 4; k++){
                int o = k % d.size + 1;
                Pipe p = k < d.size ? net.at(a + o, l) : k < 2 * d.size ? net.at(a + o, m) : k < 3 * d.size ? net.at(a, l + o) : net.at(b, l + o);
                if(p == null || !p.ours || !(p.n.block instanceof Conveyor) || p.room <= 0) continue;
                if(best == null || p.down < best.down) best = p;
            }
            return best;
        }

        /** Better drills on the same tiles. */
        void better(Drill d, Seq<Step> out){
            Seq<Object[]> l = new Seq<>();
            for(Pipe p : net.pipes.values()){
                if(!p.ours || !same(p) || p.room <= 0) continue;
                for(Flow.Node n : p.drills){
                    if(!(n.block instanceof Drill o) || o.size != d.size || !net.joins(n.build) || !d.canReplace(o) || Flow.digs(d, n.x, n.y) != item) continue;
                    float g = perMinute(d, item, Flow.ores(d, n.x, n.y).get(item)) - Net.rate(o, n);
                    if(g > 0) l.add(new Object[]{n.x, n.y, g, p});
                }
            }
            if(l.isEmpty()) return;
            l.sort(o -> -(float)o[2]);
            Seq<BuildPlan> plans = new Seq<>();
            float gain = 0;
            int next = 1;
            for(Object[] o : l){
                plans.add(new BuildPlan((int)o[0], (int)o[1], 0, d));
                gain += Math.min((float)o[2], ((Pipe)o[3]).room);
                if(plans.size != next && o != l.peek()) continue;
                Step s = new Step("better", item, plans.copy());
                s.gain = gain;
                time(s, plans.first().x, plans.first().y, ((Pipe)o[3]).down);
                out.add(s);
                next *= 2;
            }
        }

        // ---- new belts ----

        /** the most tiles a belt runs along its drills */
        static final int longest = 26;
        /** the best few lanes for each size: up to 1, 2, 4, 6, 9, 13 and more drills */
        private static final int[] sizes = {1, 2, 4, 6, 9, 13, 99};
        private static final int few = 4;

        private int v(short[] v, int x, int y){
            return x < x0 || y < y0 || x >= x0 + w || y >= y0 + h ? 0 : v[x - x0 + (y - y0) * w];
        }

        /** The ore under a drill beside a lane: lane axis, side (-1 or 1), the row nearest to the end of the lane. */
        private int beside(short[] v, int s, int x, int y, int dir, int side, int row){
            int dx = Geometry.d4x(dir), dy = Geometry.d4y(dir), lo = Math.min(row, row + s - 1);
            if(dx + dy < 0) lo = -(row + s - 1);
            int across = side > 0 ? 1 + (s - 1) / 2 : -1 - s / 2, along = lo + (s - 1) / 2;
            return dx != 0 ? v(v, x + along, y + across) : v(v, x + across, y + along);
        }

        private BuildPlan stand(Drill d, int x, int y, int dir, int side, int row){
            int s = d.size, dx = Geometry.d4x(dir), dy = Geometry.d4y(dir), lo = dx + dy < 0 ? -(row + s - 1) : row;
            int across = side > 0 ? 1 + (s - 1) / 2 : -1 - s / 2, along = lo + (s - 1) / 2;
            return dx != 0 ? new BuildPlan(x + along, y + across, 0, d) : new BuildPlan(x + across, y + along, 0, d);
        }

        /** Tries every straight belt with drills along it. */
        Seq<Lane> lanes(Drill d, short[] v){
            Lane[][] best = new Lane[sizes.length][few];
            int s = d.size;
            float each = base(d) / base(belt), rate = perMinute(d, item, 1), speed = belt.speed * 3600f;
            //so many ore tiles pay for the drill in time
            float worth = each / rate / quick;
            IntSet seen = new IntSet();
            float[] top = new float[longest + s + 1];
            int[] tops = new int[longest + s + 1], topn = new int[longest + s + 1];
            for(int i = 0; i < v.length; i++){
                if(v[i] <= worth) continue;
                Slice.breathe();
                int ax = i % w + x0, ay = i / w + y0;
                for(int dir = 0; dir < 4; dir++) for(int side = -1; side <= 1; side += 2) for(int b = 0; b < s; b++){
                    //the end of a lane that has this drill beside it as the first one
                    int dx = Geometry.d4x(dir), dy = Geometry.d4y(dir);
                    int across = side > 0 ? 1 + (s - 1) / 2 : -1 - s / 2, along = (dx + dy < 0 ? -(s - 1 - b) : -b) + (s - 1) / 2;
                    int x = dx != 0 ? ax - along : ax - across, y = dx != 0 ? ay - across : ay - along;
                    if(!lay(x, y)) continue;
                    int e = x - x0 + (y - y0) * w;
                    if(far[e] == none || !seen.add(e * 4 + dir)) continue;
                    follow(d, v, x, y, dir, e, best, each, rate, speed, worth, top, tops, topn);
                }
            }
            Seq<Lane> l = new Seq<>();
            for(Lane[] a : best) for(Lane q : a) if(q != null) l.add(q);
            return l;
        }

        /** How it grows from its end outwards, and how it does at every length. */
        private void follow(Drill d, short[] v, int x, int y, int dir, int e, Lane[][] best, float each, float rate, float speed, float worth, float[] top, int[] tops, int[] topn){
            int s = d.size, dx = Geometry.d4x(dir), dy = Geometry.d4y(dir);
            float room = sinks.get(end[e]).room;
            int[] ore = new int[longest + 1], n = new int[longest + 1];
            int length = 0;
            while(length < longest && lay(x + dx * length, y + dy * length) && (length == 0 || far[at(x + dx * length, y + dy * length)] >= far[e])) length++;
            for(int side = -1; side <= 1; side += 2){
                //top[r]: the best with rows below r taken at most
                java.util.Arrays.fill(top, Float.NEGATIVE_INFINITY);
                top[0] = 0;
                tops[0] = topn[0] = 0;
                float have = 0;
                int haveOre = 0, haveN = 0;
                for(int b = 1; b < s; b++){
                    int o = beside(v, s, x, y, dir, side, -b);
                    if(o - worth > Math.max(0, top[s - b])){
                        top[s - b] = o - worth;
                        tops[s - b] = o;
                        topn[s - b] = 1;
                    }
                }
                for(int r = 0; r < length; r++){
                    if(r > 0 && top[r - 1] >= top[r]){
                        top[r] = top[r - 1];
                        tops[r] = tops[r - 1];
                        topn[r] = topn[r - 1];
                    }
                    int o = beside(v, s, x, y, dir, side, r);
                    float with = top[r] + o - worth;
                    if(o > worth && with > top[r + s]){
                        top[r + s] = with;
                        tops[r + s] = tops[r] + o;
                        topn[r + s] = topn[r] + 1;
                    }
                    //everything that begins at or before this row touches the lane already
                    for(int q = r; q <= r + s; q++) if(top[q] > have){
                        have = top[q];
                        haveOre = tops[q];
                        haveN = topn[q];
                    }
                    ore[r] += haveOre;
                    n[r] += haveN;
                }
            }
            for(int r = 0; r < length; r++){
                if(n[r] == 0 || r > 0 && ore[r] == ore[r - 1]) continue;
                float gain = Math.min(room, ore[r] * rate);
                float score = (far[e] / 2f + r + n[r] * each) / gain + (this.length[e] + r / 2f) / speed;
                int c = 0;
                while(n[r] > sizes[c]) c++;
                Lane[] l = best[c];
                int put = -1;
                for(int k = 0; k < few; k++){
                    if(l[k] == null){
                        if(put < 0) put = k;
                        continue;
                    }
                    //only the best of those that are nearly the same
                    if(Math.abs(l[k].x - x) + Math.abs(l[k].y - y) < 4){
                        put = l[k].score > score ? k : -2;
                        break;
                    }
                    if(put < 0 && put != -2 && l[k].score > score && worst(l) == k) put = k;
                }
                if(put < 0) continue;
                Lane q = new Lane();
                q.x = x;
                q.y = y;
                q.dir = dir;
                q.length = r + 1;
                q.ore = ore[r];
                q.drills = n[r];
                q.drill = d;
                q.score = score;
                l[put] = q;
            }
        }

        private static int worst(Lane[] l){
            int w = 0;
            for(int k = 0; k < l.length; k++) if(l[k] == null || l[w] != null && l[k].score > l[w].score) w = k;
            return w;
        }

        private int at(int x, int y){
            return x - x0 + (y - y0) * w;
        }

        /** The same lane with everything in its place, null when something turns out not to fit. */
        @Nullable Step step(Lane q, short[] v){
            int e = at(q.x, q.y), dx = Geometry.d4x(q.dir), dy = Geometry.d4y(q.dir), s = q.drill.size;
            Seq<BuildPlan> way = way(e), plans = new Seq<>();
            if(DBG != null) DBG.append(item.name + " " + q.drills + "@" + q.x + "," + q.y + " ore " + q.ore + " score " + (int)(q.score * 60) + "s way " + way.size + "; ");
            for(BuildPlan p : way) if(dx * (p.x - q.x) + dy * (p.y - q.y) > 0 && dx * (p.y - q.y) + dy * (p.x - q.x) == 0) return null;
            Seq<BuildPlan> drills = new Seq<>();
            for(int side = -1; side <= 1; side += 2) row(q, v, side, way, drills);
            if(drills.isEmpty()) return null;
            plans.addAll(way);
            float ore = 0;
            for(int r = 0; r < q.length; r++){
                if(r > 0) plans.add(new BuildPlan(q.x + dx * r, q.y + dy * r, (q.dir + 2) % 4, belt));
                for(BuildPlan p : drills){
                    int lo = dx != 0 ? Plan.lo(p.block, p.x) : Plan.lo(p.block, p.y), hi = lo + s - 1, at = dx != 0 ? q.x : q.y;
                    int row = Math.max(0, dx + dy > 0 ? lo - at : at - hi);
                    if(row != r) continue;
                    plans.add(p);
                    ore += Plan.oreCount(q.drill, p.x, p.y, item);
                }
            }
            //a belt beyond the last drill is of no use
            while(plans.any() && plans.peek().block == belt) plans.pop();
            Seq<BuildPlan> ok = new Seq<>();
            for(BuildPlan p : plans){
                Slice.breathe();
                if(DBG != null && Plan.whyNot(p.block, p.x, p.y, p.rotation, ok, net.by) != null) DBG.append(q.drills + "@" + q.x + "," + q.y + " " + Plan.whyNot(p.block, p.x, p.y, p.rotation, ok, net.by) + "; ");
                if(Plan.whyNot(p.block, p.x, p.y, p.rotation, ok, net.by) != null || Role.busy(p.block, p.x, p.y)) return null;
                ok.add(p);
            }
            Sink to = sinks.get(end[e]);
            Step t = new Step(to.pipe == null ? "line" : "branch", item, plans);
            t.gain = Math.min(to.room, perMinute(q.drill, item, (int)ore));
            t.edge = to.pipe == null ? 1 : 0;
            time(t, drills.first().x, drills.first().y, length[e]);
            return t;
        }

        /** The drills on one side, by the same reckoning as in {@link #follow}. */
        private void row(Lane q, short[] v, int side, Seq<BuildPlan> way, Seq<BuildPlan> out){
            int s = q.drill.size, len = q.length;
            float worth = base(q.drill) / base(belt) / perMinute(q.drill, item, 1) / quick;
            float[] top = new float[len + s + 1];
            int[] took = new int[len + s + 1];
            java.util.Arrays.fill(top, Float.NEGATIVE_INFINITY);
            java.util.Arrays.fill(took, none);
            top[0] = 0;
            for(int r = -s + 1; r < len; r++){
                if(r > 0 && top[r - 1] >= top[r]){
                    top[r] = top[r - 1];
                    took[r] = none;
                }
                int o = beside(v, s, q.x, q.y, q.dir, side, r);
                BuildPlan p = stand(q.drill, q.x, q.y, q.dir, side, r);
                if(o <= worth || way.contains(b -> Plan.overlap(b.block, b.x, b.y, p.block, p.x, p.y))) continue;
                float with = (r < 0 ? 0 : top[r]) + o - worth;
                if(with <= top[r + s]) continue;
                top[r + s] = with;
                took[r + s] = r;
            }
            int r = 0;
            for(int k = 0; k < top.length; k++) if(top[k] > top[r]) r = k;
            while(r > 0){
                if(took[r] == none){
                    r--;
                    continue;
                }
                out.add(stand(q.drill, q.x, q.y, q.dir, side, took[r]));
                r = took[r];
            }
        }

        /** Flying there, putting it up, the first ore, and its way on the belt. */
        private void time(Step s, int x, int y, int tiles){
            Unit u = player.unit();
            float build = 0;
            for(BuildPlan p : s.plans) build += p.block.buildTime * state.rules.buildCostMultiplier / Math.max(0.01f, u.type.buildSpeed * state.rules.buildSpeed(player.team())) + 1.5f;
            float fly = Math.max(0, Mathf.dst(x * 8, y * 8, u.x, u.y) - u.type.buildRange * 0.6f) / Miners.speed(u.type);
            s.x = x;
            s.y = y;
            s.hands = (build + 2 * fly) / 60f;
            float first = 0;
            for(BuildPlan p : s.plans) if(p.block instanceof Drill d) first = Math.max(first, d.getDrillTime(item) / Math.max(1, Plan.oreCount(d, p.x, p.y, item)));
            s.seconds = (build + fly + first) / 60f + 1f + tiles / (belt.speed * 60f);
        }
    }

    static StringBuilder DBG;
    // ---- to be called ----

    /** All steps for one ore, in no order. @param edge whether new lines into the core are allowed */
    static Seq<Step> steps(Net net, Item item, Func<Item, Integer> purse, boolean edge){
        Seq<Step> l = new Seq<>();
        if(net.belt == null || !wanted(item) || !indexer.hasOre(item)) return l;
        Seq<Drill> drills = drills(item, purse);
        if(drills.isEmpty()) return l;
        Ground g = new Ground(net, item);
        if(g.ores.isEmpty() && net.pipes.isEmpty()) return l;
        g.ways(edge && net.edges < net.most, net.belt.displayedSpeed * 60f * 0.25f);
        for(Drill d : drills){
            short[] v = g.under(d);
            g.more(d, v, l);
            g.better(d, l);
            for(Lane q : g.lanes(d, v)){
                Step s = g.step(q, v);
                if(s != null) l.add(s);
            }
        }
        return l;
    }

    /**
     * Ways to get more of an ore into the core, the best first, all of them payable.
     * @param want so many more a minute
     * @param purse what may be spent of an item
     */
    public static Seq<Step> options(Item item, float want, Func<Item, Integer> purse){
        String as = Plan.as.get();
        Net net = new Net(as != null ? as : Slice.inside() ? Auto.who() : "cmd");
        Seq<Step> l = steps(net, item, purse, true).select(s -> !s.cost.toSeq().contains(c -> purse.get(c.item) < c.amount));
        ObjectFloatMap<Step> worth = new ObjectFloatMap<>();
        for(Step s : l) worth.put(s, Math.min(s.gain, want) * (Book.horizon - s.seconds / 60f) * Book.price(item) - Book.value(s.cost) - s.edge * Ground.edgePrice * Book.value(net.belt));
        l.sort(s -> -worth.get(s, 0f));
        return l;
    }
}
