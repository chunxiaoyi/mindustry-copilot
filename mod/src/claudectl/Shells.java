//选址走线
package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;

import static mindustry.Vars.*;

/**
 * One belt that feeds many machines with the same item, turrets above all. A belt only gives to what lies ahead, so
 * along the way underflow gates and routers sit in it: what stands beside them is served first, the rest goes on.
 */
public class Shells{
    static class Result{
        /** in building order: the far ends first, the source last */
        final Seq<BuildPlan> plans = new Seq<>();
        final Seq<Track.Line> lines = new Seq<>();
        Item item;
        int fed;
        final Seq<BuildPlan> unfed = new Seq<>();
        final Seq<String> notes = new Seq<>(), problems = new Seq<>();

        @Override
        public String toString(){
            ObjectIntMap<String> m = new ObjectIntMap<>();
            for(BuildPlan p : plans) m.increment(p.block.name);
            return (item == null ? "no item" : item.name) + " to " + fed + (unfed.isEmpty() ? "" : " of " + (fed + unfed.size)) + ": " + Ctl.counts(m);
        }
    }

    private final Grid g;
    private final Item item;
    private final long bit;
    private final Block belt, gate;
    private final Seq<BuildPlan> todo;
    /** our own pieces by place */
    private final IntMap<BuildPlan> own = new IntMap<>();
    private final IntSet banned = new IntSet();
    private final Result r = new Result();
    /** routers and gates in a row are only used when nothing else reaches a machine */
    private boolean rows;


    private Shells(Grid g, Item item, Seq<BuildPlan> targets){
        this.g = g;
        this.item = item;
        bit = Flow.bit(item);
        belt = Track.pick(false, 8f);
        gate = Plan.available(Blocks.underflowGate) == null ? Blocks.underflowGate : null;
        todo = new Seq<>(targets);
        r.item = item;
    }

    private static int key(int x, int y){
        return Point2.pack(x, y);
    }

    /**
     * One item to all of these.
     * @param targets by their place on the map, standing or planned
     * @param from where the line starts, see Ends.source
     */
    static Result spread(Grid g, Item item, Seq<BuildPlan> targets, Port from){
        Seq<BuildPlan> fresh = targets.select(p -> g.at(p.x, p.y) == null);
        if(fresh.any()) g.add(fresh);
        return new Shells(g, item, targets).go(from);
    }

    private Result go(Port from){
        int all = todo.size;
        feedBy(null);
        for(int pass = 0; pass < 2 && todo.any(); pass++){
            rows = pass == 1;
            banned.clear();
            for(int guard = 0; guard < all * 6 + 20 && todo.any(); guard++){
                if(convert()) continue;
                if(!leg(from)) break;
            }
        }
        if(todo.any()){
            r.unfed.addAll(todo);
            r.problems.add("no clean way to bring " + item.name + " to " + todo.size + " of " + all + ": " + todo.toString(" ", p -> p.block.name + "@" + p.x + "," + p.y));
        }
        r.fed = all - todo.size;
        order();
        return r;
    }

    // ---- places that can hand out ----

    private @Nullable BuildPlan target(int x, int y){
        for(BuildPlan p : todo) if(x >= Plan.lo(p.block, p.x) && x <= Plan.hi(p.block, p.x) && y >= Plan.lo(p.block, p.y) && y <= Plan.hi(p.block, p.y)) return p;
        return null;
    }

    private int targets(int x, int y){
        Seq<BuildPlan> l = new Seq<>(4);
        for(int d = 0; d < 4; d++){
            BuildPlan p = target(x + Geometry.d4x(d), y + Geometry.d4y(d));
            if(p != null) l.addUnique(p);
        }
        return l.size;
    }

    /** belongs to the machines this line is for, already served or not */
    private boolean meant(int x, int y){
        return target(x, y) != null || served.contains(key(x, y));
    }

    private final IntSet served = new IntSet();

    private static boolean router(@Nullable Block b){
        return b instanceof Router;
    }

    private static boolean instant(@Nullable Block b){
        return b != null && b.instantTransfer;
    }

