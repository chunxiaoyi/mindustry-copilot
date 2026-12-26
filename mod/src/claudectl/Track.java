//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Finds the way for one belt or pipe. Hard rules: nothing foreign can run into it, it runs into nothing on its way, it
 * lies beside no other belt that runs along unless that one is ours, carries the same and goes the same way, and it
 * crosses others only with bridges, so nobody's belt gets changed. What the ground is worth is asked from Land.
 */
public class Track{
    static final int LAID = 0, LANDED = 1;

    /** One finished line. */
    static class Line{
        final Seq<BuildPlan> plans = new Seq<>();
        Port.End from, to;
        @Nullable Item item;
        @Nullable Liquid liquid;
        int tiles, bridges, drivers;
        float cost;
        /** items or liquid per second it can carry */
        float limit;
        /** tiles that lie right beside another belt because there was no other way */
        int beside;
        /** tiles that lie beside one of ours that brings the same the same way, that is wanted */
        int bundled;
        /** turns it takes, and how far it goes with what its bridges span */
        int bends, length;
        /** tiles where it would run into itself; such a line is never handed out */
        int broken;
        /** what else runs on it, as Flow.bit */
        long also;

        @Override
        public String toString(){
            return (item != null ? item.name : liquid != null ? liquid.name : "?") + " " + from.x + "," + from.y + " → " + to.x + "," + to.y + ": " + tiles + " tiles" + (bridges > 0 ? ", " + bridges + " bridges" : "") + (drivers > 0 ? ", " + drivers + " mass drivers" : "")
                + (beside > 0 ? ", ⚠ " + beside + " tiles beside another belt" : "");
        }
    }

    final Grid g;
    final Block belt, bridge;
    final @Nullable Item item;
    final @Nullable Liquid liquid;
    long bits;
    final boolean fluid;
    final int w, h, range;
    /** ends of blueprints and stores lie close together, there belts may touch */
    boolean strict = true;
    /** tiles the search should stay away from, filled after a try that lay beside itself */
    private final IntFloatMap avoid = new IntFloatMap();
    private final IntSet soft = new IntSet();
    /** gives up when the way gets more expensive than this */
    float limit = 600f;
    /** how much of the price of the ground counts; less when staying off it would lead too far around */
    float rent = 1f;
    private final float bend;
    private final @Nullable Land land;
    /** a bridge that only dodges the price of the ground is slower to build and harder to build on than a belt */
    private float hop;

    /** takes nothing from machines beside it; for tiles where an ordinary belt would pick something up */
    private final @Nullable Block armor;

    // kept between searches, a map of 600x600 has millions of states
    private static float[] best = {};
    private static int[] from = {}, stamp = {};
    private static float[] price = {};
    private static int[] priced = {};
    private static int round;

    Track(Grid g, Item item, Block belt){
        this(g, item, null, belt);
    }

    Track(Grid g, Liquid liquid, Block pipe){
        this(g, null, liquid, pipe);
    }

    private Track(Grid g, @Nullable Item item, @Nullable Liquid liquid, Block belt){
        this.g = g;
        this.item = item;
        this.liquid = liquid;
        this.belt = belt;
        fluid = liquid != null;
        bits = fluid ? Grid.bit(liquid) : Flow.bit(item);
        w = g.w;
        h = g.h;
        Block b = Plan.bridgeOf(belt);
        bridge = b instanceof ItemBridge && Plan.available(b) == null && Plan.pays(b, 2) ? b : null;
        range = bridge instanceof ItemBridge i ? i.range : 0;
        land = g.land();
        bend = land != null ? Land.bend : 0.2f;
        var core = player.team().core();
        armor = belt instanceof Conveyor && Plan.available(Blocks.armoredConveyor) == null && (state.rules.infiniteResources || core == null || core.items.has(Blocks.armoredConveyor.requirements, 30)) ? Blocks.armoredConveyor : null;
    }

    /** Whether only an armored belt stays clean on this tile. */
    private boolean armored(int x, int y, int d){
        return armor != null && dirty(x, y, d) && (g.pushArmored(x, y, d) & ~bits) == 0;
    }

    private boolean laid(BuildPlan p){
        return p.block == belt || p.block == armor;
    }

