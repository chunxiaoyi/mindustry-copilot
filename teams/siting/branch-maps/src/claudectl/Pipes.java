package claudectl;

import arc.func.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * One tree of pipes from a source to many machines. A pipe only gives to what lies ahead of it, so wherever the tree
 * branches or passes a machine a liquid router takes the place of the pipe.
 */
public class Pipes{
    /** Per second, measured in the running game over 5, 20 and 60 tiles: length makes no difference. */
    static final float conduitFlow = 1200f, pulseFlow = 2400f, platedFlow = 3000f, bridgeFlow = 6000f;
    /** Every router in the chain takes something off: 5 routers leave 60 %, 10 leave 41 %. */
    static final float perRouter = 0.14f;

    /** Pumps bring a little more than what is wanted, or the last machine in the row stands half dry. */
    static final float margin = 1.08f;

    /** How far a pipe may go to open water before extractors on the spot are the better deal. */
    static int reach = 45;

    static class Result{
        /** in building order: the far ends first, whatever brings the liquid last */
        Seq<BuildPlan> plans = new Seq<>();
        final Seq<Wire.Line> lines = new Seq<>();
        /** per second */
        float supply, need;
        /** power per second that the pumps in here use */
        float power;
        String source = "";
        final Seq<String> notes = new Seq<>(), problems = new Seq<>();
        /** how many of the wants get something */
        int fed, wants;

        @Override
        public String toString(){
            return fed + "/" + wants + " fed from " + source + ", " + Budget.amount(supply) + "/s for " + Budget.amount(need) + "/s, " + plans.size + " pieces" + (power > 0 ? ", " + (int)power + " power/s" : "")
                + (notes.any() ? "; " + notes.toString("; ") : "") + (problems.any() ? "; ⚠ " + problems.toString("; ⚠ ") : "");
        }
    }

    /** Where the tree may begin, with what it gives. */
    private static class Source{
        final Port port;
        String name;
        /** per second, negative when nobody can tell */
        float supply = -1f, power;
        float limit = 400f;
        /** the end that was taken */
        @Nullable Port.End first;
        /** what every end gives, when they differ */
        final ObjectFloatMap<Port.End> gives = new ObjectFloatMap<>();

        Source(String name){
            this.name = name;
            port = new Port(name);
        }

        Source without(Port.End e){
            Source s = new Source(name);
            s.limit = limit;
            for(Port.End o : port.ends) if(Math.abs(o.x - e.x) + Math.abs(o.y - e.y) > 10){
                s.port.ends.add(o);
                if(gives.containsKey(o)) s.gives.put(o, gives.get(o, 0f));
            }
            return s;
        }
    }

    private final Liquid liquid;
    private final long bit;
    private final Block pipe;
    private Grid g;
    private final Seq<Port> wants;
    private final float need;
    /** pieces of this tree by tile */
    private final IntMap<BuildPlan> tree = new IntMap<>();
    private Seq<Port> open;
    private final Seq<Seq<BuildPlan>> laid = new Seq<>();
    private final Seq<Wire.Line> lines = new Seq<>();
    private @Nullable String stuck;

    /** @param need what all of them want together at full speed */
    private Pipes(Grid g, Liquid l, Seq<Port> wants, float need){
        this.g = g;
        this.wants = wants;
        this.need = need;
        liquid = l;
        bit = Grid.bit(l);
        //the plain pipe carries twenty times what a big pump gives, the better one is only for floods
        Block plain = Blocks.conduit;
        branch = wants.contains(p -> !p.optional) ? 150f : 60f;
        pipe = need < 500f && Plan.available(plain) == null ? plain : Wire.pick(true, need);
    }

    static float flow(Block pipe, int routers){
        return (pipe == Blocks.pulseConduit ? pulseFlow : pipe == Blocks.platedConduit ? platedFlow : conduitFlow) / (1f + perRouter * routers);
    }

    // ---- entry points ----

    /** Water for drills or machines that stand or are planned. Those that already have some are left out. */
    static Result water(Grid g, Seq<BuildPlan> thirsty, @Nullable int[] from){
        Seq<Port> l = new Seq<>();
        int had = 0;
        for(BuildPlan p : thirsty){
            float r = Math.abs(Print.drinks(p.block, Liquids.water));
            if(r == 0) continue;
            Drip.Pipe on = g.drip().at(p.x, p.y);
            if(on != null && (on.liquids & Grid.bit(Liquids.water)) != 0){
                had++;
                continue;
            }
            Port q = new Port(p.block.name + "@" + p.x + "," + p.y).liquid(Liquids.water, r);
            q.machines = 1;
            q.optional = Print.drinks(p.block, Liquids.water) < 0;
            q.around(g, Plan.lo(p.block, p.x), Plan.lo(p.block, p.y), Plan.hi(p.block, p.x), Plan.hi(p.block, p.y), true, true);
            l.add(q);
        }
        Result r = feed(g, Liquids.water, l, from);
        if(had > 0) r.notes.add(had + " have water already");
        return r;
    }

