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
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.distribution.Duct.*;
import mindustry.world.blocks.distribution.ItemBridge.*;
import mindustry.world.blocks.distribution.MassDriver.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Which item can get where. Follows items from drills, factories and unloaders through belts, by the rules the blocks
 * themselves use to hand items on, for what stands, what is queued and what is only planned. That shows where two
 * kinds of items would meet on one belt before anything is built.
 */
public class EconFlow{
    static final class Node{
        final Block block;
        final int x, y, rot;
        final @Nullable Object config;
        final @Nullable Building build;
        final boolean fresh;
        /** items that can pass through here, and what a machine or container can hold */
        long items, holds;
        /** where they come in from */
        final Seq<Node> from = new Seq<>(false, 2);
        final LongSeq fromItems = new LongSeq(2);
        /** what a processor's program sets this unloader to, one after the other; 0 when none does */
        long set;
        /** a program keeps it switched off because it has no item set */
        boolean shut;
        /** absolute position a bridge or driver points at, -1 for none */
        int link = -1;
        Seq<Node> incoming;
        Seq<Node> near;
        boolean queued;
        /** place in the list, for whoever keeps tables beside it */
        int at;
        /** a driver of a blueprint that shoots at something outside of it */
        boolean outward;

        Node(Block block, int x, int y, int rot, Object config, Building build, boolean fresh){
            this.block = block;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.config = config;
            this.build = build;
            this.fresh = fresh;
        }

        @Override
        public String toString(){
            return block.name + "@" + x + "," + y;
        }
    }

    /** the part of the map this looks at, all of it unless it was made for a window */
    final int w, h, ox, oy;
    final Node[] grid;
    final Seq<Node> nodes = new Seq<>();
    /** what drills bring up where the ground isn't known yet, for a blueprint that lies nowhere */
    private @Nullable IntMap<Item> assumed;
    private final ArrayDeque<Object[]> work = new ArrayDeque<>();
    private static ObjectMap<Block, Long> filters = new ObjectMap<>();

    /** items the core is taken to hold on top of what it has */
    long stocked;
    /** a machine holds only what is really brought to it */
    private boolean strict;
    /** what drills are taken to dig that stand on no map */
    @Nullable ObjectMap<BuildPlan, Item> digging;
    private final ObjectMap<Node, Item> dug = new ObjectMap<>();
    private Seq<Building> left;
    private @Nullable Seq<BuildPlan> planned;
    private int stage, step;

    /** Only what lies in a window, whole at once: the plans and, when live, what stands there. Cheap enough to try many places. */
    EconFlow(Seq<BuildPlan> plans, int x0, int y0, int x1, int y1, boolean live, long stocked, @Nullable ObjectMap<BuildPlan, Item> digging, @Nullable Seq<BuildPlan> feeds){
        ox = x0;
        oy = y0;
        w = x1 - x0 + 1;
        h = y1 - y0 + 1;
        grid = new Node[w * h];
        this.stocked = stocked;
        this.digging = digging;
        strict = true;
        if(live){
            ObjectSet<Building> seen = new ObjectSet<>();
            for(int x = Math.max(0, x0); x <= Math.min(world.width() - 1, x1); x++) for(int y = Math.max(0, y0); y <= Math.min(world.height() - 1, y1); y++){
                Building b = world.build(x, y);
                if(b == null || b.team != player.team() || !seen.add(b)) continue;
                if(b instanceof ConstructBuild c){
                    if(c.current != null && !c.activeDeconstruct) put(new Node(c.current, c.tile.x, c.tile.y, c.rotation, c.lastConfig, null, false));
                }else if(moves(b.block) || b.block instanceof LogicBlock) put(new Node(b.block, b.tile.x, b.tile.y, b.rotation, b.block instanceof LogicBlock ? null : b.config(), b, false));
            }
        }
        for(BuildPlan p : plans) if(!p.breaking && p.block != null){
            Node n = new Node(p.block, p.x, p.y, p.rotation, p.config, null, true);
            put(n);
            if(digging != null && digging.get(p) != null) dug.put(n, digging.get(p));
        }
        nodes.removeAll(n -> at(n.x, n.y) != n);
        wits(live);
        for(Node n : nodes) link(n);
        incoming();
        for(Node n : nodes) source(n);
        if(feeds != null) for(BuildPlan p : feeds){
            Node n = at(p.x, p.y);
            if(n == null || !(p.config instanceof Item i)) continue;
            n.items |= bit(i);
            pass(n, null, bit(i));
        }
        run(Long.MAX_VALUE);
    }

    /** The whole map in slices: call {@link #step} until it says true. */
    static EconFlow slowly(@Nullable Seq<BuildPlan> plans, long stocked){
        return new EconFlow(plans, stocked);
    }

    private EconFlow(@Nullable Seq<BuildPlan> plans, long stocked){
        ox = oy = 0;
        w = world.width();
        h = world.height();
        grid = new Node[w * h];
        this.stocked = stocked;
        strict = true;
        planned = plans;
        left = new Seq<>(player.team().data().buildings);
    }

    /** @return true when it is finished; otherwise go on in a later tick */
    boolean step(long until){
        if(stage == 0){
            for(; step < left.size; step++){
                if((step & 31) == 31 && System.nanoTime() > until) return false;
                Building b = left.get(step);
                if(!b.isValid() && !(b instanceof ConstructBuild)) continue;
                if(b instanceof ConstructBuild c){
                    if(c.current != null && !c.activeDeconstruct) put(new Node(c.current, c.tile.x, c.tile.y, c.rotation, c.lastConfig, null, false));
                }else if(moves(b.block) || b.block instanceof LogicBlock) put(new Node(b.block, b.tile.x, b.tile.y, b.rotation, b.block instanceof LogicBlock ? null : b.config(), b, false));
            }
            if(!player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block != null) put(new Node(p.block, p.x, p.y, p.rotation, p.config, null, false));
            if(planned != null) for(BuildPlan p : planned) if(!p.breaking && p.block != null) put(new Node(p.block, p.x, p.y, p.rotation, p.config, null, true));
            nodes.removeAll(n -> at(n.x, n.y) != n);
            wits(true);
            left = null;
            step = 0;
            stage = 1;
        }
        if(stage == 1){
            for(; step < nodes.size; step++){
                if((step & 63) == 63 && System.nanoTime() > until) return false;
                link(nodes.get(step));
            }
            incoming();
            step = 0;
            stage = 2;
        }
        if(stage == 2){
            for(; step < nodes.size; step++){
                if((step & 31) == 31 && System.nanoTime() > until) return false;
                source(nodes.get(step));
            }
            stage = 3;
        }
        return run(until);
    }