    /** The best belt or pipe there is material for. @param rate what it should carry per second */
    static Block pick(boolean fluid, float rate){
        Block[] l = fluid ? new Block[]{Blocks.pulseConduit, Blocks.conduit} : rate > 0 && rate <= 4.5f ? new Block[]{Blocks.conveyor, Blocks.titaniumConveyor} : new Block[]{Blocks.titaniumConveyor, Blocks.conveyor};
        var core = player.team().core();
        for(Block b : l) if(Plan.available(b) == null && (state.rules.infiniteResources || core == null || !Structs.contains(b.requirements, s -> core.items.get(s.item) < s.amount * 60))) return b;
        //none of them in plenty: rather the one whose material is there at all
        for(Block b : l) if(Plan.available(b) == null && Plan.pays(b, 1)) return b;
        for(int i = l.length - 1; i >= 0; i--) if(Plan.available(l[i]) == null) return l[i];
        throw new CmdError(Plan.available(l[1]));
    }

    /** what the fastest belt we can build carries per second */
    static float best(){
        float m = 0;
        for(Block b : content.blocks()) if(b instanceof Conveyor c && !(b instanceof ArmoredConveyor) && Plan.available(b) == null) m = Math.max(m, c.displayedSpeed);
        return m == 0 ? speed(Blocks.titaniumConveyor) : m;
    }

    static float speed(Block belt){
        return belt instanceof Conveyor c ? c.displayedSpeed : belt == Blocks.pulseConduit ? 2400f : 1200f;
    }

    private boolean free(int x, int y){
        return g.free(x, y, fluid);
    }

    /** What would run into this line here although it has no business in it. @param ahead the side it leaves to, nothing comes in from there */
    private boolean dirty(int x, int y, int ahead){
        return ((fluid ? g.spill(x, y, ahead) : g.push(x, y, ahead)) & ~bits) != 0;
    }

    private boolean taken(Block by, int x, int y, int d){
        return fluid ? g.drinks(by, x, y, d, bits) : g.takes(by, x, y, d, bits);
    }

    /** The price of lying on a tile, or infinite when it may not. */
    private float lay(int x, int y, int d){
        int k = (x + y * w) * 5 + d + 1;
        if(priced[k] == round) return price[k];
        priced[k] = round;
        return price[k] = cost(x, y, d);
    }

    private float cost(int x, int y, int d){
        int i = x + y * w;
        float c = 1f;
        if(d >= 0 && dirty(x, y, d)){
            if(!armored(x, y, d)) return Float.POSITIVE_INFINITY;
            c += 4f;
        }
        if(land != null) c += rent * land.price(i);
        else if((g.ground[i] & Grid.ore) != 0) c += 0.5f;
        c += avoid.get(i, 0f);
        if(d >= 0 && !fluid && g.belt(x, y, d, bits) == Grid.foreign){
            if(strict && !soft.contains(i)) return Float.POSITIVE_INFINITY;
            c += 8f;
        }
        return c;
    }

    private int id(int x, int y, int d, int k){
        return ((x + y * w) * 4 + d) * 2 + k;
    }

    private PriorityQueue<long[]> open;
    private int[] gx, gy;

    private float left(int x, int y){
        int b = Integer.MAX_VALUE;
        for(int i = 0; i < gx.length; i++) b = Math.min(b, Math.abs(gx[i] - x) + Math.abs(gy[i] - y));
        return b;
    }

    private void push(int id, float c, int par){
        if(c >= limit) return;
        if(stamp[id] == round && best[id] <= c) return;
        stamp[id] = round;
        best[id] = c;
        from[id] = par;
        int pos = id / 8;
        open.add(new long[]{(long)((c + left(pos % w, pos / w)) * 1000), id, Float.floatToIntBits(c)});
    }

    /** A bridge from b straight to a free tile; both ends must stay clean. */
    private void jump(int bx, int by, int back, float c, int par){
        if(bridge == null) return;
        for(int d = 0; d < 4; d++){
            if(d == back || dirty(bx, by, d)) continue;
            float under = 0;
            for(int r = 2; r <= range; r++){
                int x = bx + Geometry.d4x(d) * r, y = by + Geometry.d4y(d) * r;
                if(land != null && rent > 0){
                    //a field with a bridge over it is cut in two as well, only what lies in the ground there can still be won
                    int u = x - Geometry.d4x(d) + (y - Geometry.d4y(d)) * w;
                    if(g.in(x - Geometry.d4x(d), y - Geometry.d4y(d))) under += rent * land.cut(u);
                }
                if(!free(x, y)) continue;
                push(id(x, y, d, LANDED), c + 4f + r * 0.35f + under + hop + lay(x, y, -1) - 1f, par);
            }
        }
    }

