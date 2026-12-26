//选址走线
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
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;

import java.util.regex.*;

import static mindustry.Vars.*;

/**
 * One order for a whole plant: which blueprint, where its items come from, where the product goes. Finds places, lays
 * every line at each of them, checks the result against the rules and offers the best ones. Nothing is ordered here;
 * that is what Job does once an offer is taken.
 */
public class Plant{
    static final String usage = "plant <blueprint> [item=core|mine|x,y …] [out=core|x,y|none] [item.out=…] [water=x,y|none …] [near=x,y] [r=tiles] [edge=ok] [by=driver] [power=ok|none] [pick=n] [least=0.35] [anyway=ok]";

    static class Offer{
        Site.Spot spot;
        /** everything to build, in building order */
        Seq<BuildPlan> plans = new Seq<>();
        final Seq<Track.Line> lines = new Seq<>();
        float cost;
        final Seq<String> notes = new Seq<>(), problems = new Seq<>();
        /** every port is served and no rule is broken */
        boolean whole;
        /** share of full speed the supply allows, and what holds it there */
        float share = 1f;
        String limit;
        /** ports that found no line */
        private final Seq<Task> failed = new Seq<>();
        //kept until the best order of lines is known
        private Grid g;
        private final Seq<Port> liquid = new Seq<>();
        private final ObjectFloatMap<Item> want = new ObjectFloatMap<>(), get = new ObjectFloatMap<>(), make = new ObjectFloatMap<>(), leave = new ObjectFloatMap<>();

        boolean better(@Nullable Offer o){
            return o == null || failed.size != o.failed.size && failed.size < o.failed.size || failed.size == o.failed.size && (problems.size != o.problems.size ? problems.size < o.problems.size : cost + (1f - share) * 300f < o.cost + (1f - o.share) * 300f);
        }
    }

    private static class Task{
        final Port port;
        final boolean in;

        Task(Port port, boolean in){
            this.port = port;
            this.in = in;
        }
    }

    final Schematic schematic;
    final ObjectMap<String, String> opts;
    final Seq<Print> turns = new Seq<>();
    final Seq<Offer> offers = new Seq<>();
    /** what keeps every place from working, like a source that isn't there */
    final Seq<String> problems = new Seq<>(), notes = new Seq<>();
    final boolean edge, driver;
    /** milliseconds of work */
    long took;

    private Grid base;
    private int stage, spot, radius;
    private int[] near;
    private Seq<Port> pulls;
    private Seq<Site.Spot> spots;
    private Flow before;
    /** drills this order brings along, by what they dig */
    private final ObjectMap<Item, Port> mines = new ObjectMap<>();

    private Plant(Schematic s, ObjectMap<String, String> opts){
        schematic = s;
        this.opts = opts;
        edge = "ok".equals(opts.get("edge")) || "yes".equals(opts.get("edge"));
        driver = "driver".equals(opts.get("by"));
    }

    /** Works out places and lines for a blueprint. Orders nothing. */
    static Plant plan(Schematic s, ObjectMap<String, String> opts){
        Plant p = new Plant(s, opts);
        long t = Slow.nanos();
        do{
            Slow.breath("stage " + p.stage);
            p.took = (Slow.nanos() - t) / 1000000;
        }while(!p.look());
        p.took = (Slow.nanos() - t) / 1000000;
        return p;
    }


    /** Splits an order into the blueprint's name and its options. */
    static ObjectMap<String, String> parse(String text){
        ObjectMap<String, String> o = new OrderedMap<>();
        StringBuilder name = new StringBuilder();
        for(String w : text.trim().split("\\s+")){
            Matcher m = Pattern.compile("^([a-z][a-z-]*(?:\\.out)?)=(\\S+)$").matcher(w);
            if(m.matches()) o.put(m.group(1), m.group(2));
            else name.append(name.length() > 0 ? " " : "").append(w);
        }
        o.put("", name.toString());
        for(String k : o.keys()){
            String i = k.endsWith(".out") ? k.substring(0, k.length() - 4) : k;
            if(k.isEmpty() || i.equals("out") || i.equals("near") || i.equals("r") || i.equals("edge") || i.equals("by") || i.equals("pick") || i.equals("least") || i.equals("turn") || i.equals("power") || i.equals("anyway")) continue;
            if(content.item(i) == null && content.liquid(i) == null) throw new CmdError("no option or item called " + i + "=, use: " + usage);
        }
        return o;
    }

    // ---- looking ----

    /** The next piece of the work. @return true when all of it is done */
    private boolean look(){
        switch(stage){
            case 0 -> {
                //one direction at a time
                int only = opts.containsKey("turn") ? Strings.parseInt(opts.get("turn"), 0) % 4 : -1;
                if(only < 0 || only == spot) turns.add(Print.of(schematic, spot));
                if(++spot < 4) return false;
                spot = 0;
            }
            case 1 -> {
                Print p = turns.first();
                for(BuildPlan b : p.plans) if(Plan.available(b.block) != null && !(Kit.lab && helper(b.block))) problems.addUnique(Plan.available(b.block));
                problems.addAll(p.problems);
                notes.addAll(p.notes);
                base = Grid.survey();
            }
            case 2 -> ask();
            case 3 -> {
                Print p = turns.first();
                if(radius == 0) radius = opts.containsKey("r") ? Strings.parseInt(opts.get("r"), 40) : near != null ? 14 : 45;
                else radius = Math.min(120, radius * 3);
                spots = Kit.sites(base, turns, pulls, near, spot == 0 ? Mathf.clamp(radius, 3, 120) : radius, spot == 0 && p.digs.size > 0 ? 10 : 6);
                if(spots.any() && spot > 0 && near != null) notes.add("nothing fits right there, looked up to " + radius + " tiles away");
                if(spots.isEmpty() && spot++ < 2 && !opts.containsKey("r")) return false;
                spot = 0;
            }
            case 4 -> {
                if(spot < spots.size){
                    offers.add(route(spots.get(spot++)));
                    //a blueprint that can't work anywhere is shown at one place, and nobody waits longer than this
                    //three good ones are enough to choose from
                    if(!problems.any() && !(took > 2500 && offers.size > 1) && offers.count(x -> x.whole && x.share > 0.7f) < 3) return false;
                }
            }
            default -> {
                offers.sort((a, b) -> a.whole != b.whole ? (a.whole ? -1 : 1) : a.better(b) ? -1 : b.better(a) ? 1 : 0);
                if(offers.size > 3) offers.truncate(3);
                if(offers.isEmpty()) problems.add("no place " + (near == null && !opts.containsKey("r") ? "on the map" : "within " + radius + " tiles") + ": " + Kit.whyNone(base, turns, near, radius));
                return true;
            }
        }
        stage++;
        return false;
    }

