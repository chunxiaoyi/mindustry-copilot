package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/** One thing that could be built next. It looks for its place a little at a time and then knows what it costs and what it changes. */
abstract class EconStep{
    final Econ e;
    /** the same key is the same idea */
    final String key;
    /** what it is meant to give more of */
    final Item item;
    String what;
    final Seq<BuildPlan> plans = new Seq<>();
    /** why it can't be done, null when it can */
    @Nullable String fail;
    /** the blueprint and where it would stand, null for anything else */
    @Nullable String at;
    /** its belts were looked at with it in place, and nothing would mix or jam */
    boolean clean;
    /** tiles beside the core it would use, and what goes through there */
    final Seq<Point2> mouths = new Seq<>();
    final Seq<String> asks = new Seq<>();
    /** seconds until the first items arrive once it stands */
    float delay;
    /** power a second it takes from the main grid, or adds to it */
    float needs, gives;
    /** what it would take to try at all, when it failed for want of it */
    @Nullable ItemSeq lack;
    /** there is no grid yet that could carry it */
    boolean loose;
    ItemSeq cost;
    boolean done;

    EconStep(Econ e, String key, Item item, String what){
        this.e = e;
        this.key = key;
        this.item = item;
        this.what = what;
    }

    /** Goes on looking. @return true when it is over, with plans or with a reason in {@link #fail} */
    abstract boolean search(long until);

    /** Adds what it changes to a table. */
    abstract void apply(EconModel m);

    /** Adds the groups of the table that it changes. */
    void touches(EconModel m, IntSet groups){}

    boolean fails(String why){
        if(fail == null) fail = why;
        plans.clear();
        return true;
    }

    /** Where the belt it joins ends at the core, -1 for a way of its own. */
    int joins(){
        return -1;
    }

    /** What it adds of its item a minute. */
    float gain(){
        return 0;
    }

    boolean allowed(){
        return !mouths.contains(p -> !e.granted.contains(Point2.pack(p.x,p.y)) &&
            !(mouths.size==1 && Auto.board.freeMouth(p.x,p.y)));
    }

    void finish(){
        cost = Plan.cost(plans);
        delay = 5f + plans.count(p -> p.block instanceof Conveyor) / 8f;
    }

    /** Remembers the cheapest thing it could not even start with. */
    void lacks(Block b){
        ItemSeq c = new ItemSeq();
        for(ItemStack s : b.requirements) c.add(s.item, Math.round(s.amount * 4 * state.rules.buildCostMultiplier));
        if(lack == null || c.total < lack.total) lack = c;
    }

    /** The belt that costs least. */
    static @Nullable Conveyor cheap(){
        Conveyor c = null;
        for(Block b : content.blocks()) if(b instanceof Conveyor x && !(b instanceof ArmoredConveyor) && Plan.available(b) == null && (c == null || b.buildTime < c.buildTime)) c = x;
        return c;
    }

    /** Ties the machines of a draft to the main grid. @return false when no wire gets there */
    boolean wire(Seq<BuildPlan> l, EconGround.Over over, float use){
        needs = use;
        loose = false;
        Seq<Seq<BuildPlan>> eat = EconSite.tied(l);
        if(eat.isEmpty()) return true;
        if(e.main() == null){
            //the first grid there is
            loose = use > 1;
            return true;
        }
        Seq<BuildPlan> w = EconSite.wire(e.ground, over, eat, use, e.main());
        if(w == null) return false;
        l.addAll(w);
        return true;
    }

    private @Nullable IntSet tiles;

    /** Whether both can stand: two ideas often want the same patch of ore. Belts and wires don't count, the later one is laid out anew by then. */
    boolean apart(EconStep o){
        if(o.tiles().size < tiles().size) return o.apart(this);
        var it = tiles.iterator();
        while(it.hasNext) if(o.tiles.contains(it.next())) return false;
        return true;
    }