    /** Whether a bridge end can hand over to what the line is meant for; an armored belt would refuse it from the side. */
    private boolean gives(int x, int y, int d){
        return fluid || g.flow().at(x + Geometry.d4x(d), y + Geometry.d4y(d)) == null || taken(bridge, x, y, d);
    }

    /** Whether a bridge end that was reached in direction d gives to its side s and nowhere else. */
    private boolean clean(int x, int y, int d, int s){
        for(int o = 0; o < 4; o++) if(o != s && o != (d + 2) % 4 && taken(bridge, x, y, o)) return false;
        return true;
    }

    /**
     * @param a where it comes from  @param b where it goes
     * @return the cheapest line, never null
     */
    Line route(Port a, Port b){
        closed(a, b);
        if(b.ends.isEmpty()) throw new CmdError("no free tile to end " + (fluid ? liquid.name : item.name) + " at " + b.name);
        for(Port.End e : a.ends) for(int x = -2; x <= 2; x++) for(int y = -2; y <= 2; y++) soft.add(e.x + x + (e.y + y) * w);
        for(Port.End e : b.ends) for(int x = -2; x <= 2; x++) for(int y = -2; y <= 2; y++) soft.add(e.x + x + (e.y + y) * w);
        Line l = null;
        for(int i = 0; i < 6; i++){
            Line n = search(a, b);
            IntSeq twice = crossing(n), own = touching(n);
            n.broken = twice.size;
            n.beside = own.size + besides(n);
            if(l == null || n.broken < l.broken || n.broken == l.broken && (n.beside < l.beside || n.beside == l.beside && n.cost < l.cost)) l = n;
            if(own.isEmpty() && twice.isEmpty()) break;
            //beside itself: make those places dearer and look again
            own.addAll(twice);
            for(int k = 0; k < own.size; k++) avoid.put(own.get(k), avoid.get(own.get(k), 0f) + 6f);
        }
        if(l.broken > 0) throw new CmdError("every way for " + (fluid ? liquid.name : item.name) + " from " + a.name + " to " + b.name + " would run into itself");
        return l;
    }

    /** Says no at once when one of the ends is walled in, instead of looking over half the map first. */
    private void closed(Port a, Port b){
        if(shut(a, b)) throw new CmdError("no way out from " + a.name + " for " + (fluid ? liquid.name : item.name) + ", everything around it is taken");
        if(shut(b, a)) throw new CmdError("no way in to " + b.name + " for " + (fluid ? liquid.name : item.name) + ", everything around it is taken");
    }

    private boolean shut(Port p, Port other){
        IntSet seen = new IntSet(), goal = new IntSet();
        for(Port.End e : other.ends) goal.add(e.x + e.y * w);
        IntQueue todo = new IntQueue();
        for(Port.End e : p.ends) if(free(e.x, e.y) && seen.add(e.x + e.y * w)) todo.addLast(e.x + e.y * w);
        while(todo.size > 0){
            int i = todo.removeFirst(), x = i % w, y = i / w;
            if(goal.contains(i) || seen.size > 900) return false;
            for(int d = 0; d < 4; d++) for(int r = 1; r <= Math.max(1, range); r++){
                int nx = x + Geometry.d4x(d) * r, ny = y + Geometry.d4y(d) * r;
                if(free(nx, ny) && seen.add(nx + ny * w)) todo.addLast(nx + ny * w);
            }
        }
        return true;
    }

    /** Places other lines still need: a way over them costs more. */
    Track shun(Seq<Port> ports, float price){
        for(Port p : ports) for(Port.End e : p.ends){
            //the tile itself and the one before it; the only one it has is nearly out of the question
            float share = p.only(g) == e ? price * 8f : price / Math.max(1, Math.min(p.ends.size, 4));
            shun(e.x, e.y, share);
            shun(e.x - Geometry.d4x(e.d), e.y - Geometry.d4y(e.d), share / 2f);
        }
        return this;
    }