    /** Where everything comes from and goes to. */
    private void ask(){
        Print p = turns.first();
        near = opts.containsKey("near") ? Cmd.pos(opts.get("near")) : null;
        pulls = new Seq<>();
        for(Port q : p.in) if(q.item != null){
            String from = opts.get(q.item.name, "core");
            if(from.equals("none") || pulls.contains(o -> o.item == q.item && o.name.startsWith("from"))) continue;
            if(from.equals("mine")){
                Port m = mines.get(q.item);
                if(m == null) try{
                    float rate = 0;
                    for(Port o : p.in) if(o.item == q.item) rate += o.rate;
                    mines.put(q.item, m = mine(q.item, rate, near));
                }catch(CmdError e){
                    problems.add(q.item.name + ": " + e.getMessage());
                    continue;
                }
            }
            pull(pulls, "from", q.item, from, near);
        }
        for(Port q : p.out) if(q.item != null && !dest(q.item).equals("none") && !pulls.contains(o -> o.item == q.item && o.name.startsWith("to"))) pull(pulls, "to", q.item, dest(q.item), near);
    }

    private String dest(Item i){
        return opts.get(i.name + ".out", opts.get("out", "core"));
    }

    private void pull(Seq<Port> l, String name, Item i, String where, @Nullable int[] near){
        Port p = new Port(name).item(i, 0);
        try{
            int[] at = where.equals("core") ? core() : where.equals("mine") ? null : Cmd.pos(where);
            if(at == null){
                Port.End e = mines.get(i).ends.first();
                at = new int[]{e.x, e.y};
            }
            l.add(p.end(at[0], at[1], 0));
        }catch(CmdError e){
            problems.addUnique(e.getMessage());
        }
    }

    private static int[] core(){
        var c = player.team().core();
        if(c == null) throw new CmdError("you have no core");
        return new int[]{c.tile.x, c.tile.y};
    }

    /** mines that belong to it already, the next one keeps clear of them */
    private final Seq<BuildPlan> dugFor = new Seq<>();

    /** Drills on the nearest field, before the plant looks for its own place. */
    private Port mine(Item i, float rate, @Nullable int[] near){
        int[] to = near != null ? near : core();
        Drill d = null;
        for(Block x : content.blocks()) if(x instanceof Drill k && k.consPower == null && k.tier >= i.hardness && Plan.available(k) == null && (d == null || k.tier > d.tier)) d = k;
        if(d == null) throw new CmdError("none of the drills that need no power can dig " + i.name);
        float each = Spot.perMinute(d,i)/60f;
        int n = Mathf.clamp(Mathf.ceil(rate * 1.15f / each), 2, 24);
        Block belt = Track.pick(false, Math.min(rate, n * each));
        //fields, not the closest single tile: the first one that yields enough, else the one that yields most
        Seq<Vec2> where = Spot.patches(i, to[0], to[1], 12);
        if(where.isEmpty()) throw new CmdError("there is no free " + i.name + " on this map");
        where.removeAll(v -> v.dst(to[0], to[1]) > 75);
        if(where.isEmpty()) throw new CmdError("the closest " + i.name + " is too far away, say where with " + i.name + "=x,y");
        where.sort(v -> v.dst(to[0], to[1]));
        Plan.Mine m = null;
        int bx = 0, by = 0;
        CmdError no = null;
        for(Vec2 v : where){
            try{
                Plan.Mine q = Plan.mine(i, d, belt, n, (int)v.x, (int)v.y, 12, core()[0], core()[1], dugFor);
                if(m == null || q.ore > m.ore * 1.25f){
                    m = q;
                    bx = (int)v.x;
                    by = (int)v.y;
                }
                if(DrillFlow.capacity(d,i,m.ore,0,1)/60f >= Math.min(rate, n * each) * 0.8f) break;
            }catch(CmdError e){
                no = e;
            }
        }
        if(m == null) throw no;
        BuildPlan end = m.route.plans.first();
        Seq<BuildPlan> l = new Seq<>(m.belt);
        l.reverse();
        l.addAll(m.drills);
        Port p = new Port("the drills at " + m.bx1 + "," + m.by1).item(i,DrillFlow.capacity(d,i,m.ore,0,1)/60f);
        int dir = m.belt.isEmpty() ? end.rotation : m.belt.first().rotation;
        p.end(end.x, end.y, dir);
        for(BuildPlan b : l) if(!base.fits(b.block, b.x, b.y)) throw new CmdError("the drills for it don't fit any more at " + bx + "," + by);
        for(BuildPlan b : l) base.carried.put(Point2.pack(b.x, b.y), Flow.bit(i));
        base.add(l);
        dugFor.addAll(l);
        notes.add(m.drills.size + " " + d.name + " on " + i.name + " at " + m.bx1 + "," + m.by1 + ", " + Budget.amount(p.rate * 60f) + " a minute" + (d.consumers.length > 0 ? " without water" : ""));
        return p;
    }

    // ---- one place ----

    private Offer route(Site.Spot s){
        Seq<Task> order = new Seq<>();
        for(Port q : s.print.in) if(q.item != null && !"none".equals(opts.get(q.item.name))) order.add(new Task(s.print.move(q, s.x, s.y), true));
        for(Port q : s.print.out) if(q.item != null && !dest(q.item).equals("none") && !home(s, q)) order.add(new Task(s.print.move(q, s.x, s.y), false));
        //those with little choice first, then the long ones; what comes through the air finds room last too
        order.sort((a, b) -> (a.port.driver != null) != (b.port.driver != null) ? Boolean.compare(a.port.driver != null, b.port.driver != null) : a.port.ends.size != b.port.ends.size ? Integer.compare(a.port.ends.size, b.port.ends.size) : Boolean.compare(b.in, a.in));
        Offer best = null;
        for(int i = 0; i < 6; i++){
            Offer o = attempt(s, order);
            if(o.better(best)) best = o;
            if(o.failed.isEmpty()) break;
            Task f = o.failed.first();
            //it doesn't even work when it comes first
            if(order.first() == f) break;
            order.remove(f);
            order.insert(0, f);
        }
        finish(best);
        return best;
    }

    /** Whether this way out ends right at the core, so that no belt is needed. */
    private boolean home(Site.Spot s, Port q){
        if(!dest(q.item).equals("core") || !s.print.straight(q)) return false;
        return s.print.move(q, s.x, s.y).ends.contains(e -> {
            Building b = world.build(e.x, e.y);
            return b != null && b.team == player.team() && (b instanceof CoreBlock.CoreBuild || b instanceof StorageBlock.StorageBuild c && c.linkedCore != null);
        });
    }

