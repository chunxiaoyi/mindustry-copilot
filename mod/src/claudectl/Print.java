//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * Reads a blueprint without its surroundings: where which item and liquid has to come in, where the product leaves,
 * what its drills are meant to dig, whether it has to touch a store. Coordinates start in the lower left corner.
 */
public class Print{
    /** empty tiles kept around the blueprint, so that its edges have an outside */
    static final int margin = 2;

    final String name;
    final int rotation;
    final Schematic schematic;
    final Seq<BuildPlan> plans;
    /** of the blueprint itself, without the margin */
    final int width, height;
    final Seq<Port> in = new Seq<>(), out = new Seq<>();
    /** what each drill may dig, by its place; drills that aren't here may dig anything */
    final IntMap<Long> digs = new IntMap<>();
    /** what each pump has to stand on, by its place; pumps that aren't here may stand on anything */
    final IntMap<Long> pumps = new IntMap<>();
    /** unloaders that have to stand against a store of yours */
    final Seq<BuildPlan> stores = new Seq<>();
    /** vaults and containers whose unloaders hand out what nothing in here brings: they share the core's stock, so each of them has to touch a core */
    final Seq<BuildPlan> vaults = new Seq<>();
    /** stores that the vaults fill: better at the core as well, but not needed there */
    final Seq<BuildPlan> extra = new Seq<>();
    /** what the machines take out of that stock per second at full speed */
    final ObjectFloatMap<Item> stock = new ObjectFloatMap<>();
    /** what the blueprint's own machines make, as Flow.bit: that may go into the core, raw material may not */
    long goods;
    /** what its processors may set its unloaders to */
    long sets;
    /** power units somebody has to have stored before its generators keep themselves running, the largest one of them */
    float start;
    final Seq<String> notes = new Seq<>(), problems = new Seq<>();
    float uses, makes;

    private final int w, h;
    /** links of its processors that lead to nothing */
    private int loose;
    private final IntMap<Item> assumed = new IntMap<>();
    private final boolean[] outside;
    private Trace flow;

    /** Follows one item from one place without keeping it in the flow. */
    static class Trace extends Flow{
        private Seq<Object[]> got;

        Trace(Seq<BuildPlan> plans, int w, int h, IntMap<Item> drills){
            super(plans, w, h, drills);
        }

        @Override
        void hand(Node a, @Nullable Node b, long items){
            if(got == null) super.hand(a, b, items);
            else if(b != null && items != 0){
                long m = accepts(a, b, items);
                if(m != 0) got.add(new Object[]{b, a});
            }
        }

        /** The one piece all of it goes through, and nothing else gets in between, that carries least. */
        Node narrow(Node n, Node from, long bit){
            Node least = null;
            for(int i = 0; i < 60; i++){
                if(carries(n.block) > 0 && (least == null || carries(n.block) < carries(least.block))) least = n;
                got = new Seq<>();
                pass(n, from, bit);
                Seq<Object[]> to = got;
                got = null;
                if(to.size != 1 || !carrier(((Node)to.first()[0]).block)) break;
                from = n;
                n = (Node)to.first()[0];
            }
            return least;
        }

        /** @param first where it goes on, null for everything beside a machine that makes the item */
        Walk walk(Node from, @Nullable Node first, long bit){
            got = new Seq<>();
            if(first != null) got.add(new Object[]{first, from});
            else{
                for(Node o : near(from)) hand(from, o, bit);
                taken(from, bit);
            }
            return follow(bit);
        }

        /** Where an item gets to that was put into a machine or store: only as far as unloaders take it out again. */
        Walk held(Node in, long bit){
            got = new Seq<>();
            taken(in, bit);
            return follow(bit);
        }

        private Walk follow(long bit){
            Walk r = new Walk();
            ObjectSet<String> seen = new ObjectSet<>();
            while(got.any()){
                Object[] j = got.pop();
                Node n = (Node)j[0], a = (Node)j[1];
                boolean through = n.block instanceof Junction || n.block instanceof Sorter || n.block instanceof OverflowGate;
                if(!seen.add(n + (through ? "/" + a : ""))) continue;
                if(!carrier(n.block)){
                    r.machines.addUnique(n);
                    taken(n, bit);
                    continue;
                }
                r.belts.addUnique(n);
                int before = got.size;
                pass(n, a, bit);
                taken(n, bit);
                if(n.block instanceof Conveyor || n.block instanceof Duct){
                    Node f = next(n, n.rot);
                    if(f == null) r.exits.add(n);
                    else if(accepts(n, f, -1L) != 0 && through(n, f, bit, 0) == 0) r.jams.add(n);
                }else if(got.size == before && !through) r.exits.add(n);
                else if(through) for(int d : ways(n, a, bit)) if(next(n, d) == null) r.gates.add(new Object[]{n, d});
            }
            got = null;
            return r;
        }

        /** What unloaders beside a machine or store make of an item that lies in it. */
        private void taken(Node n, long bit){
            if(!n.block.unloadable) return;
            for(Node u : near(n)) if(u.block instanceof Unloader && (hands(u) & bit) != 0)
                for(Node o : near(u)) if(o != n && !(o.block instanceof StorageBlock)) hand(u, o, bit);
        }
    }

    /** The sides a sorter, gate or junction would hand this item to if something stood there. */
    static int[] ways(Flow.Node n, Flow.Node from, long bit){
        int d = Flow.dir(from, n);
        if(d < 0) return new int[0];
        if(n.block instanceof Junction) return new int[]{d};
        int l = (d + 1) % 4, r = (d + 3) % 4;
        if(n.block instanceof Sorter s){
            boolean match = n.config instanceof Item i && Flow.bit(i) == bit;
            return match != s.invert ? new int[]{d} : new int[]{l, r};
        }
        return new int[]{d, l, r};
    }

    static class Walk{
        final Seq<Flow.Node> machines = new Seq<>(), belts = new Seq<>(), exits = new Seq<>(), jams = new Seq<>();
        /** sorters, gates and junctions whose way on leads out of the blueprint, with the side */
        final Seq<Object[]> gates = new Seq<>();
    }

    /** share of its machines' speed that the blueprint's own belts allow, and what holds it there */
    float pace = 1f;
    /** items a second that a machine puts out as long as somebody takes them */
    static final float gives = 60f / 5f;
    String slow;

    Print(String name, Schematic s, int rotation){
        this.name = name;
        this.rotation = rotation;
        schematic = s;
        plans = new Seq<>();
        int x0 = Integer.MAX_VALUE, y0 = x0, x1 = Integer.MIN_VALUE, y1 = x1;
        for(BuildPlan p : schematics.toPlans(s, 200, 200)){
            x0 = Math.min(x0, Plan.lo(p.block, p.x));
            y0 = Math.min(y0, Plan.lo(p.block, p.y));
            x1 = Math.max(x1, Plan.hi(p.block, p.x));
            y1 = Math.max(y1, Plan.hi(p.block, p.y));
            plans.add(p);
        }
        for(BuildPlan p : plans){
            p.x += margin - x0;
            p.y += margin - y0;
        }
        width = x1 - x0 + 1;
        height = y1 - y0 + 1;
        w = width + 2 * margin;
        h = height + 2 * margin;
        outside = new boolean[w * h];
        open();
        fast.putAll(Kit.faster(plans));
        wires();
        ores();
        goods = made();
        items();
        products();
        wells();
        liquids();
        pours();
        for(Flow.Node n : flow.nodes) if(n.block instanceof MassDriver && n.link < 0 && !in.contains(p -> p.driver != null && p.driver.equals(n.x, n.y)) && !out.contains(p -> p.driver != null && p.driver.equals(n.x, n.y))) notes.add("the mass driver at " + at(n.x, n.y) + " receives, a driver of yours has to aim at it");
        Kit.Load b = new Kit.Load(plans);
        uses = b.used;
        makes = b.made;
        int cold = 0;
        for(BuildPlan p : plans){
            float one = Volt.start(p.block);
            if(one > 0) cold++;
            start = Math.max(start, one);
        }
        if(start > 0) notes.add("needs a charge to start: about " + Math.round(start / 1000f) + "k stored power units for " + (cold > 1 ? "each of its " + cold + " reactors; started one after the other, those that run help the next" : "its reactor"));
    }

    static Print of(Schematic s, int rotation){
        Print p = new Print(s.name(), rotation == 0 ? s : Schematics.rotate(s, rotation), rotation);
        //the game turns links around the lower left tile of a processor, which is wrong by one for larger ones
        if(rotation != 0 && p.loose > 0 && p.loose > new Print(s.name(), s, 0).loose) p.problems.add("turned like this its processors would lose " + p.loose + " links");
        return p;
    }

    /** how much faster machines run beside the overdrive projectors of the blueprint, by position, for those that do */
    final IntFloatMap fast = new IntFloatMap();