    private void incoming(){
        for(Node n : nodes) if(n.link >= 0){
            Node t = at(Point2.x(n.link), Point2.y(n.link));
            if(t.incoming == null) t.incoming = new Seq<>(false, 2);
            t.incoming.add(n);
        }
    }

    /** @param plans what to assume built on top of everything that stands and is queued */
    EconFlow(@Nullable Seq<BuildPlan> plans, @Nullable Seq<BuildPlan> without){
        ox = oy = 0;
        w = world.width();
        h = world.height();
        grid = new Node[w * h];
        Seq<BuildPlan> queue = new Seq<>(Pilot.waiting);
        for(var hold : Pilot.held) queue.add(hold);
        if(!player.dead()) for(BuildPlan p : player.unit().plans) queue.add(p);
        ObjectSet<Tile> going = new ObjectSet<>();
        for(BuildPlan p : queue) if(p.breaking && p.tile() != null) going.add(p.tile());

        for(Building b : player.team().data().buildings){
            Slice.breathe();
            if(b instanceof ConstructBuild c){
                if(c.current == null || c.activeDeconstruct) continue;
                put(new Node(c.current, c.tile.x, c.tile.y, c.rotation, c.lastConfig, null, false));
            }else if(!going.contains(b.tile) && (moves(b.block) || b.block instanceof LogicBlock)) put(new Node(b.block, b.tile.x, b.tile.y, b.rotation, b.block instanceof LogicBlock ? null : b.config(), b, false));
        }
        for(BuildPlan p : queue){
            if(p.breaking || p.block == null || without != null && without.contains(q -> same(q, p))) continue;
            put(new Node(p.block, p.x, p.y, p.rotation, p.config, null, false));
        }
        if(plans != null) for(BuildPlan p : plans) if(!p.breaking && p.block != null) put(new Node(p.block, p.x, p.y, p.rotation, p.config, null, true));
        settle();
    }

    /** Only these, on an empty field of this size. @param drills what the drill at a place digs */
    EconFlow(Seq<BuildPlan> only, int w, int h, @Nullable IntMap<Item> drills){
        ox = oy = 0;
        this.w = w;
        this.h = h;
        grid = new Node[w * h];
        assumed = drills == null ? new IntMap<>() : drills;
        for(BuildPlan p : only) if(!p.breaking && p.block != null) put(new Node(p.block, p.x, p.y, p.rotation, p.config, null, true));
        settle();
    }

    private void settle(){
        nodes.removeAll(n -> at(n.x, n.y) != n);
        wits(true);
        for(Node n : nodes){
            Slice.breathe();
            link(n);
        }
        //a bridge placed without a target gets the last unlinked one in reach pointed at it, as the game does
        ObjectMap<Block, Node> last = new ObjectMap<>();
        for(Node n : nodes) if(n.block instanceof ItemBridge ib && n.build != null && n.build == ib.lastBuild) last.put(n.block, n);
        for(Node n : nodes) if(n.block instanceof ItemBridge ib && n.build == null){
            Node l = last.get(n.block);
            if(l != null && l.link < 0 && unaimed(l) && n.link != Point2.pack(l.x, l.y) && ib.positionsValid(l.x, l.y, n.x, n.y) && Math.abs(l.x - n.x) + Math.abs(l.y - n.y) > 1) l.link = Point2.pack(n.x, n.y);
            last.put(n.block, n);
        }
        incoming();
        for(Node n : nodes){
            Slice.breathe();
            source(n);
        }
        run(Long.MAX_VALUE);
    }

    /** Blueprints save bridge ends with a target far off the map. The game keeps that, so it never points such an end at the next bridge. */
    private static boolean unaimed(Node n){
        return n.build instanceof ItemBridgeBuild b ? b.link == -1 : !(n.config instanceof Point2) && !(n.config instanceof Integer i && i != -1);
    }

    static final String JAM = "⚠ will jam";

    static boolean same(BuildPlan a, BuildPlan b){
        return a.breaking == b.breaking && a.x == b.x && a.y == b.y && a.block == b.block && a.rotation == b.rotation;
    }

    /** Blocks that have nothing to do with items only cost time here. */
    static boolean moves(Block b){
        return b.hasItems || b instanceof Unloader || b instanceof Junction || b instanceof Sorter || b instanceof OverflowGate;
    }

    static boolean carrier(Block b){
        return b instanceof Conveyor || b instanceof Junction || b instanceof Router || b instanceof Sorter || b instanceof OverflowGate
            || b instanceof ItemBridge && b.hasItems || b instanceof MassDriver || b instanceof StackConveyor || b instanceof Duct;
    }

    /** What keeps items in a row, so that a second kind blocks the first. */
    static boolean belt(Block b){
        return carrier(b) && !(b instanceof Sorter || b instanceof OverflowGate || b instanceof Junction);
    }

    private void put(Node n){
        int o = (n.block.size - 1) / 2;
        for(int i = 0; i < n.block.size; i++) for(int j = 0; j < n.block.size; j++){
            int x = n.x - o + i - ox, y = n.y - o + j - oy;
            if(x < 0 || y < 0 || x >= w || y >= h) return;
        }
        for(int i = 0; i < n.block.size; i++) for(int j = 0; j < n.block.size; j++){
            int at = n.x - o + i - ox + (n.y - o + j - oy) * w;
            Node old = grid[at];
            if(old != null) clear(old);
            grid[at] = n;
        }
        if(moves(n.block) || n.block instanceof LogicBlock) nodes.add(n);
        else clear(n);
    }

    private void clear(Node n){
        int o = (n.block.size - 1) / 2;
        for(int i = 0; i < n.block.size; i++) for(int j = 0; j < n.block.size; j++){
            int at = n.x - o + i - ox + (n.y - o + j - oy) * w;
            if(grid[at] == n) grid[at] = null;
        }
    }