    /**
     * Commits its plans to g.
     * @param wants ports with this liquid, at their place on the map
     * @param from null to find a source, else a building or tile
     */
    static Result feed(Grid g, Liquid l, Seq<Port> wants, @Nullable int[] from){
        Result r = new Result();
        r.wants = wants.size;
        Seq<Port> can = new Seq<>();
        for(Port p : wants){
            Port q = new Port(p.name).liquid(l, p.rate);
            q.optional = p.optional;
            q.machines = p.machines;
            for(Port.End e : p.ends) if(g.free(e.x, e.y, true)) q.ends.add(e);
            if(q.ends.isEmpty()) r.problems.add("no free tile beside " + p.name + " for a pipe");
            else{
                can.add(q);
                r.need += p.rate;
            }
        }
        if(can.isEmpty()){
            r.source = "nothing";
            return r;
        }
        if(Plan.available(Blocks.conduit) != null){
            r.problems.add(Plan.available(Blocks.conduit));
            return r;
        }

        Pipes plan = new Pipes(g, l, can, r.need);
        Seq<Prov<Source>> ways = new Seq<>();
        if(from != null) ways.add(() -> plan.named(g, from));
        else{
            ways.add(() -> plan.existing(g));
            ways.add(() -> plan.natural(g, reach, null));
            if(l == Liquids.water) ways.add(() -> plan.extractors(g, 6));
            ways.add(() -> plan.natural(g, 160, null));
            if(l == Liquids.water) ways.add(() -> plan.extractors(g, 24));
        }
        Pipes best = null;
        Source used = null;
        int same = -1;
        Seq<String> why = new Seq<>();
        for(Prov<Source> way : ways){
            Source s;
            try{
                s = way.get();
            }catch(CmdError e){
                why.addUnique(e.getMessage());
                continue;
            }
            if(s == null) continue;
            Pipes t = null;
            Source got = null;
            for(int i = 0; i < 3 && s.port.ends.any(); i++){
                Pipes o = new Pipes(new Grid(g), l, can, r.need);
                Source x = o.grow(s);
                if(x != null && (t == null || o.open.size < t.open.size)){
                    t = o;
                    got = x;
                }else if(x == null && o.stuck != null) why.addUnique(o.stuck);
                //pumps in a corner that leads nowhere: another shore may do better
                if(x == null || x.first == null || s.gives.size == 0 || t.fine()) break;
                Port.End used1 = x.first;
                s = s.without(used1);
            }
            if(t == null) continue;
            if(best == null || t.open.size < best.open.size){
                best = t;
                used = got;
            }
            //what two sources can't reach, a third won't either
            if(best.fine() || t.open.size == same) break;
            same = t.open.size;
        }
        if(best == null){
            r.source = "nothing";
            if(why.any()) r.problems.addAll(why);
            else if(l == Liquids.oil) r.problems.add("there is no oil: no pipe of yours has some to spare and no tar lies within reach. Ways to get it: spore presses (18/s each, spore pods), oil extractors (15/s each, sand, water and 180 power/s) or a pump on tar; then name its place");
            else r.problems.add("there is no " + l.name + " within reach, name the place of a pump, tank or pipe that has some");
            return r;
        }
        best.finish(g, used, r);
        return r;
    }

    /** Good enough to stop looking: nothing stands still for it, and most of what only gets faster is reached. */
    private boolean fine(){
        return open.isEmpty() || open.size * 2 <= wants.size && !open.contains(p -> !p.optional);
    }

    private void finish(Grid real, Source s, Result r){
        //the last branch first and the source last, so that nothing runs before the way is complete
        for(int i = laid.size - 1; i >= 0; i--) r.plans.addAll(laid.get(i));
        for(BuildPlan p : r.plans) real.poured.put(Point2.pack(p.x, p.y), bit);
        real.add(r.plans);
        r.lines.addAll(lines);
        //some stand right beside a pump or router and get theirs anyway
        open.removeAll(p -> p.ends.contains(e -> {
            Drip.Pipe m = real.drip().at(e.x + Geometry.d4x(e.d), e.y + Geometry.d4y(e.d));
            return m != null && (m.liquids & bit) != 0;
        }));
        r.source = s.name;
        r.supply = s.supply < 0 ? 0 : s.supply;
        r.power = s.power;
        r.fed = wants.size - open.size;
        int routers = r.plans.count(p -> p.block == Blocks.liquidRouter);
        float most = flow(pipe, routers);
        if(s.supply < 0) r.notes.add("can't tell how much " + s.name + " has to spare");
        else if(s.supply < r.need * 0.98f) r.problems.add(s.name + " gives " + Budget.amount(s.supply) + "/s, all of them together want " + Budget.amount(r.need) + "/s");
        if(most < r.need) r.problems.add("one " + pipe.name + " with " + routers + " routers carries " + (int)most + "/s, less than wanted");
        if(s.power > 0) r.notes.add("its pumps use " + (int)s.power + " power/s");
        for(Port p : open) r.problems.add("no clean way for a pipe to " + p.name + " @ " + p.ends.first());
    }