    private Offer attempt(Site.Spot s, Seq<Task> order){
        Offer o = new Offer();
        o.spot = s;
        if(s.print != turns.first()) o.problems.addAll(s.print.problems.select(x -> !problems.contains(x)));
        Grid g = o.g = new Grid(base);
        g.add(s.print.at(s.x, s.y, true));
        ObjectMap<Track.Line, Float> load = new ObjectMap<>();
        ObjectFloatMap<Item> want = o.want, get = o.get;
        Seq<Port> liquid = o.liquid;
        for(Port q : s.print.in) if(q.liquid != null) liquid.add(s.print.move(q, s.x, s.y));

        //where one belt is not enough, a few more pieces make room for others
        for(Task t : order) if(t.port.yards.any()) t.port.widen(g, t.port.rate * s.print.pace * 0.95f, order.map(x -> x.port).addAll(liquid));

        ObjectSet<Task> done = new ObjectSet<>();
        for(Task t : order){
            if(done.contains(t)) continue;
            Slow.breath("line " + t.port);
            Item item = t.port.item;
            Seq<Port> keep = order.select(x -> x != t && !done.contains(x)).map(x -> x.port);
            keep.addAll(liquid);
            //many machines without a belt of their own: one belt with branches
            if(t.in){
                Seq<Task> same = order.select(x -> x.in && x.port.item == item && x.port.machines == 1 && x.port.limit == 0 && x.port.ends.size > 3 && !done.contains(x));
                if(same.size > 1 && same.contains(t)) try{
                    Seq<BuildPlan> machines = same.map(x -> machine(s, x.port));
                    Track.Line l = machines.contains((BuildPlan)null) ? null : Kit.spread(g, item, machines, source(g, item));
                    if(l != null){
                        for(BuildPlan p : l.plans) g.carried.put(Point2.pack(p.x, p.y), Flow.bit(item));
                        o.lines.add(l);
                        for(Task x : same){
                            done.add(x);
                            want.increment(item, 0f, x.port.rate);
                            get.increment(item, 0f, Math.min(x.port.rate, l.limit / same.size));
                        }
                        continue;
                    }
                }catch(CmdError e){
                    //one line each, then
                }
            }
            try{
                Port.Room room = new Port.Room(t.port, s.print.pace);
                for(int i = 0; i < 8; i++){
                    Port open = room.open(g);
                    if(i > 0 && open.ends.isEmpty() && open.driver == null) break;
                    float had = room.got;
                    try{
                        o.lines.add(t.in ? bring(g, open, room, keep, o, load) : take(g, open, room, keep, o, load));
                    }catch(CmdError e){
                        if(i == 0) throw e;
                        if(!room.even) break;
                        room.even = false;
                        continue;
                    }
                    if(room.left() < Math.max(0.5f, t.port.rate * s.print.pace * 0.1f) || room.got - had < 0.5f || t.in && !store(item)) break;
                }
                done.add(t);
                (t.in ? want : o.make).increment(item, 0f, t.port.rate);
                (t.in ? get : o.leave).increment(item, 0f, Math.min(t.port.rate, room.got));
            }catch(CmdError e){
                o.failed.add(t);
                o.problems.add((t.in ? "in " : "out ") + item.name + ": " + e.getMessage());
            }
        }

        for(Port q : s.print.out) if(q.liquid != null){
            Port p = s.print.move(q, s.x, s.y);
            //a pipe of this round that runs along there takes it already
            if(o.lines.contains(l -> l.liquid == q.liquid && l.plans.contains(b -> b.block instanceof Conduit && p.ends.contains(e -> e.x == b.x && e.y == b.y && Math.abs(e.d - b.rotation) != 2)))) continue;
            String to = opts.get(q.liquid.name + ".out", opts.get("out", "none"));
            if(to.equals("none") || to.equals("core")){
                o.notes.add(q.liquid.name + " " + Budget.amount(q.rate) + "/s leaves at " + p.ends.first().x + "," + p.ends.first().y + ", say where to with " + q.liquid.name + ".out=x,y");
                continue;
            }
            try{
                Block pipe = Track.pick(true, q.rate);
                Track.Line l = null;
                CmdError no = null;
                try{
                    l = Track.find(g, p, Ends.basin(g, q.liquid, Cmd.pos(to)), pipe, liquid);
                }catch(CmdError e){
                    no = e;
                }
                //or into the pipe that goes there already, as long as it can carry both
                for(Track.Line k : o.lines) if(k.liquid == q.liquid && s.print.out.sumf(x -> x.liquid == q.liquid ? x.rate : 0f) <= k.limit) try{
                    Port side = Ends.join(g, k);
                    Track.Line n = side.ends.isEmpty() ? null : Track.find(g, p, side, pipe, liquid);
                    if(n != null && (l == null || n.cost < l.cost)) l = n;
                }catch(CmdError e){
                    if(no == null) no = e;
                }
                if(l == null) throw no;
                Track.commit(g, l);
                o.lines.add(l);
            }catch(CmdError e){
                (q.optional ? o.notes : o.problems).add("out " + q.liquid.name + ": " + e.getMessage());
            }
        }
        //an open way out stays open, nothing may be built in front of it
        for(Port q : s.print.out) if(q.liquid != null && !opts.containsKey(q.liquid.name + ".out")) for(Port.End e : s.print.move(q, s.x, s.y).ends) if(g.in(e.x, e.y)) g.ground[e.x + e.y * g.w] |= Grid.wall;
        for(Track.Line l : o.lines) o.cost += l.cost + l.beside * 6f;
        return o;
    }

    /** The machine a port leads right into. */
    private static @Nullable BuildPlan machine(Site.Spot s, Port p){
        Port.End e = p.ends.first();
        int x = e.x + Geometry.d4x(e.d), y = e.y + Geometry.d4y(e.d);
        return s.print.at(s.x, s.y, true).find(b -> x >= Plan.lo(b.block, b.x) && x <= Plan.hi(b.block, b.x) && y >= Plan.lo(b.block, b.y) && y <= Plan.hi(b.block, b.y));
    }

    /** Liquids and power, once the belts lie, then a last look at the whole. */
    private void finish(Offer o){
        Grid g = o.g;
        if(o.failed.any()){
            //it won't be built, no need to look for pumps and nodes
            o.plans = order(g.plans);
            places(o);
            o.cost += o.problems.size * 100f;
            o.share = 0f;
            o.g = null;
            return;
        }
        Slow.breath("liquids");
        Kit.Extra wet = Kit.liquids(g, o.liquid, opts, false);
        o.notes.addAll(wet.notes);
        o.problems.addAll(wet.problems);
        //what only makes it faster must not be what breaks it
        Grid dry = new Grid(g);
        boolean may = o.liquid.contains(p -> p.optional);
        Kit.Extra more = may ? Kit.liquids(g, o.liquid, opts, true) : new Kit.Extra();
        Slow.breath("power");
        Kit.Extra volt = Kit.power(g, new Seq<>(g.plans), new Kit.Load(g.plans).used, opts);
        if(more.power > 0 && (volt.problems.any() || volt.share < 1f)){
            Kit.Extra less = Kit.power(dry, new Seq<>(dry.plans), new Kit.Load(dry.plans).used, opts);
            if(less.problems.size < volt.problems.size || less.share > volt.share){
                g = o.g = dry;
                volt = less;
                more = new Kit.Extra();
                more.notes.add("without water for the drills, there is no power for its pumps");
            }
        }
        o.notes.addAll(more.notes);
        o.notes.addAll(volt.notes);
        o.problems.addAll(volt.problems);
        Slow.breath("supply");
        supply(o);
        Slow.breath("supply done");
        if(wet.share < o.share){
            o.share = wet.share;
            o.limit = "liquids";
        }
        if(volt.share < o.share){
            o.share = volt.share;
            o.limit = "power";
        }
        if(o.share < Strings.parseFloat(opts.get("least", "0.35"), 0.35f) && o.problems.isEmpty()) ("ok".equals(opts.get("anyway")) && o.share > 0.02f ? o.notes : o.problems).add("it would only make " + Math.round(o.share * 100) + " % of what it could: " + o.limit + (o.share > 0.02f ? ". Another place with near=x,y, or anyway=ok" : ""));
        o.plans = order(g.plans);
        int far = 0;
        for(Track.Line l : o.lines) if(l.drivers == 0) far += l.tiles;
        if(far > 500) ("ok".equals(opts.get("anyway")) ? o.notes : o.problems).add(far + " tiles of belt, that is a lot: say near=x,y for a place closer to the core or the ore, or anyway=ok");
        Slow.breath("inspect");
        inspect(g, o);
        Slow.breath("inspect done");
        o.cost += o.problems.size * 100f;
        o.whole = o.failed.isEmpty() && o.problems.isEmpty() && problems.isEmpty();
        o.g = null;
    }

