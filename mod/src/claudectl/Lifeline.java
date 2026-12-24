package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.ItemBridge.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;

import java.util.PriorityQueue;

import static mindustry.Vars.*;

/**
 * Keeps water behind the turrets that put out fires. Follows every supply line upstream over living and destroyed pieces;
 * when no living way to a source is left, asks for the fewest pieces that open one again, and for the power behind it.
 */
public class Lifeline extends Algo{
    /** pos() of a turret, key of the fire need that waits for its water; filled by whoever fights the fire */
    static final IntMap<String> waiting = new IntMap<>();
    /** pos() of turrets that are dry but get their water back as soon as the pieces that were asked for stand; those don't need a stand-in */
    static final IntSet coming = new IntSet();
    /** who has to have an extinguishing liquid */
    static Boolf<Building> watched = b -> b.block instanceof LiquidTurret;

    /** ticks: how long a destroyed piece is remembered, how long a turret may stand without any line before somebody is told */
    static final int KEEP = 60 * 60 * 10, GRACE = 60 * 30;
    /** seconds of shooting that have to be left in routers and tanks to call it a buffer */
    static final float BUFFER = 10f;
    /** costs on the way upstream: a missing piece, a place where somebody builds already, a machine that can't get power. Build time decides ties. */
    private static final double MISSING = 1e7, SITE = 1e3, DARK = 1e10;
    /** ways through a piece: normal, 1 to 4 straight through a junction, a bridge that has nowhere to send and spills to its sides */
    private static final int PASS = 0, END = 5;

    /** A building that stands, or one that was destroyed and could come back. */
    static class Piece{
        final Block block;
        final int x, y, rot;
        final Object config;
        /** null when it is gone */
        @Nullable Building build;
        /** somebody puts it up right now and it isn't one of the destroyed ones */
        boolean site;
        /** its entry in the game's own list */
        @Nullable BlockPlan plan;
        double since;
        private int fits;

        Piece(Block block, int x, int y, int rot, Object config){
            this.block = block;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.config = config;
        }

        Piece(Building b){
            this(b.block, b.tile.x, b.tile.y, b.rotation, null);
            build = b;
        }

        int pos(){
            return Point2.pack(x, y);
        }

        boolean covers(int cx, int cy){
            return cx >= Plan.lo(block, x) && cx <= Plan.hi(block, x) && cy >= Plan.lo(block, y) && cy <= Plan.hi(block, y);
        }

        /** missing, and to be asked for */
        boolean gone(){
            return build == null && !site;
        }

        boolean fits(){
            if(fits == 0) fits = Plan.available(block) == null && Build.validPlaceIgnoreUnits(block, player.team(), x, y, rot, true, true) ? 1 : 2;
            return fits == 1;
        }

        /** Same as Tile.absoluteRelativeTo: which side of this piece a tile lies on. */
        int side(int cx, int cy){
            float o = block.size % 2 == 0 ? 0.5f : 0f, dx = cx - x - o, dy = cy - y - o;
            if(Math.abs(dx) > Math.abs(dy)) return dx >= 1 ? 0 : dx <= -1 ? 2 : -1;
            return dy >= 1 ? 1 : dy <= -1 ? 3 : -1;
        }

        /** Same with the tile of another piece that is closest to this one. */
        int side(Piece o){
            int lo = -(o.block.size - 1) / 2, hi = o.block.size / 2;
            return side(o.x + Mathf.clamp(x - o.x, lo, hi), o.y + Mathf.clamp(y - o.y, lo, hi));
        }
    }

    /** One place on the way upstream; down leads back to the turret. */
    private static class Step{
        final Piece p;
        final int mode;
        final Step down;
        final double cost;
        final boolean living;
        boolean done;

        Step(Piece p, int mode, Step down, double cost, boolean living){
            this.p = p;
            this.mode = mode;
            this.down = down;
            this.cost = cost;
            this.living = living;
        }
    }

    /** A grid or a destroyed piece on the way from a machine to power. */
    private static class Hop{
        final Object o;
        final Hop from;
        final float cost;

        Hop(Object o, Hop from, float cost){
            this.o = o;
            this.from = from;
            this.cost = cost;
        }
    }

    /** One turret and what stands between it and its source. */
    private static class Line{
        final Building end;
        /** all tiles of the way, to notice at once when one is hit */
        final IntSet on = new IntSet();
        /** missing pieces, source side first */
        Seq<Piece> water = new Seq<>(), power = new Seq<>();
        /** living machines on the way that need power */
        final Seq<Building> machines = new Seq<>();
        boolean dirty = true, whole, found, dark, other;
        /** seconds that routers and tanks still last */
        float left;
        double walked = -1e9, cut = -1;
        int seen;
        String waterKey, powerKey, told;

        Line(Building end){
            this.end = end;
        }
    }