    // ---- the tree ----

    private static int key(int x, int y){
        return Point2.pack(x, y);
    }

    private void commit(Seq<BuildPlan> l){
        for(BuildPlan p : l){
            g.poured.put(key(p.x, p.y), bit);
            if(Drip.carrier(p.block)) tree.put(key(p.x, p.y), p);
        }
        g.add(l);
        laid.add(l);
    }

    /** @return the source with what it really gives, or null when not a single want could be reached */
    private @Nullable Source grow(Source s){
        open = wants.copy();
        Port root = s.port;
        boolean first = true;
        while(open.any()){
            sweep();
            if(open.isEmpty()) break;
            Port start = first ? root : branches(root);
            Wire.Line l;
            try{
                l = first ? begin(s, start) : nearest(start, branch);
            }catch(CmdError e){
                if(first){
                    stuck = e.getMessage();
                    return null;
                }
                //this one can't be reached any more, but others may
                Port lost = unreachable(start);
                if(lost == null) break;
                continue;
            }
            if(first){
                Port.End e = l.from;
                s.first = e;
                if(s.gives.containsKey(e)) s.supply = s.gives.get(e, 0f);
                for(BuildPlan p : e.with) if(p.block.consPower != null) s.power += p.block.consPower.usage * 60f;
                //what stands at the source is laid already, begin() has done that
                root = new Port(s.name).liquid(liquid, 0);
                for(Port.End o : s.port.ends) if(o.with.isEmpty() && o != e && s.gives.size == 0) root.ends.add(o);
                //a pump that stands alone gives to all its sides
                if(e.with.size == 1 && e.with.first().block instanceof Pump){
                    BuildPlan p = e.with.first();
                    root.around(g, Plan.lo(p.block, p.x), Plan.lo(p.block, p.y), Plan.hi(p.block, p.x), Plan.hi(p.block, p.y), false, true);
                }
            }
            l.plans.removeAll(p -> l.from.with.contains(p, true));
            //the pipe it branches off becomes a router
            for(BuildPlan w : l.from.with) if(w.block == Blocks.liquidRouter && tree.containsKey(key(w.x, w.y))) router(tree.get(key(w.x, w.y)));
            commit(l.plans);
            lines.add(l);
            first = false;
        }
        for(Port p : dropped) open.add(p);
        return open.size == wants.size ? null : s;
    }

    private final Seq<Port> dropped = new Seq<>();
    /** no branch is worth more than this; a drill that only gets faster is worth less than a machine that stands still, and a long pipe takes minutes to fill */
    private final float branch;

    private @Nullable Port unreachable(Port start){
        for(Port p : open){
            Seq<Port> only = Seq.with(p);
            Seq<Port> all = open;
            open = only;
            boolean ok = true;
            try{
                nearest(start, branch);
            }catch(CmdError e){
                ok = false;
            }
            open = all;
            if(!ok){
                open.remove(p, true);
                dropped.add(p);
                return p;
            }
        }
        //each alone can be reached, so it was only the price
        Port p = open.pop();
        dropped.add(p);
        return p;
    }

    /** The first line. Pumps that go with it are put down first, so that the way goes around them. */
    private Wire.Line begin(Source s, Port start){
        Port at = start;
        CmdError last = null;
        for(int i = 0; i < 6 && at.ends.any(); i++){
            Wire.Line l = nearest(at, s.limit);
            Port.End e = l.from;
            if(e.with.isEmpty()) return l;
            Grid keep = g;
            g = new Grid(keep);
            for(BuildPlan p : e.with) g.poured.put(key(p.x, p.y), bit);
            g.add(e.with);
            Port one = new Port(at.name).liquid(liquid, 0);
            Port.End bare = new Port.End(e.x, e.y, e.d);
            one.ends.add(bare);
            try{
                Wire.Line n = nearest(one, s.limit);
                //only the last piece between the pumps carries what all of them bring, a branch further up would run half dry
                BuildPlan mouth = e.with.first();
                if(Drip.carrier(mouth.block)) tree.put(key(mouth.x, mouth.y), mouth);
                //pumps last of all
                laid.add(e.with);
                n.from = e;
                return n;
            }catch(CmdError x){
                last = x;
                g = keep;
                Port rest = new Port(at.name).liquid(liquid, 0);
                for(Port.End o : at.ends) if(o != e) rest.ends.add(o);
                at = rest;
            }
        }
        throw last == null ? new CmdError("no way from " + start.name) : last;
    }