    @Nullable Node at(int x, int y){
        x -= ox;
        y -= oy;
        return x < 0 || y < 0 || x >= w || y >= h ? null : grid[x + y * w];
    }

    private void link(Node n){
        if(!(n.block instanceof ItemBridge || n.block instanceof MassDriver)) return;
        int to = n.build instanceof ItemBridgeBuild b ? b.link : n.build instanceof MassDriverBuild m ? m.link
            : n.config instanceof Point2 p ? Point2.pack(n.x + p.x, n.y + p.y) : n.config instanceof Integer i ? i : -1;
        if(to == -1) return;
        Node t = at(Point2.x(to), Point2.y(to));
        if(assumed != null && t == null && n.block instanceof MassDriver){
            //aimed at a driver that isn't part of this; what lies further than it can shoot is how "aimed at nothing" gets saved
            n.outward = Mathf.dst(n.x, n.y, Point2.x(to), Point2.y(to)) * 8 <= ((MassDriver)n.block).range;
            return;
        }
        if(t == null || t == n || t.block != n.block) return;
        if(n.block instanceof ItemBridge ib ? ib.positionsValid(n.x, n.y, t.x, t.y) : Mathf.dst(n.x, n.y, t.x, t.y) * 8 <= ((MassDriver)n.block).range) n.link = Point2.pack(t.x, t.y);
    }

    // ---- geometry ----

    /** Direction from the tile of a that touches b to b's tile, -1 when they don't touch. */
    static int dir(Node a, Node b){
        int alo = Plan.lo(a.block, a.x), ahi = Plan.hi(a.block, a.x), blo = Plan.lo(a.block, a.y), bhi = Plan.hi(a.block, a.y);
        int clo = Plan.lo(b.block, b.x), chi = Plan.hi(b.block, b.x), dlo = Plan.lo(b.block, b.y), dhi = Plan.hi(b.block, b.y);
        boolean alongY = blo <= dhi && dlo <= bhi, alongX = alo <= chi && clo <= ahi;
        if(alongY && ahi + 1 == clo) return 0;
        if(alongX && bhi + 1 == dlo) return 1;
        if(alongY && chi + 1 == alo) return 2;
        if(alongX && dhi + 1 == blo) return 3;
        return -1;
    }

    Seq<Node> near(Node n){
        if(n.near != null) return n.near;
        Seq<Node> l = new Seq<>(false, 4);
        int x0 = Plan.lo(n.block, n.x) - 1, x1 = Plan.hi(n.block, n.x) + 1, y0 = Plan.lo(n.block, n.y) - 1, y1 = Plan.hi(n.block, n.y) + 1;
        for(int x = x0 + 1; x < x1; x++){
            add(l, at(x, y0));
            add(l, at(x, y1));
        }
        for(int y = y0 + 1; y < y1; y++){
            add(l, at(x0, y));
            add(l, at(x1, y));
        }
        return n.near = l;
    }

    private static void add(Seq<Node> l, @Nullable Node n){
        if(n != null && !l.contains(n, true)) l.add(n);
    }