    private static class Group{
        final Seq<Line> lines = new Seq<>();
        final Seq<Piece> pieces = new Seq<>();
    }

    private final Seq<Line> lines = new Seq<>();
    /** own memory of what was destroyed, by position */
    private final IntMap<Piece> memory = new IntMap<>();
    /** taken down by somebody although the game's list still has them */
    private final IntSet refused = new IntSet();
    /** everything that is gone, by every tile it covered */
    private final IntMap<Piece> tiles = new IntMap<>();
    /** those of them that carry power: all, only nodes, only diodes, the rest */
    private final Seq<Piece> wires = new Seq<>(), nodes = new Seq<>(), diodes = new Seq<>(), cells = new Seq<>();
    private Seq<String> posted = new Seq<>(), before = new Seq<>();
    /** counts what was built and lost; the rest says when the game's list was last read, and how long it was */
    private int changes = 1, synced, listed;
    private double scanned = -1e9, read;
    private Team team;

    //only for the round that runs
    private final IntMap<Step> best = new IntMap<>();
    private final PriorityQueue<Step> open = new PriorityQueue<>((a, b) -> Double.compare(a.cost, b.cost));
    private final IntSet asked = new IntSet();
    private final ObjectMap<PowerGraph, Boolean> lit = new ObjectMap<>();

    //kept for some seconds while nothing is built or lost: what joins what in the grids, and what brings power back to a machine
    private final ObjectMap<Object, Seq<Object>> grid = new ObjectMap<>(), beside = new ObjectMap<>();
    private final ObjectMap<Object, Seq<Piece>> joined = new ObjectMap<>();
    private final IntMap<Seq<Piece>> named = new IntMap<>();
    private final ObjectMap<Object, Seq<Piece>> ways = new ObjectMap<>();
    /** nodes with a line to spare */
    private final Seq<Building> spare = new Seq<>();
    private final IntSet wanted = new IntSet();
    private double wired = -1e9;

    public Lifeline(){
        super("lifeline", 20, "finds the break when a fire fighting turret is cut off from its water, and asks for the missing pieces");
        Events.on(BlockDestroyEvent.class, e -> {
            if(ours(e.tile.team()) && e.tile.build != null) lost(e.tile.build);
        });
        Events.on(BlockBuildBeginEvent.class, e -> {
            if(ours(e.team)) touch(e.tile, e.tile.block());
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(ours(e.team)) settled(e.tile, e.breaking);
        });
    }

    private static boolean ours(Team t){
        return player != null && t == player.team();
    }

    @Override
    public void reset(){
        memory.clear();
        refused.clear();
        tiles.clear();
        lines.clear();
        wired = -1e9;
        posted.clear();
        waiting.clear();
        coming.clear();
        scanned = -1e9;
        changes++;
    }

    @Override
    public void stop(){
        posted.clear();
        for(Line l : lines) l.waterKey = l.powerKey = l.told = null;
    }

    @Override
    public String line(){
        int cut = lines.count(l -> !l.whole && !l.other);
        if(lines.isEmpty()) return "no water turrets";
        if(cut == 0) return lines.size + " water turrets, all have a line to a source";
        IntSet pieces = new IntSet();
        for(Line l : lines) for(Piece p : l.water) pieces.add(p.pos());
        for(Line l : lines) for(Piece p : l.power) pieces.add(p.pos());
        return cut + " of " + lines.size + " water turrets cut off, " + (pieces.isEmpty() ? "nothing known that would bring them back" : pieces.size + " pieces asked for");
    }

    // ---- what is gone ----

    static boolean wire(Block b){
        return b instanceof PowerNode || b instanceof PowerDiode || b.hasPower && b.outputsPower;
    }

    /** Makes power by itself, batteries don't. */
    private static boolean maker(Block b){
        return b.outputsPower && (b.consPower == null || !b.consPower.buffered);
    }

    private void lost(Building b){
        Block block = b.block;
        Object config;
        if(b instanceof ConstructBuild c){
            //the game doesn't bring back what was being taken down either
            if(!c.wasConstructing || c.current == null) return;
            block = c.current;
            config = c.lastConfig;
        }else config = b.config();
        if(!block.outputsLiquid && !wire(block) || !block.rebuildable) return;
        Piece p = new Piece(block, b.tile.x, b.tile.y, b.rotation, config);
        p.since = state.tick;
        Queue<BlockPlan> list = b.team.data().plans;
        if(!list.isEmpty() && list.first().x == p.x && list.first().y == p.y && list.first().block == block) p.plan = list.first();
        if(memory.size > 4000) forgetOld();
        memory.put(p.pos(), p);
        refused.remove(p.pos());
        touch(b.tile, block);
    }