    /** How fast it can run with what comes in and what its own drills and wells bring up. */
    private void supply(Offer o){
        Seq<BuildPlan> all = o.spot.print.at(o.spot.x, o.spot.y, true);
        IntFloatMap fast = Kit.faster(all);
        ObjectFloatMap<Item> eat = new ObjectFloatMap<>();
        for(BuildPlan p : all) for(Item i : content.items()){
            float e = Print.eats(p.block, i) * fast.get(Point2.pack(p.x, p.y), 1f);
            if(e > 0) eat.increment(i, 0f, e);
        }
        Drip drip = o.g.drip();
        ObjectFloatMap<Item> dig = new ObjectFloatMap<>();
        for(BuildPlan p : all) if(p.block instanceof Drill d){
            Item i = Flow.digs(d, p.x, p.y);
            if(i == null) continue;
            Drip.Pipe on = drip.at(p.x, p.y);
            float water=on!=null && on.liquids==Grid.bit(Liquids.water)?1:0;
            float each=DrillFlow.capacity(d,i,Flow.ores(d,p.x,p.y).get(i),water,1)/60f;
            dig.increment(i, 0f, each * fast.get(Point2.pack(p.x, p.y), 1f));
        }
        Seq<Item> kinds = new Seq<>();
        for(var e : o.want) kinds.add(e.key);
        for(var e : dig) if(eat.get(e.key, 0f) > 0) kinds.addUnique(e.key);
        for(Item i : kinds){
            Port m = mines.get(i);
            float in = o.get.get(i, 0f), own = dig.get(i, 0f), need = own > 0 ? Math.max(o.want.get(i, 0f), eat.get(i, 0f)) : o.want.get(i, 0f);
            if(m != null) in = Math.min(in, m.rate);
            float f = need <= 0 ? 1f : (in + own) / need;
            if(f < o.share){
                o.share = f;
                int belts = o.lines.count(l -> l.item == i && l.plans.any());
                o.limit = i.name + " " + Budget.amount(in + own) + " of " + Budget.amount(need) + "/s" + (in <= 0 ? " from its own drills" + (o.liquid.contains(p -> p.optional) && !o.notes.contains(n -> n.startsWith("water for")) ? ", water would make them faster" : "") : m != null && m.rate < need ? " from those drills" : " over " + belts + " belt" + (belts > 1 ? "s" : "") + (own > 0 ? " and from its own drills" : ""));
            }
            if(in > 0 && opts.get(i.name, "core").equals("core") && !state.rules.infiniteResources && player.team().core() != null){
                int have = player.team().core().items.get(i);
                if(have < in * 120) o.notes.add("the core has only " + have + " " + i.name + ", that lasts " + Budget.amount(have / in / 60f) + " min");
            }
        }
        if(!state.rules.infiniteResources && player.team().core() != null) for(var e : o.spot.print.stock){
            int have = player.team().core().items.get(e.key);
            if(e.value > 0 && have < e.value * 120) o.notes.add("it takes " + e.key.name + " right out of the core, which has only " + have + (have > 0 ? ", that lasts " + Budget.amount(have / e.value / 60f) + " min" : ""));
        }
        for(var e : o.make){
            float out = o.leave.get(e.key, 0f), f = e.value <= 0 ? 1f : out / e.value;
            if(f >= o.share) continue;
            o.share = f;
            o.limit = "only " + Budget.amount(out) + " of " + Budget.amount(e.value) + "/s " + e.key.name + " can leave over the lines there is room for";
        }
        if(o.spot.print.pace < o.share){
            o.share = o.spot.print.pace;
            o.limit = o.spot.print.slow;
        }
        //wells and extractors give what the ground under them allows
        for(Liquid l : content.liquids()){
            float made = 0, need = 0;
            boolean well = false;
            for(BuildPlan p : all){
                float quick = fast.get(Point2.pack(p.x, p.y), 1f);
                need += Math.max(0f, Print.drinks(p.block, l)) * quick;
                if(p.block instanceof SolidPump s){
                    if(s.result != l) continue;
                    well = true;
                    made += s.pumpAmount * 60f * ground(s, p.x, p.y) * quick;
                }else if(p.block instanceof GenericCrafter c && c.outputLiquids != null) for(LiquidStack s : c.outputLiquids) if(s.liquid == l) made += s.amount * 60f * quick;
            }
            if(!well || need <= 0 || o.liquid.contains(p -> p.liquid == l && !p.optional) || made / need >= o.share) continue;
            o.share = made / need;
            o.limit = l.name + " " + Budget.amount(made) + " of " + Budget.amount(need) + "/s, that is all the ground there gives";
        }
        for(BuildPlan p : all) if(p.block instanceof AttributeCrafter c){
            float f = c.baseEfficiency + Math.min(c.maxBoost, c.boostScale * c.sumAttribute(c.attribute, p.x, p.y)) + c.attribute.env();
            if(f < o.share){
                o.share = Math.max(0f, f);
                o.limit = c.name + " on this ground";
            }
        }
    }