    private void shun(int x, int y, float price){
        if(g.in(x, y)) avoid.put(x + y * w, Math.max(avoid.get(x + y * w, 0f), price));
    }

    private Line search(Port a, Port b){
        int states = w * h * 8;
        if(best.length < states){
            best = new float[states];
            from = new int[states];
            stamp = new int[states];
            price = new float[w * h * 5];
            priced = new int[w * h * 5];
        }
        round++;
        open = new PriorityQueue<>((p, q) -> Long.compare(p[0], q[0]));
        gx = new int[b.ends.size];
        gy = new int[b.ends.size];
        IntMap<Seq<Port.End>> goals = new IntMap<>();
        for(int i = 0; i < b.ends.size; i++){
            Port.End e = b.ends.get(i);
            gx[i] = e.x;
            gy[i] = e.y;
            goals.get(e.x + e.y * w, () -> new Seq<>(1)).add(e);
        }
        IntMap<Port.End> starts = new IntMap<>();
        for(Port.End e : a.ends){
            if(!free(e.x, e.y)) continue;
            Port.End old = starts.get(e.x + e.y * w);
            if(old != null && old.cost <= e.cost) continue;
            starts.put(e.x + e.y * w, e);
            for(int d = 0; d < 4; d++) if(d != (e.d + 2) % 4){
                float c = lay(e.x, e.y, d);
                //armor takes from a machine only straight from behind
                if(d != e.d && armored(e.x, e.y, d)) continue;
                if(c < Float.POSITIVE_INFINITY) push(id(e.x, e.y, d, LAID), e.cost + c + slow(e), -1);
            }
            jump(e.x, e.y, (e.d + 2) % 4, e.cost + 1f, -2 - (e.x + e.y * w));
        }
        if(open.isEmpty()) throw new CmdError("no clean free tile to start " + (fluid ? liquid.name : item.name) + " from " + a.name);

        int goal = -1, late = -1;
        float lateCost = 0;
        Port.End to = null, lateTo = null;
        int n = 0;
        while(!open.isEmpty()){
            if((++n & 255) == 0) Slow.breath();
            long[] top = open.poll();
            if(late >= 0 && top[0] / 1000f >= lateCost) break;
            int id = (int)top[1];
            float c = Float.intBitsToFloat((int)top[2]);
            if(stamp[id] != round || best[id] < c) continue;
            int k = id % 2, d = id / 2 % 4, pos = id / 8, x = pos % w, y = pos / w;
            Seq<Port.End> here = goals.get(pos);
            if(here != null){
                for(Port.End e : here) if(k == LAID && e.d == d && slow(e) > 0){
                    //a belt will do, but maybe a bridge gets here soon
                    if(late >= 0 && c + slow(e) >= lateCost) continue;
                    late = id;
                    lateCost = c + slow(e);
                    lateTo = e;
                }else if(k == LAID ? e.d == d : e.d != (d + 2) % 4 && clean(x, y, d, e.d) && gives(x, y, e.d)) to = e;
                if(to != null){
                    goal = id;
                    break;
                }
            }
            if(k == LAID) step(x, y, d, d, c, id);
            else{
                for(int s = 0; s < 4; s++) if(s != (d + 2) % 4 && clean(x, y, d, s)) step(x, y, s, d, c + (s == d ? 0f : bend), id);
                //or straight on to the next bridge
                jump(x, y, (d + 2) % 4, c - 1f, id);
            }
        }
        if(goal < 0 && late >= 0){
            goal = late;
            to = lateTo;
        }
        if(goal < 0) throw new CmdError("no clean way for " + (fluid ? liquid.name : item.name) + " from " + a.name + " to " + b.name);

        IntSeq chain = new IntSeq();
        int cur = goal, first = -1;
        while(true){
            chain.add(cur);
            int p = from[cur];
            if(p <= -2) first = -2 - p;
            if(p < 0) break;
            cur = p;
        }
        chain.reverse();
        Line l = new Line();
        l.item = item;
        l.liquid = liquid;
        if(!fluid) l.also = bits & ~Flow.bit(item);
        l.cost = best[goal];
        l.to = to;
        l.limit = speed(belt);
        int s0 = chain.first() / 8;
        l.from = starts.get(first >= 0 ? first : s0);
        for(int i = 0; i < chain.size; i++){
            int id = chain.get(i), d = id / 2 % 4, pos = id / 8, x = pos % w, y = pos / w;
            if(id % 2 == LAID){
                l.plans.add(new BuildPlan(x, y, d, armored(x, y, d) ? armor : belt));
                l.tiles++;
                continue;
            }
            int bx, by;
            if(i == 0){
                bx = first % w;
                by = first / w;
            }else{
                int p = chain.get(i - 1), pd = p / 2 % 4, pp = p / 8;
                boolean landed = p % 2 == LANDED;
                bx = pp % w + (landed ? 0 : Geometry.d4x(pd));
                by = pp / w + (landed ? 0 : Geometry.d4y(pd));
                if(landed){
                    //one long bridge: the end of the last one leads on
                    l.plans.peek().config = new Point2(x - bx, y - by);
                    l.plans.add(new BuildPlan(x, y, d, bridge));
                    l.tiles++;
                    l.bridges++;
                    continue;
                }
            }
            l.plans.add(new BuildPlan(bx, by, d, bridge, new Point2(x - bx, y - by)));
            l.plans.add(new BuildPlan(x, y, d, bridge));
            l.tiles += 2;
            l.bridges++;
        }
        for(int i = 0; i < chain.size; i++){
            int at = chain.get(i), was = i > 0 ? chain.get(i - 1) : at;
            if(at / 2 % 4 != was / 2 % 4) l.bends++;
            l.length += i > 0 ? Math.abs(at / 8 % w - was / 8 % w) + Math.abs(at / 8 / w - was / 8 / w) : 1;
        }
        if(!fluid) for(BuildPlan p : l.plans) if(laid(p) && g.belt(p.x, p.y, p.rotation, bits) == Grid.bundle) l.bundled++;
        //from the far end to the source, so that nothing runs before the way is complete, and a bridge's far end is
        //there before the near one, or the game would point it at the next bridge somebody builds
        l.plans.reverse();
        l.plans.addAll(l.from.with);
        l.plans.addAll(l.to.with);
        return l;
    }