    /** Whether a router on this tile gives to nothing that isn't meant to get the item, and gets nothing foreign. @param next own tile the line goes on to, -1 for none */
    private boolean router(int x, int y, int next){
        if((g.push(x, y, -1) & ~bit) != 0) return false;
        for(int d = 0; d < 4; d++){
            int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
            Block b = g.at(nx, ny);
            if(router(b)) return false;
            if(!rows && instant(b)) return false;
            if(key(nx, ny) == next || meant(nx, ny)) continue;
            if(g.takes(Blocks.router, x, y, d, bit)) return false;
        }
        return true;
    }

    /** Whether a straight piece can become a gate that serves both sides first. */
    private boolean gate(int x, int y, int d){
        if(gate == null || (g.push(x, y, -1) & ~bit) != 0) return false;
        Block back = g.at(x - Geometry.d4x(d), y - Geometry.d4y(d)), front = g.at(x + Geometry.d4x(d), y + Geometry.d4y(d));
        if(instant(back) || instant(front) || !rows && (router(back) || router(front))) return false;
        BuildPlan before = own.get(key(x - Geometry.d4x(d), y - Geometry.d4y(d)));
        //what comes from the side would run straight across to the other side
        if(before == null || before.block == belt && before.rotation != d) return false;
        for(int s = 1; s <= 3; s += 2){
            int o = (d + s) % 4, nx = x + Geometry.d4x(o), ny = y + Geometry.d4y(o);
            if(meant(nx, ny)) continue;
            if(g.takes(gate, x, y, o, bit)) return false;
        }
        return true;
    }

    /** Turns a piece of our own belt beside an unserved machine into one that serves it. */
    private boolean convert(){
        int most = 0;
        BuildPlan pick = null;
        Block into = null;
        for(BuildPlan p : r.plans){
            if(p.block != belt) continue;
            int n = targets(p.x, p.y);
            if(n == 0) continue;
            int next = key(p.x + Geometry.d4x(p.rotation), p.y + Geometry.d4y(p.rotation));
            //one that leads into a machine serves it already, only a side can be added
            boolean gate = gate(p.x, p.y, p.rotation), router = !gate && router(p.x, p.y, next);
            if(!gate && !router) continue;
            int sides = gate ? sides(p.x, p.y, p.rotation) : n;
            if(sides * 2 + (gate ? 1 : 0) > most && sides > 0){
                most = sides * 2 + (gate ? 1 : 0);
                pick = p;
                into = gate ? this.gate : Blocks.router;
            }
        }
        if(pick == null) return false;
        swap(pick, into);
        feedBy(pick);
        return true;
    }

    private int sides(int x, int y, int d){
        int n = 0;
        for(int s = 1; s <= 3; s += 2) if(target(x + Geometry.d4x((d + s) % 4), y + Geometry.d4y((d + s) % 4)) != null) n++;
        return n;
    }

    /** Another block on a place of ours, in the planning map too. */
    private void swap(BuildPlan p, Block to){
        g.plans.remove(p, true);
        //a gate has no direction, but the way the line runs is worth keeping
        turned.put(key(p.x, p.y), p.rotation);
        p.block = to;
        p.rotation = 0;
        g.add(Seq.with(p));
    }

    private final IntIntMap turned = new IntIntMap();

    /** The direction in which things arrive at the end of a bridge; the block itself has no rotation to keep it in. */
    static int came(BuildPlan end, Seq<BuildPlan> in){
        for(BuildPlan p : in) if(p.block == end.block && p.config instanceof Point2 c && p.x + c.x == end.x && p.y + c.y == end.y) return c.x > 0 ? 0 : c.y > 0 ? 1 : c.x < 0 ? 2 : 3;
        return 0;
    }

    /** Takes the machines off the list that this piece reaches. */
    private void feedBy(@Nullable BuildPlan p){
        if(p == null) return;
        for(int d = 0; d < 4; d++){
            boolean gives;
            if(p.block == belt) gives = d == p.rotation;
            else if(p.block == gate) gives = (d - turned.get(key(p.x, p.y), 0)) % 2 != 0;
            else if(p.block instanceof ItemBridge) gives = p.config == null && d != (came(p, r.plans) + 2) % 4;
            else gives = true;
            if(!gives) continue;
            BuildPlan t = target(p.x + Geometry.d4x(d), p.y + Geometry.d4y(d));
            if(t == null) continue;
            todo.remove(t, true);
            for(int x = Plan.lo(t.block, t.x); x <= Plan.hi(t.block, t.x); x++) for(int y = Plan.lo(t.block, t.y); y <= Plan.hi(t.block, t.y); y++) served.add(key(x, y));
        }
    }