    /** Something was finished or taken down here: what was destroyed on these tiles before is no longer wanted. */
    private void settled(Tile t, boolean breaking){
        Block b = t.build instanceof ConstructBuild c && c.current != null ? c.current : t.block();
        if(breaking) refused.add(t.pos());
        else refused.remove(t.pos());
        Seq<Piece> over = new Seq<>();
        for(Piece p : memory.values()) if(Plan.overlap(b, t.x, t.y, p.block, p.x, p.y)) over.add(p);
        for(Piece p : over) memory.remove(p.pos());
        if(over.any() || tiles.containsKey(t.pos())) changes++;
        touch(t, b);
    }

    private void touch(Tile t, Block b){
        if(t.build instanceof ConstructBuild c && c.current != null) b = c.current;
        if(b.outputsLiquid || wire(b)) changes++;
        for(int x = Plan.lo(b, t.x); x <= Plan.hi(b, t.x); x++) for(int y = Plan.lo(b, t.y); y <= Plan.hi(b, t.y); y++){
            int pos = Point2.pack(x, y);
            for(Line l : lines) if(l.on.contains(pos)) l.dirty = true;
        }
    }

    private void forgetOld(){
        Seq<Piece> old = new Seq<>();
        for(Piece p : memory.values()){
            Building b = world.build(p.x, p.y);
            //removed: a player wiped the ghost away, or something was built over it
            if(state.tick - p.since > KEEP || p.plan != null && p.plan.removed || b != null && !(b instanceof ConstructBuild)) old.add(p);
        }
        for(Piece p : old) memory.remove(p.pos());
    }

    /** Puts the game's list and the own memory together. */
    private void sync(){
        synced = changes;
        listed = team.data().plans.size;
        read = state.tick;
        forgetOld();
        tiles.clear();
        wires.clear();
        nodes.clear();
        diodes.clear();
        cells.clear();
        wired = -1e9;
        Queue<BlockPlan> list = team.data().plans;
        for(int i = 0; i < list.size; i++){
            Slice.breathe();
            BlockPlan q = list.get(i);
            int pos = Point2.pack(q.x, q.y);
            if(!q.block.outputsLiquid && !wire(q.block) || refused.contains(pos)) continue;
            Piece m = memory.get(pos);
            if(m != null && m.block == q.block){
                m.plan = q;
                continue;
            }
            Building b = world.build(q.x, q.y);
            if(b == null || b instanceof ConstructBuild) index(new Piece(q.block, q.x, q.y, q.rotation, q.config));
        }
        for(Piece p : memory.values()) index(p);
    }