    /** Plastanium lines stop for a moment after every load, and a belt loses more by that than a bridge with its buffer. */
    private float slow(Port.End e){
        return e.start != null && bridge != null ? 6f : 0f;
    }

    private void step(int x, int y, int s, int came, float c, int id){
        int nx = x + Geometry.d4x(s), ny = y + Geometry.d4y(s);
        if(!free(nx, ny)) return;
        for(int nd = 0; nd < 4; nd++) if(nd != (s + 2) % 4){
            float e = lay(nx, ny, nd);
            if(id % 2 == LANDED && nd != s && armored(nx, ny, nd)) continue;
            if(e < Float.POSITIVE_INFINITY) push(id(nx, ny, nd, LAID), c + e + (nd == s ? 0f : bend), id);
        }
        if(id % 2 == LAID) jump(nx, ny, (s + 2) % 4, c + 1f, id);
    }

    /** Tiles that the line wants twice, or where it gives to a part of itself that isn't next. */
    private IntSeq crossing(Line l){
        IntSeq bad = new IntSeq();
        IntMap<BuildPlan> on = new IntMap<>();
        for(BuildPlan p : l.plans) if(on.put(p.x + p.y * w, p) != null) bad.add(p.x + p.y * w);
        for(int i = 0; i < l.plans.size; i++){
            BuildPlan p = l.plans.get(i);
            if(p.block != bridge || p.config != null) continue;
            //the end of a bridge: what comes after it stands right before it in building order
            BuildPlan next = i > 0 ? l.plans.get(i - 1) : null;
            //a plan for a bridge keeps no direction, its near end stands right after it
            BuildPlan near = i + 1 < l.plans.size ? l.plans.get(i + 1) : p;
            int back = near.x == p.x ? near.y > p.y ? 1 : 3 : near.x > p.x ? 0 : 2;
            for(int s = 0; s < 4; s++) if(s != back){
                BuildPlan o = on.get(p.x + Geometry.d4x(s) + (p.y + Geometry.d4y(s)) * w);
                if(o != null && o != next && !(laid(o) && o.rotation == (s + 2) % 4) && !(o.block == bridge && o.config == null)) bad.add(o.x + o.y * w);
            }
        }
        return bad;
    }