    /** Counts how many of the open wants a pipe on a tile would touch, and goes where a tile costs the least for each. */
    private Wire.Line nearest(Port start, float limit){
        IntMap<Seq<Port.End>> by = new IntMap<>();
        IntIntMap count = new IntIntMap();
        IntSeq levels = new IntSeq();
        for(Port p : open){
            IntSet seen = new IntSet();
            for(Port.End e : p.ends) if(g.free(e.x, e.y, true)){
                by.get(key(e.x, e.y), () -> new Seq<>(1)).add(e);
                if(seen.add(key(e.x, e.y))) count.increment(key(e.x, e.y));
            }
        }
        for(var e : count) if(!levels.contains(e.value)) levels.add(e.value);
        levels.sort();
        levels.reverse();
        Wire.Line best = null;
        float each = Float.POSITIVE_INFINITY;
        CmdError no = null;
        for(int i = 0; i < levels.size; i++){
            int c = levels.get(i);
            Port goal = new Port(open.size == 1 ? open.first().name : open.size + " machines").liquid(liquid, 0);
            for(var e : by) if(count.get(e.key) == c){
                if(c == 1) goal.ends.addAll(e.value);
                else if(canRoute(Point2.x(e.key), Point2.y(e.key))) for(int d = 0; d < 4; d++) goal.end(Point2.x(e.key), Point2.y(e.key), d);
            }
            if(goal.ends.isEmpty()) continue;
            Wire w = new Wire(g, liquid, pipe);
            w.limit = Math.min(limit, each * c);
            try{
                Wire.Line l = w.route(start, goal);
                if(l.cost / c < each){
                    each = l.cost / c;
                    best = l;
                }
            }catch(CmdError e){
                no = e;
            }
        }
        if(best == null) throw no != null ? no : new CmdError("no free tile beside " + open.first().name + " for a pipe");
        return best;
    }

    /** Whether a router there would only touch what is meant to get this liquid. */
    private boolean canRoute(int x, int y){
        if((g.spill(x, y, -1) & ~bit) != 0) return false;
        Drip f = g.drip();
        for(int d = 0; d < 4; d++){
            int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
            if(tree.containsKey(key(nx, ny))) continue;
            Drip.Pipe t = f.at(nx, ny);
            if(t != null && Drip.carrier(t.block) && g.drinks(Blocks.liquidRouter, x, y, d, bit)) return false;
        }
        return Plan.available(Blocks.liquidRouter) == null;
    }

    private void router(BuildPlan p){
        p.block = Blocks.liquidRouter;
        p.rotation = 0;
        p.config = null;
        g.add(Seq.with());
        g.block[p.x + p.y * g.w] = p.block;
    }

    /** Wants that a piece of the tree touches get fed right there. */
    private void sweep(){
        IntMap<Seq<Port>> turn = new IntMap<>();
        for(int i = open.size - 1; i >= 0; i--){
            Port p = open.get(i);
            boolean fed = false;
            for(Port.End e : p.ends){
                BuildPlan t = tree.get(key(e.x, e.y));
                if(t == null) continue;
                if(t.block == Blocks.liquidRouter) fed = true;
                else if(t.block instanceof ItemBridge) fed |= t.config == null && e.d != back(t);
                else if(t.rotation == e.d) fed = true;
                else if(canRoute(e.x, e.y)){
                    Seq<Port> l = turn.get(key(e.x, e.y), () -> new Seq<>(1));
                    l.addUnique(p);
                }
                if(fed) break;
            }
            if(fed) open.remove(i);
        }
        while(true){
            int at = -1, most = 0;
            for(var e : turn){
                int n = e.value.count(p -> open.contains(p, true));
                //two routers side by side pass the liquid back and forth
                boolean twin = false;
                for(Point2 d : Geometry.d4){
                    BuildPlan o = tree.get(key(Point2.x(e.key) + d.x, Point2.y(e.key) + d.y));
                    twin |= o != null && o.block == Blocks.liquidRouter;
                }
                int score = n * 2 - (twin ? 1 : 0);
                if(n > 0 && score > most){
                    most = score;
                    at = e.key;
                }
            }
            if(at == -1) return;
            router(tree.get(at));
            for(Port p : turn.get(at)) open.remove(p, true);
            turn.remove(at);
        }
    }

    /** The side the end of a bridge gives nothing to, because it comes from there. A plan for a bridge has no direction of its own. */
    private int back(BuildPlan t){
        //not over the tree itself: it is being walked through by whoever asks, and the game's maps have only one iterator
        for(int i = 0; i < laid.size; i++) for(int k = 0; k < laid.get(i).size; k++){
            BuildPlan o = laid.get(i).get(k);
            if(o.config instanceof Point2 c && o.x + c.x == t.x && o.y + c.y == t.y) return o.x == t.x ? o.y > t.y ? 1 : 3 : o.x > t.x ? 0 : 2;
        }
        return -1;
    }