    float fast(int x, int y){
        return fast.get(Point2.pack(x, y), 1f);
    }

    // ---- processors ----

    /** What the processors of the blueprint have a hand in. Flow knows by itself that an unloader gives whatever a program sets. */
    private void wires(){
        Seq<UnitType> units = new Seq<>();
        IntSet set = new IntSet();
        int shut = 0;
        for(BuildPlan p : plans) if(p.block instanceof LogicBlock && p.config instanceof byte[] b){
            Wits w = Wits.of(b);
            for(var l : w.links){
                int x = p.x + l.value.x, y = p.y + l.value.y;
                BuildPlan t = plans.find(o -> x >= Plan.lo(o.block, o.x) && x <= Plan.hi(o.block, o.x) && y >= Plan.lo(o.block, o.y) && y <= Plan.hi(o.block, o.y));
                if(t == null || !l.key.startsWith(LogicBlock.getLinkName(t.block))) loose++;
                else if(t.block instanceof Unloader){
                    if(w.sets(l.key)){
                        set.add(Point2.pack(t.x, t.y));
                        sets |= w.items;
                    }
                    if(!(t.config instanceof Item) && w.shuts(l.key)) shut++;
                }
            }
            for(UnitType u : w.units) units.addUnique(u);
        }
        if(shut > 0) notes.add(shut + " of its unloaders have no item set, and its program for locking unloaders keeps those shut in this version of the game");
        if(set.size > 0) notes.add("its processors choose what " + set.size + " of its unloaders hand out");
        if(units.any()) notes.add("its processors look for a " + units.toString(", ", u -> u.name) + " of yours, without one they may keep things switched off");
    }