    /** Tiles where the line lies beside itself, running along. */
    private IntSeq touching(Line l){
        IntSeq bad = new IntSeq();
        if(fluid) return bad;
        IntMap<BuildPlan> on = new IntMap<>();
        for(BuildPlan p : l.plans) if(laid(p)) on.put(p.x + p.y * w, p);
        for(BuildPlan p : l.plans) if(laid(p)) for(int s = 1; s <= 3; s += 2){
            BuildPlan o = on.get(p.x + Geometry.d4x((p.rotation + s) % 4) + (p.y + Geometry.d4y((p.rotation + s) % 4)) * w);
            if(o != null && (o.rotation - p.rotation) % 2 == 0){
                bad.add(p.x + p.y * w);
                break;
            }
        }
        return bad;
    }

    private int besides(Line l){
        int n = 0;
        if(!fluid) for(BuildPlan p : l.plans) if(laid(p) && g.belt(p.x, p.y, p.rotation, bits) == Grid.foreign) n++;
        return n;
    }

    /** Takes a line for granted, with what runs in it. */
    static void commit(Grid g, Line l){
        for(BuildPlan p : l.plans){
            if(l.item != null) g.carried.put(Point2.pack(p.x, p.y), Flow.bit(l.item) | l.also);
            else if(l.liquid != null) g.poured.put(Point2.pack(p.x, p.y), Grid.bit(l.liquid));
        }
        g.add(l.plans);
    }

    /** Tries with the rule about belts beside each other first, and only breaks it when there is no way otherwise. */
    static Line find(Grid g, Port a, Port b, Block belt){
        return find(g, a, b, belt, null);
    }

    /**
     * The way that spares the ground, unless it leads much further around than the short one: then the ground counts
     * less, and at last not at all.
     * @param keep places other lines still need
     */
    static Line find(Grid g, Port a, Port b, Block belt, @Nullable Seq<Port> keep){
        Line l = find(g, a, b, belt, keep, 1f);
        if(!Land.on || l.length <= Land.detour * apart(a, b) + Land.slack) return l;
        Line direct;
        try{
            direct = find(g, a, b, belt, keep, 0f);
        }catch(CmdError e){
            return l;
        }
        float most = Land.detour * direct.length + Land.slack;
        if(l.length <= most || direct.beside > l.beside) return l;
        Line half = find(g, a, b, belt, keep, 0.3f);
        return half.length <= most && half.beside <= direct.beside ? half : direct;
    }

    private static Line find(Grid g, Port a, Port b, Block belt, @Nullable Seq<Port> keep, float rent){
        CmdError no;
        try{
            return make(g, a, b, belt, keep, rent).route(a, b);
        }catch(CmdError e){
            no = e;
        }
        Track w = make(g, a, b, belt, keep, rent);
        w.strict = false;
        try{
            return w.route(a, b);
        }catch(CmdError e){
            throw no;
        }
    }

    private static Track make(Grid g, Port a, Port b, Block belt, @Nullable Seq<Port> keep, float rent){
        Item i = b.item != null ? b.item : a.item;
        Liquid l = b.liquid != null ? b.liquid : a.liquid;
        Track w = i != null ? new Track(g, i, belt) : new Track(g, l, belt);
        //a way that takes four times the distance is no way, and looking over the whole map for it takes seconds
        w.limit = Math.min(700f, 60f + 3.5f * apart(a, b)) * (Land.on && rent > 0 ? 1.6f : 1f);
        w.rent = rent;
        w.hop = Land.on ? Land.hop * rent : 0f;
        if(keep != null) w.shun(keep, 6f);
        w.bits |= a.also;
        return w;
    }

    /** Tiles between the closest ends of two ports. */
    static int apart(Port a, Port b){
        int m = Integer.MAX_VALUE;
        for(Port.End e : a.ends) for(Port.End f : b.ends) m = Math.min(m, Math.abs(e.x - f.x) + Math.abs(e.y - f.y));
        return m == Integer.MAX_VALUE ? 0 : m;
    }
}