    // ---- laying ----

    /** Where the next leg can begin: at the source the first time, later anywhere on our own line. */
    private Port begin(Port from){
        if(r.plans.isEmpty()) return from;
        Port p = new Port("the ammunition line").item(item, 0);
        for(BuildPlan b : r.plans){
            boolean router = b.block == Blocks.router, landed = b.block instanceof ItemBridge && b.config == null;
            if(b.block != belt && !router && !landed) continue;
            boolean can = b.block == belt && router(b.x, b.y, key(b.x + Geometry.d4x(b.rotation), b.y + Geometry.d4y(b.rotation)));
            for(int d = 0; d < 4; d++){
                int x = b.x + Geometry.d4x(d), y = b.y + Geometry.d4y(d);
                if(!g.free(x, y) || landed && d == (came(b, r.plans) + 2) % 4) continue;
                Port.End e = new Port.End(x, y, d);
                if(b.block == belt){
                    if(d == b.rotation) continue; //its end, that leads into something already
                    if(!can) continue;
                    e.with(new BuildPlan(b.x, b.y, 0, Blocks.router), 1f);
                }
                p.ends.add(e);
            }
        }
        return p;
    }

    /** One more leg to the machine or group of machines that is cheapest to reach. */
    private boolean leg(Port from){
        Port a = begin(from);
        if(a.ends.isEmpty()) return false;
        IntSet seen = new IntSet(), routers = new IntSet();
        IntIntMap count = new IntIntMap();
        Seq<Port.End> stops = new Seq<>();
        int most = 0;
        for(BuildPlan t : todo) for(Point2 e : Edges.getEdges(t.block.size)){
            int x = t.x + e.x, y = t.y + e.y, k = key(x, y);
            if(!g.free(x, y) || banned.contains(k)) continue;
            if(seen.add(k)){
                if(router(x, y, -1)){
                    routers.add(k);
                    int n = targets(x, y);
                    count.put(k, n);
                    most = Math.max(most, n);
                    for(int d = 0; d < 4; d++) stops.add(new Port.End(x, y, d));
                }else for(int d = 0; d < 4; d++) if((g.push(x, y, d) & ~bit) == 0 && target(x + Geometry.d4x(d), y + Geometry.d4y(d)) != null){
                    //no place for a router, like beside a factory that puts its product into everything, but a belt can lead straight in
                    count.put(k, 1);
                    most = Math.max(most, 1);
                    stops.add(new Port.End(x, y, d));
                }
            }
        }
        Track.Line top = null;
        float value = Float.MAX_VALUE;
        for(int n = 1; n <= most; n++){
            int least = n;
            Port b = new Port("the machines").item(item, 0);
            b.ends.addAll(stops.select(e -> count.get(key(e.x, e.y), 0) >= least));
            Track.Line l = lay(a, b, top == null ? 600f : value * n - 3f);
            if(l == null) continue;
            float v = (l.cost + 3f) / Math.max(1, count.get(key(l.to.x, l.to.y), 1));
            if(v < value){
                value = v;
                top = l;
            }
        }
        if(top == null) return false;
        Track.Line best = top;
        BuildPlan end = best.plans.first();
        int k = key(end.x, end.y);
        boolean stands = end.block == belt;
        if(!stands){
            //a bridge that lands here gives to three sides, not back to where it came from
            boolean any = false;
            for(int d = 0; d < 4; d++) any |= d != (came(end, best.plans) + 2) % 4 && target(end.x + Geometry.d4x(d), end.y + Geometry.d4y(d)) != null;
            if(!any){
                banned.add(k);
                return true;
            }
        }else if(routers.contains(k)){
            //the leg itself may pass beside its own end, then the router there would feed it again
            for(BuildPlan p : best.plans) if(p != end && Math.abs(p.x - end.x) + Math.abs(p.y - end.y) == 1 && !(p.block == belt && p.x + Geometry.d4x(p.rotation) == end.x && p.y + Geometry.d4y(p.rotation) == end.y) && !(p.block instanceof ItemBridge && p.config == null)){
                banned.add(k);
                return true;
            }
            turned.put(k, end.rotation);
            end.block = Blocks.router;
            end.rotation = 0;
        }
        //what the leg starts from is one of ours that becomes a router
        for(BuildPlan w : best.from.with) if(w.block == Blocks.router){
            BuildPlan old = own.get(key(w.x, w.y));
            if(old != null){
                best.plans.remove(w, true);
                swap(old, Blocks.router);
                feedBy(old);
            }
        }
        Track.commit(g, best);
        r.lines.add(best);
        for(BuildPlan p : best.plans){
            own.put(key(p.x, p.y), p);
            r.plans.add(p);
        }
        for(BuildPlan p : best.plans) if(p.block != Blocks.unloader) feedBy(p);
        return true;
    }