    /** Free tiles that can be reached from around the blueprint. */
    private void open(){
        boolean[] full = new boolean[w * h];
        for(BuildPlan p : plans) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) full[x + y * w] = true;
        IntSeq todo = IntSeq.with(0);
        outside[0] = true;
        while(todo.size > 0){
            int i = todo.pop(), x = i % w, y = i / w;
            for(int d = 0; d < 4; d++){
                int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d), n = nx + ny * w;
                if(nx < 0 || ny < 0 || nx >= w || ny >= h || outside[n] || full[n]) continue;
                outside[n] = true;
                todo.add(n);
            }
        }
    }

    private boolean open(int x, int y){
        return x >= 0 && y >= 0 && x < w && y < h && outside[x + y * w];
    }

    /** Same, and further out as well. */
    private boolean clear(int x, int y){
        return x < 0 || y < 0 || x >= w || y >= h || outside[x + y * w];
    }

    /** What the machines of the blueprint turn out. */
    private long made(){
        long m = 0;
        for(BuildPlan p : plans) if(p.block instanceof GenericCrafter g && g.outputItems != null) for(ItemStack s : g.outputItems) m |= Flow.bit(s.item);
        return m;
    }

    // ---- drills ----

    static Seq<Item> dug(Drill d){
        Seq<Item> l = new Seq<>();
        for(Block b : content.blocks()) if(b.itemDrop != null && (b.isFloor() || b.isOverlay()) && b.itemDrop.hardness <= d.tier && !b.playerUnmineable | b.isFloor() && b.itemDrop.isOnPlanet(state.getPlanet())) l.addUnique(b.itemDrop);
        return l;
    }

    /** A drill in a blueprint stands for a certain ore: the one that what hangs on it can use. */
    private void ores(){
        Trace t = new Trace(plans, w, h, assumed);
        ObjectMap<Flow.Node, ObjectMap<Item, Walk>> can = new OrderedMap<>();
        for(Flow.Node n : t.nodes) if(n.block instanceof Drill d){
            ObjectMap<Item, Walk> ok = new OrderedMap<>();
            boolean goes = false;
            for(Item i : dug(d)){
                Walk k = t.walk(n, null, Flow.bit(i));
                if(k.exits.any()) goes = true;
                if(k.jams.isEmpty() && k.machines.contains(m -> !(m.block instanceof StorageBlock))) ok.put(i, k);
            }
            if(ok.isEmpty()){
                if(!goes) notes.add("the drill at " + at(n.x, n.y) + " feeds nothing");
                continue;
            }
            can.put(n, ok);
        }
        long made = made();
        //first those that leave no choice, then whatever is still missing
        for(int round = 0; round < 2; round++) for(var e : can){
            int key = Point2.pack(e.key.x, e.key.y);
            if(assumed.containsKey(key)) continue;
            Item pick = null;
            if(e.value.size == 1) pick = e.value.keys().next();
            else if(round == 1){
                Trace now = new Trace(plans, w, h, assumed);
                int most = -1;
                for(var o : e.value){
                    long bit = Flow.bit(o.key);
                    if(o.value.belts.contains(b -> (now.at(b.x, b.y).items & ~bit & ~made) != 0)) continue;
                    int n = o.value.machines.count(m -> (lacks(now.at(m.x, m.y)) & bit) != 0);
                    if(n > most){
                        most = n;
                        pick = o.key;
                    }
                }
            }
            if(pick == null) continue;
            assumed.put(key, pick);
            digs.put(key, Flow.bit(pick));
        }
    }

    // ---- what goes in ----

    /** Items a block can't run without that nothing brings; like Flow.lacks, for everything that eats, oil extractors too. */
    static long lacks(Flow.Node n){
        if(n.block instanceof mindustry.world.blocks.defense.turrets.Turret || n.block instanceof StorageBlock) return 0;
        long got = Flow.gets(n), miss = 0;
        //what a unit factory needs depends on the unit it is set to
        if(n.block instanceof UnitFactory f) return plan(f, n) == null ? 0 : bits(plan(f, n).requirements) & ~got;
        for(Consume c : n.block.consumers){
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeItems i) for(ItemStack s : i.items) miss |= Flow.bit(s.item) & ~got;
            else if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode)){
                long any = 0;
                for(Item i : content.items()) if(f.filter.get(i)) any |= Flow.bit(i);
                if((any & got) == 0) miss |= any;
            }
        }
        return miss;
    }

    private static @Nullable UnitFactory.UnitPlan plan(UnitFactory f, Flow.Node n){
        int i = n.config instanceof Integer c ? c : n.config instanceof UnitType u ? f.plans.indexOf(p -> p.unit == u) : -1;
        return i < 0 || i >= f.plans.size ? null : f.plans.get(i);
    }

    static long bits(ItemStack[] l){
        long m = 0;
        for(ItemStack s : l) m |= Flow.bit(s.item);
        return m;
    }

    /** items per second a machine uses at full speed, for unit factories by the unit they are set to */
    static float eats(Flow.Node n, Item i){
        if(!(n.block instanceof UnitFactory f)) return eats(n.block, i);
        UnitFactory.UnitPlan p = plan(f, n);
        if(p == null) return 0;
        float sum = 0;
        for(ItemStack s : p.requirements) if(s.item == i) sum += s.amount * 60f / p.time;
        return sum;
    }

    /** Whether an unloader has nothing in the blueprint it could take from, so that it was made to touch a store of yours. */
    private static boolean bare(Flow flow, Flow.Node u){
        long may = Flow.hands(u);
        return !flow.near(u).contains(o -> o.block instanceof StorageBlock || o.block.unloadable && o.block.hasItems
            && (Flow.carrier(o.block) || (Flow.filter(o.block) & may) != 0 || o.block instanceof GenericCrafter g && g.outputItems != null && Structs.contains(g.outputItems, s -> (Flow.bit(s.item) & may) != 0)));
    }

    /** items per second one of these blocks uses at full speed */
    static float eats(Block k, Item i){
        float t = Budget.period(k), sum = 0;
        if(t <= 0) return 0;
        for(Consume c : k.consumers){
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeItems l){
                for(ItemStack s : l.items) if(s.item == i) sum += s.amount * 60f / t;
            }else if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode) && f.filter.get(i)) sum += 60f / t;
        }
        return sum;
    }

    /** Whether this is one of several items a block can do with. */
    private static boolean choice(Block k, Item i){
        boolean any = false;
        for(Consume c : k.consumers) if(!c.optional && !c.booster){
            if(c instanceof ConsumeItems l && Structs.contains(l.items, x -> x.item == i)) return false;
            any |= c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode) && f.filter.get(i);
        }
        return any;
    }

    /** Whether a block's own rules depend on the side things come from. */
    private static boolean turns(Entry e){
        return e.node.block instanceof OverflowGate || e.node.block instanceof Sorter;
    }

    private static class Entry{
        Flow.Node node;
        Item item;
        Walk walk;
        /** machine and item together, as text, so that sets can be compared */
        final OrderedSet<String> feeds = new OrderedSet<>();
        final Seq<Port.End> ends = new Seq<>();
        /** its belts carry something out of your stores already, as they were drawn to */
        long shares;

        boolean driver(){
            return node.block instanceof MassDriver && ends.isEmpty();
        }
    }

    /** What the piece an entry starts at can take, so that a port that wants more gets more lines where there is room for them. */
    private static void pieces(Trace flow, Port p, Entry x){
        if(x.driver()) return;
        Port.End first = x.ends.first();
        Flow.Node slow = x.node.block instanceof StackConveyor ? null : flow.narrow(x.node, new Flow.Node(mindustry.content.Blocks.conveyor, first.x, first.y, first.d, null, null, true), Flow.bit(x.item));
        int id = slow != null ? Point2.pack(slow.x, slow.y) : Point2.pack(x.node.x, x.node.y);
        float most = slow != null ? carries(slow.block) : x.node.block instanceof StackConveyor s ? loads(s) : 0f;
        for(Port.End e : x.ends){
            e.piece = id;
            e.limit = most;
            if(x.node.block instanceof StackConveyor s) e.start = s;
        }
    }

    /**
     * One start of a plastanium line loads slower than the line runs. Two more starts that lead into it load at the
     * same time, right beside it or, where the blueprint leaves no room there, around one more piece behind it.
     */
    private void loaders(Port p, Flow.Node head, StackConveyor s){
        int bx = head.x - Geometry.d4x(head.rot), by = head.y - Geometry.d4y(head.rot);
        if(p.ends.size < 3 && open(bx, by)){
            //just one more piece, that has its sides free
            Port.Yard one = new Port.Yard();
            one.base.add(new BuildPlan(bx, by, head.rot, s));
            Seq<Port.End> ends = start(bx, by, head.rot, s);
            if(ends.size > p.ends.size){
                one.gates.add(new Port.Gate(null, ends));
                p.yards.add(one);
            }
        }
        for(int far = 0; far < 2; far++){
            int x = head.x - Geometry.d4x(head.rot) * far, y = head.y - Geometry.d4y(head.rot) * far;
            Port.Yard yard = new Port.Yard();
            if(far > 0){
                if(!open(x, y)) return;
                yard.base.add(new BuildPlan(x, y, head.rot, s));
            }
            for(int d = 0; d < 4; d++) if(d != head.rot){
                int lx = x + Geometry.d4x(d), ly = y + Geometry.d4y(d), to = (d + 2) % 4;
                if(!clear(lx, ly)) continue;
                Seq<Port.End> ends = start(lx, ly, to, s);
                if(ends.any()) yard.gates.add(new Port.Gate(new BuildPlan(lx, ly, to, s), ends));
            }
            if(yard.gates.size > 1) p.yards.add(yard);
        }
    }

    /** Where belts can load a piece that would be the start of a line. */
    private Seq<Port.End> start(int x, int y, int rot, StackConveyor s){
        Seq<Port.End> ends = new Seq<>();
        for(int o = 0; o < 4; o++) if(o != rot){
            int ex = x + Geometry.d4x(o), ey = y + Geometry.d4y(o);
            if(!clear(ex, ey)) continue;
            Port.End e = new Port.End(ex, ey, (o + 2) % 4);
            e.piece = Point2.pack(x, y);
            e.limit = loads(s);
            e.start = s;
            ends.add(e);
        }
        return ends;
    }

    /** The last piece of a plastanium line gives to three sides; one more piece in front of it has them free. */
    private void outlets(Port p, Flow.Node last, StackConveyor s){
        int x = last.x + Geometry.d4x(last.rot), y = last.y + Geometry.d4y(last.rot);
        if(!open(x, y)) return;
        Port.Yard yard = new Port.Yard();
        yard.base.add(new BuildPlan(x, y, last.rot, s));
        Seq<Port.End> ends = new Seq<>();
        for(int o = 0; o < 4; o++) if(o != (last.rot + 2) % 4 && clear(x + Geometry.d4x(o), y + Geometry.d4y(o))) ends.add(new Port.End(x + Geometry.d4x(o), y + Geometry.d4y(o), o));
        unloads(ends, x, y, s);
        yard.gates.add(new Port.Gate(null, ends));
        if(ends.size > 1) p.yards.add(yard);
    }

    private static void unloads(Seq<Port.End> ends, int x, int y, StackConveyor s){
        for(Port.End e : ends){
            e.piece = Point2.pack(x, y);
            e.limit = runs(s);
            e.start = s;
        }
    }

    /** items per second that get through one piece, 0 where that is no matter */
    static float carries(Block b){
        return b instanceof Conveyor c ? c.displayedSpeed : b instanceof BufferedItemBridge i ? i.displayedSpeed : b instanceof ItemBridge i && i.transportTime > 0 ? 60f / i.transportTime : b instanceof Junction j ? j.displayedSpeed : b instanceof Duct d ? 60f / d.speed : 0f;
    }

    /** Items per second one start of a plastanium line takes: it fills up, leaves, and only then the next load begins. */
    static float loads(StackConveyor s){
        return s.itemCapacity * 60f / (s.recharge / s.speed);
    }

    /**
     * What gets into the start of a plastanium line or out of its end when belts and bridges could carry that much:
     * after every load nothing goes over for a moment. A belt loses that time and then makes up for a little of it,
     * a bridge has room for a few items and loses nothing. Measured with one to three of each, see LoadRate.
     */
    static float loads(StackConveyor s, float belts, float bridges){
        if(belts + bridges <= 0) return 0;
        float fast = belts * 1.17f, pause = 1f / s.speed / 60f;
        return Math.min(runs(s), s.itemCapacity / ((s.itemCapacity + fast * pause) / (fast + bridges)));
    }

    /** items per second a plastanium line carries */
    static float runs(StackConveyor s){
        return s.itemCapacity * s.speed * 60f;
    }

    /** for tests: read as if the core had this many tiles to a side */
    static int side;

    /** Side of the core this is read for: the largest one you have, else the largest there is. */
    static int side(){
        int s = side;
        if(s > 0) return s;
        if(player != null && player.team() != null) for(var c : player.team().cores()) s = Math.max(s, c.block.size);
        if(s == 0) for(Block b : content.blocks()) if(b instanceof CoreBlock && b.isOnPlanet(state.getPlanet())) s = Math.max(s, b.size);
        return s == 0 ? 5 : s;
    }

    private void items(){
        Trace base = new Trace(plans, w, h, assumed);
        Reading first = read(IntSeq.with());
        //what unloaders ask of the stores beside them, and stores where only something of the blueprint's own ends
        IntSeq stands = new IntSeq(), ends = new IntSeq();
        Seq<Long> asks = new Seq<>();
        for(Flow.Node s : first.flow.nodes) if(s.block instanceof StorageBlock b && b.coreMerge && !(b instanceof CoreBlock)){
            long m = asked(first.flow, s);
            if(m != 0){
                stands.add(Point2.pack(s.x, s.y));
                asks.add(m);
            }else if((s.holds & goods) != 0 && (s.holds & ~goods) == 0 && !first.flow.near(s).contains(u -> u.block instanceof Unloader)) ends.add(Point2.pack(s.x, s.y));
        }
        Reading pick = first;
        boolean belts = true;
        for(int i = 0; i < stands.size && belts; i++){
            Flow.Node s = first.flow.at(Point2.x(stands.get(i)), Point2.y(stands.get(i)));
            belts = Long.bitCount(asks.get(i)) == 1 && free(s) || inlet(first.flow, s, asks.get(i));
        }
        if(stands.size > 0 && (!belts || first.problems.any())){
            int side = side();
            IntSeq all = new IntSeq(stands);
            all.addAll(ends);
            Reading best = null;
            LongSeq seen = touching(all, side);
            long whole = (1L << stands.size) - 1;
            for(int i = 0; i < seen.size; i++){
                IntSeq core = new IntSeq();
                for(int k = 0; k < all.size; k++) if((seen.get(i) >> k & 1) != 0) core.add(all.get(k));
                Reading r = read(core);
                if(System.getProperty("cands") != null) System.out.println("cand " + core + " " + r.worth() + " " + r.in.toString("; ") + " " + r.problems);
                if(best == null || r.worth() < best.worth()) best = r;
            }
            if(best == null) first.problems.add("its " + (stands.size > 1 ? "stores have" : "store has") + " to touch the core, but no side of " + (stands.size > 1 ? "any of them" : "it") + " has room for a core of " + side + "x" + side);
            else{
                //a store that the others fill can stand anywhere, though it does better at the core
                for(int k = 0; k < stands.size && best.core.size > 1; k++){
                    int at = stands.get(k);
                    if(!best.core.contains(at)) continue;
                    IntSeq less = new IntSeq(best.core);
                    less.removeValue(at);
                    Reading r = read(less);
                    if(r.problems.size > best.problems.size || r.in.size > best.in.size || r.filled) continue;
                    best = r;
                    extra.add(plans.find(p -> p.x == Point2.x(at) && p.y == Point2.y(at)));
                }
                pick = best;
                int with = 0;
                for(int k = 0; k < stands.size; k++) if(best.core.contains(stands.get(k))) with++;
                if(with < stands.size){
                    int need = 0;
                    for(int k = side + 1; k <= 9 && need == 0; k++){
                        LongSeq t = touching(stands, k);
                        for(int i = 0; i < t.size; i++) if(t.get(i) == whole) need = k;
                    }
                    if(best.filled) notes.add("only " + with + " of its " + stands.size + " stores reach a core of " + side + "x" + side + " at the same time" + (need > 0 ? ", a core of " + need + "x" + need + " would touch them all" : "") + "; the others get belts of their own");
                }
                for(int k = 0; k < best.core.size; k++){
                    int c = best.core.get(k);
                    vaults.add(plans.find(p -> p.x == Point2.x(c) && p.y == Point2.y(c)));
                }
            }
        }
        flow = pick.flow;
        in.addAll(pick.in);
        stores.addAll(pick.stores);
        problems.addAll(pick.problems);
        notes.addAll(pick.hints);
        if(vaults.any() || stores.any()) for(Flow.Node n : base.nodes){
            long m = lacks(n) & ~lacks(flow.at(n.x, n.y));
            for(Item i : content.items()) if((m & Flow.bit(i)) != 0) stock.increment(i, 0f, eats(n, i) * fast(n.x, n.y));
        }
    }

    /** What the unloaders beside a store would hand on to machines that get it from nowhere else. */
    private static long asked(Trace flow, Flow.Node s){
        long m = 0;
        for(Flow.Node u : flow.near(s)) if(u.block instanceof Unloader){
            long may = Flow.hands(u) & ~s.holds;
            if(may != 0) for(Flow.Node o : flow.near(u)) if(o != s && !(o.block instanceof StorageBlock)){
                long in = flow.accepts(u, o, may);
                if(!Flow.carrier(o.block)) m |= in & lacks(o);
                else for(Item i : content.items()){
                    long bit = Flow.bit(i);
                    if((in & bit) != 0 && (m & bit) == 0 && flow.walk(u, o, bit).machines.contains(x -> (lacks(x) & bit) != 0)) m |= bit;
                }
            }
        }
        return m;
    }

    private boolean free(Flow.Node s){
        for(int d = 0; d < 4; d++) for(Point2 e : side(s, d)) if(open(e.x, e.y)) return true;
        return false;
    }

    /** Whether a belt that nothing in here puts anything on leads into this store: then it was drawn to be filled that way. */
    private boolean inlet(Trace flow, Flow.Node s, long items){
        long one = Long.lowestOneBit(items);
        for(Flow.Node n : flow.nodes) if(Flow.belt(n.block) && n.items == 0) for(int d = 0; d < 4; d++) for(Point2 e : side(n, d)) if(open(e.x, e.y)){
            Flow.Node f = new Flow.Node(mindustry.content.Blocks.conveyor, e.x, e.y, (d + 2) % 4, null, null, true);
            if(flow.accepts(f, n, one) != 0 && flow.walk(f, n, one).machines.contains(s)) return true;
        }
        return false;
    }

    /** Which of these stores one core of this size can touch at once, as sets of bits; only sets that no other one covers. */
    private LongSeq touching(IntSeq at, int side){
        boolean[] full = new boolean[w * h];
        for(BuildPlan p : plans) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) full[x + y * w] = true;
        LongSeq l = new LongSeq();
        for(int cx = -side; cx <= w; cx++) for(int cy = -side; cy <= h; cy++){
            long m = 0;
            for(int k = 0; k < Math.min(at.size, 63); k++){
                Flow.Node s = flowless(at.get(k));
                int x0 = Plan.lo(s.block, s.x), x1 = Plan.hi(s.block, s.x), y0 = Plan.lo(s.block, s.y), y1 = Plan.hi(s.block, s.y);
                boolean alongX = cx <= x1 && x0 < cx + side, alongY = cy <= y1 && y0 < cy + side;
                if(alongY && (cx + side == x0 || x1 + 1 == cx) || alongX && (cy + side == y0 || y1 + 1 == cy)) m |= 1L << k;
            }
            if(m == 0) continue;
            boolean over = false;
            for(int x = Math.max(0, cx); x < Math.min(w, cx + side) && !over; x++) for(int y = Math.max(0, cy); y < Math.min(h, cy + side) && !over; y++) over = full[x + y * w];
            if(!over && !l.contains(m)) l.add(m);
        }
        LongSeq most = new LongSeq();
        for(int i = 0; i < l.size; i++){
            boolean inside = false;
            for(int k = 0; k < l.size; k++) inside |= k != i && (l.get(i) & ~l.get(k)) == 0;
            if(!inside) most.add(l.get(i));
        }
        return most;
    }

    private final IntMap<Flow.Node> known = new IntMap<>();

    private Flow.Node flowless(int at){
        return known.get(at, () -> {
            BuildPlan p = plans.find(b -> b.x == Point2.x(at) && b.y == Point2.y(at));
            return new Flow.Node(p.block, p.x, p.y, p.rotation, p.config, null, true);
        });
    }

    /** The simplest way to feed it: over belts of its own for everything, or over some that carry something out of your stores as well where it was drawn like that. */
    private Reading read(IntSeq core){
        Reading a = new Reading(core, true);
        if(!a.shared) return a;
        Reading b = new Reading(core, false);
        return b.worth() < a.worth() ? b : a;
    }

    /** What has to come in when these stores hang on the core. */
    private class Reading{
        final IntSeq core;
        final Trace flow = new Trace(plans, w, h, assumed);
        final Seq<Port> in = new Seq<>();
        final Seq<BuildPlan> stores = new Seq<>();
        final Seq<String> problems = new Seq<>(), hints = new Seq<>();
        private final ObjectSet<Flow.Node> stock = new ObjectSet<>();
        /** what its unloaders take out of your stores */
        private long stocked;
        /** a store gets belts of its own */
        boolean filled;

        /** something could come in over a belt that carries something else already */
        boolean shared;
        /** belts that carry nothing else come first */
        private boolean clean;

        float worth(){
            //a mass driver that waits for something was put there for it
            int idle = flow.nodes.count(n -> n.block instanceof MassDriver && n.link < 0 && !n.outward && n.incoming == null && !in.contains(p -> p.driver != null && p.driver.equals(n.x, n.y)));
            return problems.size * 100 + (distinct(in) ? 0 : 50) + idle * 10 + in.size + (mixes ? 3 : 0) - core.size * 0.1f
                //what the machines make had better end at the core than in a store that fills up
                + flow.nodes.count(n -> n.block instanceof StorageBlock && !stock.contains(n) && (n.holds & goods) != 0) * 0.6f;
        }

        private boolean mixes;

        Reading(IntSeq core, boolean clean){
            this.core = core;
            this.clean = clean;
            //unloaders with nothing in the blueprint to take from stand against a store of yours, and that has everything
            for(Flow.Node n : flow.nodes) if(n.block instanceof Unloader && n.items == 0 && bare(flow, n)) stores.add(plans.find(p -> p.x == n.x && p.y == n.y));
            for(BuildPlan s : stores){
                Flow.Node u = flow.at(s.x, s.y);
                u.items |= every() & Flow.hands(u);
                for(Flow.Node o : flow.near(u)) if(!(o.block instanceof StorageBlock)) flow.hand(u, o, u.items);
                stocked |= u.items;
            }
            for(int i = 0; i < core.size; i++){
                Flow.Node s = flow.at(Point2.x(core.get(i)), Point2.y(core.get(i)));
                stock.add(s);
                flow.hold(s, every());
                for(Flow.Node u : flow.near(s)) if(u.block instanceof Unloader) stocked |= every() & Flow.hands(u);
            }
            flow.run();
            read();
        }

        /** machine and item together as text, for everything that nothing brings */
        private final ObjectMap<String, Flow.Node> open = new OrderedMap<>();
        private final ObjectMap<String, Item> which = new ObjectMap<>();
        private final ObjectSet<String> left = new ObjectSet<>();
        private final Seq<Item> kinds = new Seq<>();
        private final Seq<Entry> entries = new Seq<>();
        private final ObjectMap<Flow.Node, Item> used = new ObjectMap<>();
        private final ObjectMap<Port, Entry> picks = new OrderedMap<>();
        private final ObjectMap<Flow.Node, Port> air = new ObjectMap<>();

        private void read(){
            //what every machine misses, once drills, machines and stores did their part
            for(Flow.Node n : flow.nodes){
                long miss = lacks(n);
                for(Item i : content.items()) if((miss & Flow.bit(i)) != 0){
                    String key = n + ":" + i.name;
                    open.put(key, n);
                    which.put(key, i);
                    kinds.addUnique(i);
                }
            }
            if(open.isEmpty()) return;

            //what the blueprint makes itself may share a belt with what goes in, its sorters were put there for that
            for(Flow.Node n : flow.nodes){
                if(!Flow.carrier(n.block)) continue;
                boolean junction = n.block instanceof Junction || n.block instanceof Sorter || n.block instanceof OverflowGate;
                for(Item i : kinds){
                    ObjectMap<Object, Entry> by = new OrderedMap<>();
                    for(int d = 0; d < 4; d++) for(Point2 e : side(n, d)){
                        //e lies beside the block, a belt there would point at it
                        if(!open(e.x, e.y)) continue;
                        int into = (d + 2) % 4;
                        Flow.Node f = new Flow.Node(mindustry.content.Blocks.conveyor, e.x, e.y, into, null, null, true);
                        if(flow.accepts(f, n, Flow.bit(i)) == 0) continue;
                        Entry x = by.get(junction ? (Object)d : "");
                        if(x == null){
                            x = new Entry();
                            x.node = n;
                            x.item = i;
                            x.walk = flow.walk(f, n, Flow.bit(i));
                            for(Flow.Node m : x.walk.machines) if(open.containsKey(m + ":" + i.name)) x.feeds.add(m + ":" + i.name);
                            by.put(junction ? (Object)d : "", x);
                        }
                        Port.End end = new Port.End(e.x, e.y, into);
                        //straight in is faster than from the side
                        end.cost = n.block instanceof Conveyor && into != n.rot ? 1.5f : 0f;
                        x.ends.add(end);
                    }
                    for(Entry x : by.values()) if(fits(x)) entries.add(x);
                }
            }

            //a driver that is aimed at nothing receives: what it hands on comes through the air
            for(Flow.Node n : flow.nodes) if(n.block instanceof MassDriver && n.link < 0 && !n.outward && n.incoming == null) for(Item i : kinds){
                Entry x = new Entry();
                x.node = n;
                x.item = i;
                x.walk = flow.walk(n, null, Flow.bit(i));
                for(Flow.Node m : x.walk.machines) if(open.containsKey(m + ":" + i.name)) x.feeds.add(m + ":" + i.name);
                if(fits(x)) entries.add(x);
            }

            for(String k : open.keys()) left.add(k);
            belts(!clean);
            //a store that hangs on nothing, straight into its free sides
            for(Flow.Node s : flow.nodes) if(s.block instanceof StorageBlock && !stock.contains(s) && free(s)) for(Item i : kinds){
                Port p = new Port(s.block.name).item(i, 0);
                for(Flow.Node m : flow.held(s, Flow.bit(i)).machines) if(left.remove(m + ":" + i.name)) serve(p, m, i);
                if(p.machines == 0) continue;
                filled = true;
                faces(p, s.block, s.x, s.y, true);
                in.add(p);
            }
            //no belt leads there: straight into the machine, first those that unloaders take it out of for others
            while(true){
                Flow.Node to = null;
                Item what = null;
                Seq<Flow.Node> also = null;
                for(String k : open.keys()) if(left.contains(k)){
                    Flow.Node n = open.get(k);
                    Item i = which.get(k);
                    if(!free(n) || entries.contains(fed(n, i))) continue;
                    Seq<Flow.Node> l = flow.held(n, Flow.bit(i)).machines.select(m -> m != n && left.contains(m + ":" + i.name));
                    if(to != null && l.size <= also.size) continue;
                    to = n;
                    what = i;
                    also = l;
                }
                if(to == null) break;
                final Flow.Node n = to;
                left.remove(n + ":" + what.name);
                Port p = new Port(n.block.name).item(what, 0);
                serve(p, n, what);
                for(Flow.Node m : also) if(left.remove(m + ":" + what.name)) serve(p, m, what);
                faces(p, n.block, n.x, n.y, true);
                in.add(p);
            }
            //then over a belt that something out of your stores runs on as well, if it was drawn like that
            if(clean) belts(true);
            //other places on the same belts that feed the same machines, now that every belt has its item
            more(false);
            //several kinds into one row of gates: each needs a tile of its own, so the gates themselves count as well
            if(!distinct(in)) more(true);

            for(String k : open.keys()) if(left.contains(k)){
                Flow.Node n = open.get(k);
                Seq<Item> l = kinds.select(i -> left.contains(n + ":" + i.name) && entries.contains(fed(n, i)));
                if(l.isEmpty()) l.add(which.get(k));
                for(Item i : l) left.remove(n + ":" + i.name);
                problems.add(entries.contains(fed(n, l.first())) ? mixed(n, l) : "no way into " + n.block.name + "@" + at(n.x, n.y) + " for " + l.first().name);
            }
        }

        /** One line after the other into the belts, each time where it does the most. @param mixed also where something out of your stores runs already */
        private void belts(boolean mixed){
            while(left.size > 0){
                Entry pick = null;
                float top = 0;
                for(Entry x : entries){
                    if(!mixed && x.shares != 0) continue;
                    if(x.walk.belts.contains(b -> Flow.belt(b.block) && used.get(b, x.item) != x.item)) continue;
                    if(x.driver() && air.containsKey(x.node) && air.get(x.node).item != x.item) continue;
                    int n = 0;
                    for(String f : x.feeds) if(left.contains(f)) n++;
                    if(n == 0) continue;
                    //the one furthest up, where the most belt lies ahead; a belt that needs this item and no other goes first
                    //and one where nothing of it runs out at the other end
                    //into a gate from another side means other machines first, or none at all
                    float score = n * 1000f - (x.shares != 0 ? 200f : 0f) - (x.walk.exits.any() ? 600f : 0f) - (turns(x) ? 300f : 0f) + x.walk.belts.size - (x.driver() ? 0f : x.ends.min(e -> e.cost).cost * 0.5f)
                        //the driver was put there for this
                        + (x.driver() ? 100f + meant(x) : 0f);
                    if(score > top){
                        top = score;
                        pick = x;
                    }
                }
                if(pick == null){
                    //nothing else brings it: one driver can take turns with two items, as long as no belt behind it has to
                    pick = entries.find(x -> x.driver() && x.shares == 0 && x.feeds.toSeq().contains(left::contains) && !x.walk.belts.contains(b -> Flow.belt(b.block) && used.get(b, x.item) != x.item));
                    if(pick == null) break;
                    //it holds only so many, and what is used up slower piles up in it until the other finds no room any more
                    float one = air.get(pick.node).rate, two = 0;
                    for(String f : pick.feeds) if(left.contains(f)) two += eats(open.get(f), pick.item) * fast(open.get(f).x, open.get(f).y);
                    String t = "the mass driver at " + at(pick.node.x, pick.node.y) + " has to take " + air.get(pick.node).item.name + " " + Budget.amount(one) + "/s and " + pick.item.name + " " + Budget.amount(two) + "/s";
                    if(Math.max(one, two) > Math.min(one, two) * 1.1f) problems.add(t + ", it fills up with the one that is used slower and stops");
                    else hints.add(t);
                }
                mixes |= pick.shares != 0;
                if(pick.shares != 0) hints.addUnique("its own belts carry " + pick.item.name + " together with " + Flow.names(pick.shares) + ((pick.shares & ~goods) != 0 ? " out of your store" : ""));
                Port p = new Port("in");
                if(pick.driver()){
                    p.driver = new Point2(pick.node.x, pick.node.y);
                    air.put(pick.node, p);
                }
                p.ends.addAll(pick.ends);
                for(String f : pick.feeds) if(left.remove(f)) serve(p, open.get(f), pick.item);
                p.item = pick.item;
                for(Flow.Node b : pick.walk.belts) used.put(b, pick.item);
                picks.put(p, pick);
                if(pick.node.block instanceof StackConveyor s && p.rate > loads(s, Track.best(), 0f)) loaders(p, pick.node, s);
                if(pick.node.block instanceof Conveyor c) p.limit = c.displayedSpeed;
                pieces(flow, p, pick);
                in.add(p);
            }
        }

        /** Unloaders beside a driver that are set to an item say what it was put there for. */
        private float meant(Entry x){
            Seq<Flow.Node> l = flow.near(x.node).select(u -> u.block instanceof Unloader && Flow.unloads(u) != null);
            return l.isEmpty() ? 0f : l.contains(u -> Flow.unloads(u) == x.item) ? 50f : -50f;
        }

        private arc.func.Boolf<Entry> fed(Flow.Node n, Item i){
            return x -> (x.shares == 0 || !clean) && x.feeds.contains(n + ":" + i.name);
        }

        private String mixed(Flow.Node n, Seq<Item> l){
            return n.block.name + "@" + at(n.x, n.y) + " would get " + l.toString("+", i -> i.name) + " over a belt that already carries something else, this blueprint wants a mixed belt";
        }

        /** What runs on the belts of an entry has to go together: the blueprint's own products may, what comes out of your stores only if there is no other way. */
        private boolean fits(Entry x){
            if(x.feeds.isEmpty() || x.walk.jams.any()) return false;
            long more = 0;
            //into a store its own sides are better than a belt that brings the product there
            boolean store = x.walk.machines.contains(m -> m.block instanceof StorageBlock && !stock.contains(m) && free(m));
            for(Flow.Node b : x.walk.belts) if(Flow.belt(b.block)) more |= b.items & ~Flow.bit(x.item) & (store ? -1L : ~goods);
            x.shares = more;
            if((more & ~stocked & ~goods) != 0) return false;
            shared |= (more & ~goods) != 0;
            return true;
        }

        private void serve(Port p, Flow.Node m, Item item){
            p.machines++;
            p.rate += eats(m, item) * fast(m.x, m.y);
            //one kind of fuel is enough
            if(choice(m.block, item)) for(Item i : kinds) if(choice(m.block, i)) left.remove(m + ":" + i.name);
        }

        private void more(boolean gates){
            for(var o : picks) if(!o.value.driver()) for(Entry x : entries) if(x != o.value && !x.driver() && turns(x) == gates && x.item == o.value.item && x.feeds.size == o.value.feeds.size && !x.walk.belts.contains(b -> Flow.belt(b.block) && used.get(b) != x.item)){
                boolean same = true;
                for(String f : o.value.feeds) same &= x.feeds.contains(f);
                if(!same || x.shares != 0 && o.value.shares == 0) continue;
                pieces(flow, o.key, x);
                //the same belt further on carries no more than its start does
                boolean one = o.value.walk.belts.contains(b -> x.walk.belts.contains(b));
                for(Port.End e : x.ends){
                    if(o.key.ends.contains(q -> q.x == e.x && q.y == e.y && q.d == e.d)) continue;
                    Port.End n = new Port.End(e.x, e.y, e.d);
                    n.piece = one && o.value.ends.any() ? o.value.ends.first().piece : e.piece;
                    n.limit = e.limit;
                    n.start = e.start;
                    n.cost = e.cost + (gates ? 4f : 2f);
                    o.key.ends.add(n);
                }
            }
        }
    }

    private static long every(){
        long m = 0;
        for(Item i : content.items()) m |= Flow.bit(i);
        return m;
    }

    /** Whether each of these can get a tile of its own. */
    static boolean distinct(Seq<Port> l){
        IntIntMap owner = new IntIntMap();
        for(int i = 0; i < l.size; i++) if(l.get(i).driver == null && !claim(l, i, owner, new IntSet())) return false;
        return true;
    }

    private static boolean claim(Seq<Port> l, int i, IntIntMap owner, IntSet tried){
        for(Port.End e : l.get(i).ends){
            int k = Point2.pack(e.x, e.y);
            if(!tried.add(k)) continue;
            int o = owner.get(k, -1);
            if(o < 0 || claim(l, o, owner, tried)){
                owner.put(k, i);
                return true;
            }
        }
        return false;
    }

    private static Seq<Point2> side(Flow.Node n, int d){
        Seq<Point2> l = new Seq<>(n.block.size);
        int x0 = Plan.lo(n.block, n.x), x1 = Plan.hi(n.block, n.x), y0 = Plan.lo(n.block, n.y), y1 = Plan.hi(n.block, n.y);
        for(int i = 0; i < n.block.size; i++) l.add(d == 0 ? new Point2(x1 + 1, y0 + i) : d == 1 ? new Point2(x0 + i, y1 + 1) : d == 2 ? new Point2(x0 - 1, y0 + i) : new Point2(x0 + i, y0 - 1));
        return l;
    }

    private void faces(Port p, Block b, int x, int y, boolean in){
        Flow.Node n = new Flow.Node(b, x, y, 0, null, null, true);
        for(int d = 0; d < 4; d++) for(Point2 e : side(n, d)) if(open(e.x, e.y)) p.end(e.x, e.y, in ? (d + 2) % 4 : d);
    }

    // ---- what comes out ----

    /** One machine and one thing it makes. */
    private static class Maker{
        Flow.Node n;
        Item item;
        float rate;
        Walk walk;
        /** the belt that leads out */
        Flow.Node exit;
    }

    private void products(){
        ObjectMap<String, Port> by = new OrderedMap<>();
        Seq<Maker> all = new Seq<>();
        ObjectMap<Port, Seq<Flow.Node>> through = new OrderedMap<>();
        ObjectSet<Port> round = new ObjectSet<>();
        for(Flow.Node n : flow.nodes){
            Seq<ItemStack> makes = new Seq<>();
            float t = Budget.period(n.block);
            if(n.block instanceof GenericCrafter g && g.outputItems != null) makes.addAll(g.outputItems);
            else if(n.block instanceof Separator s){
                float sum = 0;
                for(ItemStack r : s.results) sum += r.amount;
                t *= sum;
                makes.addAll(s.results);
            }
            for(ItemStack s : makes){
                Maker m = new Maker();
                m.n = n;
                m.item = s.item;
                m.rate = t > 0 ? s.amount * 60f / t * fast(n.x, n.y) : 0;
                m.walk = flow.walk(n, null, Flow.bit(s.item));
                //what ends in a store at the core is where it belongs
                if(m.walk.machines.contains(x -> vaults.contains(v -> v.x == x.x && v.y == x.y))) continue;
                //a dead end inside the blueprint is no exit
                m.exit = m.walk.exits.find(x -> x.outward || leave(new Port(""), x).ends.any());
                all.add(m);
            }
        }
        //one that finds nobody but could give to the outside with its bare face means that all of its kind were drawn that way
        ObjectSet<Item> faces = new ObjectSet<>();
        for(Maker m : all) if(m.exit == null && gate(m.walk) == null && lost(m) && free(m.n) && !spare(m)) faces.add(m.item);
        for(Maker m : all){
            Flow.Node n = m.n;
            Walk k = m.walk;
            boolean used = k.machines.contains(o -> (Flow.wants(o) & Flow.bit(m.item)) != 0);
            if(m.exit != null || k.exits.any() && gate(k) == null && !faces.contains(m.item)){
                Flow.Node e = m.exit == null ? k.exits.first() : m.exit;
                Port p = by.get(e + ":" + m.item.name, () -> {
                    Port q = new Port("out").item(m.item, 0);
                    if(!e.outward) return leave(q, e);
                    q.driver = new Point2(e.x, e.y);
                    return q;
                });
                p.rate += m.rate / k.exits.size;
                p.machines++;
                Seq<Flow.Node> starts = through.get(p, Seq::new);
                boolean one = false;
                for(Flow.Node b : k.belts) if(b.block instanceof StackConveyor && !flow.near(b).contains(o -> o.block instanceof StackConveyor && flow.next(o, o.rot) == b)){
                    starts.addUnique(b);
                    one = true;
                }
                if(!one) round.add(p);
            }else if(faces.contains(m.item) && !used && free(n) || k.machines.isEmpty() && k.belts.isEmpty() && !flow.near(n).contains(u -> u.block instanceof Unloader)){
                Port p = new Port(n.block.name).item(m.item, m.rate);
                p.machines = 1;
                faces(p, n.block, n.x, n.y, false);
                if(p.ends.isEmpty()) problems.add("nothing can take " + m.item.name + " out of " + n.block.name + "@" + at(n.x, n.y));
                else out.add(p);
            }else if(gate(k) != null && (k.exits.any() || !used)) gated(by, k, m.item, m.rate);
            else if(lost(m)){
                //one of several that stands idle doesn't stop the others
                boolean spare = spare(m);
                (spare ? notes : problems).addUnique((spare ? "one " + n.block.name + " has nowhere to put its " + m.item.name + ", the others do the work" : m.item.name + " finds no way out of the blueprint"));
            }
        }
        //raw material that runs through to the same end leaves together with the product
        for(Port q : in) if(q.item != null && (q.ends.any() || q.driver != null)){
            Port.End e = q.driver != null ? null : q.ends.first();
            Flow.Node f = e == null ? flow.at(q.driver.x, q.driver.y) : new Flow.Node(mindustry.content.Blocks.conveyor, e.x, e.y, e.d, null, null, true), first = e == null ? null : flow.next(f, e.d);
            if(e != null && (first == null || !Flow.carrier(first.block))) continue;
            for(Flow.Node x : flow.walk(f, first, Flow.bit(q.item)).exits) for(var o : by) if(o.key.startsWith(x + ":") && o.value.item != q.item){
                o.value.also |= Flow.bit(q.item);
                notes.addUnique("left over " + q.item.name + " leaves together with the " + o.value.item.name);
            }
        }
        //what its own drills dig may run through as well
        for(Flow.Node x : flow.nodes) if(Flow.carrier(x.block)) for(var o : by) if(o.key.startsWith(x + ":")){
            long more = x.items & ~Flow.bit(o.value.item) & ~o.value.also;
            if(more == 0) continue;
            o.value.also |= more;
            notes.addUnique("left over " + Flow.names(more) + " leaves together with the " + o.value.item.name);
        }
        //a plastanium line in the blueprint can be what holds the product back
        for(var o : through) if(!round.contains(o.key) && o.value.any()){
            float most = 0;
            long bit = Flow.bit(o.key.item);
            for(Flow.Node b : o.value) most += Math.min(loads((StackConveyor)b.block), loads((StackConveyor)b.block, Math.max(1, flow.near(b).count(n -> flow.accepts(n, b, bit) != 0 && !(n.block instanceof StackConveyor) && (Flow.carrier(n.block) || n.block instanceof GenericCrafter))) * gives, 0f));
            if(most > o.key.rate * 0.97f) continue;
            o.key.limit = most;
            pace = Math.min(pace, most / o.key.rate);
            slow = "its own plastanium line takes only " + Budget.amount(most) + " of " + Budget.amount(o.key.rate) + "/s " + o.key.item.name;
            notes.add(slow);
        }
        for(var o : by) if(o.value.driver == null && o.value.ends.any()){
            Port p = o.value;
            Flow.Node last = flow.nodes.find(n -> o.key.startsWith(n + ":"));
            if(last != null && last.block instanceof StackConveyor s && s.outputRouter){
                unloads(p.ends, last.x, last.y, s);
                if(p.ends.size < 3 && p.rate > loads(s, Track.best(), 0f)) outlets(p, last, s);
            }
        }
        for(Port p : by.values()){
            if(p.ends.isEmpty() && p.driver == null) problems.add("the " + p.item.name + " belt ends against something");
            else out.add(p);
        }
    }

    /** Whether nobody takes what it makes and no belt or unloader brings it anywhere. */
    private boolean lost(Maker m){
        return !m.walk.machines.contains(o -> o.block instanceof StorageBlock || (Flow.wants(o) & Flow.bit(m.item)) != 0) && !flow.near(m.n).contains(u -> u.block instanceof Unloader && (Flow.hands(u) & Flow.bit(m.item)) != 0);
    }

    private boolean spare(Maker m){
        return flow.nodes.contains(o -> o != m.n && o.block == m.n.block && flow.walk(o, null, Flow.bit(m.item)).machines.contains(x -> (Flow.wants(x) & Flow.bit(m.item)) != 0));
    }

    /** The first sorter, gate or junction that leads out where there is room. */
    private @Nullable Object[] gate(Walk k){
        return k.gates.find(g -> {
            Point2 t = side((Flow.Node)g[0], (Integer)g[1]).first();
            return open(t.x, t.y);
        });
    }

    private void gated(ObjectMap<String, Port> by, Walk k, Item i, float rate){
        Object[] g = gate(k);
        Flow.Node n = (Flow.Node)g[0];
        Port p = by.get(n + ":" + i.name, () -> {
            Port q = new Port("out").item(i, 0);
            for(Object[] o : k.gates) if(o[0] == n){
                Point2 t = side(n, (Integer)o[1]).first();
                if(open(t.x, t.y)) q.end(t.x, t.y, (Integer)o[1]);
            }
            return q;
        });
        p.rate += rate;
        p.machines++;
    }

    /** Every free tile the end of a belt gives to. */
    private Port leave(Port p, Flow.Node e){
        if(e.block instanceof Conveyor || e.block instanceof Duct) leave(p, e, e.rot);
        else for(int d = 0; d < 4; d++) leave(p, e, d);
        return p;
    }

    private void leave(Port p, Flow.Node e, int d){
        if(!flow.spills(e, new Flow.Node(mindustry.content.Blocks.conveyor, e.x + Geometry.d4x(d), e.y + Geometry.d4y(d), d, null, null, true))) return;
        for(Point2 t : side(e, d)) if(open(t.x, t.y)) p.end(t.x, t.y, d);
    }

    // ---- liquids ----

    /** per second at full speed; negative numbers mark what only makes it faster */
    static float drinks(Block k, Liquid l){
        float must = 0, may = 0;
        for(Consume c : k.consumers){
            float a = 0;
            if(c instanceof ConsumeLiquid o && o.liquid == l) a = o.amount * 60f;
            else if(c instanceof ConsumeLiquids o){
                for(LiquidStack s : o.liquids) if(s.liquid == l) a += s.amount * 60f;
            }
            if(c.optional || c.booster) may += a;
            else must += a;
        }
        return must > 0 ? must : -may;
    }

    /** A pump in a blueprint stands for a liquid too: the one that most of what hangs on it can use. */
    private void wells(){
        Seq<Liquid> kinds = new Seq<>();
        for(Block b : content.blocks()) if(b.isFloor() && b.asFloor().liquidDrop != null) kinds.addUnique(b.asFloor().liquidDrop);
        for(BuildPlan p : plans) if(p.block instanceof Pump && !(p.block instanceof SolidPump)){
            Liquid best = null;
            int top = 0;
            for(Liquid l : kinds){
                Drip t = new Drip(plans, w, h, false, IntMap.of(Point2.pack(p.x, p.y), Grid.bit(l)));
                int n = t.pipes.count(o -> !Drip.carrier(o.block) && (o.liquids & Grid.bit(l)) != 0 && drinks(o.block, l) != 0);
                if(n > top){
                    top = n;
                    best = l;
                }
            }
            if(best != null) pumps.put(Point2.pack(p.x, p.y), Grid.bit(best));
        }
    }

    /** liquids that have to be in their pipes before any machine runs */
    private final Seq<long[]> before = new Seq<>();

    private void liquids(){
        Drip base = new Drip(plans, w, h, false, pumps);
        ObjectMap<Liquid, Seq<Drip.Pipe>> thirsty = new OrderedMap<>();
        for(Drip.Pipe p : base.pipes) if(!Drip.carrier(p.block)) for(Liquid l : content.liquids()){
            if(drinks(p.block, l) == 0 || (p.liquids & Grid.bit(l)) != 0) continue;
            thirsty.get(l, Seq::new).add(p);
        }
        for(var e : thirsty){
            Liquid l = e.key;
            Seq<Drip.Pipe> left = e.value;
            while(left.any()){
                Seq<Port.End> ends = null, ends2 = null;
                Seq<Drip.Pipe> gets = null, gets2 = null;
                long[] early = null;
                int top = 0, top2 = 0;
                //a junction leads each side somewhere else
                for(Drip.Pipe n : base.pipes) for(int only = n.block instanceof LiquidJunction ? 0 : -1; only < (n.block instanceof LiquidJunction ? 4 : 0); only++){
                    if(!Drip.carrier(n.block)) continue;
                    Seq<Port.End> on = new Seq<>();
                    int from = -1;
                    for(int d = 0; d < 4; d++) if(only < 0 || only == d) for(Point2 t : side(new Flow.Node(n.block, n.x, n.y, 0, null, null, true), d)){
                        int into = (d + 2) % 4;
                        if(!open(t.x, t.y) || base.accepts(t.x, t.y, into, mindustry.content.Blocks.conduit, n, Grid.bit(l)) == 0) continue;
                        Port.End end = new Port.End(t.x, t.y, into);
                        end.cost = n.block instanceof Conduit && into != n.rot ? 0.5f : 0f;
                        on.add(end);
                        from = into;
                    }
                    if(on.isEmpty()) continue;
                    Drip t = new Drip(plans, w, h, false, pumps);
                    if(before.any()) t.first(before);
                    t.inject(t.at(n.x, n.y), from, Grid.bit(l));
                    if(t.pipes.contains(p -> Drip.carrier(p.block) && Long.bitCount(p.liquids) > 1)){
                        //a machine could pour its own product into the pipe it drinks from. That doesn't happen while the pipe is full, so it may have been drawn that way
                        long[] a = {n.x, n.y, from, Grid.bit(l)};
                        t.first(new Seq<>(before).add(a));
                        if(t.pipes.contains(p -> Drip.carrier(p.block) ? Long.bitCount(p.liquids) > 1 : (base.at(p.x, p.y).liquids & ~p.liquids) != 0 || Drip.makes(p) != 0 && base.rid(base.at(p.x, p.y), Drip.makes(p)) && !t.rid(p, Drip.makes(p)))) continue;
                        Seq<Drip.Pipe> fed = left.select(p -> (t.at(p.x, p.y).liquids & Grid.bit(l)) != 0);
                        int score = fed.size * 1000 + t.pipes.count(p -> Drip.carrier(p.block) && (p.liquids & Grid.bit(l)) != 0);
                        if(fed.any() && score > top2){
                            top2 = score;
                            ends2 = on;
                            gets2 = fed;
                            early = a;
                        }
                        continue;
                    }
                    Seq<Drip.Pipe> fed = left.select(p -> (t.at(p.x, p.y).liquids & Grid.bit(l)) != 0);
                    int score = fed.size * 1000 + t.pipes.count(p -> Drip.carrier(p.block) && (p.liquids & Grid.bit(l)) != 0);
                    if(fed.any() && score > top){
                        top = score;
                        ends = on;
                        gets = fed;
                    }
                }
                if(gets2 != null && (gets == null || gets.size < gets2.size)){
                    gets = gets2;
                    ends = ends2;
                    before.add(early);
                    notes.addUnique("fill it with " + l.name + " before it runs, and don't let it run dry: the pipes with " + l.name + " would take what its machines make as well");
                }
                if(gets == null) break;
                Port p = new Port("in").liquid(l, 0);
                p.ends.addAll(ends);
                p.optional = true;
                for(Drip.Pipe m : gets){
                    float r = drinks(m.block, l) * fast(m.x, m.y);
                    if(r > 0) p.optional = false;
                    p.rate += Math.abs(r);
                    p.machines++;
                }
                left.removeAll(gets);
                in.add(p);
            }
            for(Drip.Pipe m : left){
                float r = drinks(m.block, l) * fast(m.x, m.y);
                Port p = new Port(m.block.name).liquid(l, Math.abs(r));
                p.optional = r < 0;
                p.machines = 1;
                faces(p, m.block, m.x, m.y, true);
                if(p.ends.any()) in.add(p);
                else if(r > 0) problems.add("no way into " + m.block.name + "@" + at(m.x, m.y) + " for " + l.name);
            }
        }
    }

    /** Whether it has to stand against the core or a store of it. */
    boolean standing(){
        return vaults.any() || stores.any();
    }

    /** What may go straight into the core from here: what it makes and what came out of the core, but never sand. */
    long deliver(){
        long m = goods;
        for(var e : stock) m |= Flow.bit(e.key);
        return m & ~Flow.bit(mindustry.content.Items.sand);
    }

    static long makes(Block b){
        long m = 0;
        if(b instanceof GenericCrafter g && g.outputItems != null) m |= bits(g.outputItems);
        else if(b instanceof Separator s) m |= bits(s.results);
        return m;
    }

    /** Whether what comes out here can be handed to the core without a belt, when the core is right there. */
    boolean straight(Port q){
        return standing() && q.item != null && (Flow.bit(q.item) & deliver()) != 0;
    }

    /** What would get into the core together with it and has no business there. */
    long dirt(Port q){
        return q.also & ~deliver();
    }

    /** Whether a piece may hand what runs through it to the core: products, or what a way out of the blueprint gives anyway. */
    boolean hands(Flow.Node n){
        if(!standing()) return false;
        Flow.Node now = flow.at(n.x, n.y);
        return now != null && (now.items & ~deliver()) == 0 || out.contains(q -> straight(q) && q.ends.contains(e -> flow.at(e.x - Geometry.d4x(e.d), e.y - Geometry.d4y(e.d)) == now));
    }

    int loose(){
        return loose;
    }

    Trace trace(){
        return flow;
    }

    int w(){
        return w;
    }

    int h(){
        return h;
    }

    /** Liquids the blueprint makes and doesn't use itself. */
    private void pours(){
        Drip base = new Drip(plans, w, h, false);
        if(before.any()) base.first(before);
        long used = 0, made = 0;
        for(Drip.Pipe p : base.pipes) if(!Drip.carrier(p.block)){
            for(Liquid l : content.liquids()) if(drinks(p.block, l) != 0) used |= Grid.bit(l);
            if(p.block instanceof GenericCrafter || p.block instanceof Fracker) made |= Drip.makes(p);
        }
        for(Liquid l : content.liquids()) if((made & ~used & Grid.bit(l)) != 0){
            //which machine gets rid of it at which open end
            Seq<Drip.Pipe> left = base.pipes.select(m -> (Drip.makes(m) & Grid.bit(l)) != 0), shut = new Seq<>();
            ObjectMap<Drip.Pipe, Seq<Drip.Pipe>> by = new OrderedMap<>();
            for(Drip.Pipe m : left.copy()){
                Seq<Drip.Pipe> to = base.reached(m, Grid.bit(l)).select(c -> ends(new Port(""), c).ends.any());
                if(to.isEmpty()){
                    left.remove(m);
                    shut.add(m);
                }else for(Drip.Pipe c : to) by.get(c, Seq::new).add(m);
            }
            int found = out.size;
            while(left.any()){
                Seq<Drip.Pipe> most = null;
                for(var e : by){
                    Seq<Drip.Pipe> n = e.value.select(left::contains);
                    if(most == null || n.size > most.size) most = n;
                }
                final Seq<Drip.Pipe> from = most;
                Port p = new Port("out").liquid(l, 0);
                for(Drip.Pipe m : from){
                    p.machines++;
                    p.rate += pours(m, l) * fast(m.x, m.y);
                }
                for(var e : by) if(from.size == e.value.count(left::contains) && !from.contains(m -> !e.value.contains(m))) ends(p, e.key);
                left.removeAll(from);
                out.add(p);
            }
            //those that only have their own open side: a pipe that runs along there takes it
            boolean some = out.size > found;
            int none = 0;
            for(Drip.Pipe m : shut){
                Port p = new Port(m.block.name).liquid(l, pours(m, l) * fast(m.x, m.y));
                p.machines = 1;
                p.optional = some;
                faces(p, m.block, m.x, m.y, false);
                if(p.ends.any()) out.add(p);
                else none++;
            }
            if(out.size == found) problems.add(l.name + " finds no way out of the blueprint");
            else if(none > 0) notes.add(none + " of its machines have no way out for their " + l.name);
        }
    }

    private static float pours(Drip.Pipe m, Liquid l){
        float r = 0;
        if(m.block instanceof GenericCrafter g && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) if(s.liquid == l) r += s.amount * 60f;
        if(m.block instanceof Fracker f) r += f.pumpAmount * 60f;
        return r;
    }

    /** The free tiles that a pipe or tank gives to. */
    private Port ends(Port p, Drip.Pipe c){
        Flow.Node n = new Flow.Node(c.block, c.x, c.y, c.rot, null, null, true);
        for(int d = 0; d < 4; d++){
            if(c.block instanceof Conduit && d != c.rot || c.block instanceof ItemBridge && (c.link >= 0 || (c.back & 1 << d) != 0) || c.block instanceof LiquidJunction) continue;
            for(Point2 t : side(n, d)) if(open(t.x, t.y)) p.end(t.x, t.y, d);
        }
        return p;
    }

    private String at(int x, int y){
        return (x - margin) + "," + (y - margin);
    }

    /** The plans with the lower left corner of the blueprint at a place on the map. */
    Seq<BuildPlan> at(int x, int y, boolean copy){
        Seq<BuildPlan> l = new Seq<>(plans.size);
        for(BuildPlan p : plans){
            BuildPlan c = p.copy();
            c.x += x - margin;
            c.y += y - margin;
            //where it was aimed in the place it was saved means nothing here, and might even hit a driver of somebody
            if(c.block instanceof MassDriver && flow.at(p.x, p.y).link < 0) c.config = null;
            l.add(c);
        }
        return l;
    }

    Port move(Port p, int x, int y){
        return p.moved(x - margin, y - margin);
    }

    String text(){
        StringBuilder s = new StringBuilder(name + " " + width + "x" + height + (rotation > 0 ? " turned " + rotation * 90 + "°" : "") + "\n");
        for(Port p : in) s.append("  in  ").append(p).append(p.optional ? " (optional)" : "").append(p.machines > 0 ? " for " + p.machines + " machines" : "").append('\n');
        for(Port p : out) s.append("  out ").append(p).append(" from ").append(p.machines).append(" machines\n");
        ObjectIntMap<String> d = new ObjectIntMap<>();
        for(var e : digs) d.increment(Flow.names(e.value));
        if(d.size > 0) s.append("  drills on ").append(Ctl.counts(d)).append('\n');
        if(vaults.any()){
            ObjectFloatMap<Item> m = stock;
            Seq<String> l = new Seq<>();
            for(Item i : content.items()) if(m.get(i, 0f) > 0) l.add(i.name + " " + Budget.amount(m.get(i, 0f)) + "/s");
            s.append("  stands at the core, which ").append(vaults.toString(", ", p -> p.block.name + "@" + at(p.x, p.y))).append(vaults.size > 1 ? " touch" : " touches").append(l.any() ? "; takes from its stock " + l.toString(", ") : "").append('\n');
        }
        if(stores.any()) s.append("  stands against a store with ").append(stores.toString(", ", p -> p.config instanceof Item i ? i.name : "any item")).append('\n');
        if(uses > 0 || makes > 0) s.append("  power uses ").append((int)uses).append("/s makes ").append((int)makes).append("/s\n");
        for(String n : notes) s.append("  · ").append(n).append('\n');
        for(String n : problems) s.append("  ⚠ ").append(n).append('\n');
        return s.toString();
    }
}