    /** Every place where the tree can go on. */
    private Port branches(Port root){
        Port p = new Port("the pipe").liquid(liquid, 0);
        for(Port.End e : root.ends) if(g.free(e.x, e.y, true)){
            Port.End n = new Port.End(e.x, e.y, e.d);
            n.cost = e.cost + 1f;
            p.ends.add(n);
        }
        for(var e : tree){
            BuildPlan t = e.value;
            if(t.block instanceof ItemBridge){
                //the end of a bridge gives to all sides but the one it comes from
                if(t.config == null) for(int d = 0; d < 4; d++) if(d != back(t) && g.free(t.x + Geometry.d4x(d), t.y + Geometry.d4y(d), true)) p.end(t.x + Geometry.d4x(d), t.y + Geometry.d4y(d), d);
                continue;
            }
            boolean is = t.block == Blocks.liquidRouter;
            if(!is && !(t.block instanceof Conduit)) continue;
            if(!is && !canRoute(t.x, t.y)) continue;
            for(int d = 0; d < 4; d++){
                int x = t.x + Geometry.d4x(d), y = t.y + Geometry.d4y(d);
                if(!g.free(x, y, true)) continue;
                Port.End o = new Port.End(x, y, d);
                if(!is) o.with(new BuildPlan(t.x, t.y, 0, Blocks.liquidRouter), 1.2f);
                p.ends.add(o);
            }
        }
        return p;
    }

    // ---- where it comes from ----

    /** per second at full speed */
    float gives(Drip.Pipe p){
        Block k = p.block;
        if(k instanceof SolidPump s) return s.result == liquid ? pumped(s, p.x, p.y) : 0;
        if(k instanceof Pump s) return (Drip.makes(p) & bit) != 0 ? pumped(s, p.x, p.y) : 0;
        if(k instanceof GenericCrafter c && c.outputLiquids != null) for(LiquidStack s : c.outputLiquids) if(s.liquid == liquid) return s.amount * 60f;
        if(k instanceof ConsumeGenerator c && c.outputLiquid != null && c.outputLiquid.liquid == liquid) return c.outputLiquid.amount * 60f;
        return 0;
    }