    private void index(Piece p){
        p.fits = 0;
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) tiles.put(Point2.pack(x, y), p);
        if(!wire(p.block)) return;
        wires.add(p);
        (p.block instanceof PowerNode ? nodes : p.block instanceof PowerDiode ? diodes : cells).add(p);
    }

    /** The piece on a tile that has to do with liquids, standing or gone. */
    private @Nullable Piece at(int x, int y){
        Building b = world.build(x, y);
        if(b == null) return tiles.get(Point2.pack(x, y));
        if(b.team != team) return null;
        if(!(b instanceof ConstructBuild c)) return b.block.outputsLiquid ? new Piece(b) : null;
        if(!c.wasConstructing) return null;
        Piece p = tiles.get(Point2.pack(x, y));
        if(p != null && p.block == c.current && p.x == c.tile.x && p.y == c.tile.y) return p;
        p = new Piece(c.current, c.tile.x, c.tile.y, c.rotation, c.lastConfig);
        p.site = true;
        return p;
    }

    // ---- how liquids move ----

    private static int link(Piece p){
        if(p.build instanceof ItemBridgeBuild b) return b.link;
        return p.config instanceof Point2 c ? Point2.pack(p.x + c.x, p.y + c.y) : p.config instanceof Integer i ? i : -1;
    }

    /** Where a bridge sends to, also when that end is gone. */
    private @Nullable Piece target(Piece p){
        int l = link(p), x = Point2.x(l), y = Point2.y(l);
        Piece t = l == -1 || !((ItemBridge)p.block).positionsValid(p.x, p.y, x, y) ? null : at(x, y);
        return t == null || t.block != p.block || t.x != x || t.y != y || link(t) == p.pos() ? null : t;
    }

    private Seq<Piece> senders(Piece p){
        Seq<Piece> l = new Seq<>(4);
        for(int d = 0; d < 4; d++) for(int i = 1; i <= ((ItemBridge)p.block).range; i++){
            Piece f = at(p.x + Geometry.d4x(d) * i, p.y + Geometry.d4y(d) * i);
            if(f == null || f.block != p.block || link(f) != p.pos()) continue;
            if(target(f) != null) l.add(f);
        }
        return l;
    }

    private static boolean good(@Nullable Liquid l){
        return l != null && l.canExtinguish();
    }

    /** Makes an extinguishing liquid out of nothing or from something else. */
    private static boolean source(Piece p){
        Block b = p.block;
        if(b instanceof SolidPump s) return good(s.result);
        if(b instanceof Pump){
            for(int x = Plan.lo(b, p.x); x <= Plan.hi(b, p.x); x++) for(int y = Plan.lo(b, p.y); y <= Plan.hi(b, p.y); y++){
                Tile t = world.tile(x, y);
                if(t != null && t.floor().liquidDrop != null) return good(t.floor().liquidDrop);
            }
            return false;
        }
        if(b instanceof LiquidSource) return (p.build != null ? p.build.config() : p.config) instanceof Liquid l && good(l);
        LiquidStack out = b instanceof GenericCrafter c ? c.outputLiquids == null ? null : Structs.find(c.outputLiquids, s -> good(s.liquid)) : b instanceof ConsumeGenerator g ? g.outputLiquid : b instanceof ThermalGenerator g ? g.outputLiquid : null;
        return out != null && good(out.liquid) && (p.build == null || p.build.efficiency > 0 || p.build.liquids.get(out.liquid) > 1f);
    }

    /** Whether f gives its liquid to its neighbour r (or into it, for a junction). */
    private boolean pours(Piece f, Piece r){
        Block b = f.block;
        if(b instanceof Conduit) return r.covers(f.x + Geometry.d4x(f.rot), f.y + Geometry.d4y(f.rot));
        if(b instanceof LiquidRouter) return true;
        if(b instanceof LiquidBridge){
            //only an end spills, and not back towards where its liquid comes from
            Piece t = target(f);
            if(t != null && t.build != null) return false;
            int to = f.side(r);
            return !senders(f).contains(s -> f.side(s.x, s.y) == to);
        }
        if(!source(f)) return false;
        if(b instanceof GenericCrafter c) for(int i = 0; i < c.outputLiquids.length; i++){
            int dir = i < c.liquidOutputDirections.length ? c.liquidOutputDirections[i] : -1;
            if(good(c.outputLiquids[i].liquid) && dir != -1 && (dir + f.rot) % 4 != f.side(r)) return false;
        }
        return true;
    }

    /** Whether r lets liquid in from its neighbour f. */
    private boolean takes(Piece r, Piece f){
        if(r.block instanceof Conduit){
            int d = f.side(r.x, r.y);
            if((d + 2) % 4 == r.rot) return false;
            //plated ones: conduits and junctions from the sides too, everything else only from right behind
            return !(r.block instanceof ArmoredConduit) || f.block instanceof Conduit || f.block instanceof LiquidJunction || d == r.rot;
        }
        if(r.block instanceof LiquidBridge){
            Piece t = target(r);
            return t != null && r.side(t.x, t.y) != r.side(f);
        }
        return true;
    }

    private void up(Step s){
        Piece r = s.p;
        if(r.block instanceof LiquidJunction){
            int d = s.mode - 1;
            Piece f = at(r.x - Geometry.d4x(d), r.y - Geometry.d4y(d));
            if(f != null) offer(f, r, d, s);
            return;
        }
        if(r.block instanceof Pump) return;
        if(r.block instanceof LiquidBridge){
            for(Piece f : senders(r)) push(f, PASS, s);
            if(s.mode == END) return;
        }
        for(Point2 e : Edges.getEdges(r.block.size)){
            int x = r.x + e.x, y = r.y + e.y;
            //most neighbours of a pipe are pipes that lead elsewhere
            if(world.build(x, y) instanceof Conduit.ConduitBuild c && !r.covers(x + Geometry.d4x(c.rotation), y + Geometry.d4y(c.rotation))) continue;
            Piece f = at(x, y);
            if(f != null && takes(r, f)) offer(f, r, -1, s);
        }
    }

    private void offer(Piece f, Piece r, int dir, Step s){
        if(f.block instanceof LiquidJunction) push(f, 1 + (dir >= 0 ? dir : f.side(r)), s);
        else if(pours(f, r)) push(f, f.block instanceof LiquidBridge ? END : PASS, s);
    }

    /** Pumps, makers, and bridges that carry something across stand still without power. */
    private static boolean machine(Piece p, int mode){
        return p.block.consPower != null && !p.block.consPower.buffered && !(p.block instanceof LiquidBridge && mode == END);
    }

    private void push(Piece p, int mode, Step down){
        int id = (p.x + p.y * world.width()) * 6 + mode;
        Step old = best.get(id);
        if(old != null && old.done) return;
        double cost = down.cost + 0.01;
        boolean living = down.living && p.build != null;
        if(p.site) cost += SITE;
        else if(p.build == null){
            if(!p.fits()) return;
            cost += p.block.buildTime + (asked.contains(p.pos()) ? 0 : MISSING);
        }
        if(machine(p, mode)){
            Seq<Piece> way = power(p);
            if(way != null){
                if(way.isEmpty()) cost += DARK;
                else for(Piece w : way) cost += w.block.buildTime + (asked.contains(w.pos()) ? 0 : MISSING);
                living = false;
            }
        }
        if(old != null && old.cost <= cost) return;
        Step s = new Step(p, mode, down, cost, living);
        best.put(id, s);
        open.add(s);
    }

    /** Finds the cheapest way from a turret to a source and writes down what is missing on it. */
    private void walk(Line l){
        l.dirty = false;
        l.walked = state.tick;
        l.seen = changes;
        l.on.clear();
        l.machines.clear();
        l.water = new Seq<>();
        l.power = new Seq<>();
        l.whole = l.found = l.dark = false;
        float stock = 0;
        Step end = null, s = new Step(new Piece(l.end), PASS, null, 0, true);
        best.clear();
        open.clear();
        open.add(s);
        for(int n = 0; n < 8000 && (s = open.poll()) != null; n++){
            if(s.done) continue;
            s.done = true;
            if(s.down != null && source(s.p)){
                end = s;
                break;
            }
            if(s.living && s.p.block instanceof LiquidRouter && good(s.p.build.liquids.current())) stock += s.p.build.liquids.currentAmount();
            up(s);
        }
        l.left = stock / use(l.end);
        if(end == null) return;
        l.found = true;
        l.whole = end.living;
        l.dark = end.cost >= DARK;
        for(s = end; s.down != null; s = s.down){
            Piece p = s.p;
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) l.on.add(Point2.pack(x, y));
            if(p.gone()) l.water.addUnique(p);
            if(!machine(p, s.mode)) continue;
            if(p.build != null) l.machines.add(p.build);
            Seq<Piece> way = power(p);
            if(way != null) for(Piece w : way){
                l.power.addUnique(w);
                //what brings one machine back can serve the next one too
                wanted.add(w.pos());
            }
        }
        l.power.removeAll(p -> l.water.contains(p));
    }

    /** Units of liquid per second that a consumer uses while it works. */
    private static float use(Building b){
        if(!(b.block instanceof LiquidTurret t)) return 10f;
        var ammo = t.ammoTypes.get(Liquids.water);
        return 60f / Math.max(t.reload, 1f) / (ammo == null ? 1f : ammo.ammoMultiplier);
    }

    // ---- power ----

    /** More than a tenth of what is needed, or a second's worth in the batteries. */
    private boolean lit(PowerGraph g){
        Boolean known = lit.get(g);
        if(known == null){
            float need = g.getPowerNeeded(), made = g.getPowerProduced();
            lit.put(g, known = made > 0 && made >= need * 0.1f || g.getBatteryStored() > Math.max(need * 60f, 1f) || !g.consumers.isEmpty() && g.consumers.first().cheating());
        }
        return known;
    }

    /**
     * Cheapest set of destroyed nodes, diodes, batteries and generators between a machine and a grid with power, grid side first.
     * Null when it has or will have power, empty when nothing helps.
     */
    private @Nullable Seq<Piece> power(Piece p){
        if(p.build != null && lit(p.build.power.graph)) return null;
        rewire();
        Object start = p.build != null ? p.build.power.graph : p;
        Seq<Piece> way = ways.get(start);
        if(way == null) ways.put(start, way = way(start));
        return way.contains(p) ? null : way;
    }

    private void rewire(){
        if(state.tick - wired < 300 && state.tick >= wired) return;
        wired = state.tick;
        ways.clear();
        grid.clear();
        beside.clear();
        spare.clear();
        wanted.clear();
        joined.clear();
        named.clear();
        for(Block b : content.blocks()) if(b instanceof PowerNode n && n.autolink) for(Building m : team.data().getBuildings(b)) if(m.power.links.size < n.maxNodes) spare.add(m);
        for(Piece n : nodes) if(n.config instanceof Point2[] l) for(Point2 q : l) named.get(Point2.pack(n.x + q.x, n.y + q.y), Seq::new).add(n);
        for(Piece w : wires) for(Object o : beside(w)) if(o instanceof PowerGraph) joined.get(o, Seq::new).add(w);
    }

    private Seq<Piece> way(Object start){
        Seq<Piece> way = new Seq<>();
        ObjectFloatMap<Object> cost = new ObjectFloatMap<>();
        PriorityQueue<Hop> front = new PriorityQueue<>((a, b) -> Float.compare(a.cost, b.cost));
        front.add(new Hop(start, null, 0));
        cost.put(start, 0);
        for(Hop h; (h = front.poll()) != null; ){
            if(cost.get(h.o, 0) < h.cost) continue;
            if(h.from != null && (h.o instanceof PowerGraph g ? lit(g) : maker(((Piece)h.o).block))){
                for(Hop x = h; x.from != null; x = x.from) if(x.o instanceof Piece q) way.add(q);
                //a new machine beside a grid that runs lacks nothing: it stands for itself
                if(way.isEmpty() && start instanceof Piece q) way.add(q);
                break;
            }
            for(Object x : feeders(h.o)){
                //a generator is a worse bet than a grid that runs: nobody knows whether it gets its fuel
                float c = h.cost + (x instanceof Piece q ? wanted.contains(q.pos()) ? 0.01f : 1f + q.block.buildTime * 1e-5f + (maker(q.block) ? 0.1f : 0f) : 0f);
                if(cost.get(x, Float.MAX_VALUE) <= c || x instanceof Piece q && !q.fits()) continue;
                cost.put(x, c);
                front.add(new Hop(x, h, c));
            }
        }
        return way;
    }

    /** Grids and destroyed pieces that a grid or a destroyed piece could get power from. Worked out only where the search comes by. */
    private Seq<Object> feeders(Object o){
        Seq<Object> known = grid.get(o);
        if(known != null) return known;
        Seq<Object> l = new Seq<>();
        if(o instanceof Piece p){
            //a diode only lets power through from its back
            if(p.block instanceof PowerDiode) l.add(grid(p.x - Geometry.d4x(p.rot), p.y - Geometry.d4y(p.rot), null));
            else l.addAll(touching(p));
        }else{
            Seq<Piece> w = joined.get(o);
            if(w != null) l.addAll(w);
        }
        for(Piece w : diodes) if(w != o && grid(w.x + Geometry.d4x(w.rot), w.y + Geometry.d4y(w.rot), null) == o) l.add(w);
        for(Building d : team.data().getBuildings(Blocks.diode)) if(d.front() != null && d.front().power != null && d.front().power.graph == o && d.back() != null && d.back().power != null) l.add(d.back().power.graph);
        l.remove(x -> x == null);
        grid.put(o, l);
        return l;
    }

    /** The grid on a tile, or the destroyed piece there that would join one. With a block given: only what it conducts to by touch. */
    private @Nullable Object grid(int x, int y, @Nullable Block by){
        Building b = world.build(x, y);
        if(b != null && !(b instanceof ConstructBuild)){
            if(b.team != team || b.power == null || by != null && (b.block.insulated || by.consumesPower && b.block.consumesPower && !by.outputsPower && !b.block.outputsPower && !by.conductivePower && !b.block.conductivePower)) return null;
            return b.power.graph;
        }
        Piece p = tiles.get(Point2.pack(x, y));
        return p != null && wire(p.block) && (by == null || !p.block.insulated) ? p : null;
    }

    private static boolean names(Piece node, Piece other){
        if(node.config instanceof Point2[] l) for(Point2 q : l) if(node.x + q.x == other.x && node.y + q.y == other.y) return true;
        return false;
    }

    /** The game links a new machine to nodes in reach by itself when they have a line to spare. */
    private static boolean reaches(PowerNode n, int x, int y, Piece p){
        float far = n.laserRange + n.size + p.block.size;
        if(Math.abs(x - p.x) > far || Math.abs(y - p.y) > far) return false;
        return Intersector.overlaps(Tmp.cr1.set(x * tilesize + n.offset, y * tilesize + n.offset, n.laserRange * tilesize), p.block.bounds(p.x, p.y, Tmp.r1)) && !PowerNode.insulated(x, y, p.x, p.y);
    }

    private static boolean reaches(Piece node, Piece p){
        PowerNode n = (PowerNode)node.block;
        return n.autolink && (node.config instanceof Point2[] l ? l.length : 0) < n.maxNodes && reaches(n, node.x, node.y, p);
    }

    /** What a destroyed piece touches, what its own links name, and the standing grids that would link to it by themselves. */
    private Seq<Object> beside(Piece p){
        Seq<Object> l = beside.get(p);
        if(l != null) return l;
        beside.put(p, l = new Seq<>());
        if(p.block instanceof PowerDiode) return l;
        for(Point2 e : Edges.getEdges(p.block.size)){
            Object o = grid(p.x + e.x, p.y + e.y, p.block);
            if(o != null) l.addUnique(o);
        }
        if(p.block instanceof PowerNode){
            if(p.config instanceof Point2[] links) for(Point2 q : links){
                Object o = grid(p.x + q.x, p.y + q.y, null);
                if(o != null) l.addUnique(o);
            }
        }else for(Building m : spare) if(m.isValid() && reaches((PowerNode)m.block, m.tile.x, m.tile.y, p)) l.addUnique(m.power.graph);
        return l;
    }

    /** Everything that a destroyed piece will be joined with once it stands again. */
    private Seq<Object> touching(Piece p){
        Seq<Object> l = beside(p).copy();
        //whichever of two linked ones fell last doesn't know the other any more
        for(Piece n : named.get(p.pos(), Seq::new)) l.addUnique(n);
        if(p.block instanceof PowerNode){
            for(Piece w : cells) if(reaches(p, w)) l.addUnique(w);
        }else for(Piece n : nodes) if(reaches(n, p)) l.addUnique(n);
        return l;
    }

    // ---- the round ----

    @Override
    public void run(Board board){
        if(player == null || world.width() == 0) return;
        if(team != null && team != player.team()) reset();
        team = player.team();
        lit.clear();
        if(state.tick - scanned >= 120 || state.tick < scanned){
            scanned = state.tick;
            for(Building b : team.data().buildings) if(watched.get(b) && !lines.contains(l -> l.end == b)) lines.add(new Line(b));
        }
        lines.removeAll(l -> {
            if(l.end.isValid() && l.end.team == team) return false;
            if(l.told != null) board.drop(l.told);
            return true;
        });

        //the ones a fire waits for first, then those without water, the regular second look last
        Seq<Line> due = lines.select(l -> haste(l) > 0);
        if(!due.isEmpty()){
            due.sort(l -> -haste(l));
            //the game's list can change without an event
            if(synced != changes || listed != team.data().plans.size || state.tick - read >= 300 || state.tick < read) sync();
            long t = System.nanoTime();
            int n = 0;
            for(Line l : due){
                if(n > 0 && haste(l) <= 1 || n >= 8 && System.nanoTime() - t > 2_000_000) break;
                asked.clear();
                //pieces that another turret brings anyway cost nothing more
                for(Line o : lines) if(o != l && due.indexOf(o) < n){
                    for(Piece p : o.water) asked.add(p.pos());
                    for(Piece p : o.power) asked.add(p.pos());
                }
                walk(l);
                n++;
            }
        }
        publish(board);
    }

    private float haste(Line l){
        Liquid has = l.end.liquids.current();
        if(l.end.liquids.currentAmount() > 0.5f) l.other = !good(has);
        //somebody feeds it oil or slag on purpose
        if(l.other) return 0;
        double age = state.tick - l.walked;
        //the longer ago the sooner, or with many of them the last would never get their turn
        float more = (waiting.containsKey(l.end.pos()) ? 10 : 0) + (age < 0 ? 0 : (float)(age / (age + 600)) * 0.9f);
        if(l.dirty || age < 0) return 5 + more;
        if(!l.whole) return l.seen != changes || age >= 60 ? 4 + more : 0;
        if(l.machines.contains(m -> m.power != null && !lit(m.power.graph))) return 5 + more;
        if(age >= 180 && l.end.liquids.currentAmount() < l.end.block.liquidCapacity * 0.5f) return 2 + more;
        return age >= 600 ? 1 : 0;
    }

    private void publish(Board board){
        Seq<String> swap = before;
        before = posted;
        posted = swap;
        posted.clear();
        Seq<Line> cut = lines.select(l -> !l.whole && !l.other);
        for(Line l : lines) if(!cut.contains(l, true)){
            if(l.cut >= 0 && (l.waterKey != null || l.powerKey != null)) Auto.log(name, title(Seq.with(l)) + " has a line again after " + (int)((state.tick - l.cut) / 60) + " s", "need closed");
            l.cut = -1;
            l.waterKey = l.powerKey = null;
            untell(board, l);
        }
        coming.clear();
        for(Line l : cut){
            if(l.cut < 0) l.cut = state.tick;
            if((!l.water.isEmpty() || !l.power.isEmpty()) && state.tick - l.cut < 60 * 12) coming.add(l.end.pos());
        }

        for(Group g : groups(cut, l -> l.water)){
            String key = key(g, "water", l -> l.waterKey);
            for(Line l : g.lines) l.waterKey = key;
            float left = g.lines.min(l -> l.left).left;
            ask(board, key, g, fire(board, g), "water line to " + title(g.lines) + " is broken" + (left >= BUFFER ? ", tank lasts " + (int)left + " s" : ""));
        }
        for(Group g : groups(cut, l -> l.power)){
            String key = key(g, "power", l -> l.powerKey);
            for(Line l : g.lines) l.powerKey = key;
            Line dry = g.lines.find(l -> !l.water.isEmpty());
            ask(board, key, g, dry == null ? fire(board, g) : dry.waterKey, "no power for the water of " + title(g.lines));
        }
        for(Line l : cut){
            if(l.water.isEmpty()) l.waterKey = null;
            if(l.power.isEmpty()) l.powerKey = null;
            //nothing to build: a person has to know, once
            if(!l.water.isEmpty() || !l.power.isEmpty() || l.found && !l.dark) untell(board, l);
            else if(l.told == null && (state.tick - l.cut >= GRACE || waiting.containsKey(l.end.pos()))){
                l.told = name + ":dry:" + l.end.pos();
                String what = title(Seq.with(l)) + (l.found ? " gets no water, its pump has no power" : " has no water line");
                board.post(name, l.told, Board.Kind.TELL, l.end.tileX(), l.end.tileY(), 25, KEEP, what);
                Auto.log(name, what, "told, nothing known that could be rebuilt");
            }
        }
        for(String k : before) if(!posted.contains(k)) board.drop(k);
    }

    private static void untell(Board board, Line l){
        if(l.told != null) board.drop(l.told);
        l.told = null;
    }

    private static String title(Seq<Line> l){
        return (l.size == 1 ? "" : l.size + " ") + l.first().end.block.name + (l.size == 1 ? " turret" : " turrets");
    }

    /** Lines that miss the same piece share one need, so that no piece is asked for twice. */
    private Seq<Group> groups(Seq<Line> cut, Func<Line, Seq<Piece>> of){
        Seq<Group> all = new Seq<>();
        for(Line l : cut){
            if(of.get(l).isEmpty()) continue;
            Group g = new Group();
            for(Group o : all.copy()) if(o.pieces.contains(p -> of.get(l).contains(q -> q.pos() == p.pos()))){
                for(Line x : o.lines) add(g, x, of.get(x));
                all.remove(o);
            }
            add(g, l, of.get(l));
            all.add(g);
        }
        return all;
    }

    /** Merges the pieces of a line in and keeps the order from the source to the turret. */
    private static void add(Group g, Line l, Seq<Piece> more){
        g.lines.add(l);
        int here = g.pieces.size;
        for(int i = more.size - 1; i >= 0; i--){
            Piece p = more.get(i);
            int known = g.pieces.indexOf(q -> q.pos() == p.pos());
            if(known < 0) g.pieces.insert(here, p);
            else here = known;
        }
    }

    /** The key stays the same while pieces come back one by one and turrets drop out. */
    private String key(Group g, String kind, Func<Line, String> old){
        for(Line l : g.lines) if(old.get(l) != null && !posted.contains(old.get(l))) return old.get(l);
        String k = name + ":" + kind + ":" + g.lines.first().end.pos();
        return posted.contains(k) ? k + ":" + g.pieces.first().pos() : k;
    }

    /** The most urgent fire that waits for one of these turrets. */
    private static @Nullable String fire(Board board, Group g){
        String key = null;
        float most = -1;
        for(Line l : g.lines){
            String k = waiting.get(l.end.pos());
            if(k == null) continue;
            Board.Need n = board.get(k);
            float u = n == null ? 0 : board.urgency(n);
            if(u > most){
                most = u;
                key = k;
            }
        }
        return key;
    }

    /** The same piece, turned the same way, with the same settings. */
    private static boolean same(BuildPlan a, BuildPlan b){
        return a.x == b.x && a.y == b.y && a.block == b.block && (a.rotation == b.rotation || !a.block.rotate) && Hose.same(a.config, b.config);
    }

    private void ask(Board board, String key, Group g, @Nullable String after, String what){
        float urgency = 0;
        for(Line l : g.lines) urgency = Math.max(urgency, waiting.containsKey(l.end.pos()) ? 60 : l.left >= BUFFER ? 30 : 45);
        Piece at = g.pieces.first();
        Board.Need n = board.post(name, key, Board.Kind.BUILD, at.x, at.y, urgency, every * 5, what);
        n.after = after;
        posted.add(key);
        Seq<BuildPlan> plans = g.pieces.map(p -> new BuildPlan(p.x, p.y, p.rot, p.block, relinked(p, g)));
        boolean same = n.plans.size == plans.size;
        for(int i = 0; same && i < plans.size; i++) same = same(n.plans.get(i), plans.get(i));
        if(!same) n.plans = plans;
        if(!before.contains(key)){
            ObjectIntMap<Block> count = new ObjectIntMap<>();
            for(Piece p : g.pieces) count.increment(p.block);
            StringBuilder s = new StringBuilder();
            for(var e : count) s.append(s.length() == 0 ? "" : ", ").append(e.value).append(' ').append(e.key.name);
            Auto.log(name, what, "asked for " + s);
        }
    }

    /** A node's own links plus those only the other end remembers, so that the order of building doesn't matter. */
    private static Object relinked(Piece p, Group g){
        if(!(p.block instanceof PowerNode n)) return p.config;
        Seq<Point2> l = p.config instanceof Point2[] c ? Seq.with(c) : new Seq<>();
        Cons<Piece> add = o -> {
            if(o == p || !o.gone() || names(p, o) || l.size >= n.maxNodes || Plan.overlap(p.block, p.x, p.y, o.block, o.x, o.y)) return;
            if(names(o, p) || !(o.block instanceof PowerNode) && o.block.hasPower && reaches(p, o)) l.add(new Point2(o.x - p.x, o.y - p.y));
        };
        g.pieces.each(add);
        for(Line x : g.lines) x.water.each(add);
        return l.toArray(Point2.class);
    }
}