    /** The neighbour of a one-tile block in a direction. */
    @Nullable Node next(Node n, int d){
        return at(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d));
    }

    // ---- the rules ----

    private static Item[] all = {};

    /** The items as an array. Loops over the game's own lists share one iterator, and blueprints are read on a thread of their own: there and in all that it calls only this will do. */
    static Item[] items(){
        Item[] l = all;
        if(l.length != content.items().size) all = l = content.items().toArray(Item.class);
        return l;
    }

    static long bit(Item i){
        return i.id < 64 ? 1L << i.id : 0;
    }

    static synchronized long filter(Block b){
        Long f = filters.get(b);
        if(f == null){
            long m = 0;
            for(Item i : items()) if(b.consumesItem(i)) m |= bit(i);
            filters.put(b, f = m);
        }
        return f;
    }

    private boolean stackEnd(Node n){
        Node f = next(n, n.rot);
        return f == null || !(f.block instanceof StackConveyor);
    }

    /** a plastanium line only loads where nothing of its kind feeds it */
    private boolean stackStart(Node n){
        if(stackEnd(n)) return false;
        for(int d = 0; d < 4; d++){
            Node o = next(n, d);
            if(o != null && o.block instanceof StackConveyor && o.rot == (d + 2) % 4) return false;
        }
        return true;
    }

    /** @return which of these items a hands to b if there is room, never mind how full it is now */
    long accepts(Node a, Node b, long items){
        Block k = b.block;
        int d = dir(a, b);
        boolean linked = a.link >= 0 && a.link == Point2.pack(b.x, b.y);
        if(d < 0 && !linked) return 0;
        if(k instanceof Conveyor){
            if(Math.abs(d - b.rot) == 2) return 0;
            return !(k instanceof ArmoredConveyor) || a.block instanceof Conveyor || d == b.rot ? items : 0;
        }
        if(k instanceof Duct du){
            if(Math.abs(d - b.rot) == 2) return 0;
            return !du.armored || a.block instanceof Duct || d == b.rot ? items : 0;
        }
        if(k instanceof StackConveyor) return a.block instanceof StackConveyor ? (a.rot == d ? items : 0) : stackStart(b) && d != (b.rot + 2) % 4 ? items : 0;
        if(k instanceof Junction) return next(b, d) != null ? items : 0;
        if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate) return items;
        if(k instanceof ItemBridge){
            if(linked) return items;
            if(b.link < 0 || !k.hasItems) return 0;
            //not from the side the bridge leaves to
            int out = b.x == Point2.x(b.link) ? (Point2.y(b.link) > b.y ? 1 : 3) : Point2.x(b.link) > b.x ? 0 : 2;
            return (d + 2) % 4 == out ? 0 : items;
        }
        if(k instanceof MassDriver) return linked || b.link >= 0 || b.outward ? items : 0;
        if(k instanceof StorageBlock || k instanceof ItemVoid || k instanceof Incinerator || k instanceof ItemIncinerator || k instanceof LaunchPad) return items;
        if(k instanceof Unloader || k instanceof LandingPad) return 0;
        if(k instanceof ItemTurret t){
            long m = 0;
            for(Item i : t.ammoTypes.keys()) m |= bit(i);
            return items & m;
        }
        if(k instanceof UnitFactory f){
            int plan = b.build instanceof UnitFactory.UnitFactoryBuild u ? u.currentPlan : b.config instanceof Integer i ? i : b.config instanceof UnitType u ? f.plans.indexOf(p -> p.unit == u) : -1;
            if(plan < 0 || plan >= f.plans.size) return 0;
            long m = 0;
            for(ItemStack s : f.plans.get(plan).requirements) m |= bit(s.item);
            return items & m;
        }
        return items & filter(k);
    }

    /** Everything a machine would ever take. */
    static long wants(Node n){
        if(n.block instanceof ItemTurret t){
            long m = 0;
            for(Item i : t.ammoTypes.keys()) m |= bit(i);
            return m;
        }
        return filter(n.block);
    }

    void hand(Node a, @Nullable Node b, long items){
        if(b == null || items == 0) return;
        long m = accepts(a, b, items);
        if(m == 0) return;
        int i = b.from.indexOf(a, true);
        if(i < 0){
            b.from.add(a);
            b.fromItems.add(m);
        }else{
            m &= ~b.fromItems.get(i);
            if(m == 0) return;
            b.fromItems.set(i, b.fromItems.get(i) | m);
        }
        work.add(new Object[]{b, a, m});
    }

    /** What a block brings into the world by itself. */
    private void source(Node n){
        Block k = n.block;
        long out = 0;
        if(k instanceof Drill d){
            Item i = n.build instanceof Drill.DrillBuild b ? b.dominantItem : digging != null ? dug.get(n) : assumed != null ? assumed.get(Point2.pack(n.x, n.y)) : digs(d, n.x, n.y);
            if(i != null) out = bit(i);
        }else if(k instanceof GenericCrafter g && g.outputItems != null) for(ItemStack s : g.outputItems) out |= bit(s.item);
        else if(k instanceof Separator s) for(ItemStack r : s.results) out |= bit(r.item);
        else if(k instanceof ItemSource && n.config instanceof Item i) out = bit(i);
        if(out != 0) for(Node o : near(n)) hand(n, o, out);

        //what lies in there now can be taken out again
        long has = out;
        if(n.build != null && n.build.items != null && !carrier(k)) for(Item i : items()) if(n.build.items.has(i)) has |= bit(i);
        //a store that will stand against the core hands out what the core has
        if(n.build == null && assumed == null && k instanceof StorageBlock b && b.coreMerge && !(k instanceof CoreBlock)) for(Node c : near(n)) if(c.block instanceof CoreBlock && c.build != null && c.build.items != null)
            for(Item i : items()) if(c.build.items.has(i)) has |= bit(i);
        //a new machine will hold what it runs on, even when its supply isn't part of the plan
        if(!strict && n.build == null && assumed == null && !(k instanceof StorageBlock) && !(k instanceof Turret) && !carrier(k)) has |= filter(k);
        //what touches the core is the core
        if(k instanceof CoreBlock || k instanceof StorageBlock && n.build == null && near(n).contains(o -> o.block instanceof CoreBlock)){
            has |= stocked;
            if(n.build == null && player.team().core() != null) for(Item i : items()) if(player.team().core().items.has(i)) has |= bit(i);
        }else if(stocked != 0 && k instanceof StorageBlock && n.build instanceof StorageBlock.StorageBuild s && s.linkedCore != null) has |= stocked;
        if(has != 0) hold(n, has);
        if(carrier(k) && n.build != null){
            long now = present(n.build);
            if(now != 0){
                n.items |= now;
                pass(n, null, now);
            }
        }
    }

    static @Nullable Item digs(Drill d, int x, int y){
        ObjectIntMap<Item> m = ores(d, x, y);
        Item best = null;
        for(Item i : m.keys()) if(best == null || better(i, m.get(i), best, m.get(best))) best = i;
        return best;
    }

    static ObjectIntMap<Item> ores(Drill d, int x, int y){
        ObjectIntMap<Item> m = new ObjectIntMap<>();
        for(int cx = Plan.lo(d, x); cx <= Plan.hi(d, x); cx++) for(int cy = Plan.lo(d, y); cy <= Plan.hi(d, y); cy++){
            Tile t = world.tile(cx, cy);
            if(t != null && d.canMine(t)) m.increment(d.getDrop(t));
        }
        return m;
    }

    /** the game's own order: normal items before low priority ones, then the larger count, then the later item */
    private static boolean better(Item a, int na, Item b, int nb){
        if(a.lowPriority != b.lowPriority) return !a.lowPriority;
        return na != nb ? na > nb : a.id > b.id;
    }

    /** Lets unloaders beside a machine or container take from it. */
    void hold(Node n, long items){
        items &= ~n.holds;
        if(items == 0) return;
        n.holds |= items;
        emptied(n, items);
    }

    /** What unloaders make of it. They take from everything the game lets them, from plastanium belts and mass drivers too. */
    private void emptied(Node n, long items){
        if(!n.block.unloadable) return;
        for(Node u : near(n)) if(u.block instanceof Unloader){
            long take = items & hands(u);
            if(take == 0) continue;
            u.items |= take;
            for(Node o : near(u)) if(o != n && !(o.block instanceof StorageBlock)) hand(u, o, take);
        }
    }

    static @Nullable Item unloads(Node u){
        return u.config instanceof Item i ? i : null;
    }

    /** The same as bits, all of them when nothing is set. For one that a program sets, everything it may be set to. */
    static long hands(Node u){
        return (u.config instanceof Item i ? bit(i) : u.set == 0 && !u.shut ? -1L : 0) | u.set;
    }

    /** Programs that switch unloaders from one item to the next. @param read false where blueprints are read on a thread of their own: what is known about programs is kept in tables that aren't made for two */
    private void wits(boolean read){
        if(read) for(Node n : nodes) if(n.block instanceof LogicBlock){
            Slice.breathe();
            Wits w = n.build instanceof LogicBlock.LogicBuild b ? Wits.of(b) : n.config instanceof byte[] c ? Wits.of(c) : null;
            if(w == null) continue;
            for(var l : w.links){
                Node u = at(n.x + l.value.x, n.y + l.value.y);
                if(u == null || !(u.block instanceof Unloader)) continue;
                if(w.sets(l.key)) u.set |= w.items;
                if(!(u.config instanceof Item) && w.shuts(l.key)) u.shut = true;
            }
        }
        nodes.removeAll(n -> {
            if(!(n.block instanceof LogicBlock)) return false;
            clear(n);
            return true;
        });
    }

    boolean run(long until){
        for(int k = 0; !work.isEmpty(); k++){
            Slice.breathe();
            if((k & 63) == 63 && System.nanoTime() > until) return false;
            Object[] j = work.poll();
            Node n = (Node)j[0], from = (Node)j[1];
            long items = (Long)j[2];
            if(carrier(n.block)){
                boolean through = n.block instanceof Junction || n.block instanceof Sorter || n.block instanceof OverflowGate;
                long fresh = through ? items : items & ~n.items;
                n.items |= items;
                if(fresh != 0){
                    pass(n, from, fresh);
                    emptied(n, fresh);
                }
            }else hold(n, items);
        }
        return true;
    }

    /** Where a carrier sends items on to. */
    void pass(Node n, @Nullable Node from, long items){
        Block k = n.block;
        if(k instanceof Conveyor || k instanceof Duct) hand(n, next(n, n.rot), items);
        else if(k instanceof StackConveyor s){
            if(!stackEnd(n) || !s.outputRouter) hand(n, next(n, n.rot), items);
            else for(Node o : near(n)) hand(n, o, items);
        }else if(k instanceof Router) for(Node o : near(n)) hand(n, o, items);
        else if(k instanceof ItemBridge || k instanceof MassDriver){
            if(n.link >= 0) hand(n, at(Point2.x(n.link), Point2.y(n.link)), items);
            if(n.link < 0 && !n.outward || k instanceof MassDriver && n.incoming != null) for(Node o : near(n)) if(spills(n, o)) hand(n, o, items);
        }else{
            if(from == null) return;
            int d = dir(from, n);
            if(d < 0) return;
            if(k instanceof Junction) hand(n, next(n, d), items);
            else if(k instanceof Sorter s){
                Item only = n.config instanceof Item i ? i : null;
                long match = only == null ? 0 : items & bit(only);
                if(s.invert) match = items & ~match;
                boolean in = from.block.instantTransfer;
                Node f = next(n, d), l = next(n, (d + 1) % 4), r = next(n, (d + 3) % 4);
                if(f != null && !(in && f.block.instantTransfer)) hand(n, f, match);
                if(l != null && !(in && l.block.instantTransfer)) hand(n, l, items & ~match);
                if(r != null && !(in && r.block.instantTransfer)) hand(n, r, items & ~match);
            }else for(int o : new int[]{d, (d + 1) % 4, (d + 3) % 4}){
                Node t = next(n, o);
                if(t != null && !(from.block.instantTransfer && t.block.instantTransfer)) hand(n, t, items);
            }
        }
    }

    /** A bridge end gives to every side but the ones its bridges come from. */
    boolean spills(Node n, Node to){
        if(!(n.block instanceof ItemBridge) || n.incoming == null) return true;
        int d = dir(n, to);
        for(Node i : n.incoming){
            int in = i.x == n.x ? (i.y > n.y ? 1 : 3) : i.x > n.x ? 0 : 2;
            if(in == d) return false;
        }
        return true;
    }

    // ---- what lies on belts now ----

    static long present(Building b){
        long m = 0;
        for(var e : lying(b)) m |= bit(e.key);
        return m;
    }

    static ObjectIntMap<Item> lying(Building b){
        ObjectIntMap<Item> m = new ObjectIntMap<>();
        if(b instanceof ConveyorBuild c){
            for(int i = 0; i < c.len; i++) if(c.ids[i] != null) m.increment(c.ids[i]);
        }else if(b instanceof Junction.JunctionBuild j){
            for(int i = 0; i < 4; i++) for(int n = 0; n < Math.min(j.buffer.indexes[i], j.buffer.buffers[i].length); n++){
                Item it = content.item(BufferItem.item(j.buffer.buffers[i][n]));
                if(it != null) m.increment(it);
            }
        }else if(b.items != null) for(Item i : items()) if(b.items.has(i)) m.put(i, b.items.get(i));
        return m;
    }

    // ---- findings ----

    static String names(long items){
        Seq<String> l = new Seq<>();
        for(Item i : items()) if((items & bit(i)) != 0) l.add(i.name);
        if(l.size > 6) return l.size + " kinds";
        return l.toString("+");
    }

    /** Lines that name every place where a second kind of item gets onto a belt. */
    static class Meeting{
        Node at, by;
        long carries, adds;

        @Override
        public String toString(){
            return carries == 0 ? at + " gets " + names(adds) + " from " + says(by) : at + " carries " + names(carries) + ", " + says(by) + " adds " + names(adds);
        }
    }

    static String says(Node n){
        String s = n.toString();
        if(n.block instanceof Unloader) return s + (unloads(n) == null ? " (no item set)" : "");
        if(n.block instanceof ItemBridge && n.link < 0) return s + " (bridge end, gives to all sides)";
        if(n.block instanceof MassDriver) return s + " (receiving driver, gives to all sides)";
        return s;
    }

    Seq<Meeting> meetings(){
        Seq<Meeting> l = new Seq<>();
        for(Node n : nodes){
            if(!belt(n.block) || Long.bitCount(n.items) < 2 || n.from.isEmpty()) continue;
            //the main stream is the one that comes from behind, or else the first belt
            int main = -1;
            for(int i = 0; i < n.from.size; i++){
                Node f = n.from.get(i);
                if(f.link >= 0 || (n.block instanceof Conveyor || n.block instanceof Duct) && dir(f, n) == n.rot){
                    main = i;
                    break;
                }
            }
            if(main < 0) for(int i = 0; i < n.from.size && main < 0; i++) if(carrier(n.from.get(i).block)) main = i;
            if(main < 0) main = 0;
            long has = n.fromItems.get(main);
            if(!carrier(n.from.get(main).block) && Long.bitCount(has) > 1){
                //one machine that hands out several kinds
                Meeting m = new Meeting();
                m.at = n;
                m.by = n.from.get(main);
                m.adds = has;
                l.add(m);
            }
            for(int i = 0; i < n.from.size; i++){
                if(i == main) continue;
                long more = n.fromItems.get(i) & ~has;
                if(more == 0) continue;
                Meeting m = new Meeting();
                m.at = n;
                m.by = n.from.get(i);
                m.carries = has;
                m.adds = more;
                l.add(m);
                has |= more;
            }
        }
        return l;
    }

    /** A belt that brings something its machine doesn't take: from then on nothing moves there. */
    static class Jam{
        Node at, machine;
        long stuck, takes;

        @Override
        public String toString(){
            return names(stuck) + " stops at " + at + ", because " + machine + " only takes " + names(wants(machine));
        }
    }

    /** Which of these items get past this neighbour, looking through sorters and gates. */
    long through(Node from, @Nullable Node n, long items, int depth){
        if(n == null || items == 0) return 0;
        long in = accepts(from, n, items);
        if(in == 0 || depth > 6 || !(n.block instanceof Sorter || n.block instanceof OverflowGate)) return in;
        int d = dir(from, n);
        long side = 0, ahead = 0;
        for(int o : new int[]{(d + 1) % 4, (d + 3) % 4}){
            Node t = next(n, o);
            if(t != null && !(from.block.instantTransfer && t.block.instantTransfer)) side |= through(n, t, in, depth + 1);
        }
        Node f = next(n, d);
        if(f != null && !(from.block.instantTransfer && f.block.instantTransfer)) ahead = through(n, f, in, depth + 1);
        if(n.block instanceof OverflowGate) return ahead | side;
        Item only = n.config instanceof Item i ? i : null;
        long match = only == null ? 0 : in & bit(only);
        if(((Sorter)n.block).invert) match = in & ~match;
        return ahead & match | side & ~match;
    }

    private @Nullable Seq<Jam> jams;

    Seq<Jam> jams(){
        if(jams != null) return jams;
        Seq<Jam> jams = new Seq<>();
        for(Node n : nodes){
            Slice.breathe();
            if(!(n.block instanceof Conveyor || n.block instanceof Duct) || n.items == 0) continue;
            Node f = next(n, n.rot);
            //an open end or a belt against a wall just fills up, that is no mistake of its own
            if(f == null || accepts(n, f, -1L) == 0) continue;
            long ok = through(n, f, n.items, 0), stuck = n.items & ~ok;
            if(stuck == 0) continue;
            Jam b = new Jam();
            b.at = n;
            b.machine = f;
            b.stuck = stuck;
            b.takes = ok;
            jams.add(b);
        }
        return this.jams = jams;
    }

    private @Nullable ObjectMap<Node, Seq<Node>> onward;

    /** Where items that meet here end up stopping, or null when all of them are taken in the end. */
    @Nullable Jam blockedBelow(Meeting m){
        if(jams().isEmpty()) return null;
        if(onward == null){
            onward = new ObjectMap<>();
            for(Node n : nodes) for(Node f : n.from) onward.get(f, () -> new Seq<>(false, 2)).add(n);
        }
        long items = m.adds | m.carries;
        ObjectMap<Node, Jam> ends = new ObjectMap<>();
        for(Jam b : jams()) if((b.stuck & items) != 0) ends.put(b.at, b);
        ObjectSet<Node> seen = new ObjectSet<>();
        Seq<Node> open = Seq.with(m.at);
        for(int i = 0; i < open.size; i++){
            Node n = open.get(i);
            if(!seen.add(n) || !carrier(n.block)) continue;
            Jam b = ends.get(n);
            if(b != null) return b;
            Seq<Node> to = onward.get(n);
            if(to != null) for(Node t : to){
                int k = t.from.indexOf(n, true);
                if((t.fromItems.get(k) & items) != 0) open.add(t);
            }
        }
        return null;
    }

    /** Every block among these that hands items to more than one side by itself. */
    Seq<String> spread(boolean onlyFresh){
        Seq<String> l = new Seq<>();
        for(Node n : nodes){
            if(onlyFresh && !n.fresh) continue;
            if(!spreads(n)) continue;
            Seq<Node> to = targets(n);
            if(to.size > 1) l.add(says(n) + " gives " + (n.items == 0 ? "" : names(n.items) + " ") + "to " + to.toString(", ", t -> t.toString() + (belt(t.block) && t.items != 0 ? " (" + names(t.items) + ")" : "")));
        }
        return l;
    }

    boolean spreads(Node n){
        return n.block instanceof Unloader && unloads(n) == null || n.block instanceof ItemBridge && n.block.hasItems && n.link < 0 && n.incoming != null
            || n.block instanceof MassDriver && n.incoming != null;
    }

    Seq<Node> targets(Node n){
        Seq<Node> l = new Seq<>();
        for(Node o : near(n)) if(!(n.block instanceof Unloader && o.block instanceof StorageBlock) && spills(n, o) && accepts(n, o, n.items == 0 ? -1L : n.items) != 0) l.add(o);
        return l;
    }

    // ---- for the command language ----

    /** What changes for the worse when these plans are built. Empty when nothing does. */
    static String check(Seq<BuildPlan> plans, boolean queued){
        if(!plans.contains(p -> !p.breaking && p.block != null && moves(p.block))) return "";
        EconFlow after = new EconFlow(plans, null), before = new EconFlow(null, queued ? plans : null);
        ObjectSet<String> old = new ObjectSet<>();
        for(Meeting m : before.meetings()) old.add(key(m));
        ObjectSet<String> oldBlocks = new ObjectSet<>();
        for(Jam b : before.jams()) oldBlocks.add(b.at.x + "," + b.at.y + ":" + b.stuck);
        StringBuilder s = new StringBuilder();
        report(s, after, after.meetings().select(m -> !old.contains(key(m))), after.jams().select(b -> !oldBlocks.contains(b.at.x + "," + b.at.y + ":" + b.stuck)), 8);
        lines(s, "gives to several sides: ", after.spread(true), 6);
        IntSet mine = new IntSet();
        for(BuildPlan p : plans) if(!p.breaking) mine.add(Point2.pack(p.x, p.y));
        after.loose(s, n -> mine.contains(Point2.pack(n.x, n.y)));
        return s.toString().trim();
    }

    /**
     * Whether something would jam that runs now, or in what is new.
     * @param join gets the pieces that take items over from what stands already
     * @return the first jam, null when there is none
     */
    static @Nullable String jam(Seq<BuildPlan> plans, Seq<BuildPlan> join){
        EconFlow after = new EconFlow(plans, null), before = new EconFlow(null, null);
        ObjectSet<String> old = new ObjectSet<>();
        for(Jam b : before.jams()) old.add(b.at.x + "," + b.at.y + ":" + b.stuck);
        for(BuildPlan p : plans){
            Node n = p.breaking ? null : after.at(p.x, p.y);
            if(n != null && n.from.contains(f -> !f.fresh)) join.add(p);
        }
        Jam b = after.jams().find(x -> !old.contains(x.at.x + "," + x.at.y + ":" + x.stuck));
        return b == null ? null : "it would jam: " + b;
    }

    /** What the belts bring to a machine, all of it together. */
    static long gets(Node n){
        long m = 0;
        for(int i = 0; i < n.fromItems.size; i++) m |= n.fromItems.get(i);
        return m;
    }

    /** Items a machine can't run without that no belt brings; 0 when it has all or needs none. */
    static long lacks(Node n){
        if(!(n.block instanceof GenericCrafter || n.block instanceof Separator || n.block instanceof PowerGenerator)) return 0;
        long got = gets(n), miss = 0;
        for(Consume c : n.block.consumers){
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeItems i) for(ItemStack s : i.items) miss |= bit(s.item) & ~got;
            else if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode)){
                long any = 0;
                for(Item i : items()) if(f.filter.get(i)) any |= bit(i);
                if((any & got) == 0) miss |= any;
            }
        }
        return miss;
    }

    /** Ends that aren't tied up: machines nothing feeds, products nobody takes, unloaders that touch no store. */
    void loose(StringBuilder s, Boolf<Node> which){
        ObjectMap<String, Seq<Node>> hungry = new OrderedMap<>(), full = new OrderedMap<>();
        for(Node n : nodes){
            if(!which.get(n)) continue;
            if(n.block instanceof Unloader){
                if(n.items == 0 && !n.shut) s.append("⚠ ").append(n).append(" has nothing to take").append(unloads(n) == null ? "" : " " + unloads(n).name).append(" from, it must touch the core, a container or a machine that holds some\n");
                continue;
            }
            if(n.build != null && Pilot.supplies.containsKey(n.build)) continue;
            long miss = lacks(n);
            if(miss != 0) hungry.get(n.block.name + " (" + (n.block instanceof PowerGenerator && Long.bitCount(miss) > 1 ? names(miss).replace('+', '/') : names(miss)) + ")", Seq::new).add(n);
            if(n.block instanceof GenericCrafter g && g.outputItems != null){
                long out = 0;
                for(ItemStack i : g.outputItems) out |= bit(i.item);
                for(Node o : near(n)) out &= ~(accepts(n, o, out) | (o.block instanceof Unloader ? unloads(o) == null ? out : bit(unloads(o)) : 0));
                if(out != 0) full.get(names(out) + " out of " + n.block.name, Seq::new).add(n);
            }
        }
        if(hungry.size > 0) s.append("no belt brings anything yet to ").append(list(hungry)).append('\n');
        if(full.size > 0) s.append("nothing takes ").append(list(full)).append('\n');
    }

    private static String first(Seq<Node> l, int max){
        Seq<String> s = new Seq<>();
        for(int i = 0; i < Math.min(max, l.size); i++) s.add(l.get(i).x + "," + l.get(i).y);
        return s.toString(" ");
    }

    private static String list(ObjectMap<String, Seq<Node>> m){
        Seq<String> l = new Seq<>();
        for(var e : m) l.add(e.key + (e.value.size > 1 ? "×" + e.value.size : "") + " @ " + first(e.value, 3) + (e.value.size > 3 ? " …" : ""));
        return l.toString(", ");
    }

    /** The ones that end in a jam first, each with the place where it jams; belts that may carry anything come last. */
    private static void report(StringBuilder s, EconFlow f, Seq<Meeting> met, Seq<Jam> ends, int max){
        Seq<String> bad = new Seq<>(), fine = new Seq<>();
        ObjectSet<Jam> told = new ObjectSet<>();
        for(Meeting m : met){
            Jam b = f.blockedBelow(m);
            if(b != null) told.add(b);
            if(b != null) bad.add(m + ". " + b);
            else fine.add(m.toString());
        }
        for(Jam b : ends) if(!told.contains(b)) bad.add(b.toString());
        lines(s, JAM + ": ", bad, max);
        lines(s, "mixes, but all of it is taken at the end: ", fine, Math.max(3, max / 2));
    }

    private static String key(Meeting m){
        return m.at.x + "," + m.at.y + ":" + (m.carries | m.adds);
    }

    static void lines(StringBuilder s, String head, Seq<String> l, int max){
        for(int i = 0; i < Math.min(max, l.size); i++) s.append(head).append(l.get(i)).append('\n');
        if(l.size > max) s.append(head).append("… ").append(l.size - max).append(" more like that\n");
    }

    /** Lines of belts by what lies on them now, where foreign items begin, and how they got in. */
    static String mix(@Nullable Point2 near, int r){
        EconFlow f = new EconFlow(null, null);
        int[] root = new int[f.nodes.size];
        ObjectIntMap<Node> id = new ObjectIntMap<>();
        for(int i = 0; i < root.length; i++){
            root[i] = i;
            id.put(f.nodes.get(i), i);
        }
        //one line = belts that run into each other, across junctions and bridges
        for(Node n : f.nodes){
            //only from where a second kind can be, the clean belts that lead there are not part of the trouble
            if(!belt(n.block) || Long.bitCount(n.items) < 2) continue;
            for(Node p : n.from){
                Node q = p;
                for(int hop = 0; q != null && q.block instanceof Junction && hop < 8; hop++){
                    int d = dir(q, n);
                    q = d < 0 ? null : f.next(q, (d + 2) % 4);
                    if(q == n) q = null;
                }
                if(q != null && belt(q.block) && Long.bitCount(q.items) > 1 && !(q.block instanceof Router) && !(n.block instanceof Router)) join(root, id.get(q), id.get(n));
            }
        }
        IntMap<Seq<Node>> groups = new IntMap<>();
        for(int i = 0; i < root.length; i++) if(belt(f.nodes.get(i).block) && f.nodes.get(i).build != null && Long.bitCount(f.nodes.get(i).items) > 1) groups.get(find(root, i), Seq::new).add(f.nodes.get(i));

        Seq<String> mixed = new Seq<>(), harmless = new Seq<>(), stuck = new Seq<>();
        ObjectSet<Node> dirty = new ObjectSet<>();
        for(var g : groups.values()){
            ObjectIntMap<Item> sum = new ObjectIntMap<>();
            for(Node n : g) for(var e : lying(n.build)) sum.increment(e.key, e.value);
            if(sum.size < 2 || near != null && !g.contains(n -> Math.max(Math.abs(n.x - near.x), Math.abs(n.y - near.y)) <= r)) continue;
            for(Node n : g) dirty.add(n);
            Seq<Item> kinds = sum.keys().toSeq();
            Jam end = null;
            for(Jam j : f.jams()) if(g.contains(j.at, true)) end = j;
            long takes = end == null ? 0 : end.takes;
            //what the machine at the end takes belongs here, whatever lies on the belt in larger numbers doesn't have to
            kinds.sort((i, j) -> ((takes & bit(i)) != 0) != ((takes & bit(j)) != 0) ? ((takes & bit(i)) != 0 ? -1 : 1) : sum.get(j) - sum.get(i));
            StringBuilder s = new StringBuilder();
            Node a = g.first(), z = g.peek();
            for(Node n : g){
                if(!g.contains(o -> n.from.contains(o, true))) a = n;
                if(!g.contains(o -> o.from.contains(n, true))) z = n;
            }
            s.append(g.size > 1 ? "line of " + g.size + ", " + a + " → " + z.x + "," + z.y : a.toString()).append(": ").append(kinds.toString(", ", i -> i.name + " " + sum.get(i)));
            for(int k = end != null && (takes & bit(kinds.first())) == 0 ? 0 : 1; k < Math.min(5, kinds.size); k++){
                Item i = kinds.get(k);
                long bit = bit(i);
                if((takes & bit) != 0) continue;
                Node first = null;
                for(Node n : g) if((present(n.build) & bit) != 0 && !upstream(n, bit, g)){
                    first = n;
                    break;
                }
                if(first == null) first = g.find(n -> (present(n.build) & bit) != 0);
                Node by = f.entry(first, bit, bit(kinds.first()));
                s.append("\n     ").append(i.name).append(" begins at ").append(first).append(by == null ? ", nothing brings it in any more" : ", comes from " + says(by));
            }
            //a line that ends where everything is taken may carry what it likes
            if(end != null) s.append("\n     ").append(end.machine).append(" at the end").append(" only takes ").append(names(wants(end.machine)));
            (end != null ? mixed : harmless).add(s.toString());
        }
        for(Node n : f.nodes){
            if(!(n.build instanceof ConveyorBuild c) || c.len == 0 || near != null && Math.max(Math.abs(n.x - near.x), Math.abs(n.y - near.y)) > r) continue;
            Node t = f.next(n, n.rot);
            Item head = c.ids[c.len - 1];
            if(t == null || head == null || c.ys[c.len - 1] < 0.95f || t.block instanceof Conveyor || t.block instanceof Sorter || t.block instanceof OverflowGate) continue;
            if(f.accepts(n, t, bit(head)) == 0 && f.accepts(n, t, -1L) != 0) stuck.add(head.name + " at the head of " + n + ", " + t + " only takes " + names(wants(t)));
        }
        Seq<Meeting> could = f.meetings().select(m -> !dirty.contains(m.at) && (near == null || Math.max(Math.abs(m.at.x - near.x), Math.abs(m.at.y - near.y)) <= r));

        StringBuilder s = new StringBuilder();
        lines(s, "⚠ stuck now: ", stuck, 12);
        lines(s, "⚠ mixed now, and it jams: ", mixed, 12);
        report(s, f, could, new Seq<>(), 12);
        lines(s, "mixed now, but all of it is taken at the end: ", harmless, 6);
        return s.length() == 0 ? "every belt" + (near == null ? "" : " there") + " carries one kind of item" : s.toString().trim();
    }

    private static boolean upstream(Node n, long bit, Seq<Node> line){
        for(Node p : n.from) if(p.build != null && line.contains(p, true) && (present(p.build) & bit) != 0) return true;
        return false;
    }

    /** Walks against the stream to where an item gets in from a machine, or from a belt that carries nothing of the main kind. */
    private @Nullable Node entry(Node n, long bit, long main){
        ObjectSet<Node> seen = new ObjectSet<>();
        Seq<Node> open = Seq.with(n);
        while(open.any()){
            Node c = open.remove(0);
            if(!seen.add(c)) continue;
            for(int i = 0; i < c.from.size; i++){
                if((c.fromItems.get(i) & bit) == 0) continue;
                Node p = c.from.get(i);
                if(!carrier(p.block) || p.items == bit || (p.items & main) == 0 || p.block instanceof MassDriver) return p;
                open.add(p);
            }
        }
        return null;
    }

    private static int find(int[] r, int i){
        while(r[i] != i) i = r[i] = r[r[i]];
        return i;
    }

    private static void join(int[] r, int a, int b){
        r[find(r, a)] = find(r, b);
    }

    /** For a single building: whom it feeds. */
    static @Nullable String about(int x, int y){
        EconFlow f = new EconFlow(null, null);
        Node n = f.at(x, y);
        if(n == null || !f.spreads(n) && !(n.block instanceof Unloader)) return null;
        Seq<Node> to = f.targets(n);
        return to.isEmpty() ? "gives to nothing" : "gives " + (n.items == 0 ? "" : names(n.items) + " ") + "to " + to.toString(", ", t -> t + (belt(t.block) && t.items != 0 ? " (" + names(t.items) + ")" : ""));
    }
}