    private @Nullable Track.Line lay(Port a, Port b, float limit){
        if(b.ends.isEmpty() || limit <= 1f) return null;
        for(int soft = 0; soft < 2; soft++){
            Track w = new Track(g, item, belt);
            w.strict = soft == 0;
            w.limit = limit;
            try{
                return w.route(a, b);
            }catch(CmdError e){
                //the rule about belts beside each other gives way only when there is no other way at all
                if(limit < 600f) return null;
            }
        }
        return null;
    }

    /** Far ends first, so that nothing runs before the line is whole; the source comes last. */
    private void order(){
        Seq<BuildPlan> l = new Seq<>();
        for(int i = r.lines.size - 1; i >= 0; i--) for(BuildPlan p : r.lines.get(i).plans) if(p.block != Blocks.unloader && !l.contains(p, true)) l.add(p);
        for(BuildPlan p : r.plans) if(p.block == Blocks.unloader) l.add(p);
        r.plans.clear();
        r.plans.addAll(l);
        //planning goes by the same order
        for(BuildPlan p : l) g.plans.remove(p, true);
        g.add(l);
    }

    // ---- which shells ----

    /** What one of these is worth in a turret, compared by damage over time. */
    static float worth(ItemTurret t, Item i){
        BulletType b = t.ammoTypes.get(i);
        return b == null ? 0f : Math.max(0.1f, b.estimateDPS() * b.reloadMultiplier);
    }

    private static boolean have(Item i){
        if(state.rules.infiniteResources) return true;
        Building core = player.team().core();
        return core != null && (core.items.get(i) >= 200 || Ctl.digest.perMinute(i) > 10);
    }

    /** How much better kept for something else: rare goods, what there is little of, and what burns when a belt gets hit. */
    private static float dear(Item i){
        Building core = player.team().core();
        float s = i == Items.surgeAlloy || i == Items.phaseFabric ? 0.6f : i == Items.blastCompound || i == Items.pyratite ? 0.9f : i == Items.plastanium ? 0.35f : i == Items.thorium || i == Items.silicon ? 0.1f : 0f;
        if(core != null && !state.rules.infiniteResources) s += 0.5f * Mathf.clamp(1f - core.items.get(i) / (s > 0.2f ? 6000f : 2000f));
        return s;
    }

