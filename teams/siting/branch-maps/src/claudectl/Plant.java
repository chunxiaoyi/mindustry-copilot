package claudectl;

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
    static final String usage = "plant <blueprint> [item=core|mine|x,y …] [out=core|x,y|none] [item.out=…] [water=x,y|none …] [near=x,y] [r=tiles] [edge=ok] [by=driver] [power=ok|none] [pick=n] [anyway=ok]";

    static class Offer{
        Site.Spot spot;
        /** everything to build, in building order */
        Seq<BuildPlan> plans = new Seq<>();
        final Seq<Wire.Line> lines = new Seq<>();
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
        private final ObjectFloatMap<Item> want = new ObjectFloatMap<>(), get = new ObjectFloatMap<>();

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
    long took;

    private Grid base;
    private final long began = System.nanoTime();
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
        long t = System.nanoTime();
        p.look();
        p.took = (System.nanoTime() - t) / 1000000;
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
            if(k.isEmpty() || i.equals("out") || i.equals("near") || i.equals("r") || i.equals("edge") || i.equals("by") || i.equals("pick") || i.equals("turn") || i.equals("power") || i.equals("anyway")) continue;
            if(content.item(i) == null && content.liquid(i) == null) throw new CmdError("no option or item called " + i + "=, use: " + usage);
        }
        return o;
    }

    // ---- looking ----

    private void look(){
        if(Kit.foreign() != null){
            problems.add(Kit.foreign());
            return;
        }
        //asked of the blueprint itself: the game leaves out silently what isn't researched when it turns one into plans
        Seq<BuildPlan> all = schematic.tiles.map(t -> new BuildPlan(t.x, t.y, t.rotation, t.block));
        String no = refused(all.select(b -> !helper(b.block)));
        for(BuildPlan b : all) if(helper(b.block) && !Kit.lab && Plan.available(b.block) != null) notes.addUnique("without the blueprint's " + b.block.name + ", only a sandbox has that");
        if(no != null || schematic.tiles.isEmpty()){
            problems.add(no != null ? no : "this blueprint is empty");
            return;
        }
        int only = opts.containsKey("turn") ? Strings.parseInt(opts.get("turn"), 0) % 4 : -1;
        for(int r = 0; r < 4; r++) if(only < 0 || only == r) turns.add(Print.of(schematic, r));
        Print p = turns.first();
        problems.addAll(p.problems);
        notes.addAll(p.notes);
        if(problems.isEmpty() && Site.crowded(p) != null) problems.add(Site.crowded(p));
        //what can't work anywhere needs no place, unless somebody wants it all the same
        if(problems.any() && !"ok".equals(opts.get("anyway"))) return;
        base = new Grid();

        int[] near = opts.containsKey("near") ? Cmd.pos(opts.get("near")) : null;
        Seq<Port> pulls = new Seq<>();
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

        if(player.team().core() == null && problems.any()) return;
        int r = opts.containsKey("r") ? Strings.parseInt(opts.get("r"), 40) : near != null ? 14 : 45;
        Seq<Site.Spot> spots = Kit.sites(base, turns, pulls, near, Mathf.clamp(r, 3, 120), p.digs.size > 0 ? 10 : 6);
        for(int k = 0; k < 2 && spots.isEmpty() && !opts.containsKey("r"); k++){
            r = Math.min(120, r * 3);
            spots = Kit.sites(base, turns, pulls, near, r, 6);
            if(spots.any() && near != null) notes.add("nothing fits right there, looked up to " + r + " tiles away");
        }
        for(Site.Spot s : spots){
            Offer o = route(s);
            offers.add(o);
            //a blueprint that can't work anywhere is shown at one place, and nobody waits longer than this
            if(problems.any() || (System.nanoTime() - began) / 1000000 > 2500 && offers.size > 1) break;
            //three good ones are enough to choose from
            if(offers.count(x -> x.whole && x.share > 0.7f) >= 3) break;
        }
        offers.sort((a, b) -> a.whole != b.whole ? (a.whole ? -1 : 1) : a.better(b) ? -1 : b.better(a) ? 1 : 0);
        if(offers.size > 3) offers.truncate(3);
        if(offers.isEmpty()) problems.add("no place " + (near == null && !opts.containsKey("r") ? "on the map" : "within " + r + " tiles") + ": " + Kit.whyNone(base, turns, near, r));
    }

    /** One sentence for everything in it that nobody may build here. */
    static @Nullable String refused(Seq<BuildPlan> l){
        ObjectMap<String, Seq<String>> by = new OrderedMap<>();
        for(BuildPlan b : l){
            String no = Plan.available(b.block);
            if(no != null) by.get(no.startsWith(b.block.name) ? no.substring(b.block.name.length()) : ": " + no, Seq::new).addUnique(b.block.name);
        }
        if(by.isEmpty()){
            //some maps allow only so many of a kind
            for(BuildPlan b : l){
                int limit = state.rules.blockLimits.get(b.block, 0), has = player.team().data().getBuildings(b.block).size;
                if(limit > 0 && has + l.count(p -> p.block == b.block) > limit) return "this map allows only " + limit + " " + b.block.name + (has > 0 ? ", " + has + " stand already" : "") + ", the blueprint has " + l.count(p -> p.block == b.block);
            }
            return null;
        }
        Seq<String> s = new Seq<>();
        for(var e : by){
            int n = e.value.size;
            s.add(n == 1 ? e.value.first() + e.key : e.value.first() + (n == 2 ? " and " + e.value.get(1) : ", " + e.value.get(1) + (n == 3 ? " and " + e.value.get(2) : " and " + (n - 2) + " more of its blocks")) + e.key.replace(" isn't something", " aren't something").replace(" isn't ", " aren't ").replace(" is banned", " are banned"));
        }
        return s.toString("; ");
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

    /** Drills on the nearest field, before the plant looks for its own place. */
    private Port mine(Item i, float rate, @Nullable int[] near){
        int[] to = near != null ? near : core();
        Drill d = null;
        for(Block x : content.blocks()) if(x instanceof Drill k && k.consPower == null && k.tier >= i.hardness && Plan.available(k) == null && (d == null || k.tier > d.tier)) d = k;
        if(d == null) throw new CmdError("none of the drills that need no power can dig " + i.name);
        int bx = -1, by = -1;
        float bd = Float.MAX_VALUE;
        for(Tile t : world.tiles){
            if(!base.free(t.x, t.y)) continue;
            if(t.overlay().itemDrop != i && !(t.overlay().itemDrop == null && t.floor().itemDrop == i)) continue;
            float ds = Mathf.dst2(t.x, t.y, to[0], to[1]);
            if(ds < bd){
                bd = ds;
                bx = t.x;
                by = t.y;
            }
        }
        if(bx < 0) throw new CmdError("there is no free " + i.name + " on this map");
        float each = 60f / d.getDrillTime(i) * d.size * d.size;
        int n = Mathf.clamp(Mathf.ceil(rate * 1.15f / each), 2, 24);
        Block belt = Wire.pick(false, Math.min(rate, n * each));
        Plan.Mine m = Plan.mine(i, d, belt, n, bx, by, 14, core()[0], core()[1]);
        BuildPlan end = m.route.plans.first();
        Seq<BuildPlan> l = new Seq<>(m.belt);
        l.reverse();
        l.addAll(m.drills);
        Port p = new Port("the drills at " + m.bx1 + "," + m.by1).item(i, m.ore * 60f / d.getDrillTime(i));
        int dir = m.belt.isEmpty() ? end.rotation : m.belt.first().rotation;
        p.end(end.x, end.y, dir);
        for(BuildPlan b : l) if(!base.fits(b.block, b.x, b.y)) throw new CmdError("the drills for it don't fit any more at " + bx + "," + by);
        for(BuildPlan b : l) base.carried.put(Point2.pack(b.x, b.y), Flow.bit(i));
        base.add(l);
        notes.add(m.drills.size + " " + d.name + " on " + i.name + " at " + m.bx1 + "," + m.by1 + ", " + Budget.amount(p.rate * 60f) + " a minute" + (d.consumers.length > 0 ? " without water" : ""));
        return p;
    }

    // ---- one place ----

    private Offer route(Site.Spot s){
        Seq<Task> order = new Seq<>();
        for(Port q : s.print.in) if(q.item != null && !"none".equals(opts.get(q.item.name))) order.add(new Task(s.print.move(q, s.x, s.y), true));
        for(Port q : s.print.out) if(q.item != null && !dest(q.item).equals("none")) order.add(new Task(s.print.move(q, s.x, s.y), false));
        //those with little choice first, then the long ones
        order.sort((a, b) -> a.port.ends.size != b.port.ends.size ? Integer.compare(a.port.ends.size, b.port.ends.size) : Boolean.compare(b.in, a.in));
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

    private Offer attempt(Site.Spot s, Seq<Task> order){
        Offer o = new Offer();
        o.spot = s;
        if(s.print != turns.first()) o.problems.addAll(s.print.problems.select(x -> !problems.contains(x)));
        Grid g = o.g = new Grid(base);
        g.add(s.print.at(s.x, s.y, true));
        ObjectMap<Wire.Line, Float> load = new ObjectMap<>();
        ObjectFloatMap<Item> want = o.want, get = o.get;
        Seq<Port> liquid = o.liquid;
        for(Port q : s.print.in) if(q.liquid != null) liquid.add(s.print.move(q, s.x, s.y));

        ObjectSet<Task> done = new ObjectSet<>();
        for(Task t : order){
            if(done.contains(t)) continue;
            Item item = t.port.item;
            Seq<Port> keep = order.select(x -> x != t && !done.contains(x)).map(x -> x.port);
            keep.addAll(liquid);
            //many machines without a belt of their own: one belt with branches
            if(t.in){
                Seq<Task> same = order.select(x -> x.in && x.port.item == item && x.port.machines == 1 && x.port.limit == 0 && x.port.ends.size > 3 && !done.contains(x));
                if(same.size > 1 && same.contains(t)) try{
                    Seq<BuildPlan> machines = same.map(x -> machine(s, x.port));
                    Wire.Line l = machines.contains((BuildPlan)null) ? null : Kit.spread(g, item, machines, source(g, item));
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
                Wire.Line l = t.in ? bring(g, t.port, keep, o, load) : take(g, t.port, keep, o, load);
                o.lines.add(l);
                done.add(t);
                if(t.in){
                    want.increment(item, 0f, t.port.rate);
                    get.increment(item, 0f, Math.min(t.port.rate, Math.min(l.limit, t.port.limit > 0 ? t.port.limit : Float.MAX_VALUE)));
                }
            }catch(CmdError e){
                o.failed.add(t);
                o.problems.add((t.in ? "in " : "out ") + item.name + ": " + e.getMessage());
            }
        }

        for(Port q : s.print.out) if(q.liquid != null){
            Port p = s.print.move(q, s.x, s.y);
            String to = opts.get(q.liquid.name + ".out", opts.get("out", "none"));
            if(to.equals("none") || to.equals("core")){
                o.notes.add(q.liquid.name + " " + Budget.amount(q.rate) + "/s leaves at " + p.ends.first().x + "," + p.ends.first().y + ", say where to with " + q.liquid.name + ".out=x,y");
                continue;
            }
            try{
                Wire.Line l = Wire.find(g, p, Ends.basin(g, q.liquid, Cmd.pos(to)), Wire.pick(true, q.rate), liquid);
                Wire.commit(g, l);
                o.lines.add(l);
            }catch(CmdError e){
                o.problems.add("out " + q.liquid.name + ": " + e.getMessage());
            }
        }
        //an open way out stays open, nothing may be built in front of it
        for(Port q : s.print.out) if(q.liquid != null && !opts.containsKey(q.liquid.name + ".out")) for(Port.End e : s.print.move(q, s.x, s.y).ends) if(g.in(e.x, e.y)) g.ground[e.x + e.y * g.w] |= Grid.wall;
        for(Wire.Line l : o.lines) o.cost += l.cost + l.beside * 6f;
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
            o.cost += o.problems.size * 100f;
            o.share = 0f;
            o.g = null;
            return;
        }
        Kit.Extra wet = Kit.liquids(g, o.liquid, opts, false);
        o.notes.addAll(wet.notes);
        o.problems.addAll(wet.problems);
        //what only makes it faster must not be what breaks it
        Grid dry = new Grid(g);
        boolean may = o.liquid.contains(p -> p.optional);
        Kit.Extra more = may ? Kit.liquids(g, o.liquid, opts, true) : new Kit.Extra();
        Kit.Extra volt = Kit.power(g, new Seq<>(g.plans), new Budget(g.plans, false).used, opts);
        if(more.power > 0 && (volt.problems.any() || volt.share < 1f)){
            Kit.Extra less = Kit.power(dry, new Seq<>(dry.plans), new Budget(dry.plans, false).used, opts);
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
        supply(o);
        if(wet.share < o.share){
            o.share = wet.share;
            o.limit = "liquids";
        }
        if(volt.share < o.share){
            o.share = volt.share;
            o.limit = "power";
        }
        if(o.share < 0.35f && o.problems.isEmpty()) ("ok".equals(opts.get("anyway")) && o.share > 0.02f ? o.notes : o.problems).add("it would only make " + Math.round(o.share * 100) + " % of what it could: " + o.limit + (o.share > 0.02f ? ". Another place with near=x,y, or anyway=ok" : ""));
        o.plans = order(g.plans);
        int far = 0;
        for(Wire.Line l : o.lines) if(l.drivers == 0) far += l.tiles;
        if(far > 500) ("ok".equals(opts.get("anyway")) ? o.notes : o.problems).add(far + " tiles of belt, that is a lot: say near=x,y for a place closer to the core or the ore, or anyway=ok");
        inspect(g, o);
        o.cost += o.problems.size * 100f;
        o.whole = o.failed.isEmpty() && o.problems.isEmpty() && problems.isEmpty();
        o.g = null;
    }

    /** How fast it can run with what comes in and what its own drills and wells bring up. */
    private void supply(Offer o){
        Seq<BuildPlan> all = o.spot.print.at(o.spot.x, o.spot.y, true);
        Budget b = new Budget(all, true);
        Drip drip = o.g.drip();
        ObjectFloatMap<Item> dig = new ObjectFloatMap<>();
        ObjectFloatMap<BuildPlan> digs = new ObjectFloatMap<>();
        IntFloatMap boost = all.contains(p -> p.block instanceof Drill) ? Pipes.boosts(o.g, Liquids.water) : null;
        for(BuildPlan p : all) if(p.block instanceof Drill d){
            Item i = Flow.digs(d, p.x, p.y);
            if(i == null) continue;
            float each = 60f / d.getDrillTime(i) * Flow.ores(d, p.x, p.y).get(i);
            Drip.Pipe on = drip.at(p.x, p.y);
            if(on != null && Print.drinks(d, Liquids.water) < 0 && (on.liquids & Grid.bit(Liquids.water)) != 0) each *= 1f + (d.liquidBoostIntensity * d.liquidBoostIntensity - 1f) * boost.get(Point2.pack(p.x, p.y), 1f);
            dig.increment(i, 0f, each);
            digs.put(p, each);
        }
        Seq<Item> kinds = new Seq<>();
        for(var e : o.want) kinds.add(e.key);
        for(var e : dig) if(b.in.get(e.key, 0f) > 0) kinds.addUnique(e.key);
        ObjectFloatMap<Item> dry = new ObjectFloatMap<>();
        for(Item i : kinds){
            Port m = mines.get(i);
            float in = o.get.get(i, 0f), own = dig.get(i, 0f), need = own > 0 ? Math.max(o.want.get(i, 0f), b.in.get(i, 0f) / 60f) : o.want.get(i, 0f);
            if(m != null) in = Math.min(in, m.rate);
            //a drill that hands straight to its machine can't help out the next one
            if(in <= 0 && own > 0 && need > 0) own = Math.min(own, need * reach(all, digs, i));
            float f = need <= 0 ? 1f : (in + own) / need;
            dry.put(i, Math.min(1f, f));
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
        //wells and extractors give what the ground under them allows, and some of them run on what others bring up
        ObjectFloatMap<Liquid> wet = new ObjectFloatMap<>();
        for(int round = 0; round < 3; round++) for(Liquid l : content.liquids()){
            float made = 0, need = 0;
            boolean well = false;
            for(BuildPlan p : all){
                need += Math.max(0f, Print.drinks(p.block, l));
                if(p.block instanceof SolidPump s){
                    if(s.result != l) continue;
                    well = true;
                    made += s.pumpAmount * 60f * ground(s, p.x, p.y) * pace(s, wet, dry);
                }else if(p.block instanceof GenericCrafter c && c.outputLiquids != null) for(LiquidStack s : c.outputLiquids) if(s.liquid == l) made += s.amount * 60f * pace(c, wet, dry);
            }
            if(!well || need <= 0 || o.liquid.contains(p -> p.liquid == l && !p.optional)) continue;
            float[] net = Pipes.shares(o.g, l);
            if(net[1] > 0 && net[0] / net[1] < made / need){
                made = net[0];
                need = net[1];
            }
            wet.put(l, Math.min(1f, made / need));
            if(made / need >= o.share) continue;
            o.share = made / need;
            o.limit = l.name + " " + Budget.amount(made) + " of " + Budget.amount(need) + "/s, that is all the ground there gives";
        }
        //what its own machines make for each other
        for(var e : b.in) if(!kinds.contains(e.key) && e.value > 0){
            float made = 0;
            for(BuildPlan p : all){
                float t = Budget.period(p.block);
                if(t <= 0) continue;
                if(p.block instanceof GenericCrafter c && c.outputItems != null) for(ItemStack s : c.outputItems) if(s.item == e.key) made += s.amount * 3600f / t * pace(c, wet, dry);
                if(p.block instanceof Separator c){
                    float sum = 0, part = 0;
                    for(ItemStack s : c.results){
                        sum += s.amount;
                        if(s.item == e.key) part += s.amount;
                    }
                    made += part / sum * 3600f / t * pace(c, wet, dry);
                }
            }
            if(made <= 0 || made / e.value >= o.share) continue;
            o.share = made / e.value;
            o.limit = e.key.name + " " + Budget.amount(made / 60f) + " of " + Budget.amount(e.value / 60f) + "/s from its own machines";
        }
        for(BuildPlan p : all) if(p.block instanceof AttributeCrafter c){
            float f = c.baseEfficiency + Math.min(c.maxBoost, c.boostScale * c.sumAttribute(c.attribute, p.x, p.y)) + c.attribute.env();
            if(f < o.share){
                o.share = Math.max(0f, f);
                o.limit = c.name + " on this ground";
            }
        }
    }

    /** Share of what the machines want of an item that the drills beside them can bring, group by group: what touches or shares belts is one group. */
    private static float reach(Seq<BuildPlan> all, ObjectFloatMap<BuildPlan> digs, Item i){
        Seq<BuildPlan> l = all.select(p -> Flow.carrier(p.block) || p.block.consumesItem(i) || digs.containsKey(p) && Flow.digs((Drill)p.block, p.x, p.y) == i);
        int[] of = new int[l.size];
        IntIntMap at = new IntIntMap();
        for(int k = 0; k < l.size; k++){
            BuildPlan p = l.get(k);
            of[k] = k;
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) at.put(Point2.pack(x, y), k);
        }
        for(int k = 0; k < l.size; k++){
            BuildPlan p = l.get(k);
            //machines don't pass anything on, only drills and belts bring them together
            if(!digs.containsKey(p) && !Flow.carrier(p.block)) continue;
            for(Point2 e : Edges.getEdges(p.block.size)) join(of, k, at.get(Point2.pack(p.x + e.x, p.y + e.y), -1));
            if(p.config instanceof Point2 c) join(of, k, at.get(Point2.pack(p.x + c.x, p.y + c.y), -1));
        }
        float[] got = new float[l.size], need = new float[l.size];
        for(int k = 0; k < l.size; k++){
            BuildPlan p = l.get(k);
            if(digs.containsKey(p)) got[root(of, k)] += digs.get(p, 0f);
            else if(!Flow.carrier(p.block)) need[root(of, k)] += new Budget(Seq.with(p), true).in.get(i, 0f) / 60f;
        }
        float sum = 0, whole = 0;
        for(int k = 0; k < l.size; k++){
            sum += Math.min(got[k], need[k]);
            whole += need[k];
        }
        return whole <= 0 ? 1f : sum / whole;
    }

    private static int root(int[] of, int k){
        while(of[k] != k) k = of[k] = of[of[k]];
        return k;
    }

    private static void join(int[] of, int a, int b){
        if(b >= 0) of[root(of, a)] = root(of, b);
    }

    /** How fast a block runs on what the plant brings up itself. */
    private static float pace(Block k, ObjectFloatMap<Liquid> wet, ObjectFloatMap<Item> dry){
        float f = 1f;
        for(var e : wet) if(Print.drinks(k, e.key) > 0) f = Math.min(f, e.value);
        for(var e : dry) if(k.consumesItem(e.key)) f = Math.min(f, e.value);
        return f;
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
        return Ends.source(g, i, from.equals("core") ? null : Cmd.pos(from), edge);
    }

    /** A line into one port. */
    private Wire.Line bring(Grid g, Port p, Seq<Port> keep, Offer o, ObjectMap<Wire.Line, Float> load){
        Item i = p.item;
        Wire.Line first = o.lines.find(l -> l.item == i && l.to != null && load.containsKey(l) && load.get(l) < 0);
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
        Wire.Line l = way(g, a, p, Wire.pick(false, p.rate), keep);
        if(a.rate > 0) l.limit = Math.min(l.limit, a.rate);
        Wire.commit(g, l);
        load.put(l, -1f);
        return l;
    }

    /** A line away from one port, into the store or into a line that already goes there. */
    private Wire.Line take(Grid g, Port p, Seq<Port> keep, Offer o, ObjectMap<Wire.Line, Float> load){
        Item i = p.item;
        String to = dest(i);
        if(i == Items.sand && to.equals("core") && !opts.containsKey("sand.out")) throw new CmdError("sand stays out of the core, say where it goes with sand.out=x,y");
        Wire.Line best = null, into = null;
        CmdError no = null;
        try{
            Port b = Ends.sink(g, i, to.equals("core") ? null : Cmd.pos(to), edge);
            best = way(g, p, b, Wire.pick(false, p.rate), keep);
        }catch(CmdError e){
            no = e;
        }
        for(Wire.Line l : o.lines) if(l.item == i && l.also == p.also && load.get(l, -1f) >= 0 && load.get(l) + p.rate <= l.limit + 0.01f) try{
            Port b = Ends.join(g, l);
            if(b.ends.isEmpty()) continue;
            Wire.Line n = Wire.find(g, p, b, Wire.pick(false, p.rate), keep);
            if(best == null || n.cost + n.beside * 6f < best.cost + best.beside * 6f){
                best = n;
                into = l;
            }
        }catch(CmdError e){
            if(no == null) no = e;
        }
        if(best == null) throw no;
        Wire.commit(g, best);
        if(into != null) load.put(into, load.get(into) + p.rate);
        load.put(best, into == null ? p.rate : best.limit);
        return best;
    }

    /** By belt, or by mass driver when that is much shorter or was asked for. */
    private Wire.Line way(Grid g, Port a, Port b, Block belt, Seq<Port> keep){
        if(!driver || Wire.apart(a, b) < 16) try{
            Wire.Line l = Wire.find(g, a, b, belt, keep);
            if(l.cost < Haul.longWay || !Haul.can() || !affords()) return l;
            try{
                Wire.Line h = Haul.far(g, a, b, belt);
                return h.tiles < l.tiles / 2 ? h : l;
            }catch(CmdError e){
                return l;
            }
        }catch(CmdError e){
            if(Wire.apart(a, b) < 16 || !Haul.can()) throw e;
            try{
                return Haul.far(g, a, b, belt);
            }catch(CmdError f){
                throw e;
            }
        }
        return Haul.far(g, a, b, belt);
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
            String w = Plan.whyNot(p.block, p.x, p.y, p.rotation, null);
            if(w != null) no.put(w.replaceAll(" at \\d+,\\d+$", ""), no.get(w.replaceAll(" at \\d+,\\d+$", ""), 0) + 1);
            before.add(p);
        }
        for(var e : no) o.problems.add(e.value + " pieces don't fit: " + e.key);
        mixes(o);
        int beside = 0;
        for(Wire.Line l : o.lines) beside += l.beside;
        if(beside > 0) o.notes.add("⚠ " + beside + " belt tiles lie right beside another belt, there was no other way");
        int slots = 0;
        for(BuildPlan p : o.plans) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(base.slot(x, y)) slots++;
        if(slots > 0) o.notes.add("takes " + slots + " place" + (slots > 1 ? "s" : "") + " at the core's edge");
    }

    /** Whether what joins there is the plant's own line at one of the blueprint's entries: which belts it shares is up to who drew it. */
    private static boolean enters(Offer o, Flow.Meeting m){
        return o.lines.contains(l -> l.item != null && l.to != null && m.adds == Flow.bit(l.item) && l.to.x == m.by.x && l.to.y == m.by.y);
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
            if(own.contains(Point2.pack(m.at.x, m.at.y)) && (own.contains(Point2.pack(m.by.x, m.by.y)) || m.gate != null && own.contains(Point2.pack(m.gate.x, m.gate.y)) || j == null && enters(o, m)) && ((m.carries | m.adds) & ~moves) == 0) inside |= m.carries | m.adds;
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
        for(String n : o.spot.print.notes) if(n.startsWith("left over sand") && !opts.containsKey("out")) o.problems.add("sand comes out together with the product and would get into the core, say where it goes with out=x,y");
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
        StringBuilder s = new StringBuilder(schematic.name() + " " + schematic.width + "x" + schematic.height + ": " + (offers.isEmpty() ? base == null ? "can't be done" : "no place" : offers.size + " place" + (offers.size > 1 ? "s" : "")) + ", " + took + " ms\n");
        for(String p : problems) s.append("⚠ ").append(p).append('\n');
        for(String p : notes) s.append("· ").append(p).append('\n');
        for(int i = 0; i < offers.size; i++){
            Offer o = offers.get(i);
            int tiles = 0, bridges = 0;
            for(Wire.Line l : o.lines){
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
        for(Wire.Line l : o.lines) s.append("   ").append(l).append('\n');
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
        if(makes.any() && o.failed.isEmpty()) s.append("   gives ").append(makes.toString(", ")).append(" a minute").append(o.share < 0.995f ? ", " + Math.round(o.share * 100) + " % of what it could: " + o.limit : "").append('\n');
        return s.toString();
    }

    // ---- building it ----

    static final Seq<Job> jobs = new Seq<>();
    private static float clock;

    static void reset(){
        jobs.clear();
        last = null;
        if(thinking != null) thinking.drop();
        thinking = null;
        clock = 0;
    }

    static void tick(){
        if(jobs.isEmpty() || (clock += Time.delta) < 30f) return;
        clock = 0;
        if(busy()) giveWay();
        for(Job j : jobs) if(!j.over) try{
            j.tick();
        }catch(Throwable t){
            j.end("stopped by an error: " + t);
            Log.err("[claude-control] plant", t);
        }
    }

    /** Every queue was emptied by hand, so nobody waits for these any more. */
    static void drop(){
        for(Job j : jobs) if(!j.over){
            j.verdict = j.check.report().split("\n")[0] + ", cancelled";
            j.over = true;
        }
    }

    static boolean busy(){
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
        final Check check;
        private final IntMap<Block> mine = new IntMap<>();
        boolean over;
        String verdict = "";
        /** what the plan promised, when that is less than all of it */
        float share = 1f;
        String limit = "";
        private int again, phase;

        /** @param beside machines that stand already and are what this is built for */
        Job(String name, Seq<BuildPlan> all, @Nullable Seq<BuildPlan> beside){
            plans = all.select(p -> !(Kit.lab && helper(p.block)));
            check = new Check(name, plans, 30);
            if(beside != null) check.also(beside);
            for(BuildPlan p : plans) mine.put(Point2.pack(p.x, p.y), p.block);
        }

        Job start(){
            Plan.commit(plans, false);
            jobs.add(this);
            return this;
        }

        boolean owns(BuildPlan p){
            return !p.breaking && p.block != null && mine.get(Point2.pack(p.x, p.y)) == p.block;
        }

        void tick(){
            Seq<BuildPlan> lost = check.tick();
            if(lost.any()){
                again += lost.size;
                Plan.commit(order(lost), false);
            }
            for(Object[] f : check.fixes()) ((Building)f[0]).configure(f[1]);
            if(check.phase != phase){
                phase = check.phase;
                if(phase == Check.filling) Ctl.note(check.report());
            }
            if(check.done()) end(check.report());
        }

        void end(String s){
            over = true;
            verdict = s.trim();
            if(share < 0.995f && check.done()){
                boolean fine = !check.good && check.built() && check.output() >= share * 0.85f;
                if(fine) verdict = verdict.replaceFirst("⚠", "✓");
                verdict += "\n   " + (fine ? "that is as planned, " : "planned for ") + Math.round(share * 100) + " %: " + limit;
            }
            s = verdict;
            Ctl.note(s);
            Listen.event(s, false);
        }

        /** What it waits for, for whoever hands out work. */
        Seq<Check.Need> needs(){
            return check.needs();
        }

        String line(){
            return (over ? verdict : check.report()) + (again > 0 ? " (" + again + " pieces ordered again)" : "");
        }
    }

    // ---- the command ----

    private static Plant last;
    private static String lastText;
    private static int lastChanges;

    static void command(Ctl.Batch b, String text, boolean dry){
        Cmd.needGame();
        text = text.trim();
        if(text.equals("status")){
            b.print(jobs.isEmpty() ? "no plant was ordered" : jobs.toString("\n", Job::line));
            return;
        }
        if(text.equals("stop")){
            for(Job j : jobs) if(!j.over){
                if(!player.dead()){
                    var it = player.unit().plans.iterator();
                    while(it.hasNext()) if(j.owns(it.next())) it.remove();
                }
                Pilot.waiting.removeAll(j::owns);
                j.verdict = j.check.report().split("\n")[0] + ", stopped";
                j.over = true;
                b.print(j.line());
            }
            return;
        }
        if(text.isEmpty()) throw new CmdError("use: " + usage);
        if(Kit.foreign() != null) throw new CmdError(Kit.foreign());
        ObjectMap<String, String> o = parse(text);
        int pick = Strings.parseInt(o.get("pick", "1"), 1);
        String key = text.replaceAll("\\s*\\bpick=\\d+", "");
        if(last != null && key.equals(lastText) && (lastChanges == world.tileChanges || last.fresh())) order(b, last, o, pick, dry);
        else think(b, text, o, pick, dry, key, 0);
    }

    private static void think(Ctl.Batch b, String text, ObjectMap<String, String> o, int pick, boolean dry, String key, int again){
        Schematic s = Cmd.named(o.get(""));
        Plant[] got = {null};
        over(b, "plant " + text, () -> got[0] = plan(s, o), () -> {
            last = got[0];
            lastText = key;
            lastChanges = world.tileChanges;
            //the game may have gone on meanwhile
            if(!dry && again < 2 && last.offers.size >= pick && last.offers.get(pick - 1).whole && !fits(last.offers.get(pick - 1))) think(b, text, o, pick, false, key, again + 1);
            else order(b, last, o, pick, dry);
        });
    }

    private static @Nullable Slice thinking;

    /** Does work that takes more than a frame bit by bit while the batch waits for it. @param then what to say or order at the end */
    static void over(Ctl.Batch b, String line, Runnable work, Runnable then){
        Slice s = thinking = new Slice(work);
        if(s.step()){
            then.run();
            return;
        }
        var tiles = world.tiles;
        b.blocker = () -> {
            if(b.gone || Ctl.stopRequested || world.tiles != tiles){
                s.drop();
                if(!b.gone) b.print("✗ " + line + "\n   stopped before it was worked out, nothing was ordered");
                return true;
            }
            try{
                if(!s.step()) return false;
                b.blocker = null;
                then.run();
                //it may have to look once more
                return b.blocker == null;
            }catch(CmdError e){
                b.failed = true;
                b.print("✗ " + line + "\n   " + e.getMessage());
            }catch(Throwable t){
                b.failed = true;
                Log.err("[claude-control] " + line, t);
                b.print("✗ " + line + "\n   internal error: " + t);
            }
            return true;
        };
    }

    private static void order(Ctl.Batch b, Plant last, ObjectMap<String, String> o, int pick, boolean dry){
        if(dry){
            b.print(last.preview());
            return;
        }
        if(last.offers.isEmpty()) throw new CmdError(last.preview());
        if(pick < 1 || pick > last.offers.size) throw new CmdError("there are only " + last.offers.size + " places to pick from");
        Offer f = last.offers.get(pick - 1);
        if(!f.whole && !"ok".equals(o.get("anyway"))) throw new CmdError("nothing was ordered, it wouldn't work yet:\n" + last.problems.toString("\n", p -> "⚠ " + p) + (last.problems.any() ? "\n" : "") + last.detail(f));
        Job j = new Job("plant " + last.schematic.name() + " at " + f.spot.x + "," + f.spot.y, f.plans, null).start();
        j.share = f.share;
        j.limit = f.limit;
        b.print("+ " + last.schematic.name() + " at " + place(f) + ", " + j.plans.size + " pieces\n" + last.detail(f) + "it reports by itself when it runs, or: plant status");
        Plant.last = null;
    }

    private static boolean fits(Offer o){
        return !o.plans.contains(p -> !(Kit.lab && helper(p.block)) && Plan.whyNot(p.block, p.x, p.y, p.rotation, null) != null);
    }

    /** Whether everything still fits, after something was built elsewhere. */
    private boolean fresh(){
        return offers.any() && !offers.contains(o -> !fits(o));
    }
}