    /** Share of its full speed that the ground allows a well or extractor. */
    static float ground(SolidPump k, int x, int y){
        float sum = k.attribute == null ? 0 : k.sumAttribute(k.attribute, x, y) / k.size / k.size + k.attribute.env();
        for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++){
            Tile t = world.tile(cx, cy);
            if(t != null && !t.floor().isLiquid) sum += k.baseEfficiency / (k.size * k.size);
        }
        return Math.max(0f, sum);
    }

    private Port source(Grid g, Item i){
        String from = opts.get(i.name, "core");
        if(from.equals("mine")){
            Port m = mines.get(i);
            if(m == null) throw new CmdError("no drills for " + i.name);
            return m;
        }
        int[] at = from.equals("core") ? null : Cmd.pos(from);
        return edge(e -> Ends.source(g, i, at, e));
    }

    /** What stands at the core's edge itself leaves the other places there alone as long as there is another way. */
    private Port edge(arc.func.Func<Boolean, Port> f){
        if(edge && turns.first().standing()) try{
            return f.get(false);
        }catch(CmdError e){
            //then with one of them
        }
        return f.get(edge);
    }

    /** A line into one port. */
    private Track.Line bring(Grid g, Port p, Port.Room room, Seq<Port> keep, Offer o, ObjectMap<Track.Line, Float> load){
        Item i = p.item;
        Track.Line first = o.lines.find(l -> l.item == i && l.to != null && load.containsKey(l) && load.get(l) < 0);
        String from = opts.get(i.name, "core");
        Port a;
        boolean single = false;
        if(first != null && (from.equals("mine") || !from.equals("core"))){
            //only one place gives it: the second line leaves the first one through a router
            try{
                a = source(g, i);
                single = from.equals("mine") || world.build(Cmd.pos(from)[0], Cmd.pos(from)[1]) == null || !(world.build(Cmd.pos(from)[0], Cmd.pos(from)[1]).block instanceof StorageBlock);
                if(single) a = Ends.branch(g, first);
            }catch(CmdError e){
                a = Ends.branch(g, first);
            }
        }else a = source(g, i);
        Track.Line l = way(g, a, p, Track.pick(false, p.rate), keep, null, room);
        if(a.rate > 0 && l.drivers == 0) l.limit = Math.min(l.limit, a.rate);
        if(l.drivers == 0) room.took(l.to, l);
        Track.commit(g, l);
        load.put(l, -1f);
        return l;
    }

    /** How many tiles of belt one more place at the core's edge is worth, as long as a line of the same goods has room. */
    private static final float another = 24f;

    /** A line away from one port, into the store or into a line that already goes there. */
    private Track.Line take(Grid g, Port p, Port.Room room, Seq<Port> keep, Offer o, ObjectMap<Track.Line, Float> load){
        Item i = p.item;
        String to = dest(i);
        if(i == Items.sand && to.equals("core") && !opts.containsKey("sand.out")) throw new CmdError("sand stays out of the core, say where it goes with sand.out=x,y");
        Track.Line best = null, into = null;
        CmdError no = null;
        try{
            Port b = edge(x -> Ends.sink(g, i, to.equals("core") ? null : Cmd.pos(to), x));
            best = way(g, p, b, Track.pick(false, p.rate), keep, room, null);
        }catch(CmdError e){
            no = e;
        }
        for(Track.Line l : o.lines) if(l.item == i && l.also == p.also && load.get(l, -1f) >= 0 && load.get(l) + p.rate <= l.limit + 0.01f && p.driver == null) try{
            Port b = Ends.join(g, l);
            if(b.ends.isEmpty()) continue;
            Track.Line n = Track.find(g, p, b, Track.pick(false, p.rate), keep);
            if(best == null || n.cost + n.beside * 6f < best.cost + best.beside * 6f + (into == null && best.plans.contains(c -> base.slot(c.x, c.y)) ? another : 0f)){
                best = n;
                into = l;
            }
        }catch(CmdError e){
            if(no == null) no = e;
        }
        if(best == null) throw no;
        Track.commit(g, best);
        float part = Math.min(p.rate, best.limit);
        if(into != null) load.put(into, load.get(into) + part);
        load.put(best, into == null ? part : best.limit);
        if(best.drivers == 0) room.took(best.from, best);
        return best;
    }

    /** By belt, or by mass driver when that is much shorter or was asked for. */
    private Track.Line way(Grid g, Port a, Port b, Block belt, Seq<Port> keep, @Nullable Port.Room from, @Nullable Port.Room to){
        if(a.driver != null || b.driver != null) return Drivers.far(g, a, b, belt, from, to);
        if(!driver || Track.apart(a, b) < 16) try{
            Track.Line l = Track.find(g, a, b, belt, keep);
            if(l.cost < Drivers.longWay || !Drivers.can() || !affords()) return l;
            try{
                Port.Room f = from == null ? null : from.copy(), t = to == null ? null : to.copy();
                Track.Line h = Drivers.far(g, a, b, belt, from, to);
                if(h.tiles < l.tiles / 2) return h;
                if(f != null) from.set(f);
                if(t != null) to.set(t);
                return l;
            }catch(CmdError e){
                return l;
            }
        }catch(CmdError e){
            if(Track.apart(a, b) < 16 || !Drivers.can()) throw e;
            try{
                return Drivers.far(g, a, b, belt, from, to);
            }catch(CmdError f){
                throw e;
            }
        }
        return Drivers.far(g, a, b, belt, from, to);
    }

    /** Whether a store gives this item, where every line gets an unloader of its own. */
    private boolean store(Item i){
        String from = opts.get(i.name, "core");
        if(from.equals("core")) return true;
        if(from.equals("mine")) return false;
        int[] at = Cmd.pos(from);
        return world.build(at[0], at[1]) instanceof StorageBlock.StorageBuild;
    }

    private static boolean affords(){
        var c = player.team().core();
        return state.rules.infiniteResources || c != null && c.items.has(Blocks.massDriver.requirements, 3);
    }

    /** Things only a test puts down. */
    static boolean helper(Block b){
        return b instanceof PowerSource || b instanceof LiquidSource || b instanceof ItemSource || b instanceof ItemVoid;
    }

    /** Holds the finished set against every rule once more. */
    private void inspect(Grid g, Offer o){
        Seq<BuildPlan> before = new Seq<>();
        OrderedMap<String, Integer> no = new OrderedMap<>();
        for(BuildPlan p : o.plans){
            if(Kit.lab && helper(p.block)) continue;
            String w = Plan.survey(p.block, p.x, p.y, p.rotation, null);
            if(w != null) no.put(w.replaceAll(" at \\d+,\\d+$", ""), no.get(w.replaceAll(" at \\d+,\\d+$", ""), 0) + 1);
            before.add(p);
        }
        for(var e : no) o.problems.add(e.value + " pieces don't fit: " + e.key);
        mixes(o);
        int beside = 0;
        for(Track.Line l : o.lines) beside += l.beside;
        if(beside > 0) o.notes.add("⚠ " + beside + " belt tiles lie right beside another belt, there was no other way");
        places(o);
    }

    /** How many of the places at the core's edge it takes, they are asked for by themselves. */
    private void places(Offer o){
        int slots = 0, free = 0;
        for(int i = 0; i < base.ground.length; i++) if((base.ground[i] & Grid.slot) != 0 && (base.ground[i] & Grid.wall) == 0 && base.block[i] == null) free++;
        for(BuildPlan p : o.plans) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(base.slot(x, y)) slots++;
        if(slots > 0 && !edge) o.problems.add("this blueprint has to stand at the core's edge and takes " + slots + " of the places there" + (free > slots ? ", " + (free - slots) + " free ones stay" : ", none stays free") + ". Say edge=ok if that is agreed");
        else if(slots > 0) o.notes.add("takes " + slots + " place" + (slots > 1 ? "s" : "") + " at the core's edge" + (free > slots ? ", " + (free - slots) + " free ones stay" : ", none stays free"));
    }

    /** Mixing and jams that weren't there before. What a blueprint does inside itself is its own business, it was drawn that way. */
    private void mixes(Offer o){
        if(before == null) before = new Flow(base.plans, null);
        Flow after = new Flow(o.plans, null);
        IntSet own = new IntSet(), mine = new IntSet();
        long moves = 0;
        for(BuildPlan p : o.spot.print.at(o.spot.x, o.spot.y, true)){
            own.add(Point2.pack(p.x, p.y));
            if(p.block instanceof GenericCrafter c && c.outputItems != null) for(ItemStack s : c.outputItems) moves |= Flow.bit(s.item);
        }
        for(Port p : o.spot.print.in) if(p.item != null) moves |= Flow.bit(p.item);
        for(var e : o.spot.print.digs) moves |= e.value;
        for(var e : o.spot.print.stock) moves |= Flow.bit(e.key);
        moves |= o.spot.print.sets;
        for(BuildPlan p : o.plans) mine.add(Point2.pack(p.x, p.y));
        ObjectSet<String> old = new ObjectSet<>();
        for(Flow.Meeting m : before.meetings()) old.add(m.at + ":" + (m.carries | m.adds));
        for(Flow.Jam j : before.jams()) old.add(j.at + "!" + j.stuck);
        ObjectSet<Flow.Jam> told = new ObjectSet<>();
        long inside = 0;
        for(Flow.Meeting m : after.meetings()){
            if(old.contains(m.at + ":" + (m.carries | m.adds))) continue;
            Flow.Jam j = after.blockedBelow(m);
            if(j != null) told.add(j);
            if(own.contains(Point2.pack(m.at.x, m.at.y)) && own.contains(Point2.pack(m.by.x, m.by.y)) && ((m.carries | m.adds) & ~moves) == 0) inside |= m.carries | m.adds;
            else o.problems.add((j == null ? "mixes: " : "will jam: ") + m + (j == null ? "" : ". " + j));
        }
        for(Flow.Jam j : after.jams()) if(!told.contains(j) && !old.contains(j.at + "!" + j.stuck)){
            if(own.contains(Point2.pack(j.at.x, j.at.y)) && (j.stuck & ~moves) == 0) inside |= j.stuck;
            else o.problems.add("will jam: " + j);
        }
        //a router or the end of a bridge holds on to what nobody beside it takes, and then nothing else gets through
        for(Flow.Node n : after.nodes) if(own.contains(Point2.pack(n.x, n.y)) && Long.bitCount(n.items) > 1 && (n.block instanceof Router || n.block instanceof ItemBridge && n.link < 0)){
            long out = 0;
            for(Flow.Node t : after.targets(n)) out |= after.accepts(n, t, n.items);
            if((n.items & ~out) != 0) o.problems.add("the blueprint jams itself: " + Flow.names(n.items & ~out) + " gets into " + n + " and nothing beside it takes it");
        }
        if(inside != 0) o.notes.add("the blueprint itself puts " + Flow.names(inside) + " on the same belts");
        StringBuilder s = new StringBuilder();
        after.loose(s, n -> mine.contains(Point2.pack(n.x, n.y)));
        for(String l : s.toString().split("\n")) if(!l.isEmpty()) (o.failed.isEmpty() && !(l.startsWith("nothing takes") && opts.containsValue("none", false)) ? o.problems : o.notes).add(l.replaceFirst("^⚠ ", ""));
        long dirt = 0;
        for(Port q : o.spot.print.out) if(q.item != null && home(o.spot, q)) dirt |= o.spot.print.dirt(q);
        if(dirt != 0) ("ok".equals(opts.get("anyway")) ? o.notes : o.problems).add("it hands " + Flow.names(dirt) + " that its machines have no room for to the core together with the product, that is how it was drawn. Say anyway=ok if that is fine");
        else for(String n : o.spot.print.notes) if(n.startsWith("left over sand") && !opts.containsKey("out")) o.problems.add("sand comes out together with the product and would get into the core, say where it goes with out=x,y");
    }

    /** Machines, then nodes, then the lines from their far end, and last what lets items in. */
    static Seq<BuildPlan> order(Seq<BuildPlan> l){
        Seq<BuildPlan> out = new Seq<>(l.size);
        for(int k = 0; k < 4; k++) for(BuildPlan p : l) if(rank(p.block) == k) out.add(p);
        return out;
    }

    private static int rank(Block b){
        return b instanceof Unloader || b instanceof Pump && !(b instanceof SolidPump) ? 3 : Flow.carrier(b) || b instanceof Conduit || b instanceof LiquidRouter || b instanceof LiquidBridge ? 2 : b instanceof PowerNode ? 1 : 0;
    }

    // ---- text ----

    String preview(){
        StringBuilder s = new StringBuilder(schematic.name() + " " + schematic.width + "x" + schematic.height + ": " + (offers.isEmpty() ? "no place" : offers.size + " place" + (offers.size > 1 ? "s" : "")) + ", " + took + " ms\n");
        for(String p : problems) s.append("⚠ ").append(p).append('\n');
        for(String p : notes) s.append("· ").append(p).append('\n');
        for(int i = 0; i < offers.size; i++){
            Offer o = offers.get(i);
            int tiles = 0, bridges = 0;
            for(Track.Line l : o.lines){
                tiles += l.tiles;
                bridges += l.bridges;
            }
            s.append(i + 1).append(". ").append(place(o)).append(" to ").append(o.spot.x + o.spot.print.width - 1).append(',').append(o.spot.y + o.spot.print.height - 1).append(" · ").append(o.lines.size).append(" lines, ").append(tiles).append(" tiles")
                .append(bridges > 0 ? ", " + bridges + " bridges" : "").append(o.spot.good.any() ? " · " + o.spot.good.toString(", ") : "").append(o.spot.bad.any() ? " · but " + o.spot.bad.toString(", ") : "").append(o.whole ? "" : " · ⚠ not complete").append('\n');
        }
        if(offers.any()) s.append(detail(offers.first()));
        return s.toString().trim();
    }

    static String place(Offer o){
        return o.spot.x + "," + o.spot.y + (o.spot.print.rotation > 0 ? " turned " + o.spot.print.rotation * 90 + "°" : "");
    }

    String detail(Offer o){
        StringBuilder s = new StringBuilder();
        for(Track.Line l : o.lines) s.append("   ").append(l).append('\n');
        for(String n : o.notes) s.append("   · ").append(n.replaceFirst("^· ", "")).append('\n');
        for(String n : o.problems) s.append("   ⚠ ").append(n).append('\n');
        Seq<BuildPlan> real = o.plans.select(p -> !helper(p.block));
        s.append("   costs ").append(Plan.costText(real)).append('\n');
        String lack = Budget.shortage(Plan.cost(real));
        if(!lack.isEmpty()) s.append("   ").append(lack);
        Budget b = new Budget(o.plans, true);
        String d = b.drills();
        if(!d.isEmpty()) s.append("   ").append(d);
        ObjectFloatMap<Item> out = new ObjectFloatMap<>();
        for(Port p : o.spot.print.out) if(p.item != null) out.increment(p.item, 0f, p.rate * 60f * o.share);
        Seq<String> makes = new Seq<>();
        for(var e : out) makes.add(e.key.name + " " + Budget.amount(e.value));
        if(makes.any() && o.share > 0f) s.append("   gives ").append(makes.toString(", ")).append(" a minute").append(o.share < 0.995f ? ", " + Math.round(o.share * 100) + " % of what it could: " + o.limit : "").append('\n');
        return s.toString();
    }

    // ---- building it ----

    static final Seq<Job> jobs = new Seq<>();
    private static float clock;

    /** verdicts nobody has read yet */
    private static final Seq<String> unread = new Seq<>();
    /** when settings were sent to a server, which drops them when there are too many at once */
    private static final LongSeq sent = new LongSeq();

    static{
        Events.on(mindustry.game.EventType.BlockBuildEndEvent.class, e -> {
            if(!e.breaking || e.team != player.team() || jobs.isEmpty()) return;
            String who = e.unit == null || e.unit.getPlayer() == null ? "somebody" : e.unit.getPlayer() == player ? "you" : e.unit.getPlayer().plainName();
            for(Job j : jobs) j.check.off(e.tile.x, e.tile.y, who);
        });
    }

    static void reset(){
        jobs.clear();
        unread.clear();
        last = null;
        clock = 0;
        asked = false;
    }

    /** whether the notes about this match were read */
    private static boolean asked;

    private static void recall(){
        if(asked || state.isMenu() || player.team().core() == null) return;
        asked = true;
        for(Job j : Keep.recall()){
            jobs.add(j);
            Ctl.note(j.check.name + ": was being built when this was left, it goes on");
        }
    }

    /** The verdicts since the last look, for the report of a step or a wait. */
    static String news(){
        if(unread.isEmpty()) return "";
        String s = unread.toString("\n", v -> "   " + v.replace("\n", "\n   ")) + "\n";
        unread.clear();
        return s;
    }

    /** How many settings may be sent now. A server takes 25 in 6 seconds from one player, belts and bridges set by hand need some of them too. */
    private static int room(){
        if(!net.client()) return Integer.MAX_VALUE;
        long now = Time.millis();
        while(sent.size > 0 && now - sent.first() > 7000) sent.removeIndex(0);
        return Math.max(0, 14 - sent.size);
    }

    static void tick(){
        recall();
        if(jobs.isEmpty() || (clock += Time.delta) < 30f) return;
        clock = 0;
        if(busy()) giveWay();
        for(Job j : jobs) try{
            if(!j.over) j.tick();
            else if(!j.quit) j.wake();
        }catch(Throwable t){
            j.end("stopped by an error: " + t);
            Log.err("[claude-control] plant", t);
        }
    }

    /** Every queue was emptied by hand, so nobody waits for these any more. */
    static void drop(){
        for(Job j : jobs) if(!j.quit && (!j.over || j.check.hopes())){
            j.quit("cancelled");
        }
    }

    /** For who starts to wait: what may have changed since the last look. @return whether nothing is left to wait for */
    static Boolp until(){
        recall();
        for(Job j : jobs) if(j.over && !j.quit) j.wake();
        return () -> !busy();
    }

    static boolean busy(){
        recall();
        return jobs.contains(j -> !j.over);
    }

    /** What was ordered by hand goes before the rest of a plant, whenever it was ordered. */
    private static void giveWay(){
        if(player.dead()) return;
        var q = player.unit().plans;
        boolean ours = false, late = false;
        for(BuildPlan p : q){
            boolean o = jobs.contains(j -> !j.over && j.owns(p));
            late |= ours && !o;
            ours |= o;
        }
        if(!late) return;
        Seq<BuildPlan> first = new Seq<>(), then = new Seq<>();
        for(BuildPlan p : q) (jobs.contains(j -> !j.over && j.owns(p)) ? then : first).add(p);
        q.clear();
        for(BuildPlan p : first) q.addLast(p);
        for(BuildPlan p : then) q.addLast(p);
    }

    /** Looks after one accepted offer until it runs, or until it is clear why it doesn't. */
    static class Job{
        final Seq<BuildPlan> plans;
        final @Nullable Seq<BuildPlan> beside;
        final Check check;
        /** game tick of the order */
        long from = (long)state.tick;
        private final IntMap<Block> mine = new IntMap<>();
        /** it has said how it went; and nobody wants the rest of it any more */
        boolean over, quit;
        String verdict = "";
        /** what the plan promised, when that is less than all of it */
        float share = 1f;
        String limit = "";
        private int again, phase;

        /** @param beside machines that stand already and are what this is built for */
        Job(String name, Seq<BuildPlan> all, @Nullable Seq<BuildPlan> beside){
            plans = all.select(p -> !(Kit.lab && helper(p.block)));
            check = new Check(name, plans, 30);
            this.beside = beside;
            if(beside != null) check.also(beside);
            for(BuildPlan p : plans) mine.put(Point2.pack(p.x, p.y), p.block);
        }

        Job of(Site.Spot s){
            check.drawn(s);
            return this;
        }

        Job start(){
            Plan.commit(plans, false);
            jobs.add(this);
            return this;
        }

        private void keep(){
            Keep.note(this, !quit && (!over || check.hopes()));
        }

        boolean owns(BuildPlan p){
            return !p.breaking && p.block != null && mine.get(Point2.pack(p.x, p.y)) == p.block;
        }

        private void lay(Seq<BuildPlan> l){
            if(l.isEmpty()) return;
            again += l.size;
            l = order(l);
            //somebody may be sitting in a unit that can't build, they are handed on when that changes
            if(player.dead() || !player.unit().canBuild()) Pilot.waiting.addAll(l);
            else Plan.commit(l, false);
        }

        /** Something was missing at the end: goes on when it can be built now. */
        void wake(){
            Seq<BuildPlan> l = new Seq<>();
            if(!check.wakes(l)) return;
            over = false;
            phase = 0;
            verdict = "";
            Ctl.note(check.name + " goes on");
            keep();
            lay(l);
        }

        void quit(String how){
            verdict = check.report().split("\n")[0] + ", " + how;
            over = quit = true;
            keep();
        }

        void tick(){
            check.expect = share;
            giveWay();
            lay(check.tick());
            for(Object[] f : check.fixes(room())){
                ((Building)f[0]).configure(f[1]);
                if(net.client()) sent.add(Time.millis());
            }
            if(check.phase != phase){
                phase = check.phase;
                if(phase == Check.filling) Ctl.note(check.report());
            }
            if(check.done()) end(check.report());
        }

        /** Orders wait for minutes until the unit gets there. What a team mate has built in the place meanwhile stays, ours goes out of the queue. */
        private void giveWay(){
            Seq<BuildPlan> gone = new Seq<>();
            arc.func.Boolf<BuildPlan> lost = p -> owns(p) && taken(p) && gone.add(p) != null;
            Pilot.waiting.removeAll(lost);
            Pilot.held.removeAll(lost);
            if(!player.dead()) for(int i = player.unit().plans.size; i > 0; i--){
                BuildPlan p = player.unit().plans.removeFirst();
                if(!lost.get(p)) player.unit().plans.addLast(p);
            }
            if(gone.any()) Ctl.note(check.name + ": left out " + gone.size + " pieces, somebody has built there: " + gone.first().block.name + "@" + gone.first().x + "," + gone.first().y);
        }

        void end(String s){
            over = true;
            verdict = s.trim();
            if(share < 0.995f && check.done() && !check.good){
                //a client sees machines that have to wait for something as slower than they are
                boolean fine = check.built() && check.output() >= share * (net.client() ? 0.75f : 0.85f);
                if(fine) verdict = verdict.replaceFirst("⚠", "✓");
                verdict += "\n   " + (fine ? "that is as planned, " : "planned for ") + Math.round(share * 100) + " %: " + limit;
            }
            if(check.hopes()) verdict += "\n   the rest is built by itself as soon as that changes";
            keep();
            s = verdict;
            unread.add(s);
            Ctl.note(s);
            Listen.event(s, false);
        }

        /** What it waits for, for whoever hands out work. */
        Seq<Check.Need> needs(){
            return check.needs();
        }

        String line(){
            String gone = over && !quit ? check.since() : "";
            return (over ? verdict : check.report()) + (gone.isEmpty() ? "" : "\n   ⚠ " + gone) + (again > 0 ? " (" + again + " pieces ordered again)" : "");
        }
    }

    // ---- the command ----

    private static Plant last;
    private static String lastText;
    private static int lastChanges;

    static void command(Ctl.Batch b, String text, boolean dry){
        Cmd.needGame();
        recall();
        text = text.trim();
        if(text.equals("status")){
            unread.clear();
            b.print(jobs.isEmpty() ? "no plant was ordered" : jobs.toString("\n", Job::line));
            return;
        }
        if(text.equals("go") || text.equals("check")){
            //go: on with what was stopped, check: another look at what stands
            for(Job j : jobs) if(j.quit == text.equals("go") && j.over){
                j.quit = j.over = false;
                j.phase = 0;
                j.check.again();
                j.keep();
                b.print(j.line());
            }
            return;
        }
        if(text.equals("stop")){
            for(Job j : jobs) if(!j.quit && (!j.over || j.check.hopes())){
                if(!player.dead()){
                    var it = player.unit().plans.iterator();
                    while(it.hasNext()) if(j.owns(it.next())) it.remove();
                }
                Pilot.waiting.removeAll(j::owns);
                j.quit("stopped, go on with: plant go");
                b.print(j.line());
            }
            return;
        }
        if(text.isEmpty()) throw new CmdError("use: " + usage);
        ObjectMap<String, String> o = parse(text);
        int pick = Strings.parseInt(o.get("pick", "1"), 1);
        String key = text.replaceAll("\\s*\\bpick=\\d+", "");
        //looked at once more even if no tile has changed: somebody may have queued something there
        if(last != null && key.equals(lastText) && last.fresh()){
            lastChanges = world.tileChanges;
            answer(b, o, dry, pick);
            return;
        }
        Schematic print = Cmd.named(o.get(""));
        last = null;
        Plant[] p = {null};
        Slow.run(b, "plant " + key, () -> {
            for(int k = 0; k < 3; k++){
                p[0] = plan(print, o);
                //somebody may have built there while this was thinking, or has started to
                if(p[0].offers.isEmpty() || p[0].offers.removeAll(f -> !fits(f)).any()) break;
            }
        }, () -> {
            last = p[0];
            if(last.offers.isEmpty() && last.problems.isEmpty()) throw new CmdError("others are building there all the time, order it again or say near=x,y");
            lastText = key;
            lastChanges = world.tileChanges;
            answer(b, o, dry, pick);
        });
    }

    /** The preview, or the orders for the place that was picked. */
    private static void answer(Ctl.Batch b, ObjectMap<String, String> o, boolean dry, int pick){
        if(dry){
            b.print(last.preview());
            return;
        }
        if(last.offers.isEmpty()) throw new CmdError(last.preview());
        if(pick < 1 || pick > last.offers.size) throw new CmdError("there are only " + last.offers.size + " places to pick from");
        Offer f = last.offers.get(pick - 1);
        if(!f.whole && !"ok".equals(o.get("anyway"))) throw new CmdError("nothing was ordered, it wouldn't work yet:\n" + last.problems.toString("\n", p -> "⚠ " + p) + (last.problems.any() ? "\n" : "") + last.detail(f));
        if(Auto.board.clearance.defer(f.plans)){
            last=null;
            b.waitForSite();
            return;
        }
        Job j = new Job("plant " + last.schematic.name() + " at " + f.spot.x + "," + f.spot.y, f.plans, null).of(f.spot).start();
        j.share = f.share;
        j.limit = f.limit;
        j.keep();
        b.print("+ " + last.schematic.name() + " at " + place(f) + ", " + j.plans.size + " pieces\n" + last.detail(f) + "it reports by itself when it runs, or: plant status");
        last = null;
    }

    /** Whether everything still fits, after something was built elsewhere. */
    private boolean fresh(){
        return offers.any() && !offers.contains(o -> !fits(o));
    }

    private static boolean fits(Offer o){
        return fits(o.plans);
    }

    /** Whether all of it can be ordered right now: nothing stands or is queued there by now that isn't ours. */
    static boolean fits(Seq<BuildPlan> l){
        return fits(l,false);
    }

    static boolean fits(Seq<BuildPlan> l,boolean preview){
        if(net.active()) for(Player q : Groups.player) if(q != player && q.team() == player.team()) for(BuildPlan p : q.getPreviewPlans()) if(p != null && p.block != null && !p.breaking && l.contains(b -> Plan.overlap(b.block, b.x, b.y, p.block, p.x, p.y))) return false;
        return !l.contains(p -> !(Kit.lab && helper(p.block)) && (taken(p) ||
            (preview ? Plan.survey(p.block,p.x,p.y,p.rotation,null) : Plan.whyNot(p.block,p.x,p.y,p.rotation,null))!=null));
    }

    /** Whether something stands in the place of a plan that isn't known to be ours. The game would replace a belt with a belt without asking. */
    static boolean taken(BuildPlan p){
        if(p.breaking || p.block == null) return false;
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
            Building b = world.build(x, y);
            if(b == null || b instanceof ConstructBuild c && c.current == p.block && c.tile.x == p.x && c.tile.y == p.y) continue;
            if(!Plan.ours(b, "cmd")) return true;
        }
        return false;
    }
}