    /** What a pump on this spot brings up, 0 when it can't stand there. */
    private float pumped(Pump k, int x, int y){
        float sum = 0;
        for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++){
            Tile t = world.tile(cx, cy);
            if(t == null) return 0;
            if(k instanceof SolidPump s){
                if(!t.floor().isLiquid) sum += (s.baseEfficiency + (s.attribute == null ? 0 : t.floor().attributes.get(s.attribute))) / (k.size * k.size);
            }else if(t.floor().liquidDrop != null){
                if(t.floor().liquidDrop != liquid) return 0;
                sum += t.floor().liquidMultiplier;
            }
        }
        //dry or wet weather and maps count too
        if(k instanceof SolidPump s && s.attribute != null) sum += s.attribute.env();
        return Math.max(sum, 0) * k.pumpAmount * 60f;
    }

    /** What stands together on one net of pipes. */
    private static class Net{
        final Seq<Drip.Pipe> pipes = new Seq<>();
        float made, used;
        /** used without what only makes things faster */
        float must;
        final ObjectSet<Drip.Pipe> eats = new ObjectSet<>();
    }

    /** Nets that feed the same machines taken together: what they make is shared evenly by everything that hangs on them. */
    private static Seq<Net> joined(Grid g, Liquid l){
        Seq<Net> all = new Pipes(g, l, new Seq<>(), 0f).nets(g), out = new Seq<>();
        ObjectMap<Drip.Pipe, Integer> by = new ObjectMap<>();
        int[] root = new int[all.size];
        for(int i = 0; i < root.length; i++){
            root[i] = i;
            for(Drip.Pipe t : all.get(i).eats){
                Integer o = by.get(t);
                if(o == null) by.put(t, i);
                else root[find(root, i)] = find(root, o);
            }
        }
        IntMap<Net> sum = new IntMap<>();
        for(int i = 0; i < root.length; i++){
            Net n = sum.get(find(root, i)), o = all.get(i);
            if(n == null){
                sum.put(find(root, i), n = new Net());
                out.add(n);
            }
            n.pipes.addAll(o.pipes);
            n.made += o.made;
            for(Drip.Pipe t : o.eats) if(n.eats.add(t)){
                float drinks = Print.drinks(t.block, l);
                n.used += Math.abs(drinks);
                n.must += Math.max(0f, drinks);
            }
        }
        return out;
    }

    /** What the planned machines get of a liquid and what they need, per second. Two wells that aren't joined can't help each other out. */
    static float[] shares(Grid g, Liquid l){
        float[] s = new float[2];
        for(Net n : joined(g, l)) if(n.must > 0 && n.pipes.contains(p -> p.build == null)){
            s[0] += n.must * Math.min(1f, n.made / n.used);
            s[1] += n.must;
        }
        return s;
    }

    /** How much of what they would like to have gets to things that a liquid only makes faster, by their place. */
    static IntFloatMap boosts(Grid g, Liquid l){
        IntFloatMap m = new IntFloatMap();
        for(Net n : joined(g, l)) for(Drip.Pipe t : n.eats) if(Print.drinks(t.block, l) < 0) m.put(key(t.x, t.y), n.made <= 0 ? 1f : Math.min(1f, n.made / n.used));
        return m;
    }

    private Seq<Drip.Pipe> next(Drip f, Drip.Pipe p){
        Seq<Drip.Pipe> l = new Seq<>(false, 4);
        if(p.block instanceof ItemBridge && p.link >= 0){
            Drip.Pipe t = f.at(Point2.x(p.link), Point2.y(p.link));
            if(t != null) l.add(t);
            return l;
        }
        if(!Drip.carrier(p.block) && gives(p) == 0) return l;
        Drip.edges(p, (x, y, d) -> {
            if(p.block instanceof Conduit && d != p.rot || p.block instanceof ItemBridge && (p.back & 1 << d) != 0) return;
            Drip.Pipe t = f.at(x + Geometry.d4x(d), y + Geometry.d4y(d));
            if(t != null && t != p && f.accepts(x, y, d, p.block, t, bit) != 0) l.addUnique(t);
        });
        return l;
    }

    private Seq<Net> nets(Grid g){
        Drip f = g.drip();
        Seq<Drip.Pipe> in = f.pipes.select(p -> (p.liquids & bit) != 0 && Drip.carrier(p.block) || gives(p) > 0);
        ObjectIntMap<Drip.Pipe> id = new ObjectIntMap<>();
        int[] root = new int[in.size];
        for(int i = 0; i < in.size; i++){
            id.put(in.get(i), i);
            root[i] = i;
        }
        Seq<Seq<Drip.Pipe>> to = new Seq<>();
        for(int i = 0; i < in.size; i++){
            Seq<Drip.Pipe> n = next(f, in.get(i));
            to.add(n);
            for(Drip.Pipe t : n) if(id.containsKey(t)) root[find(root, i)] = find(root, id.get(t));
        }
        IntMap<Net> by = new IntMap<>();
        for(int i = 0; i < in.size; i++){
            Net n = by.get(find(root, i), Net::new);
            Drip.Pipe p = in.get(i);
            n.pipes.add(p);
            n.made += gives(p);
            for(Drip.Pipe t : to.get(i)) if(!Drip.carrier(t.block) && n.eats.add(t)){
                float drinks = Print.drinks(t.block, liquid);
                n.used += Math.abs(drinks);
                n.must += Math.max(0f, drinks);
            }
        }
        Seq<Net> l = new Seq<>();
        for(Net n : by.values()) l.add(n);
        return l;
    }

    private static int find(int[] r, int i){
        while(r[i] != i) i = r[i] = r[r[i]];
        return i;
    }

    private float far(int x, int y){
        float b = Float.MAX_VALUE;
        for(Port p : wants){
            Port.End e = p.ends.first();
            b = Math.min(b, Math.abs(e.x - x) + Math.abs(e.y - y));
        }
        return b;
    }

    /** Free sides of tanks, routers and pumps, and pipes that end in the open. Nobody's pipe gets changed for it. */
    private void taps(Grid g, Drip.Pipe p, Port to){
        Block k = p.block;
        if(k instanceof LiquidJunction || k instanceof ItemBridge && p.link >= 0) return;
        Drip.edges(p, (x, y, d) -> {
            if(k instanceof Conduit && d != p.rot || k instanceof ItemBridge && (p.back & 1 << d) != 0) return;
            int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
            if(g.free(nx, ny, true)) to.end(nx, ny, d);
        });
    }

    /** A net of ours that makes more than it uses. */
    private @Nullable Source existing(Grid g){
        Source best = null;
        float near = Float.MAX_VALUE;
        for(Net n : nets(g)){
            float spare = n.made - n.used;
            if(n.made <= 0 || spare < need * 0.98f || n.pipes.contains(p -> Drip.carrier(p.block) && (p.liquids & ~bit) != 0)) continue;
            Source s = new Source("");
            float d = Float.MAX_VALUE;
            for(Drip.Pipe p : n.pipes){
                int before = s.port.ends.size;
                taps(g, p, s.port);
                if(s.port.ends.size == before) continue;
                float f = far(p.x, p.y);
                if(f < d){
                    d = f;
                    s.name = "your " + p.block.name + "@" + p.x + "," + p.y;
                }
            }
            if(s.port.ends.isEmpty() || d > reach || d >= near) continue;
            near = d;
            s.supply = spare;
            s.limit = reach * 1.6f;
            best = s;
        }
        return best;
    }

    private Source named(Grid g, int[] at){
        Building b = world.build(at[0], at[1]);
        String place = at[0] + "," + at[1];
        if(b != null && b.team != player.team()) throw new CmdError("the building at " + place + " isn't yours");
        Drip.Pipe p = g.drip().at(at[0], at[1]);
        if(p == null){
            if(!g.in(at[0], at[1])) throw new CmdError(place + " lies outside the map");
            if(b != null) throw new CmdError(b.block.name + " at " + place + " has no " + liquid.name);
            Liquid lies = world.tile(at[0], at[1]).floor().liquidDrop;
            if(lies == liquid) return natural(g, 0, at);
            if(lies != null) throw new CmdError("there is " + lies.name + " at " + place + ", not " + liquid.name);
            if(!g.free(at[0], at[1], true)) throw new CmdError(place + " isn't free, a pipe can't start there");
            Source s = new Source("the open end at " + place);
            for(int d = 0; d < 4; d++) s.port.end(at[0], at[1], d);
            return s;
        }
        long has = p.liquids | Drip.makes(p) | g.poured.get(key(p.x, p.y), 0L);
        if((has & ~bit) != 0 && Drip.carrier(p.block)) throw new CmdError(p + " carries " + Drip.names(has) + ", not only " + liquid.name);
        if(!Drip.carrier(p.block) && gives(p) == 0) throw new CmdError(p + " gives no " + liquid.name);
        Source s = new Source("your " + p);
        Net n = nets(g).find(x -> x.pipes.contains(p, true));
        if(n != null && n.made > 0) s.supply = Math.max(0, n.made - n.used);
        taps(g, p, s.port);
        if(s.port.ends.isEmpty() && p.block instanceof Conduit){
            //in the middle of a pipe that was named, so a router may take its place
            if(!canRoute(g, p)) throw new CmdError("a branch at " + place + " would also run into what lies beside that pipe, name another tile of it");
            for(int d = 0; d < 4; d++){
                int x = p.x + Geometry.d4x(d), y = p.y + Geometry.d4y(d);
                if(g.free(x, y, true)) s.port.ends.add(new Port.End(x, y, d).with(new BuildPlan(p.x, p.y, 0, Blocks.liquidRouter), 0f));
            }
        }
        if(s.port.ends.isEmpty()) throw new CmdError("no free tile beside " + p);
        return s;
    }

    /** The same question for a pipe that belongs to somebody: what it gives to now is fine, anything new is not. */
    private boolean canRoute(Grid g, Drip.Pipe p){
        if((g.spill(p.x, p.y, -1) & ~bit) != 0) return false;
        for(int d = 0; d < 4; d++){
            if(d == p.rot) continue;
            Drip.Pipe t = g.drip().at(p.x + Geometry.d4x(d), p.y + Geometry.d4y(d));
            if(t != null && Drip.carrier(t.block) && g.drinks(Blocks.liquidRouter, p.x, p.y, d, bit)) return false;
        }
        return true;
    }

    /** The pump that needs the fewest of its kind without wasting a big one. */
    private Seq<Pump> pumps(){
        Seq<Pump> l = new Seq<>();
        var core = player.team().core();
        for(Block b : new Block[]{Blocks.mechanicalPump, Blocks.rotaryPump, Blocks.impulsePump}){
            Pump p = (Pump)b;
            if(Plan.available(p) != null) continue;
            int n = (int)Math.ceil(need * margin / (p.pumpAmount * 60f * p.size * p.size));
            if(!state.rules.infiniteResources && core != null && !core.items.has(p.requirements, Math.max(1, n))) continue;
            l.add(p);
        }
        l.sort(p -> {
            int n = (int)Math.ceil(need * margin / (p.pumpAmount * 60f * p.size * p.size));
            //three small ones without power are still simpler than one that needs some
            return p.size == 1 ? n <= 3 ? 0 : n * 2 : n * 1.5f + p.size * 0.5f;
        });
        return l;
    }

    /** Pumps on open water. @param at a place they should stand at, or null for the nearest shore */
    private @Nullable Source natural(Grid g, int far, @Nullable int[] at){
        for(Pump p : pumps()){
            Source s = new Source("");
            s.limit = at != null ? 400f : far * 1.4f;
            banks(g, s, p, at, at != null ? 6 : far, 24);
            if(s.port.ends.isEmpty()) continue;
            s.name = p.name + "s on open " + liquid.name;
            return s;
        }
        if(at != null) throw new CmdError("no pump fits on the " + liquid.name + " at " + at[0] + "," + at[1]);
        return null;
    }

    private @Nullable Source extractors(Grid g, int most){
        Pump p = (Pump)Blocks.waterExtractor;
        if(Plan.available(p) != null || need / (p.pumpAmount * 60f) > most) return null;
        Source s = new Source(p.name + "s");
        s.limit = 60f;
        banks(g, s, p, null, 22, most);
        return s.port.ends.isEmpty() ? null : s;
    }

    /**
     * Places where enough pumps stand on both sides of a pipe that leads away. A single pump needs no pipe beside it.
     * Fills the ends of the source, each with everything that has to be built there.
     */
    private void banks(Grid g, Source s, Pump k, @Nullable int[] at, int far, int most){
        boolean solid = k instanceof SolidPump;
        float unit = k.pumpAmount * 60f * (solid ? 1 : k.size * k.size);
        Seq<int[]> spots = new Seq<>();
        IntSet seen = new IntSet();
        Seq<int[]> hubs = new Seq<>();
        if(at != null) hubs.add(at);
        else for(Port p : wants){
            Port.End e = p.ends.first();
            if(!hubs.contains(h -> Math.abs(h[0] - e.x) + Math.abs(h[1] - e.y) < 8)) hubs.add(new int[]{e.x, e.y});
        }
        for(int[] h : hubs) for(int x = Math.max(0, h[0] - far); x <= Math.min(g.w - 1, h[0] + far); x++, Slice.check()) for(int y = Math.max(0, h[1] - far); y <= Math.min(g.h - 1, h[1] + far); y++){
            int i = x + y * g.w, d = Math.abs(x - h[0]) + Math.abs(y - h[1]);
            if(d > far || !g.free(x, y, true) || !seen.add(i)) continue;
            Tile t = world.rawTile(x, y);
            if(solid ? t.floor().isLiquid || (x + y) % 2 != 0 : t.floor().liquidDrop != liquid) continue;
            float n = at != null ? d : far(x, y);
            spots.add(new int[]{x, y, (int)n});
        }
        spots.sort(p -> p[2]);
        Seq<int[]> taken = new Seq<>();
        int stop = Integer.MAX_VALUE;
        for(int[] p : spots){
            if(taken.size >= 24 || p[2] > stop) break;
            Slice.check();
            if(taken.contains(o -> Math.abs(o[0] - p[0]) + Math.abs(o[1] - p[1]) < 3)) continue;
            boolean any = false;
            float one = g.fits(k, p[0], p[1]) && alone(g, k, p[0], p[1]) ? pumped(k, p[0], p[1]) : 0;
            if(one >= need * margin * 0.999f || one >= need && k.size > 1){
                Port q = new Port("").around(g, Plan.lo(k, p[0]), Plan.lo(k, p[1]), Plan.hi(k, p[0]), Plan.hi(k, p[1]), false, true);
                for(Port.End e : q.ends){
                    e.with(new BuildPlan(p[0], p[1], 0, k), 0f);
                    s.port.ends.add(e);
                    s.gives.put(e, one);
                    any = true;
                }
            }else if(need > unit * 0.9f) for(int d = 0; d < 4; d++){
                Port.End e = bank(g, k, p[0], p[1], d, unit, most, s);
                if(e == null) continue;
                s.port.ends.add(e);
                any = true;
            }
            if(any){
                taken.add(p);
                //the nearest dozen tiles of shore decide, not the open sea
                if(stop == Integer.MAX_VALUE) stop = p[2] + 14;
            }
        }
    }

    /** A pump gives to everything it touches: no pipe of anybody else may be among it. */
    private boolean alone(Grid g, Pump k, int x, int y){
        boolean[] ok = {true};
        Drip f = g.drip();
        Drip.edges(new Drip.Pipe(k, x, y, 0, null), (cx, cy, d) -> {
            Drip.Pipe t = f.at(cx + Geometry.d4x(d), cy + Geometry.d4y(d));
            if(t != null && Drip.carrier(t.block) && f.accepts(cx, cy, d, k, t, bit) != 0) ok[0] = false;
        });
        return ok[0];
    }

    private @Nullable Port.End bank(Grid g, Pump k, int x, int y, int d, float unit, int most, Source s){
        int dx = Geometry.d4x(d), dy = Geometry.d4y(d), lx = Geometry.d4x((d + 1) % 4), ly = Geometry.d4y((d + 1) % 4);
        Seq<BuildPlan> l = new Seq<>();
        float sum = 0;
        int n = 0, rows = 0;
        while(sum < need * margin * 0.999f){
            if(n >= most) return null;
            for(int j = 0; j < k.size; j++) if(!g.free(x + dx * (rows * k.size + j), y + dy * (rows * k.size + j), true)) return null;
            int before = n;
            for(int side = 1; side >= -1 && sum < need * margin * 0.999f; side -= 2){
                //corner of the pump nearest to the pipe, then the one across
                int ax = x + dx * rows * k.size + lx * side, ay = y + dy * rows * k.size + ly * side;
                int bx = ax + (dx + lx * side) * (k.size - 1), by = ay + (dy + ly * side) * (k.size - 1);
                int px = Math.min(ax, bx) + (k.size - 1) / 2, py = Math.min(ay, by) + (k.size - 1) / 2;
                if(!g.fits(k, px, py)) continue;
                float one = pumped(k, px, py);
                if(one < unit * 0.4f || !alone(g, k, px, py)) continue;
                sum += one;
                n++;
                l.add(new BuildPlan(px, py, 0, k));
            }
            if(n == before) return null;
            rows++;
        }
        Seq<BuildPlan> run = new Seq<>();
        int len = rows * k.size;
        for(int j = 0; j < len; j++) run.add(new BuildPlan(x + dx * j, y + dy * j, d, pipe));
        run.reverse();
        Port.End e = new Port.End(x + dx * len, y + dy * len, d);
        if(!g.free(e.x, e.y, true)) return null;
        //nothing foreign may run into the pipe between the pumps
        for(BuildPlan p : run) if((g.spill(p.x, p.y, p.rotation) & ~bit) != 0) return null;
        for(BuildPlan p : run) e.with.add(p);
        for(BuildPlan p : l) e.with.add(p);
        e.cost = len * 0.4f + n * 2f;
        s.gives.put(e, sum);
        return e;
    }
}