    private IntSet tiles(){
        if(tiles == null){
            tiles = new IntSet();
            for(BuildPlan p : plans) if(!EconFlow.moves(p.block) && !(p.block instanceof PowerNode)) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) tiles.add(Point2.pack(x, y));
        }
        return tiles;
    }

    // ---- belts ----

    static @Nullable Conveyor belt(float rate){
        return belt(rate, b -> true);
    }

    /** The slowest belt that carries this much, or the fastest there is. */
    static @Nullable Conveyor belt(float rate, arc.func.Boolf<Block> may){
        Conveyor best = null;
        for(Block b : content.blocks()) if(b instanceof Conveyor c && Plan.available(b) == null && !(b instanceof ArmoredConveyor) && may.get(b)){
            if(best == null) best = c;
            else if(EconBooks.carries(best) < rate ? c.displayedSpeed > best.displayedSpeed : EconBooks.carries(c) >= rate && c.displayedSpeed < best.displayedSpeed) best = c;
        }
        return best;
    }

    /** The bridge lines may use, null when the core has nothing to make bridges from. */
    @Nullable ItemBridge hops(){
        ItemBridge b = bridge();
        return b == null || !e.payable(b) ? null : b;
    }

    static @Nullable ItemBridge bridge(){
        ItemBridge best = null;
        for(Block b : content.blocks()) if(b instanceof ItemBridge i && b.hasItems && !(b instanceof mindustry.world.blocks.liquid.LiquidBridge) && b.consPower == null && Plan.available(b) == null && (best == null || i.buildTime < best.buildTime)) best = i;
        return best;
    }

    /** Rows of drills that fill one belt together: the first runs to where it is wanted, the others into the first. */
    static final class Feeder{
        final Econ e;
        final EconSite.Dig dig;
        final Conveyor belt;
        final float need;
        final IntIntMap goals;
        final EconGround.Over over;
        final Seq<BuildPlan> plans = new Seq<>();
        final Seq<EconSite.Row> left;
        float got, first;
        /** where the first one ends */
        @Nullable Point2 end;
        int rows, drills;
        private @Nullable EconGround.Field field;
        /** a row whose every way ran into itself; it gets a search of its own, which knows what the row takes up */
        private @Nullable EconSite.Row alone;

        private final @Nullable ItemBridge hop;
        /** Existing blueprint and outlet, only for optional extra raw supply. */
        private @Nullable Seq<BuildPlan> plant;

        Feeder(Econ e, EconSite.Dig dig, Conveyor belt, @Nullable ItemBridge hop, float need, IntIntMap goals, EconGround.Over over){
            this.e = e;
            this.hop = hop;
            this.dig = dig;
            this.belt = belt;
            this.need = need;
            this.goals = goals;
            this.over = over;
            left = new Seq<>(dig.rows);
        }

        /** @return true when it is over; {@link #got} says how much it brings */
        boolean step(long until){
            while(rows < 5 && got < need * (plant==null?0.95f:1f)){
                if(field == null){
                    left.removeAll(o -> o.plans.contains(this::hits));
                    if(left.isEmpty()) break;
                    field = e.ground.new Field(dig.item, belt, hop, rows == 0 ? goals : beside(), alone == null ? over : over.with(alone));
                    for(EconSite.Row o : left) if(alone == null || o == alone) for(int k = 0; k < 2; k++){
                        o.flow(k == 0, belt);
                        field.starts.add(EconGround.Field.state(o.last, e.ground.w));
                    }
                }
                if(!field.step(until)) return false;
                EconSite.Row best = null, stuck = null;
                Seq<BuildPlan> way = null;
                float most = 0;
                BuildPlan out = null;
                for(EconSite.Row o : left) for(int k = 0; k < 2; k++){
                    Slice.breathe();
                    o.flow(k == 0, belt);
                    float far = field.length(o.last);
                    if(far < 0) continue;
                    float per = Math.min(need - got, o.rate) / (3600f + far * belt.buildTime + EconRate.effort(o.plans));
                    if(per <= most) continue;
                    Seq<BuildPlan> l = field.path(o.last);
                    if(crosses(o, l)){
                        if(stuck == null) stuck = o;
                        continue;
                    }
                    most = per;
                    best = o;
                    way = l;
                    out = o.last;
                }
                if(best == null && Econ.trace != null) Econ.trace.get("no way for " + dig.item.name + " from " + left.size + " rows, looked at " + field.seen + " after " + rows);
                field = null;
                if(best == null && (alone != null || stuck != null)){
                    //the search ended at a row that is in its own way, before it came to the others. When there is no way around it either, they get their turn
                    if(alone != null) left.remove(alone, true);
                    alone = alone == null ? stuck : null;
                    continue;
                }
                alone = null;
                //a far little patch is no help
                if(best == null || plant==null && rows > 0 && most < first * 0.2f) break;
                best.flow(out.rotation < 2, belt);
                if(rows == 0){
                    first = most;
                    BuildPlan p = way.isEmpty() ? best.last : way.peek();
                    end = new Point2(p.x, p.y);
                }
                Seq<BuildPlan> l = new Seq<>();
                for(BuildPlan p : best.plans) l.add(new BuildPlan(p.x, p.y, p.rotation, p.block));
                l.addAll(way);
                if(plant!=null && rows>0){
                    Seq<BuildPlan> base=plant.copy().addAll(plans);
                    float previous=e.waitFor(Plan.cost(base));
                    float extraWait=Math.max(0,e.waitFor(Plan.cost(base.addAll(l)))-previous);
                    float extraTime=(EconRate.effort(l)/e.speed()+extraWait)/60f;
                    int local=best.drills*(dig.drill.size+2);
                    if(!topUp(got,need,best.rate,extraTime,plans.size,way.size,local)) break;
                }
                rows++;
                drills += best.drills;
                got += best.rate;
                plans.addAll(l);
                over.add(l);
                // Boost the row before buying a second field. This feed is only
                // viable if its pump, pipe and the complete outlet all fit together.
                if(got<need && e.payable(Blocks.mechanicalPump) && e.payable(Blocks.conduit)){
                    for(BuildPlan q:l) if(q.block instanceof Drill d){
                        if(got>=need) break;
                        Seq<BuildPlan> water=DrillFlow.water(d,q.x,q.y,plans);
                        if(water==null || water.contains(p -> over.taken.contains(Point2.pack(p.x,p.y)) ||
                            over.beside.contains(Point2.pack(p.x,p.y)))) continue;
                        int count=Plan.oreCount(d,q.x,q.y,dig.item);
                        float extra=EconRate.digs(d,dig.item,count,true)-EconRate.digs(d,dig.item,count,false);
                        if(extra<=0) continue;
                        got+=extra;
                        plans.addAll(water);
                        over.add(water);
                    }
                }
                left.remove(best, true);
            }
            got = Math.min(got, need);
            return true;
        }

        /** Value only the usable increment. Prefer filling a nearby shortfall.
         * Beyond the local drill connections, allow twice the existing
         * footprint per additional item, and recover construction in ten minutes. */
        static boolean topUp(float got,float need,float more,float seconds,int built,int route,int local){
            float extra=Math.min(need-got,more);
            if(extra<=0 || seconds*(got+extra)>=600f*extra) return false;
            return route<=local || (route-local)*got<=2f*built*extra;
        }

        /** Whether the way out of a row runs into the row itself. */
        private boolean crosses(EconSite.Row o, Seq<BuildPlan> way){
            EconGround.Over own = new EconGround.Over();
            own.add(o.plans);
            for(int i = 0; i < way.size; i++){
                int k = Point2.pack(way.get(i).x, way.get(i).y);
                if(own.taken.contains(k) || i > 0 && own.beside.contains(k)) return true;
            }
            return false;
        }

        private boolean hits(BuildPlan b){
            for(int x = Plan.lo(b.block, b.x); x <= Plan.hi(b.block, b.x); x++) for(int y = Plan.lo(b.block, b.y); y <= Plan.hi(b.block, b.y); y++) if(over.taken.contains(Point2.pack(x, y)) || over.beside.contains(Point2.pack(x, y))) return true;
            return false;
        }

        /** Tiles from which a belt can run into the ones already laid. */
        private IntIntMap beside(){
            IntIntMap m = new IntIntMap();
            EconGround g = e.ground;
            for(BuildPlan q : plans) if(q.block instanceof Conveyor) for(int d = 0; d < 4; d++){
                int x = q.x - Geometry.d4x(d), y = q.y - Geometry.d4y(d), k = Point2.pack(x, y);
                if(d == (q.rotation + 2) % 4 || !g.in(x, y) || !g.free[x + y * g.w] || over.taken.contains(k) || (g.beside[x + y * g.w] & EconGround.BELT) != 0) continue;
                m.put(k, m.get(k, 0) | 1 << d);
            }
            return m;
        }
    }

    /** More drills for a line that is short, or a new line to the core. */
    static final class Mine extends EconStep{
        final @Nullable EconBooks.Line line;
        final float need;
        private final Seq<Drill> kinds = new Seq<>();
        private int k, cut;
        private EconSite.Dig dig;
        private @Nullable Feeder feed;
        private Econ.Ends ends;
        private Conveyor belt;
        private float value, power;
        float rate;
        private boolean over;
        /** only as many drills as the core can pay for right now */
        final boolean small;
        /** or can pay for within so many minutes */
        private final float soon;

        Mine(Econ e, Item item, @Nullable EconBooks.Line line, float need, boolean small){
            this(e, item, line, need, small ? 0 : -1);
        }

        Mine(Econ e, Item item, @Nullable EconBooks.Line line, float need, float soon){
            super(e, (soon < 0 ? "mine " : soon == 0 ? "start " : "extend ") + item.name + (line == null ? " core" : " " + line.nodes.size + "/" + (line.eaters.any() ? line.eaters.first().b.tile.x + "," + line.eaters.first().b.tile.y : line.into.any() ? line.into.first().x + "," + line.into.first().y : "")), item, "");
            this.soon = soon;
            this.line = line;
            this.need = need;
            small = soon >= 0;
        }

        /** What it can go for with one kind of drill. */
        private float want(Drill d){
            float w = Math.min(need, EconBooks.carries(belt));
            return small ? Math.min(w, EconRate.digs(d, item, d.size * d.size, false) * (e.now(d, soon) >> cut)) : w;
        }

        @Override
        boolean search(long until){
            if(belt == null){
                belt = small ? cheap() : belt(need, e::payable);
                if(belt == null) return fails("no belt that can be paid");
                for(Block b : content.blocks()) if(b instanceof Drill d && d.tier >= item.hardness && Plan.available(d) == null) if(e.payable(d)) kinds.add(d);
                else lacks(d);
                //what digs most for the time it takes to build
                kinds.sort(d -> -EconRate.digs(d, item, d.size * d.size, false) / d.buildTime);
                if(kinds.size > 3) kinds.truncate(3);
                if(kinds.isEmpty()) return fails("no drill for " + item.name + " that can be paid");
                ends = line == null ? e.mouths(item) : e.joins(line, Math.min(need, EconBooks.carries(belt)) * 0.4f);
                if(ends.goals.size == 0) return fails(line == null ? "no free side at the core" : "no belt of its line has room");
            }
            for(; k < kinds.size; k++){
                float want = want(kinds.get(k));
                if(want <= 0){
                    cut = 0;
                    continue;
                }
                if(dig == null) dig = new EconSite.Dig(e.ground, item, kinds.get(k), belt, want, ends.points, e.dangers);
                if(!dig.step(until)) return false;
                if(dig.rows.any()){
                    if(feed == null) feed = new Feeder(e, dig, belt, over ? bridge() : hops(), want, ends.goals, new EconGround.Over());
                    if(!feed.step(until)) return false;
                    if(feed.rows > 0 && !take(kinds.get(k)) && small && cut < 6){
                        //the belts were too much: fewer drills leave more for them
                        cut++;
                        k--;
                    }else cut = 0;
                }
                dig = null;
                feed = null;
            }
            if(plans.isEmpty() && !small && !over && hops() == null){
                //with bridges, and with what they are made of in the bill
                over = true;
                k = 0;
                return search(until);
            }
            if(plans.isEmpty()) return fails(small ? "not even a small one can be paid" : "no " + item.name + " ore that belts can reach");
            needs = power;
            finish();
            return true;
        }

        /** @return false when it can't be paid or powered */
        private boolean take(Drill d){
            Seq<BuildPlan> l = new Seq<>(feed.plans);
            if(Auto.board.managed && !compact(l,feed.end)) return false;
            float use = -Math.min(0, EconRate.of(d, 1f, null, 0, false).power) * feed.drills;
            if(use > 0 && (use > e.spare || !wire(l, feed.over, use) || loose)) return false;
            if(small && e.waitFor(Plan.cost(l)) > 60 * 60 * (0.3f + soon)) return false;
            float got = Math.min(feed.got, ends.room.get(Point2.pack(feed.end.x, feed.end.y), EconBooks.carries(belt)));
            float v = got / (e.waitFor(Plan.cost(l)) + EconRate.effort(l) / e.speed() + 1200f) * Math.min(1f, 0.25f + got / need);
            if(plans.any() && v <= value) return true;
            value = v;
            rate = got;
            power = use;
            plans.clear();
            plans.addAll(l);
            mouths.clear();
            asks.clear();
            if(line == null){
                mouths.add(feed.end);
                asks.add(item.name + " in at " + feed.end.x + "," + feed.end.y);
            }
            BuildPlan at = l.first();
            what = feed.drills + " " + d.name + " on " + item.name + " @ " + at.x + "," + at.y + " +" + Budget.amount(got) + "/min" + (line == null ? " to the core" : line.eaters.any() ? " for " + line.eaters.first().b.block.name : " into the " + item.name + " belt");
            return true;
        }

        /** Allow a shared trunk plus local connections per drill. Compare the
         * built footprint with the furthest drill, not with a fixed map radius. */
        static boolean compact(Seq<BuildPlan> plans,Point2 end){
            int far=0, local=0, transport=0;
            for(BuildPlan p:plans){
                if(p.block instanceof Drill){
                    far=Math.max(far,Math.abs(p.x-end.x)+Math.abs(p.y-end.y));
                    local+=p.block.size+2;
                }else if(p.block instanceof Conveyor || p.block instanceof ItemBridge) transport++;
            }
            return transport<=far*1.6f+local+8;
        }

        @Override
        float gain(){
            return rate;
        }

        @Override
        int joins(){
            return line == null || line.into.isEmpty() ? -1 : Point2.pack(line.into.first().x, line.into.first().y);
        }

        @Override
        void touches(EconModel m, IntSet groups){
            EconModel.Pool p = line == null ? null : m.pool(line);
            if(p != null) groups.add(p.group);
        }

        @Override
        void apply(EconModel m){
            EconModel.Pool p = line == null ? null : m.pool(line);
            if(p == null){
                p = new EconModel.Pool(item);
                p.cap = EconBooks.carries(belt);
                m.pools.add(p);
            }
            EconModel.Unit u = new EconModel.Unit();
            u.out.add(p);
            u.makes.add(rate);
            m.units.add(u);
        }
    }

    /** Nodes to machines that stand without any grid. */
    static final class Wire extends EconStep{
        final Seq<EconBooks.Mach> machs;

        Wire(Econ e, Item item, Seq<EconBooks.Mach> machs){
            super(e, "wire " + machs.first().b.pos(), item, "");
            this.machs = machs;
        }

        @Override
        boolean search(long until){
            float use = machs.sumf(m -> -m.full.power);
            Seq<Seq<BuildPlan>> l = new Seq<>();
            ObjectMap<mindustry.world.blocks.power.PowerGraph, Seq<BuildPlan>> by = new ObjectMap<>();
            for(EconBooks.Mach m : machs) by.get(m.b.power.graph, Seq::new).add(new BuildPlan(m.b.tile.x, m.b.tile.y, m.b.rotation, m.b.block));
            for(var g : by.values()) l.add(g);
            Seq<BuildPlan> w = e.main() == null ? null : EconSite.wire(e.ground, new EconGround.Over(), l, use, e.main());
            if(w == null || w.isEmpty()) return fails("no grid with " + Budget.amount(use) + "/s to spare in reach");
            needs = use;
            plans.addAll(w);
            what = w.size + " nodes to " + machs.size + " " + machs.first().b.block.name + " without power @ " + machs.first().b.tile.x + "," + machs.first().b.tile.y;
            finish();
            return true;
        }

        @Override
        void touches(EconModel m, IntSet groups){
            for(EconModel.Unit u : m.units) if(u.mach != null && machs.contains(u.mach, true)) groups.add(u.group);
        }

        @Override
        void apply(EconModel m){
            for(EconModel.Unit u : m.units) if(u.mach != null && machs.contains(u.mach, true)){
                u.able = Math.max(u.able, 1f - u.mach.lost[EconBooks.DRY] - u.mach.lost[EconBooks.OFF]);
                u.fixed = -1;
                u.odd = 1;
            }
        }
    }

    /** A blueprint with its belts and wires. */
    static final class Make extends EconStep{
        @Nullable EconUpgrade.Quote upgrade;
        private @Nullable BridgeIntake bridges;
        private @Nullable BridgeIntake.Lane trial;
        @Nullable BridgeIntake.Lane terminal;
        @Nullable EconBooks.Line joinedLine(){ return join; }
        final EconPrint p;
        private final Seq<EconSite.Dig> digs = new Seq<>();
        private final Seq<Econ.Ends> takes = new Seq<>();
        private Econ.Ends ends;
        private EconSite.Fit fit;
        private EconGround.ReturnPath entrance;
        private int stage, s, port;
        private Conveyor belt;
        private @Nullable EconBooks.Line join, fallback;
        private float joinRate;
        private EconGround.Road road;
        private @Nullable EconGround.Field field;
        private Seq<BuildPlan> taps;
        private @Nullable Feeder feeder;
        private EconGround.Over over;
        private Seq<BuildPlan> draft, bounds;
        /** which belt had no way, for the last place that was tried */
        private String stuck = "";
        private final Seq<String> parts = new Seq<>();
        private float[] feed;
        /** share of full speed its belts allow, and what leaves it a minute */
        float share = 1, rate;
        /** what gets away from the place that is being tried; rate belongs to the best one so far */
        private float away;
        private float best, needed;
        private boolean apart;
        private float[] fed;
        private boolean[] core;
        private final int from;
        // A payable surplus is not proof that an unloader still fits after
        // routing the product. Retry only the inputs whose taps actually
        // failed, once per outlet choice, using the normal mine search.
        private final IntSet blockedTaps = new IntSet();
        private boolean localRetry;
        static final boolean deliveryEnabled=Boolean.parseBoolean(System.getProperty("claudectl.deliveryB", "true"));
        private final boolean deliveryB;
        private int outlets, collisions;
        private final IntSet footprint=new IntSet();
        void surveyTrace(){
            if(item==null) return;
            Auto.log("industry","survey",item.name+" "+p.w+"x"+p.h+
                " ends="+(ends==null?0:ends.goals.size)+" fits="+(fit==null?0:fit.fits)+
                " noRoute="+(fit==null?0:fit.noRoute)+" spots="+(fit==null?0:fit.spots.size)+
                " routed="+outlets+" collisions="+collisions+" retry="+localRetry+" ports="+mouths.size+" allowed="+allowed()+
                " net="+(int)e.income[item.id]+" gain="+(int)gain()+" grid="+(int)e.spare+"/"+(int)needs+
                " loose="+loose+" result="+(fail!=null?fail:e.lacks(this)!=null?e.lacks(this):"ok"));
        }

        /** @param item what it is built for, null for power */
        Make(Econ e, EconPrint p, @Nullable Item item){
            super(e, "make " + p.name, item, p.name);
            this.p = p;
            from = p.out.indexOf(q -> q.item == item);
            deliveryB=from>=0 && Auto.board.managed && deliveryEnabled;
        }

        /** What a player who is asked for one way in would rather give as a way out too: an item the core gets more of than it needs. */
        private boolean fromCore(Item i, float need,boolean fallback){
            // Prefer local ore unless the core has a comfortable surplus.
            // No local deposit: a modest shortfall need not cancel a plant.
            return i!=Items.sand && e.income[i.id]>=need*(fallback ? 0.8f : 1.2f)
                && player.team().core().items.get(i)>e.little;
        }

        private float load(float dug,float outlet,int ready){
            return ProductionLoad.fraction(p,from,dug,outlet,EconBooks.carries(belt),feed,ready);
        }

        @Override
        boolean search(long until){
            if(stage == 0){
                float out = from < 0 ? 0 : p.out.get(from).rate * p.out.get(from).share;
                belt = belt(Math.max(out, p.in.isEmpty() ? 0 : p.in.max(q -> q.rate).rate), e::payable);
                if(belt == null) return fails("no belt that can be paid");
                for(BuildPlan b : p.plans){
                    String no = Plan.available(b.block);
                    if(no != null) return fails(no);
                }
                gives = Math.max(0, p.rate.power);
                if(from < 0){
                    ends = new Econ.Ends();
                    ends.points.addAll(e.main() == null ? e.sides() : e.grid());
                }else{
                    //its own kind of line first, a free side of the core has to be asked for
                    float least = ProductionLoad.output(p,item,EconBooks.carries(belt)) * 0.4f;
                    if(!(least>0)) return fails("no working outlet for "+item.name);
                    join = e.books.lines.find(o -> o.item == item && o.into.any() && !o.mixed && e.joins(o, least).goals.size > 0);
                    // A successor must still deliver after retiring the workshop.
                    // Prefer a separate inlet for it, and leave ammo trunks alone.
                    if(Auto.board.managed && join!=null && (join.ammo || EconUpgrade.replacement(join,out)) &&
                        e.mouths(item).points.contains(v->Auto.board.freeMouth(v.x,v.y))){
                        fallback=join;
                        joinRate=least;
                        join=null;
                    }
                    ends = join != null ? e.joins(join, least) : e.mouths(item);
                    if(ends.goals.size == 0 && !bridgeEnds()) return fails("no way into the core for " + item.name);
                }
                feed = new float[p.in.size];
                core = new boolean[p.in.size];
                stage = 1;
            }
            if(stage == 1){
                if(Auto.board.managed && from>=0 && join==null){
                    var bridge=bridge();
                    entrance=e.ground.entrance(item,ends,bridge==null?0:bridge.range);
                    if(!entrance.step(until)) return false;
                }else entrance=null;
                //where each input could come from
                while(digs.size < p.in.size){
                    EconPrint.Port q = p.in.get(digs.size);
                    float need = q.rate*load(1f,EconBooks.carries(belt),0);
                    if(!(need>0)) return fails("no working inlet for "+q.item.name);
                    if(!(localRetry && blockedTaps.contains(digs.size)) && fromCore(q.item, need,false)){
                        core[digs.size] = true;
                        digs.add((EconSite.Dig)null);
                        continue;
                    }
                    Drill d = null;
                    float most = 0;
                    for(Block b : content.blocks()) if(b instanceof Drill x && x.tier >= q.item.hardness && Plan.available(x) == null && e.payable(x)){
                        float v = EconRate.digs(x, q.item, x.size * x.size, false) / x.buildTime;
                        if(v > most){
                            most = v;
                            d = x;
                        }
                    }
                    if(d == null){
                        if(fromCore(q.item,need,true)){
                            core[digs.size]=true;
                            digs.add((EconSite.Dig)null);
                            continue;
                        }
                        for(Block b : content.blocks()) if(b instanceof Drill x && x.tier >= q.item.hardness && Plan.available(x) == null) lacks(x);
                        return fails("nothing brings " + q.item.name);
                    }
                    digs.add(new EconSite.Dig(e.ground, q.item, d, belt, need, ends.points, e.dangers));
                }
                for(int i=0;i<digs.size;i++){
                    EconSite.Dig d=digs.get(i);
                    if(d==null) continue;
                    if(!d.step(until)) return false;
                    if(!d.alternatives && Auto.board.managed && Auto.board.supply.sources!=null){
                        d.alternatives=true;
                        Auto.board.supply.sources.get(d);
                    }
                    if(d.rows.isEmpty()){
                        if(!fromCore(d.item,d.need,true)) return fails("no " + d.item.name + " to dig for it");
                        core[i]=true;
                        digs.set(i,null);
                    }
                }
                Seq<Point2> sides = e.sides();
                fit = new EconSite.Fit(e.ground, p, e.dangers, x -> {
                    float far = from < 0 ? near(x, x.t.plans.first(), ends.points) : near(x, x.t.out.get(from).at, ends.points);
                    if(entrance!=null){
                        int distance=entrance.outward(x.t.out.get(from).at,x.x,x.y);
                        if(distance==0) return Float.POSITIVE_INFINITY;
                        far=Math.max(far,distance);
                    }
                    for(int i = 0; i < x.t.in.size; i++) far += digs.get(i) == null ? near(x, x.t.in.get(i).at, sides) : rows(x, x.t.in.get(i).at, digs.get(i));
                    return far;
                });
                stage = 2;
            }
            if(stage == 2){
                if(!fit.step(until)) return false;
                if(fit.spots.isEmpty() && fit.fits==0 && Auto.board.managed && p.digging.isEmpty())
                    Auto.board.territory.wantSite(p.w,p.h);
                if(fit.spots.isEmpty()){
                    if(fit.noRoute>0) stuck=item.name+" out of it";
                    else return fails(fit.fits == 0 ? "no " + p.w + "x" + p.h + " tiles free" + (p.digging.isEmpty() ? "" : " on " + p.digging.values().toSeq().first().name) : "every place for it lies under enemy guns");
                }
                stage = 3;
            }
            for(; s < Math.min(Auto.board.managed && from>=0 ? 10 : 4, fit.spots.size); s++){
                EconSite.Spot x = fit.spots.get(s);
                if(draft == null){
                    if(e.barred.contains(place(x))) continue;
                    draft = x.plans();
                    over = new EconGround.Over();
                    IntIntMap inlets=deliveryB ? new IntIntMap() : null;
                    for(var q : x.t.in){
                        int cell=Point2.pack(q.at.x + x.x, q.at.y + x.y);
                        over.taken.add(cell);
                        if(inlets!=null && q.at.block instanceof Conveyor) inlets.put(cell,q.at.rotation);
                    }
                    over.add(draft,inlets);
                    if(from >= 0) for(var q : x.t.out.get(from).run) over.taken.add(Point2.pack(q.x + x.x, q.y + x.y));
                    port = from < 0 ? 0 : -1;
                    feeder = null;
                    bounds = new Seq<>();
                    parts.clear();
                }
                Boolean ok = connect(x, until);
                if(ok == null) return false;
                if(ok) judge(x);
                draft = null;
                road = null;
                field = null;
                feeder = null;
                //two that work are enough to choose from
                if(plans.any() && s >= 1) break;
            }
            boolean retry = !localRetry && blockedTaps.size>0;
            if(plans.isEmpty() && (retry || fallback!=null || bridgeEnds())){
                // A free mouth need not be reachable. Expanding into an
                // existing line is safe only at its checked spare throughput.
                if(!retry && fallback!=null){
                    join=fallback;
                    fallback=null;
                    ends=e.joins(join,joinRate);
                    if(ends.goals.size==0 && !bridgeEnds()) return fails("no room left on "+item.name+" line");
                }
                localRetry=retry;
                if(!retry) blockedTaps.clear();
                s=0;
                stage=1;
                digs.clear();
                core=new boolean[p.in.size];
                feed=new float[p.in.size];
                return false;
            }
            if(plans.isEmpty() && collisions>0) return fails("overlapping or occupied layout after routing "+item.name);
            if(plans.isEmpty()) return fails(stuck.isEmpty() ? "the best places for it were all refused" : "no way for " + stuck + ", " + fit.fits + " places");
            needs = needed;
            loose = apart;
            finish();
            if(Auto.board.managed && terminal==null) upgrade=EconUpgrade.compare(e,this);
            return true;
        }

        // Use phase fabric and extra power only after ordinary entrances and
        // existing belt merges have failed. The same Fit/Road still runs.
        private boolean bridgeEnds(){
            if(from<0 || bridges!=null || (bridges=BridgeIntake.find(e,item,belt))==null) return false;
            ends=bridges.ends;
            join=fallback=null;
            return true;
        }

        private String place(EconSite.Spot x){
            return p.name + "@" + x.x + "," + x.y + "/" + x.t.rot;
        }

        private boolean tapFailed(){
            if(deliveryB && !localRetry)
                blockedTaps.add(port);
            return false;
        }

        private float near(EconSite.Spot x, BuildPlan p, Seq<Point2> l){
            float far = 999;
            for(Point2 o : l) far = Math.min(far, Math.abs(p.x + x.x - o.x) + Math.abs(p.y + x.y - o.y));
            return far;
        }

        private float rows(EconSite.Spot x, BuildPlan p, EconSite.Dig d){
            float far = 999;
            for(EconSite.Row o : d.rows) far = Math.min(far, Math.abs(p.x + x.x - o.cx()) + Math.abs(p.y + x.y - o.cy()));
            return far;
        }

        /** @return null while it goes on */
        private @Nullable Boolean connect(EconSite.Spot x, long until){
            if(port == -1){
                EconPrint.Port q = x.t.out.get(from);
                BuildPlan o = new BuildPlan(q.at.x + x.x, q.at.y + x.y, q.at.rotation, belt);
                if(road == null){
                    if(!e.ground.in(o.x, o.y) || !e.ground.free[o.x + o.y * e.ground.w]) return false;
                    for(BuildPlan b : q.run) if(!e.ground.in(b.x + x.x, b.y + x.y) || !e.ground.free[b.x + x.x + (b.y + x.y) * e.ground.w]) return false;
                    stuck = item.name + " out of it";
                    road = e.ground.new Road(item, belt, bridge(), o, ends.goals, over);
                }
                if(!road.step(until)) return null;
                if(road.path == null){
                    if(Econ.trace != null) Econ.trace.get("no way out for " + item.name + " from " + o.x + "," + o.y + " to " + ends.goals.size + " ends, pops " + road.pops);
                    return false;
                }
                if(bridges!=null && (trial=bridges.connect(road.path))==null) return false;
                outlets++;
                for(BuildPlan b : q.run) draft.add(new BuildPlan(b.x + x.x, b.y + x.y, b.rotation, belt));
                draft.add(o);
                draft.addAll(road.path);
                over.add(Seq.with(o));
                over.add(road.path);
                BuildPlan end = road.path.isEmpty() ? o : road.path.peek();
                away=ProductionLoad.lane(ends.room.get(Point2.pack(end.x,end.y),EconBooks.carries(belt)),road.path);
                if(!(load(x.dug,away,0)>0)) return false;
                if(join == null && trial == null) bounds.add(new BuildPlan(end.x, end.y, 0, null, item.name + " in at " + end.x + "," + end.y));
                road = null;
                port = 0;
            }
            while(port < x.t.in.size){
                EconPrint.Port q = x.t.in.get(port);
                BuildPlan to = new BuildPlan(q.at.x + x.x, q.at.y + x.y, q.at.rotation, belt);
                int cell = Point2.pack(to.x, to.y);
                if(field == null && feeder == null){
                    if(!e.ground.in(to.x, to.y) || !e.ground.free[to.x + to.y * e.ground.w]) return false;
                    over.taken.remove(cell);
                    stuck = q.item.name + " to it";
                    IntIntMap goal = new IntIntMap();
                    goal.put(cell, 1 << to.rotation);
                    if(digs.get(port) == null){
                        taps = e.taps(q.item, over);
                        if(taps.isEmpty()) return tapFailed();
                        field = e.ground.new Field(q.item, belt, bridge(), goal, over);
                        for(BuildPlan u : taps) field.starts.add(EconGround.Field.state(u, e.ground.w));
                    }else{
                        float need=q.rate*load(x.dug,away,port);
                        if(!(need>0)) return false;
                        feeder=new Feeder(e,digs.get(port),belt,bridge(),need,goal,over);
                        if(Auto.board.managed && from>=0) feeder.plant=draft;
                    }
                }
                if(field != null){
                    if(!field.step(until)) return null;
                    BuildPlan u = null;
                    for(BuildPlan o : taps) if(field.length(o) >= 0 && (u == null || field.length(o) < field.length(u))) u = o;
                    if(u == null) return tapFailed();
                    Seq<BuildPlan> way = field.path(u);
                    bounds.add(new BuildPlan(u.x, u.y, 0, null, q.item.name + " out at " + u.x + "," + u.y));
                    draft.add(u);
                    draft.addAll(way);
                    over.taken.add(Point2.pack(u.x, u.y));
                    over.add(way);
                    float limit=Math.min(EconBooks.carries(u.block),EconBooks.carries(belt));
                    feed[port]=Math.min(e.income[q.item.id],ProductionLoad.lane(limit,way));
                }else{
                    if(!feeder.step(until)) return null;
                    if(feeder.rows == 0) return false;
                    draft.addAll(feeder.plans);
                    feed[port]=ProductionLoad.lane(feeder.got,feeder.plans);
                }
                field = null;
                feeder = null;
                port++;
            }
            float use = draft.sumf(b -> -Math.min(0, EconRate.of(b.block, 1f, null, 0, false).power));
            stuck = "wires";
            return wire(draft, over, Math.max(0, use - Math.max(0, p.rate.power + p.plans.sumf(b -> -Math.min(0, EconRate.of(b.block, 1f, null, 0, false).power)))));
        }

        // A field is solved in slices. A bridge end can collide with a
        // later feeder, or a newly completed building can take its square.
        // Discard the quote before it displaces a buildable runner-up.
        static boolean current(Seq<BuildPlan> plans,IntSet occupied){
            occupied.clear();
            for(var plan:plans){
                if(plan.breaking || plan.block==null) return false;
                for(int x=Plan.lo(plan.block,plan.x);x<=Plan.hi(plan.block,plan.x);x++)
                    for(int y=Plan.lo(plan.block,plan.y);y<=Plan.hi(plan.block,plan.y);y++){
                        if(!occupied.add(Point2.pack(x,y)) || !SiteClearance.space(world.tile(x,y)) ||
                            Auto.board.reserved(plan.block,x,y)) return false;
                    }
            }
            return true;
        }

        private void judge(EconSite.Spot x){
            if(IntakeReserve.enabled && Auto.board.managed && from>=0 && !current(draft,footprint)){
                collisions++;
                stuck="overlapping or occupied layout";
                return;
            }
            float s=load(x.dug,away,p.in.size);
            if(!(s>0)) return;
            float out=from<0 ? 0 : p.out.get(from).rate*s;
            float v = (from < 0 ? p.rate.power * s : out) / (EconRate.effort(draft) / e.speed() + e.waitFor(Plan.cost(draft)) + 1200f);
            if(from>=0 && IntakeReserve.enabled && Auto.board.supply.approach.overlaps(item,draft))
                v*=1f-Econ.worth;
            if(plans.any() && v <= best) return;
            best = v;
            terminal = trial;
            share = s;
            rate = out;
            needed = needs;
            apart = loose;
            gives = Math.max(0, p.rate.power) * s;
            fed = feed.clone();
            plans.clear();
            plans.addAll(draft);
            at = place(x);
            mouths.clear();
            asks.clear();
            for(BuildPlan b : bounds){
                mouths.add(new Point2(b.x, b.y));
                asks.add((String)b.config);
            }
            what = p.name + " @ " + (x.x + x.t.w / 2) + "," + (x.y + x.t.h / 2) + " +" + (from < 0 ? Budget.amount(gives) + " power/s" : Budget.amount(out) + " " + item.name + "/min");
        }

        @Override
        float gain(){
            return rate;
        }

        @Override
        void touches(EconModel m, IntSet groups){
            EconModel.Pool o = join == null ? null : m.pool(join);
            if(o != null) groups.add(o.group);
        }

        @Override
        void apply(EconModel m){
            EconModel.Unit u = new EconModel.Unit();
            if(from>=0){
                EconModel.Pool o=join==null ? null : m.pool(join);
                if(o==null){
                    o=new EconModel.Pool(item);
                    o.cap=EconBooks.carries(belt);
                    m.pools.add(o);
                }
                u.out.add(o);
                u.makes.add(rate);
            }
            for(int i = 0; i < p.in.size; i++) if(core[i]){
                //what it takes out of the core is missing there
                EconModel.Pool q = new EconModel.Pool(p.in.get(i).item);
                q.fromCore = true;
                q.outof = fed[i];
                m.pools.add(q);
                u.in.add(q);
                u.eats.add(p.in.get(i).rate * share);
            }
            if(u.in.any() || u.out.any()) m.units.add(u);
        }
    }

    /** A blueprint that takes what it needs out of the core and gives back into it: alloy, the one thing the sides of the core are kept for. */
    static final class Attach extends EconStep{
        final EconPrint p;
        private final Seq<EconSite.Turned> turned = new Seq<>();
        private final Seq<Building> stores;
        private int k, b, dx, dy, x0, y0, x1, y1;
        private int tried;
        private float best = -1;
        float rate, share;
        private final boolean free;

        /** @param free whether it may stand at the core without asking */
        Attach(Econ e, EconPrint p, Item item, boolean free){
            super(e, "attach " + p.name, item, p.name);
            this.p = p;
            this.free = free;
            stores = e.stores();
        }

        @Override
        boolean search(long until){
            if(k == 0 && b == 0 && dy == 0 && dx == 0){
                for(BuildPlan b : p.plans){
                    String no = Plan.available(b.block);
                    if(no != null) return fails(no);
                }
                x0 = y0 = 99999;
                for(Building o : stores){
                    x0 = Math.min(x0, Plan.lo(o.block, o.tile.x));
                    y0 = Math.min(y0, Plan.lo(o.block, o.tile.y));
                    x1 = Math.max(x1, Plan.hi(o.block, o.tile.x));
                    y1 = Math.max(y1, Plan.hi(o.block, o.tile.y));
                }
            }
            for(; k < 4; k++, dy = 0){
                if(turned.size <= k){
                    if(System.nanoTime() > until) return false;
                    turned.add(new EconSite.Turned(p, k));
                }
                EconSite.Turned t = turned.get(k);
                for(; dy <= y1 - y0 + 1 + t.h; dy++, dx = 0) for(; dx <= x1 - x0 + 1 + t.w; dx++){
                    int x = x0 - t.w + dx, y = y0 - t.h + dy;
                    if(x < 1 || y < 1 || x + t.w >= e.ground.w || y + t.h >= e.ground.h || e.ground.count(x, y, x + t.w - 1, y + t.h - 1) < t.tiles) continue;
                    if(System.nanoTime() > until) return false;
                    place(t, x, y);
                    if(tried > 400){
                        k = 9;
                        break;
                    }
                }
                if(k == 9) break;
            }
            if(plans.isEmpty()) return fails(tried == 0 ? "no " + p.w + "x" + p.h + " tiles free at the core" : "it fits at the core, but its unloaders don't reach it");
            finish();
            return true;
        }

        private void place(EconSite.Turned t, int x, int y){
            Seq<BuildPlan> l = EconPrint.shifted(t.plans, x, y);
            boolean touch = false;
            EconGround g = e.ground;
            for(BuildPlan b : l){
                if(!g.fits(b.block, b.x, b.y)) return;
                for(int cx = Plan.lo(b.block, b.x); cx <= Plan.hi(b.block, b.x); cx++) for(int cy = Plan.lo(b.block, b.y); cy <= Plan.hi(b.block, b.y); cy++){
                    int f = g.beside[cx + cy * g.w];
                    if((f & EconGround.BELT) != 0 && EconFlow.moves(b.block)) return;
                    if((f & EconGround.CORE) != 0 && b.block instanceof Unloader) touch = true;
                }
            }
            if(!touch) return;
            tried++;
            long stock = 0;
            for(Item i : content.items()) stock |= EconFlow.bit(i);
            EconFlow f = new EconFlow(l, x - 7, y - 7, x + t.w + 6, y + t.h + 6, true, stock, null, null);
            float all = 0, run = 0;
            for(EconFlow.Node n : f.nodes) if(n.fresh){
                float r = EconRate.of(n.block, 1f, null, 0, false).item[item.id];
                if(r <= 0) continue;
                all += r;
                if(EconPrint.lacks(n) != 0) continue;
                run += r;
            }
            if(all <= 0 || run < all * 0.99f || f.jams().size > 0) return;
            float load=CorePorts.load(f,p,item);
            if(!(load>0) || load<share) return;
            // Prefer fewer occupied core tiles for the same deliverable rate.
            int sides = 0;
            for(BuildPlan b : l) for(int cx = Plan.lo(b.block, b.x); cx <= Plan.hi(b.block, b.x); cx++) for(int cy = Plan.lo(b.block, b.y); cy <= Plan.hi(b.block, b.y); cy++) if((g.beside[cx + cy * g.w] & EconGround.CORE) != 0) sides++;
            float v = 1000f - sides;
            if(load==share && v<=best) return;
            EconGround.Over over = new EconGround.Over();
            over.add(l);
            if(!wire(l, over, -Math.min(0, p.rate.power))) return;
            best = v;
            plans.clear();
            plans.addAll(l);
            share=load;
            rate=p.rate.item[item.id]*share;
            mouths.clear();
            asks.clear();
            if(!free){
                mouths.add(new Point2(x + t.w / 2, y + t.h / 2));
                asks.add(sides + " tiles of its side at " + (x + t.w / 2) + "," + (y + t.h / 2));
            }
            what = p.name + " at the core @ " + (x + t.w / 2) + "," + (y + t.h / 2) + " +" + Budget.amount(rate) + " " + item.name + "/min";
        }

        @Override
        float gain(){
            return rate;
        }

        @Override
        void apply(EconModel m){
            EconModel.Unit u = new EconModel.Unit();
            EconModel.Pool o = new EconModel.Pool(item);
            o.cap = rate;
            m.pools.add(o);
            u.out.add(o);
            u.makes.add(rate);
            for(Item i : content.items()) if(p.rate.item[i.id] < -0.1f){
                EconModel.Pool q = new EconModel.Pool(i);
                q.fromCore = true;
                q.outof = -p.rate.item[i.id]*share;
                m.pools.add(q);
                u.in.add(q);
                u.eats.add(q.outof);
            }
            m.units.add(u);
        }
    }
}