    /**
     * Chooses the items and lays one line for each: as few lines as possible, then the better shells.
     * @param turrets by their place on the map, standing or planned  @param only use this item and nothing else
     * @param from a place to take it from, null for the core  @param edge whether the core's own edge may be used
     */
    static Seq<Result> turrets(Grid g, Seq<BuildPlan> turrets, @Nullable Item only, @Nullable int[] from, boolean edge){
        Seq<Result> out = new Seq<>();
        Result words = new Result();
        Seq<BuildPlan> fresh = turrets.select(p -> g.at(p.x, p.y) == null);
        if(fresh.any()) g.add(fresh);
        Seq<BuildPlan> guns = new Seq<>();
        ObjectMap<Block, Integer> other = new OrderedMap<>();
        for(BuildPlan p : turrets){
            if(p.block instanceof ItemTurret) guns.add(p);
            else other.put(p.block, other.get(p.block, 0) + 1);
        }
        for(var e : other) words.notes.add(e.key.name + "×" + e.value + " " + (e.key instanceof LiquidTurret || e.key instanceof ContinuousLiquidTurret ? "shoots " + Drip.names(Drip.uses(e.key)).replace("+", "/") + ", that needs a pipe" : e.key instanceof Turret ? "needs no shells, only power" : "takes no shells"));

        Seq<Item> can = new Seq<>();
        for(Item i : content.items()) if(only != null ? i == only : have(i)) if(guns.contains(p -> ((ItemTurret)p.block).ammoTypes.containsKey(i))) can.add(i);
        Seq<BuildPlan> hungry = guns.select(p -> !can.contains(i -> ((ItemTurret)p.block).ammoTypes.containsKey(i)));
        if(hungry.any()){
            ObjectMap<Block, Integer> n = new OrderedMap<>();
            for(BuildPlan p : hungry) n.put(p.block, n.get(p.block, 0) + 1);
            for(var e : n){
                String takes = ((ItemTurret)e.key).ammoTypes.keys().toSeq().toString("/", i -> i.name);
                words.problems.add(e.key.name + "×" + e.value + (only != null ? " takes no " + only.name + ", only " + takes : " takes " + takes + ", and the core has less than 200 of any of that"));
            }
            words.unfed.addAll(hungry);
            guns.removeAll(hungry);
        }
        if(guns.any()){
            //every set of items that serves all, the smallest first; there are never more than a dozen kinds of shells
            int bestSize = 99;
            float best = Float.NEGATIVE_INFINITY;
            Seq<Item> set = null;
            for(int m = 1; m < 1 << Math.min(can.size, 16); m++){
                int size = Integer.bitCount(m);
                if(size > bestSize) continue;
                Seq<Item> s = new Seq<>();
                for(int k = 0; k < can.size; k++) if((m & 1 << k) != 0) s.add(can.get(k));
                float v = 0;
                boolean all = true;
                for(BuildPlan p : guns){
                    float top = value((ItemTurret)p.block, s);
                    if(top < 0) all = false;
                    v += top;
                }
                if(all && (size < bestSize || v > best)){
                    bestSize = size;
                    best = v;
                    set = s;
                }
            }
            ObjectMap<Item, Seq<BuildPlan>> who = new OrderedMap<>();
            Seq<Item> chosen = set;
            for(BuildPlan p : guns) who.get(chosen.max(i -> score((ItemTurret)p.block, i)), Seq::new).add(p);
            for(var e : who){
                Result r;
                try{
                    r = spread(g, e.key, e.value, Ends.source(g, e.key, from, edge));
                }catch(CmdError x){
                    r = new Result();
                    r.item = e.key;
                    r.unfed.addAll(e.value);
                    r.problems.add(x.getMessage());
                }
                ObjectMap<Block, Integer> n = new OrderedMap<>();
                for(BuildPlan p : e.value) n.put(p.block, n.get(p.block, 0) + 1);
                Seq<String> names = new Seq<>();
                for(var b : n) names.add(b.key.name + "×" + b.value);
                r.notes.add(e.key.name + " for " + names.toString(", "));
                out.add(r);
            }
        }
        if(words.notes.any() || words.problems.any()){
            if(out.isEmpty()) out.add(words);
            else{
                out.first().notes.addAll(words.notes);
                out.first().problems.addAll(words.problems);
                out.first().unfed.addAll(words.unfed);
            }
        }
        return out;
    }

    /** between about 0 and 1, less for what is dear, negative when the turret doesn't take it */
    private static float score(ItemTurret t, Item i){
        if(!t.ammoTypes.containsKey(i)) return -100f;
        float top = 0;
        for(Item o : t.ammoTypes.keys()) top = Math.max(top, worth(t, o));
        return 0.05f + worth(t, i) / top - dear(i) * 0.7f + 0.7f;
    }

    private static float value(ItemTurret t, Seq<Item> s){
        float v = -100f;
        for(Item i : s) v = Math.max(v, score(t, i));
        return v < 0 ? -1000f : v;
    }

    /** Whether this machine takes an item from a belt at all. */
    static boolean takes(Block b, Item i){
        if(b instanceof ItemTurret t) return t.ammoTypes.containsKey(i);
        return b.consumesItem(i);
    }
}
