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
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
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
    final Seq<String> notes = new Seq<>(), problems = new Seq<>();
    float uses, makes;

    private final int w, h;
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

        Walk walk(Node from, Node first, long bit){
            Walk r = new Walk();
            got = new Seq<>();
            if(first != null) got.add(new Object[]{first, from});
            else for(Node o : near(from)) hand(from, o, bit);
            ObjectSet<String> seen = new ObjectSet<>();
            while(got.any()){
                Object[] j = got.pop();
                Node n = (Node)j[0], a = (Node)j[1];
                boolean through = n.block instanceof Junction || n.block instanceof Sorter || n.block instanceof OverflowGate;
                if(!seen.add(n + (through ? "/" + a : ""))) continue;
                if(!carrier(n.block)){
                    r.machines.addUnique(n);
                    if(n.block.unloadable) for(Node u : near(n)) if(u.block instanceof Unloader && (unloads(u) == null || bit(unloads(u)) == bit))
                        for(Node o : near(u)) if(o != n && !(o.block instanceof StorageBlock)) hand(u, o, bit);
                    continue;
                }
                r.belts.addUnique(n);
                int before = got.size;
                pass(n, a, bit);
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
        ores();
        items();
        products();
        wells();
        liquids();
        pours();
        for(Flow.Node n : flow.nodes) if(n.block instanceof MassDriver && n.link < 0) notes.add("the mass driver at " + at(n.x, n.y) + " receives, a driver of yours has to aim at it");
        Budget b = new Budget(plans, false);
        uses = b.used;
        makes = b.made;
    }

    static Print of(Schematic s, int rotation){
        return new Print(s.name(), rotation == 0 ? s : Schematics.rotate(s, rotation), rotation);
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
        if(n.block instanceof mindustry.world.blocks.defense.turrets.Turret || n.block instanceof mindustry.world.blocks.units.UnitBlock || n.block instanceof mindustry.world.blocks.storage.StorageBlock) return 0;
        long got = Flow.gets(n), miss = 0;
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

    /** Whether an unloader has nothing in the blueprint it could take from, so that it was made to touch a store of yours. */
    private boolean bare(Flow.Node u){
        Item only = Flow.unloads(u);
        return !flow.near(u).contains(o -> o.block instanceof StorageBlock || !Flow.carrier(o.block) && o.block.unloadable && o.block.hasItems
            && (only == null || (Flow.filter(o.block) & Flow.bit(only)) != 0 || o.block instanceof GenericCrafter g && g.outputItems != null && Structs.contains(g.outputItems, s -> s.item == only)));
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
    }

    private void items(){
        flow = new Trace(plans, w, h, assumed);
        //what every machine misses, once drills and machines of the blueprint did their part
        ObjectMap<String, Flow.Node> open = new OrderedMap<>();
        ObjectMap<String, Item> which = new ObjectMap<>();
        Seq<Item> kinds = new Seq<>();
        for(Flow.Node n : flow.nodes){
            if(n.block instanceof Unloader && n.items == 0 && bare(n)){
                stores.add(plans.find(p -> p.x == n.x && p.y == n.y));
                continue;
            }
            long miss = lacks(n);
            for(Item i : content.items()) if((miss & Flow.bit(i)) != 0){
                String key = n + ":" + i.name;
                open.put(key, n);
                which.put(key, i);
                kinds.addUnique(i);
            }
        }
        if(stores.any()) for(BuildPlan s : stores){
            //what the store will hand out counts as there
            Flow.Node u = flow.at(s.x, s.y);
            for(Item i : content.items()) if((s.config == null || s.config == i)) for(Flow.Node o : flow.near(u)) if(flow.accepts(u, o, Flow.bit(i)) != 0){
                Walk k = flow.walk(u, o, Flow.bit(i));
                for(Flow.Node m : k.machines) open.remove(m + ":" + i.name);
            }
        }
        if(open.isEmpty()) return;

        //what the blueprint makes itself may share a belt with what goes in, its sorters were put there for that
        final long made = made();
        Seq<Entry> entries = new Seq<>();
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
                for(Entry x : by.values()) if(!x.feeds.isEmpty() && x.walk.jams.isEmpty() && !x.walk.belts.contains(b -> Flow.belt(b.block) && (b.items & ~Flow.bit(i) & ~made) != 0)) entries.add(x);
            }
        }

        ObjectSet<String> left = new ObjectSet<>();
        for(String k : open.keys()) left.add(k);
        ObjectMap<Flow.Node, Item> used = new ObjectMap<>();
        ObjectMap<Port, Entry> picks = new OrderedMap<>();
        while(left.size > 0){
            Entry pick = null;
            float top = 0;
            for(Entry x : entries){
                if(x.walk.belts.contains(b -> Flow.belt(b.block) && used.get(b, x.item) != x.item)) continue;
                int n = 0;
                for(String f : x.feeds) if(left.contains(f)) n++;
                if(n == 0) continue;
                //the one furthest up, where the most belt lies ahead; a belt that needs this item and no other goes first
                //and one where nothing of it runs out at the other end
                //into a gate from another side means other machines first, or none at all
                float score = n * 1000f - (x.walk.exits.any() ? 600f : 0f) - (turns(x) ? 300f : 0f) - (starves(x.ends.first(), x.item) ? 100f : 0f) + x.walk.belts.size - x.ends.min(e -> e.cost).cost * 0.5f;
                if(score > top){
                    top = score;
                    pick = x;
                }
            }
            if(pick == null) break;
            Port p = new Port("in");
            p.ends.addAll(pick.ends);
            for(String f : pick.feeds) if(left.remove(f)){
                Flow.Node m = open.get(f);
                p.machines++;
                p.rate += eats(m.block, pick.item);
                //one kind of fuel is enough
                if(choice(m.block, pick.item)) for(Item i : kinds) if(choice(m.block, i)) left.remove(m + ":" + i.name);
            }
            p.item = pick.item;
            for(Flow.Node b : pick.walk.belts) used.put(b, pick.item);
            picks.put(p, pick);
            if(pick.node.block instanceof Conveyor c) p.limit = c.displayedSpeed;
            in.add(p);
        }
        //other places on the same belts that feed the same machines, now that every belt has its item
        for(var o : picks) for(Entry x : entries) if(x != o.value && !turns(x) && x.item == o.value.item && x.feeds.size == o.value.feeds.size && !x.walk.belts.contains(b -> Flow.belt(b.block) && used.get(b) != x.item)){
            boolean same = true;
            for(String f : o.value.feeds) same &= x.feeds.contains(f);
            if(same) for(Port.End e : x.ends){
                e.cost += 2f;
                o.key.ends.add(e);
            }
        }
        //no belt leads there: straight into the machine
        ObjectMap<Flow.Node, Seq<Item>> bare = new OrderedMap<>();
        for(String k : open.keys()) if(left.contains(k)) bare.get(open.get(k), Seq::new).add(which.get(k));
        for(var e : bare){
            boolean any = e.key.block instanceof ConsumeGenerator || e.value.size > 1 && eats(e.key.block, e.value.first()) > 0 && e.key.block.consumers.length > 0 && new Seq<>(e.key.block.consumers).contains(c -> c instanceof ConsumeItemFilter);
            boolean fed = entries.contains(x -> x.feeds.contains(e.key + ":" + e.value.first().name));
            if(fed){
                problems.add(e.key.block.name + "@" + at(e.key.x, e.key.y) + " would get " + e.value.toString("+", i -> i.name) + " over a belt that already carries something else, this blueprint wants a mixed belt");
                continue;
            }
            for(Item i : any ? Seq.with(e.value.first()) : e.value){
                Port p = new Port(e.key.block.name).item(i, eats(e.key.block, i));
                p.machines = 1;
                faces(p, e.key.block, e.key.x, e.key.y, true);
                if(p.ends.isEmpty()) problems.add("no way into " + e.key.block.name + "@" + at(e.key.x, e.key.y) + " for " + i.name);
                else in.add(p);
            }
        }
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

    /**
     * A gate hands to its front first, or to its sides first when it is an underflow gate. Coming in from the wrong side
     * the belt behind it gets everything and the machine beside it nothing, as long as that belt keeps moving.
     */
    private boolean starves(Port.End e, Item i){
        Flow.Node n = flow.at(e.x + Geometry.d4x(e.d), e.y + Geometry.d4y(e.d));
        if(n == null || !(n.block instanceof OverflowGate g)) return false;
        boolean belt = false, machine = false;
        for(int s = 1; s <= 3; s += 2){
            Flow.Node o = flow.next(n, (e.d + s) % 4);
            if(o == null || flow.accepts(n, o, Flow.bit(i)) == 0) continue;
            if(Flow.carrier(o.block)) belt = true;
            else machine = true;
        }
        Flow.Node front = flow.next(n, e.d);
        if(front == null || flow.accepts(n, front, Flow.bit(i)) == 0) return false;
        return Flow.carrier(front.block) ? machine && !g.invert : belt && g.invert;
    }

    // ---- what comes out ----

    private void products(){
        ObjectMap<String, Port> by = new OrderedMap<>();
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
                float rate = t > 0 ? s.amount * 60f / t : 0;
                Walk k = flow.walk(n, null, Flow.bit(s.item));
                if(k.exits.any()){
                    //a dead end inside the blueprint is no exit
                    Flow.Node e = k.exits.find(x -> {
                        Port q = new Port("");
                        if(x.block instanceof Conveyor || x.block instanceof Duct) leave(q, x, x.rot);
                        else for(int d = 0; d < 4; d++) leave(q, x, d);
                        return q.ends.any();
                    });
                    if(e == null && gate(k) != null){
                        gated(by, k, s.item, rate);
                        continue;
                    }
                    if(e == null) e = k.exits.first();
                    final Flow.Node last = e;
                    Port p = by.get(e + ":" + s.item.name, () -> {
                        Port q = new Port("out").item(s.item, 0);
                        if(last.block instanceof Conveyor || last.block instanceof Duct) leave(q, last, last.rot);
                        else for(int d = 0; d < 4; d++) leave(q, last, d);
                        return q;
                    });
                    p.rate += rate / k.exits.size;
                    p.machines++;
                }else if(k.machines.isEmpty() && k.belts.isEmpty() && !flow.near(n).contains(u -> u.block instanceof Unloader)){
                    Port p = new Port(n.block.name).item(s.item, rate);
                    p.machines = 1;
                    faces(p, n.block, n.x, n.y, false);
                    if(p.ends.isEmpty()) problems.add("nothing can take " + s.item.name + " out of " + n.block.name + "@" + at(n.x, n.y));
                    else out.add(p);
                }else if(gate(k) != null && !k.machines.contains(m -> (Flow.wants(m) & Flow.bit(s.item)) != 0)) gated(by, k, s.item, rate);
                else if(!k.machines.contains(m -> m.block instanceof StorageBlock || (Flow.wants(m) & Flow.bit(s.item)) != 0) && !flow.near(n).contains(u -> u.block instanceof Unloader)){
                    //one of several that stands idle doesn't stop the others
                    boolean spare = flow.nodes.contains(o -> o != n && o.block == n.block && flow.walk(o, null, Flow.bit(s.item)).machines.contains(m -> (Flow.wants(m) & Flow.bit(s.item)) != 0));
                    (spare ? notes : problems).addUnique((spare ? "one " + n.block.name + " has nowhere to put its " + s.item.name + ", the others do the work" : s.item.name + " finds no way out of the blueprint"));
                }
            }
        }
        //raw material that runs through to the same end leaves together with the product
        for(Port q : in) if(q.item != null && q.ends.any()){
            Port.End e = q.ends.first();
            Flow.Node f = new Flow.Node(mindustry.content.Blocks.conveyor, e.x, e.y, e.d, null, null, true), first = flow.next(f, e.d);
            if(first == null || !Flow.carrier(first.block)) continue;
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
        for(Port p : by.values()){
            if(p.ends.isEmpty()) problems.add("the " + p.item.name + " belt ends against something");
            else out.add(p);
        }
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
                Seq<Port.End> ends = null;
                Seq<Drip.Pipe> gets = null;
                int top = 0;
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
                    t.inject(t.at(n.x, n.y), from, Grid.bit(l));
                    if(t.pipes.contains(p -> Drip.carrier(p.block) && Long.bitCount(p.liquids) > 1)) continue;
                    Seq<Drip.Pipe> fed = left.select(p -> (t.at(p.x, p.y).liquids & Grid.bit(l)) != 0);
                    int score = fed.size * 1000 + t.pipes.count(p -> Drip.carrier(p.block) && (p.liquids & Grid.bit(l)) != 0);
                    if(fed.any() && score > top){
                        top = score;
                        ends = on;
                        gets = fed;
                    }
                }
                if(gets == null) break;
                Port p = new Port("in").liquid(l, 0);
                p.ends.addAll(ends);
                p.optional = true;
                for(Drip.Pipe m : gets){
                    float r = drinks(m.block, l);
                    if(r > 0) p.optional = false;
                    p.rate += Math.abs(r);
                    p.machines++;
                }
                left.removeAll(gets);
                in.add(p);
            }
            for(Drip.Pipe m : left){
                float r = drinks(m.block, l);
                Port p = new Port(m.block.name).liquid(l, Math.abs(r));
                p.optional = r < 0;
                p.machines = 1;
                faces(p, m.block, m.x, m.y, true);
                if(p.ends.any()) in.add(p);
                else if(r > 0) problems.add("no way into " + m.block.name + "@" + at(m.x, m.y) + " for " + l.name);
            }
        }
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
        long used = 0, made = 0;
        for(Drip.Pipe p : base.pipes) if(!Drip.carrier(p.block)){
            for(Liquid l : content.liquids()) if(drinks(p.block, l) != 0) used |= Grid.bit(l);
            if(p.block instanceof GenericCrafter || p.block instanceof Fracker) made |= Drip.makes(p);
        }
        for(Liquid l : content.liquids()) if((made & ~used & Grid.bit(l)) != 0){
            Port p = new Port("out").liquid(l, 0);
            for(Drip.Pipe m : base.pipes) if((Drip.makes(m) & Grid.bit(l)) != 0){
                p.machines++;
                if(m.block instanceof GenericCrafter g) for(LiquidStack s : g.outputLiquids) if(s.liquid == l) p.rate += s.amount * 60f;
                if(m.block instanceof Fracker f) p.rate += f.pumpAmount * 60f;
            }
            for(Drip.Pipe c : base.pipes) if(Drip.carrier(c.block) && (c.liquids & Grid.bit(l)) != 0){
                Flow.Node n = new Flow.Node(c.block, c.x, c.y, c.rot, null, null, true);
                for(int d = 0; d < 4; d++){
                    if(c.block instanceof Conduit && d != c.rot || c.block instanceof ItemBridge && (c.link >= 0 || (c.back & 1 << d) != 0) || c.block instanceof LiquidJunction) continue;
                    for(Point2 t : side(n, d)) if(open(t.x, t.y)) p.end(t.x, t.y, d);
                }
            }
            if(p.ends.isEmpty()) for(Drip.Pipe m : base.pipes) if((Drip.makes(m) & Grid.bit(l)) != 0 && !base.pipes.contains(c -> Drip.carrier(c.block) && (c.liquids & Grid.bit(l)) != 0)) faces(p, m.block, m.x, m.y, false);
            if(p.ends.any()) out.add(p);
            else problems.add(l.name + " finds no way out of the blueprint");
        }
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
        if(stores.any()) s.append("  stands against a store with ").append(stores.toString(", ", p -> p.config instanceof Item i ? i.name : "any item")).append('\n');
        if(uses > 0 || makes > 0) s.append("  power uses ").append((int)uses).append("/s makes ").append((int)makes).append("/s\n");
        for(String n : notes) s.append("  · ").append(n).append('\n');
        for(String n : problems) s.append("  ⚠ ").append(n).append('\n');
        return s.toString();
    }
}
