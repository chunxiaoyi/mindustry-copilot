package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Keeps a grid alive when it makes less than it uses. The game slows everything down alike; this one switches off what
 * matters least, just enough of it, before the batteries are empty, and back on when there is room.
 * The switching is done by processors that this client puts up, so it goes on without the client.
 */
public class Power extends Algo{
    /** first line of the code in a processor that one of these put up, here or at a teammate's, and always the same; what the grid uses and the power of one step are in the second */
    static final String mark = "# claude-control power";
    private static final String facts = "# grid ", rest = "# at rest";
    /** into how many steps the machines that may stop are divided */
    static final int steps = 20;
    /** ticks between two batches that go back on */
    static final int pace = 300;
    /** most of the batteries that is kept for turrets, shields and repair, and for starting reactors; and how many seconds of the former that is to last */
    static final float reserve = 0.3f, guarded = 60;
    /** most of the batteries that is locked away for starting reactors */
    static final float locked = 0.4f;
    /** share of what the core holds that may go into processors */
    static final float spend = 0.3f;
    static final int maxSites = 24, maxLinks = 380;

    static class Load{
        Building b;
        /** power per second it uses on average, and what it matters */
        float use, score;
        int tier, level;
        Site by;
        /** a booster for turrets: with one of these it looks out for enemies, and stays on longer while there are any */
        @Nullable Seq<Building> eyes;
        /** what only helps this one and goes on and off with it */
        final Seq<Building> with = new Seq<>(2);
    }

    static class Site{
        LogicBlock type;
        int x, y;
        /** what the ground costs others, see {@link #land} */
        float land;
        LogicBuild b;
        /** somebody else has the place now */
        boolean lost;
        Site up;
        final Seq<Load> loads = new Seq<>();
        /** batteries it keeps locked for starting reactors */
        final Seq<Building> store = new Seq<>(0);
        Building meter;

        float wx(){
            return x * tilesize + type.offset;
        }

        float wy(){
            return y * tilesize + type.offset;
        }

        boolean reaches(Building o){
            return o.within(wx(), wy(), type.range + o.block.size * tilesize / 2f - 0.5f);
        }

        boolean reaches(Site o){
            return Mathf.within(wx(), wy(), o.wx(), o.wy(), type.range + o.type.size * tilesize / 2f - 0.5f);
        }
    }

    static class Grid{
        PowerGraph graph;
        /** everything that may stop, the least important first */
        final Seq<Load> loads = new Seq<>();
        final Seq<Site> sites = new Seq<>();
        float need, can, step;
        /** steps for production, then also for shields and repair, then for everything but turrets */
        int soft, firm, levels;
        /** reactors that go out when there is a little too little */
        boolean lit;
        final Seq<Building> boosters = new Seq<>();
        final IntSet has = new IntSet();
        //places to choose from: what a processor in that cell would reach
        LogicBlock type;
        int cell, cw, ch, cx, cy, left;
        float[] gain;
        Site[] spots;
        /** for which cells it was looked for one */
        boolean[] seen;
        /** how many machines are on the map of places already */
        int shown;
        boolean placed, done;
        /** what it used, smoothed, when nothing was switched off; 0 not known */
        float calm;
        /** what it takes to start the reactors again from nothing, and how much of that the locked batteries hold */
        float fire, kept, lacks;
        /** the step at which only what starts them is on, how many ticks that takes, and how many of ours start together */
        int go, burn, start;
        /** what the grid makes at most when no reactor burns */
        float cold;
    }

    /** What was written into a processor of ours. */
    static class Sent{
        long at;
        int up;
        float step, calm;
        /** the code as it should stand there */
        String code;
        final ObjectIntMap<Building> level = new ObjectIntMap<>();
        final Seq<Building> links = new Seq<>(), store = new Seq<>(0);
        /** where it measures */
        @Nullable Building meter;
    }

    /** by building, per second and without what speeds it up: power it uses on average, power it makes; and how much a booster speeds up */
    private final IntFloatMap usage = new IntFloatMap(), makes = new IntFloatMap(), boosts = new IntFloatMap();
    /** how many times as fast each one runs when the boosters that stop first are off */
    private IntFloatMap slow = new IntFloatMap();
    private final IntMap<Sent> sent = new IntMap<>();
    Seq<Grid> grids = new Seq<>(), next;
    private final Seq<LogicBuild> mine = new Seq<>();
    /** buildings that somebody else's processor looks after */
    private final IntSet foreign = new IntSet();
    /** processors that are to be told something else */
    private final Seq<Site> letters = new Seq<>();
    private Feeds feeds;
    //while a plan is made
    private final ObjectMap<PowerGraph, Grid> by = new OrderedMap<>();
    /** what each kind of machine uses on average, and what it would at full speed */
    private final ObjectFloatMap<Block> real = new ObjectFloatMap<>(), full = new ObjectFloatMap<>();
    private float sum;
    private Seq<Building> all;
    int stage;
    /** places that went to somebody else since they were chosen */
    private int gaps, missed;
    private int at, samples;
    /** the most of all turrets, shields and repair that drew power at once, by what they can draw */
    private float fought;
    private long planned, sampled, wrote, asked;
    /** letters handed out so far */
    int written;
    /** machines that one of our processors has switched off, and the step each group is at, by the processor that leads it */
    private final IntSet held = new IntSet();
    private final IntIntMap now = new IntIntMap();
    /** machines that somebody took out of one of our processors by hand: not ours to stop any more in this match */
    final IntSet spared = new IntSet();
    /** processors that still have to hear that it was switched off */
    private int resting;
    /** goes up when orders that are still on their way are out of date */
    private int round;
    private boolean urgent;
    private @Nullable String trouble;
    /** what was still to be built when this was switched off, with the code: whoever finishes one of those now, it lets go right away */
    private final IntMap<String> open = new IntMap<>();
    /** somebody said that batteries for starting reactors may be built; what has been said about them in the chat */
    private boolean wanted, saidLack, saidLow;
    private long lowSince;

    /** joins what was shot apart */
    private final Rejoin rejoin = new Rejoin();

    Power(){
        super("power", 10, "when power runs short, stops what matters least, with processors that go on without me");
        Role.listen();
        Works.listen();
        rejoin.listen();
        //what helps to build for us and belongs to nobody counts as our hand; another player's doesn't
        Events.on(EventType.BlockBuildEndEvent.class, e -> {
            if(e.breaking || player==null || e.team != player.team() || !ours(e.tile.build)) return;
            if(!on || !Auto.on){
                String c = open.get(e.tile.build.pos());
                if(c == null || !same(c, ((LogicBuild)e.tile.build).code)) return;
                Deed.take(e.tile.build, name);
                stop();
                return;
            }
            if(e.unit == null || e.unit.isPlayer()) return;
            Sent w = sent.get(e.tile.build.pos());
            if(w != null && same(w.code, ((LogicBuild)e.tile.build).code)) Deed.take(e.tile.build, name);
        });
    }

    @Override
    public void reset(){
        usage.clear();
        makes.clear();
        boosts.clear();
        slow = new IntFloatMap();
        sent.clear();
        open.clear();
        grids = new Seq<>();
        next = null;
        mine.clear();
        foreign.clear();
        letters.clear();
        spared.clear();
        held.clear();
        now.clear();
        round++;
        resting = gaps = missed = 0;
        feeds = null;
        all = null;
        stage = at = samples = 0;
        planned = sampled = wrote = asked = 0;
        urgent = wanted = saidLack = saidLow = false;
        lowSince = 0;
        trouble = null;
        rejoin.reset();
    }

    @Override
    public void run(Board board){
        Works.round(this, () -> round(board));
    }

    private void round(Board board){
        long t = (long)state.tick;
        if(t < sampled) reset();
        //a new plan can take longer than an order lives, and what gets finished without its order wouldn't be ours
        for(Board.Need n : board.needs.values()) if(n.by.equals(name) && n.kind == Board.Kind.BUILD) n.until = t + 120;
        if(t - sampled >= 60 || samples == 0){
            sample(t);
            rejoin.look();
            rejoin.round(this, board);
        }
        write(t);
        if(samples < 8) return;
        switch(stage){
            case 0 -> {
                if(planned == 0 || urgent && t - planned > 300 || t - planned > 60 * 60) collect();
            }
            case 1 -> {
                if(feeds.step(2500)) stage = 2;
            }
            case 2 -> {
                if(!sort()) return;
                stage = 3;
                at = 0;
            }
            case 3 -> {
                if(at < next.size){
                    Grid g = next.get(at);
                    if(!g.done) g.done = place(g);
                    else if(bank(g)) at++;
                    return;
                }
                //one that was finished meanwhile isn't in the new plan, and nobody would tell it what it has lost: the old plan knows it and stays until the next one is ready
                if(missed < 3 && grids.contains(g -> g.sites.contains(s -> own(world.build(s.x, s.y)) && !next.contains(n -> n.sites.contains(o -> o.x == s.x && o.y == s.y))))){
                    missed++;
                    next = null;
                    feeds = null;
                    all = null;
                    planned = t - 600;
                    urgent = true;
                    stage = at = 0;
                    break;
                }
                missed = 0;
                grids = next;
                next = null;
                gaps = 0;
                slow = feeds.slow;
                feeds = null;
                all = null;
                planned = t;
                urgent = false;
                stage = 4;
                at = 0;
            }
            case 4 -> {
                if(at < grids.size) orders(grids.get(at++), t);
                else stage = 0;
            }
        }
        if(stage == 0){
            ask(board);
            stock(board, t);
        }
        if(Role.now == Role.ALONE) tell(board);
    }

    /** With nobody else there: how much generation should be added, for whoever builds that. */
    private void tell(Board board){
        for(Grid g : grids){
            float lack = g.calm - g.graph.getLastScaledPowerIn() * 60f;
            if(level(g) == 0 || lack < g.calm * 0.02f || g.sites.isEmpty()) continue;
            Site s = g.sites.first();
            Board.Need n = board.post(name, "power:lack " + s.x + "," + s.y, Board.Kind.TELL, s.x, s.y, level(g) > g.soft ? 80 : 50, 120, "this grid needs " + (int)lack + "/s more generation");
            n.amount = (int)lack;
        }
    }

    // ---- what is there ----

    /** What each machine really uses, over the last half minute or so. */
    private void sample(long t){
        sampled = t;
        samples++;
        levels();
        for(Grid g : grids) if(apart(g)) urgent = true;
        for(Grid g : grids) twice(g);
        for(Grid g : grids) if(level(g) == 0){
            float out = g.graph.getLastScaledPowerOut() * 60;
            g.calm = g.calm == 0 ? out : g.calm + (out - g.calm) * 0.05f;
        }
        float now = 0, all = 0;
        for(Building b : player.team().data().buildings.copy()){
            Slice.breathe();
            if(!b.isValid()) continue;
            boolean off = stopped(b) || !b.enabled;
            if(guard(b)){
                all += Feeds.use(b);
                if(!off && b.shouldConsumePower) now += b.block.consPower.requestedPower(b);
            }
            if(b.block instanceof PowerGenerator && !off) makes.put(b.id, Math.max(makes.get(b.id, 0f) * 0.99f, b.getPowerProduction() * 60f));
            if(b instanceof OverdriveProjector.OverdriveBuild o){
                if(off && !boosts.containsKey(b.id)) boosts.put(b.id, ((OverdriveProjector)b.block).speedBoost);
                else if(!off && b.efficiency > 0) boosts.put(b.id, Math.max(1f, o.realBoost() / Math.max(b.power.status, 0.01f)));
            }
            if(Feeds.use(b) <= 0 || off) continue;
            //per tick, whatever the frame rate: a client that draws 30 frames a second has twice the delta
            float u = b.shouldConsumePower ? b.block.consPower.requestedPower(b) * 60f : 0f;
            float old = usage.get(b.id, u);
            usage.put(b.id, old + (u - old) / Math.min(samples, 30));
        }
        //right after loading everything seems to draw
        if(all > 0 && samples > 5) fought = Math.max(fought, now / all);
    }

    /** Whether it isn't one grid any more. */
    private static boolean apart(Grid g){
        PowerGraph is = null;
        for(Site s : g.sites) for(int i = -1; i < s.loads.size; i++){
            Building b = i < 0 ? s.meter : s.loads.get(i).b;
            if(b == null || !b.isValid() || b.power == null) continue;
            if(is == null) is = b.power.graph;
            else if(is != b.power.graph) return true;
        }
        return false;
    }

    /** for tests: treat this world like that of a client */
    static boolean blind;

    /** Whether we are told when it is switched. The server doesn't send that for drills, extractors, boosters and the like. */
    static boolean seen(Building b){
        return !blind && !net.client() || b.block.sync;
    }

    /** Continuous spare per tick, excluding output made available by curtailment.
     * A battery is a startup buffer, never a sustainable source for expansion. */
    static float spare(Building anchor){
        if(anchor==null || anchor.power==null || !anchor.isValid()) return 0;
        return Math.max(0,surplus(anchor.power.graph));
    }

    static float surplus(PowerGraph g){
        float left=g.getLastPowerProduced()-g.getLastPowerNeeded();
        if(left>0) for(Building b:g.consumers) if(!b.enabled && own(b.lastDisabler)) return 0;
        return left;
    }

    /** Whether it is off; when we aren't told, by the step of the processor that has it. */
    private boolean stopped(Building b){
        return seen(b) ? !b.enabled : held.contains(b.id);
    }

    /** Which step every group of processors is at, by the machines of which we are told. */
    private void levels(){
        IntMap<int[][]> sum = new IntMap<>();
        for(var e : sent){
            if(!own(world.build(e.key))) continue;
            int[][] c = sum.get(root(e.key), () -> new int[2][steps * 5]);
            for(var x : e.value.level){
                Building b = x.key;
                //a reactor may be off for other reasons
                if(!b.isValid() || !seen(b) || b.block instanceof OverdriveProjector || !b.enabled && !own(b.lastDisabler) && (lights(b) || b.lastDisabler != null)) continue;
                c[0][x.value]++;
                if(!b.enabled) c[1][x.value]++;
            }
        }
        now.clear();
        for(var e : sum){
            int l = 0;
            boolean any = false;
            for(int k = 1; k < e.value[0].length; k++) if(e.value[0][k] > 0){
                any = true;
                if(e.value[1][k] * 2 > e.value[0][k]) l = k;
            }
            //nothing to go by: what the processor makes of it here, which is right after joining and may drift later
            if(!any && world.build(e.key) instanceof LogicBuild b && b.executor.optionalVar("L") != null) l = Mathf.clamp((int)b.executor.optionalVar("L").num(), 0, steps * 5 - 1);
            now.put(e.key, l);
        }
        held.clear();
        for(var e : sent) if(own(world.build(e.key))){
            int l = now.get(root(e.key), 0);
            for(var x : e.value.level) if(x.value <= l) held.add(x.key.id);
        }
    }

    /** The processor whose step this one follows. */
    private int root(int pos){
        for(int i = 0; i < maxSites; i++){
            Sent w = sent.get(pos);
            if(w == null || w.up < 0 || !sent.containsKey(w.up)) break;
            pos = w.up;
        }
        return pos;
    }

    /** Whether its code is of this kind, whoever put it there. */
    static boolean ours(@Nullable Building b){
        return b instanceof LogicBuild l && l.code != null && l.code.startsWith(mark);
    }

    /** Whether we put it up and nobody has set it to something else: only these are written to. */
    static boolean own(@Nullable Building b){
        return ours(b) && Deed.holds(b);
    }

    /** Those from before we came back, or a teammate's. They go on by themselves; what they look after isn't touched. */
    private static Seq<LogicBuild> others(){
        Seq<LogicBuild> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(ours(b) && !own(b) && !((LogicBuild)b).code.contains(rest)) l.add((LogicBuild)b);
        return l;
    }

    private void collect(){
        if(planned == 0) round++;
        planned = (long)state.tick;
        urgent = false;
        //where there are no processors (Erekir) there is nothing to do
        if(!content.blocks().contains(k -> k instanceof LogicBlock l && plain(l) && Plan.available(k) == null) && !player.team().data().buildings.contains(Power::ours)) return;
        all = player.team().data().buildings.copy();
        mine.clear();
        foreign.clear();
        for(Building b : all) if(b.isValid() && b instanceof LogicBuild l){
            Slice.breathe();
            if(own(l)){
                mine.add(l);
                //what stands there counts, not what we wanted to write: it may have been refused, or be from before we came back
                Sent w = sent.get(l.pos());
                if(w == null || !same(w.code, l.code)){
                    sent.remove(l.pos());
                    w = recall(l, (long)state.tick);
                    if(w != null) sent.put(l.pos(), w);
                }else for(Building o : w.level.keys()) if(o.isValid() && l.validLink(o) && !l.links.contains(k -> world.build(k.x, k.y) == o)) spared.add(o.id);
            }
            //one that only reads or aims turrets doesn't mind, nor one of these that was told to rest
            else if(l.code != null && l.code.contains("control enabled") && !(ours(l) && l.code.contains(rest))) for(LogicLink k : l.links){
                Building o = world.build(k.x, k.y);
                if(o != null) foreign.add(o.id);
            }
        }
        feeds = new Feeds(all, player.team().core());
        feeds.uses = usage;
        feeds.makes = makes;
        feeds.boosts = boosts;
        stage = 1;
        at = 0;
        sum = 0;
        by.clear();
        real.clear();
        full.clear();
    }

    /** Whether we may switch it. What somebody else turned off stays off. */
    private boolean allowed(Building b){
        if(foreign.contains(b.id) || spared.contains(b.id) || !b.block.autoResetEnabled) return false;
        return !seen(b) || b.enabled || own(b.lastDisabler) || b.lastDisabler == null && mine.contains(l -> l.links.contains(k -> world.build(k.x, k.y) == b));
    }

    /** A reactor that takes power to run. */
    private static boolean lights(Building b){
        return b.block instanceof PowerGenerator && Feeds.use(b) > 0;
    }

    /** 0 production, 1 shields and repair, 2 what only goes when the grid is about to go black or has, -1 never. */
    static int tier(Building b, float s){
        Block k = b.block;
        if(s < Feeds.guard) return k instanceof PowerGenerator ? -1 : 0;
        if(s >= Feeds.plant || s >= Feeds.unknown && s < Feeds.fuel || k instanceof BaseTurret) return -1;
        return s < Feeds.unknown && (k instanceof OverdriveProjector || k instanceof ForceProjector || k instanceof MendProjector || k instanceof RegenProjector || k instanceof RepairTurret || k instanceof BaseShield || k instanceof ShockwaveTower || k instanceof ShieldWall || k instanceof Radar) ? 1 : 2;
    }

    /** What goes first within such a tier: what speeds up, shields, repair; what feeds turrets, reactors (cold ones first), what feeds them. */
    private static float order(Building b, float s){
        Block k = b.block;
        if(k instanceof OverdriveProjector || k instanceof Radar) return 0;
        if(b instanceof ImpactReactor.ImpactReactorBuild r) return 2 + r.warmup;
        return s >= Feeds.fuel ? lights(b) ? 2 : 4 : k instanceof MendProjector || k instanceof RegenProjector || k instanceof RepairTurret ? 2 : 1;
    }

    /** Everything that may stop, by grid, the least important first. In slices. @return true when done */
    private boolean sort(){
        if(at == 0) for(Building b : all) if(usage.containsKey(b.id)){
            real.increment(b.block, 0f, usage.get(b.id, 0f));
            full.increment(b.block, 0f, Feeds.use(b) * 60f);
        }
        for(int end = Math.min(at + 1000, all.size); at < end; at++){
            Slice.breathe();
            add(all.get(at));
        }
        if(at < all.size) return false;
        next = new Seq<>();
        for(Grid g : by.values()){
            if(g.graph.producers.isEmpty() && g.graph.batteries.isEmpty() || g.loads.size < 3 || !g.lit && g.can < g.need * 0.05f || g.need < sum * 0.01f) continue;
            g.loads.removeAll(l -> Feeds.use(l.b) * 60f < g.need * 0.0003f);
            g.loads.sort((x, y) -> x.tier != y.tier ? x.tier - y.tier : x.score != y.score ? Float.compare(x.score, y.score) : x.use != y.use ? Float.compare(y.use, x.use) : Integer.compare(x.b.pos(), y.b.pos()));
            for(Load l : g.loads) g.has.add(l.b.id);
            for(Building b : g.boosters) g.has.add(b.id);
            for(Grid o : grids) if(o.graph == g.graph || o.loads.any() && o.loads.first().b.power.graph == g.graph) g.calm = o.calm;
            if(g.calm == 0) for(LogicBuild l : mine) if(sent.containsKey(l.pos())) for(Building b : sent.get(l.pos()).level.keys()) if(g.has.contains(b.id)) g.calm = Math.max(g.calm, sent.get(l.pos()).calm);
            next.add(g);
        }
        next.sort(g -> -g.need);
        return true;
    }

    private void add(Building b){
        if(!b.isValid() || Feeds.use(b) <= 0 || b.power == null) return;
        Grid g = by.get(b.power.graph, Grid::new);
        g.graph = b.power.graph;
        float u = usage.containsKey(b.id) ? usage.get(b.id, 0f) : stopped(b) ? guess(b) : 0f, s = feeds.score.get(b, Feeds.unknown), top = Feeds.use(b) * 60f;
        float fast = feeds.fast.get(b.id, 1f), slow = feeds.slow.get(b.id, 1f);
        g.need += u * fast;
        sum += u * fast;
        boolean first = feeds.saves.containsKey(b);
        //boosters that take more than they bring go right after what makes things nobody needs
        if(first) s = Feeds.waste + 1.5f;
        int tier = tier(b, s);
        if(tier < 0 || !allowed(b)) return;
        if(s >= Feeds.fuel && b.block instanceof OverdriveProjector){
            g.boosters.add(b);
            return;
        }
        Load l = new Load();
        l.b = b;
        l.tier = tier;
        l.use = tier == 0 ? Math.max(u * (Feeds.idle(s) ? fast : slow), top * 0.02f) + feeds.saves.get(b, 0f) : top * slow;
        if(first && feeds.guards.containsKey(b)) l.eyes = feeds.guards.get(b);
        l.score = tier == 0 ? s : order(b, s);
        g.loads.add(l);
        if(tier == 0) g.can += l.use;
        g.lit |= lights(b);
    }

    // ---- where the processors go ----

    /** One that works by itself. Those that have to be cooled need a supply of their own. */
    private static boolean plain(LogicBlock l){
        for(var c : l.consumers) if(!c.optional) return false;
        return !l.privileged;
    }

    /** What it takes to build one, in item cost. */
    static float price(Block k){
        float v = 0;
        for(ItemStack s : k.requirements) v += s.amount * s.item.cost;
        return v;
    }

    /** The kind with the longest reach that the core can pay for a few times and that is cheap next to what it looks after. */
    private static @Nullable LogicBlock kind(Grid g){
        float worth = g.loads.sumf(l -> price(l.b.block));
        CoreBuild core = player.team().core();
        LogicBlock best = null;
        for(Block k : content.blocks()){
            if(!(k instanceof LogicBlock l) || !plain(l) || price(k) * 5 > worth || Plan.available(k) != null) continue;
            int n = maxSites;
            if(!state.rules.infiniteResources) for(ItemStack s : k.requirements) n = Math.min(n, (int)(core.items.get(s.item) * spend / Math.max(1f, s.amount * state.rules.buildCostMultiplier)));
            if(n < 1 || best != null && (n < 3 || l.range <= best.range) && g.left >= 3) continue;
            best = l;
            g.left = n;
        }
        return best;
    }

    /** One more place for a grid, a bit of work each time. @return true when it has enough */
    private boolean place(Grid g){
        if(!g.placed){
            g.placed = true;
            for(LogicBuild l : mine){
                if(!own(l) || next.contains(o -> o != g && o.sites.contains(s -> s.b == l))) continue;
                Site s = new Site();
                s.type = (LogicBlock)l.block;
                s.x = l.tile.x;
                s.y = l.tile.y;
                s.b = l;
                if(g.loads.contains(o -> s.reaches(o.b)) || g.graph.batteries.contains(s::reaches)) g.sites.add(s);
            }
            //places that are already on the board stay where they are
            for(Grid o : grids) for(Site q : o.sites) if((q.b == null || !q.b.isValid()) && o.graph.all.contains(b -> b.power.graph == g.graph) && free(q) && !Role.busy(q.type, q.x, q.y)){
                Site s = new Site();
                s.type = q.type;
                s.x = q.x;
                s.y = q.y;
                if(g.loads.contains(l -> s.reaches(l.b)) || g.graph.batteries.contains(s::reaches)) g.sites.add(s);
            }
            g.type = kind(g);
            if(g.type == null && g.sites.isEmpty()){
                trouble = "no processor that can be paid for";
                return true;
            }
            if(g.type == null) g.type = g.sites.first().type;
            trouble = null;
            cells(g);
            return false;
        }
        if(g.shown < g.loads.size){
            for(int end = Math.min(g.shown + 300, g.loads.size); g.shown < end; g.shown++) shine(g, g.loads.get(g.shown), worth(g.loads.get(g.shown)));
            if(g.shown < g.loads.size) return false;
            for(Site s : g.sites) take(g, s);
            //with nobody playing it only looks after what there is; from nothing it may start, to keep the grid alive, and a place that somebody else took is made up for
            if(Role.now == Role.KEEP && g.sites.any()) g.left = Math.min(g.left, gaps);
            return g.left <= 0;
        }
        if(g.left <= 0 || g.sites.size >= maxSites) return true;
        //the place that reaches the most; one that can also reach another processor keeps in step with it
        int best = -1, looked = 0;
        float least = Math.max(g.need * 0.01f, g.can * 0.015f);
        for(int turn = 0; turn < 2 && best < 0; turn++){
            //ground that is worth something to others only when no other is left, and only for a good part of the machines
            if(turn == 1) least = Math.max(least, g.can * 0.03f);
            for(;;){
                float most = least;
                int at = -1;
                for(int i = 0; i < g.gain.length; i++){
                    Site s = g.spots[i];
                    if(g.gain[i] <= most || g.seen[i] && (s == null || turn == 0 && s.land >= dear)) continue;
                    float v = g.gain[i] * (s == null || g.sites.isEmpty() || g.sites.contains(s::reaches) ? 1f : 0.8f) * (s == null ? 1f : 1f - 0.2f * Math.min(s.land, 2f));
                    if(v > most){
                        most = v;
                        at = i;
                    }
                }
                if(at < 0) break;
                if(g.seen[at]){
                    best = at;
                    break;
                }
                //where one fits in there at all
                g.seen[at] = true;
                g.spots[at] = spot(g, (g.cx + (at % g.cw + 0.5f) * g.cell) * tilesize, (g.cy + (at / g.cw + 0.5f) * g.cell) * tilesize, g.cell / 2 + 1);
                if(++looked >= 60) return false;
            }
        }
        if(best < 0) return true;
        Site s = beside(g, g.spots[best]);
        if(s.land >= dear) Auto.log(name, "no free ground", "a processor goes to " + s.x + "," + s.y + ", on ore, at an edge of the core or before a line: nothing else reaches those machines");
        g.sites.add(s);
        g.left--;
        take(g, s);
        //the ground it stands on is taken now
        for(int i = 0; i < g.spots.length; i++) if(g.spots[i] != null && Plan.overlap(g.spots[i].type, g.spots[i].x, g.spots[i].y, s.type, s.x, s.y)) g.seen[i] = false;
        return false;
    }

    private static void cells(Grid g){
        int x0 = world.width(), y0 = world.height(), x1 = 0, y1 = 0;
        for(Load l : g.loads){
            x0 = Math.min(x0, l.b.tile.x);
            x1 = Math.max(x1, l.b.tile.x);
            y0 = Math.min(y0, l.b.tile.y);
            y1 = Math.max(y1, l.b.tile.y);
        }
        g.cell = Math.max(Math.max(2, (int)(g.type.range / tilesize / 4)), Math.max(x1 - x0, y1 - y0) / 64 + 1);
        g.cx = x0;
        g.cy = y0;
        g.cw = (x1 - x0) / g.cell + 1;
        g.ch = (y1 - y0) / g.cell + 1;
        g.gain = new float[g.cw * g.ch];
        g.spots = new Site[g.cw * g.ch];
        g.seen = new boolean[g.cw * g.ch];
    }

    /** How much a machine counts when places are chosen. */
    private static float worth(Load l){
        return l.tier == 0 || lights(l.b) ? l.use : l.use / 2f;
    }

    /** Adds a machine to every cell that reaches it. */
    private static void shine(Grid g, Load l, float v){
        float r = (g.type.range + l.b.block.size * 4f) / tilesize - g.cell * 0.5f, c = g.cell;
        int ax = Math.max(0, (int)((l.b.tile.x - r - g.cx) / c)), bx = Math.min(g.cw - 1, (int)((l.b.tile.x + r - g.cx) / c));
        int ay = Math.max(0, (int)((l.b.tile.y - r - g.cy) / c)), by = Math.min(g.ch - 1, (int)((l.b.tile.y + r - g.cy) / c));
        for(int x = ax; x <= bx; x++) for(int y = ay; y <= by; y++) if(Mathf.within(g.cx + (x + 0.5f) * c, g.cy + (y + 0.5f) * c, l.b.tile.x, l.b.tile.y, r)) g.gain[x + y * g.cw] += v;
    }

    /** Hands the machines in reach over to a processor. */
    private static void take(Grid g, Site s){
        for(Load l : g.loads) if(l.by == null && s.loads.size < maxLinks && s.reaches(l.b)){
            l.by = s;
            s.loads.add(l);
            shine(g, l, -worth(l));
        }
    }

    /** Whether a place that was chosen before still holds. Our own order for it, waiting in the queue or half built, is not in its way. */
    private static boolean free(Site s){
        if(world.build(s.x, s.y) instanceof ConstructBlock.ConstructBuild c && c.current == s.type) return true;
        boolean queued = false;
        if(!player.dead()) for(BuildPlan p : player.unit().plans) queued |= !p.breaking && p.block == s.type && p.x == s.x && p.y == s.y;
        return queued ? Plan.available(s.type) == null && Build.validPlaceIgnoreUnits(s.type, player.team(), s.x, s.y, 0, true, true) : Plan.whyNot(s.type, s.x, s.y, 0, null) == null;
    }

    /** Free ground close to a point; what is wrong with it counts more than a few tiles less far. */
    private static @Nullable Site spot(Grid g, float wx, float wy, int radius){
        int cx = World.toTile(wx - g.type.offset), cy = World.toTile(wy - g.type.offset);
        Site best = null;
        float most = Float.MAX_VALUE;
        for(int dx = -radius; dx <= radius; dx++) for(int dy = -radius; dy <= radius; dy++){
            float d = Mathf.len(dx, dy);
            if(d > radius || d >= most) continue;
            int x = cx + dx, y = cy + dy;
            Tile t = world.tile(x, y);
            if(t == null || t.build != null || t.solid()) continue;
            Slice.breathe();
            float l = land(g.type, x, y, g);
            //off the map or under the guns of an enemy base: not even when there is no other
            if(l >= dear * 100) continue;
            d += l >= dear ? 1000 * l : l * radius;
            if(d >= most || Plan.whyNot(g.type, x, y, 0, null) != null) continue;
            boolean ghost = false;
            for(Teams.BlockPlan p : player.team().data().plans) ghost |= p.block != null && Plan.overlap(g.type, x, y, p.block, p.x, p.y);
            if(ghost || Role.busy(g.type, x, y)) continue;
            if(g.sites.contains(s -> s.b == null && Plan.overlap(g.type, x, y, s.type, s.x, s.y)) || Auto.board.claimed(g.type, x, y, "power") != null) continue;
            Site s = new Site();
            s.type = g.type;
            s.x = x;
            s.y = y;
            s.land = l;
            best = s;
            most = d;
        }
        return best;
    }

    /** Beside another processor, or else at some building, when about as much is in reach from there: small things all over the place are in everybody's way. */
    private static Site beside(Grid g, Site s){
        float all = reach(g, s), most = Float.MAX_VALUE;
        Site best = null;
        for(Site q : g.sites){
            if(!Mathf.within(q.wx(), q.wy(), s.wx(), s.wy(), g.type.range)) continue;
            Site n = spot(g, q.wx(), q.wy(), (q.type.size + g.type.size) / 2 + 1);
            if(n == null || n.land >= Math.min(dear, most) || reach(g, n) < all * close) continue;
            best = n;
            most = n.land;
        }
        if(best != null) return best;
        if(s.land < 0.7f) return s;
        Site n = spot(g, s.wx(), s.wy(), (int)(g.type.range * 0.4f / tilesize));
        return n != null && n.land < s.land - 0.2f && reach(g, n) >= all * near ? n : s;
    }

    /** how much of what the best place reaches is enough beside another processor, and at some building */
    static float close = 0.7f, near = 0.8f;

    /** What a processor there would have to look after. */
    private static float reach(Grid g, Site s){
        float v = 0;
        int n = 0;
        for(Load l : g.loads) if(l.by == null && n < maxLinks && s.reaches(l.b)){
            v += worth(l);
            n++;
        }
        return v;
    }

    /** From here on ground is only used when there is no other. */
    static final float dear = 10;

    /**
     * What it costs everybody else when something of ours stands there. This is the only place that judges ground, so a better
     * judge can take its place. 0 to 2: from a nook between buildings to the middle of open ground, where a factory could be
     * built. {@link #dear} and more: ore and ore walls, heat and vents, the edge of a core or a store, right before or behind
     * a line, the way out of a unit factory, the last free side of a machine. A hundred times that: where an enemy turret reaches.
     */
    static float land(Block k, int x, int y, Grid g){
        if(Rejoin.shot(k, x * tilesize + k.offset, y * tilesize + k.offset)) return dear * 100;
        int x0 = Plan.lo(k, x), x1 = Plan.hi(k, x), y0 = Plan.lo(k, y), y1 = Plan.hi(k, y);
        float cost = 0, touch = 0, edge = 0, free = 0, all = 0;
        for(int i = x0 - 4; i <= x1 + 4; i++) for(int j = y0 - 4; j <= y1 + 4; j++){
            int dx = Math.max(0, Math.max(x0 - i, i - x1)), dy = Math.max(0, Math.max(y0 - j, j - y1)), d = Math.max(dx, dy);
            Tile t = world.tile(i, j);
            if(d == 0){
                if(t == null) return dear * 100;
                if(t.overlay().itemDrop != null || t.floor().attributes.get(Attribute.heat) > 0 || t.floor().attributes.get(Attribute.steam) > 0) cost += dear;
                else if(t.floor().liquidDrop != null) cost += 0.2f;
                continue;
            }
            Building b = t == null ? null : t.build;
            boolean full = t == null || b != null || t.solid();
            if(!full) for(int n = 0; n < g.sites.size && !full; n++) full = g.sites.get(n).b == null && on(g.sites.get(n), t);
            all++;
            if(!full) free++;
            if(b != null && d <= 2 && b.block instanceof CoreBlock) cost += dear;
            if(d > 1 || dx > 0 && dy > 0) continue;
            edge++;
            if(full) touch++;
            if(b == null){
                if(t != null && t.solid() && t.wallDrop() != null) cost += dear;
            }else if(b.block instanceof StorageBlock || shuts(b, x0, y0, x1, y1)) cost += dear;
        }
        //two sides at a building are as good as it gets
        return cost + Math.max(0f, 1f - 2f * touch / edge) + free / all;
    }

    private static boolean on(Site s, Tile t){
        return t.x >= Plan.lo(s.type, s.x) && t.x <= Plan.hi(s.type, s.x) && t.y >= Plan.lo(s.type, s.y) && t.y <= Plan.hi(s.type, s.y);
    }

    /** Whether something on that ground would be in the way of what comes out of a building or goes in. */
    private static boolean shuts(Building b, int x0, int y0, int x1, int y1){
        Block k = b.block;
        int n = k instanceof PayloadBlock ? k.size : 1;
        if(k.rotate && (Feeds.carries(k) || k instanceof PayloadBlock || k instanceof PayloadConveyor)){
            if(over(b, b.rotation, n, x0, y0, x1, y1)) return true;
            //the first piece of a line, nothing leads into it yet
            Building front = b.front();
            return over(b, b.rotation + 2, n, x0, y0, x1, y1) && !b.proximity.contains(o -> o != front);
        }
        if(k instanceof ItemBridge) return b.proximity.isEmpty();
        if(b.team != player.team() || !k.acceptsItems || Feeds.carries(k)) return false;
        int free = 0;
        boolean ours = false;
        for(Point2 e : k.getEdges()){
            int ex = b.tile.x + e.x, ey = b.tile.y + e.y;
            Tile t = world.tile(ex, ey);
            if(t == null || t.build != null || t.solid()) continue;
            if(ex >= x0 && ex <= x1 && ey >= y0 && ey <= y1) ours = true;
            else free++;
        }
        return ours && free == 0;
    }

    private static boolean over(Building b, int side, int n, int x0, int y0, int x1, int y1){
        Point2 p = Geometry.d4(side);
        return Plan.lo(b.block, b.tile.x) + p.x * n <= x1 && Plan.hi(b.block, b.tile.x) + p.x * n >= x0 && Plan.lo(b.block, b.tile.y) + p.y * n <= y1 && Plan.hi(b.block, b.tile.y) + p.y * n >= y0;
    }

    // ---- what they are told ----

    /** Steps, links and code for all processors of a grid, and a letter to those that stand and should change. */
    private void orders(Grid g, long t){
        if(g.sites.isEmpty()) return;
        letters.removeAll(s -> !grids.contains(x -> x.sites.contains(s)));
        float sum = 0;
        for(Load l : g.loads) if(l.by != null && l.tier == 0) sum += l.use;
        g.step = Math.max(sum, g.need * 0.1f) / steps;
        float cum = 0;
        int base = 0, tier = 0;
        g.levels = 0;
        for(Load l : g.loads) if(l.by != null){
            while(tier < l.tier){
                if(tier++ == 0) g.soft = g.levels;
                else g.firm = g.levels;
                base = g.levels;
                cum = 0;
            }
            l.level = Math.min(base + steps, base + 1 + (int)((cum + Math.min(l.use, g.step) / 2f) / g.step));
            //reactors come back one by one
            if(lights(l.b)) l.level = Math.min(g.levels + 1, base + steps * 2);
            cum = lights(l.b) ? (l.level - base) * g.step : cum + l.use;
            g.levels = Math.max(g.levels, l.level);
        }
        if(tier < 1) g.soft = g.levels;
        if(tier < 2) g.firm = g.levels;
        for(Building b : g.boosters){
            Load to = null;
            for(Load l : g.loads) if(lights(l.b) && l.by != null && l.by.reaches(b) && b.within(l.b, ((OverdriveProjector)b.block).range + l.b.block.size * 4f) && (to == null || l.level > to.level)) to = l;
            if(to != null) to.with.add(b);
        }
        store(g);
        //one that others have left nothing for isn't worth building
        g.sites.removeAll(s -> (s.b == null || !s.b.isValid()) && s.loads.isEmpty() && s.store.isEmpty());
        //those that reach each other follow one of them, through as few others as possible; separate groups come to
        //about the same step by themselves, because they measure the same grid
        Seq<Site> left = g.sites.copy();
        left.sort(s -> (s.b != null && sent.containsKey(s.b.pos()) && sent.get(s.b.pos()).up == -1 ? -100000f : 0f) - s.type.instructionsPerTick * 1000f - s.loads.size);
        while(left.any()){
            Seq<Site> tree = Seq.with(left.remove(0));
            for(int i = 0; i < tree.size; i++) for(int j = 0; j < left.size; j++) if(left.get(j).reaches(tree.get(i))){
                left.get(j).up = tree.get(i);
                tree.add(left.remove(j--));
            }
        }
        for(Site s : g.sites) s.meter = meter(g, s);
        levels();
        int most = level(g);
        for(Site s : g.sites) if(s.b != null && !letters.contains(s) && due(g, s, t, most)) letters.add(s);
    }

    /**
     * A machine that two of ours look after is switched on and off for ever while they are at different steps. It happens when it
     * was given to another one, a new one above all, which starts the moment it stands: whoever isn't meant to any more is told first.
     */
    private void twice(Grid g){
        ObjectMap<Building, Site> by = new ObjectMap<>();
        for(Site s : g.sites){
            Sent w = sent.get(arc.math.geom.Point2.pack(s.x, s.y));
            if(w == null || !own(world.build(s.x, s.y))) continue;
            for(Building b : w.level.keys()){
                Site o = b.isValid() ? by.put(b, s) : null;
                if(o == null) continue;
                for(Site x : new Site[]{o, s}) if(x.b != null && !x.loads.contains(l -> l.b == b || l.with.contains(b))){
                    letters.remove(x);
                    letters.insert(0, x);
                }
            }
        }
    }

    /**
     * What it takes to get the reactors going again when they are all out: what they draw until they carry themselves, and what
     * can't be switched off for as long as that takes.
     */
    private void fire(Grid g){
        g.fire = 0;
        g.start = 0;
        float each = 0, net = 0, base = 0, rest = 0, ticks = 0;
        int others = 0, own = 0;
        for(Building b : g.graph.all){
            if(!b.isValid()) continue;
            if(b instanceof ImpactReactor.ImpactReactorBuild r && Feeds.use(b) > 0){
                ImpactReactor k = (ImpactReactor)b.block;
                //heat rises by a share of what is missing, output goes with its fifth power
                float make = k.powerProduction, use = Feeds.use(b), even = Mathf.pow(use / make, 0.2f), t = -(float)Math.log(1f - even) / k.warmupSpeed, sum = 0;
                if(even >= 1f || k.hasItems && r.items.total() == 0 && r.warmup < even) continue;
                for(int i = 0; i < 50; i++) sum += (use - make * Mathf.pow(1f - (float)Math.exp(-k.warmupSpeed * t * (i + 0.5f) / 50), 5)) * t / 50;
                each = Math.max(each, sum);
                net = Math.max(net, (make * 0.6f - use) * 60f);
                ticks = Math.max(ticks, t);
                if(g.loads.contains(x -> x.b == b && x.by != null)) own++;
                else others++;
                continue;
            }
            if(b.block instanceof PowerGenerator) base += b.getPowerProduction() * b.timeScale() * 60f;
        }
        if(each == 0) return;
        ObjectSet<Building> off = new ObjectSet<>();
        for(Load l : g.loads) if(l.by != null && !lights(l.b) && !(l.tier == 2 && l.score >= 4)) off.add(l.b);
        for(Building b : g.graph.all) if(b.isValid() && !lights(b) && !off.contains(b)) rest += usage.get(b.id, 0f) * slow.get(b.id, 1f);
        float lack = Math.max(0f, rest - base * 0.9f);
        g.start = Mathf.clamp(Mathf.ceil(lack / Math.max(1f, net)) + 1 - others, 0, own);
        g.burn = (int)(ticks * 1.5f);
        g.cold = base + net;
        g.fire = ((others + g.start) * each + lack * ticks / 60f) * 1.25f;
    }

    private static float room(Building b){
        return b.block.consPower.capacity;
    }

    /** How much may be locked away: what it takes, but only a share of the batteries that others put there. */
    private float may(Grid g){
        float all = 0, own = 0;
        for(Building b : g.graph.batteries) if(b.isValid()){
            if(Deed.holds(b, name)) own += room(b);
            else all += room(b);
        }
        return Math.min(g.fire, all * locked + own);
    }

    /** Batteries that may be locked, the ones that are already and big ones first. */
    private Seq<Building> batteries(Grid g){
        Seq<Building> l = g.graph.batteries.select(b -> b.isValid() && !foreign.contains(b.id) && b.block.autoResetEnabled);
        ObjectSet<Building> has = new ObjectSet<>();
        for(LogicBuild b : mine) if(sent.containsKey(b.pos())) has.addAll(sent.get(b.pos()).store);
        l.sort(b -> (has.contains(b) ? -1e9f : 0f) - room(b));
        return l;
    }

    /** One more place for a processor that keeps batteries, when those for the machines don't reach enough of them. @return true when done */
    private boolean bank(Grid g){
        fire(g);
        if(g.fire == 0) return true;
        Seq<Building> l = batteries(g);
        float most = may(g), have = 0;
        for(Building b : l) if(g.sites.contains(s -> s.reaches(b))) have += room(b);
        if(have >= most * 0.8f || g.left <= 0 || g.sites.size >= maxSites || Role.now == Role.KEEP && g.sites.contains(s -> s.b != null)) return true;
        l.removeAll(b -> g.sites.contains(s -> s.reaches(b)));
        float r = g.type.range * 0.8f, best = 0;
        Building at = null;
        for(int i = 0; i < 40 && i < l.size; i++){
            Building b = l.get((int)((long)i * l.size / Math.min(40, l.size)));
            float v = l.sumf(o -> o.within(b, r) ? room(o) : 0f);
            if(v > best){
                best = v;
                at = b;
            }
        }
        if(at == null || best < most * 0.1f) return true;
        Site s = spot(g, at.x, at.y, (int)(g.type.range * 0.4f / tilesize));
        if(s == null) return true;
        if(s.land >= dear) Auto.log(name, "no free ground", "the processor for the batteries goes to " + s.x + "," + s.y + ", on ore, at an edge of the core or before a line: nothing else reaches them");
        g.sites.add(s);
        g.left--;
        take(g, s);
        return false;
    }

    /** Hands batteries to the processors, as much as it takes. */
    private void store(Grid g){
        for(Site s : g.sites) s.store.clear();
        g.kept = g.lacks = 0;
        g.go = g.levels;
        if(g.fire == 0) return;
        Seq<Load> own = new Seq<>();
        for(Load l : g.loads) if(l.by != null){
            if(lights(l.b)) own.add(l);
            else if(l.tier == 2 && l.score >= 4) g.go = Math.min(g.go, l.level - 1);
        }
        own.sort(l -> -l.level);
        if(g.start > 0 && g.start <= own.size) g.go = Math.min(g.go, own.get(g.start - 1).level - 1);
        float all = may(g), most = all, is = 0;
        Seq<Building> free = batteries(g);
        //about right already: another choice every time would only make letters
        for(LogicBuild b : mine) if(sent.containsKey(b.pos())) is += sent.get(b.pos()).store.sumf(o -> free.contains(o) ? room(o) : 0f);
        if(is >= most * 0.8f && is <= most * 1.6f) most = is;
        for(Building b : free){
            if(g.kept >= most) break;
            if(g.kept + room(b) > most + room(free.first()) * 0.5f) continue;
            Site to = null;
            for(Site s : g.sites) if(s.loads.size + s.store.size < maxLinks && s.reaches(b) && (to == null || s.store.size > to.store.size)) to = s;
            if(to == null) continue;
            to.store.add(b);
            g.kept += room(b);
        }
        //room that isn't there at all; what is only out of reach needs a processor closer by
        g.lacks = all >= g.fire * 0.8f ? 0f : g.fire - all;
    }

    /** A building on the grid that won't be missing soon: what most others hang on. */
    private static @Nullable Building meter(Grid g, Site s){
        Building best = null;
        int most = -1;
        for(Building b : g.graph.all){
            int n = b.block instanceof PowerNode ? 1000 + b.power.links.size : b.block instanceof Battery ? 500 : 0;
            if(n > most && s.reaches(b)){
                best = b;
                most = n;
            }
        }
        return best;
    }

    /** The highest step any processor of the grid is at. */
    int level(Grid g){
        int l = 0;
        for(Site s : g.sites) if(s.b != null) l = Math.max(l, now.get(root(s.b.pos()), 0));
        return l;
    }

    /** Where a processor starts: at the step it is at, a new one at about that of the others. */
    private int level(Grid g, Site s){
        if(s.b != null && sent.containsKey(s.b.pos())) return now.get(root(s.b.pos()), 0);
        int sum = 0, n = 0;
        for(Site o : g.sites) if(o.b != null && sent.containsKey(o.b.pos())){
            sum += now.get(root(o.b.pos()), 0);
            n++;
        }
        return n == 0 ? 0 : sum / n;
    }

    private static boolean same(@Nullable String a, String b){
        return a != null && a.trim().equals(b.trim());
    }

    /** Reads back from its code what a processor of ours was told, after coming back into a game. */
    private static @Nullable Sent recall(LogicBuild b, long t){
        Sent w = new Sent();
        w.at = t;
        w.up = -1;
        w.code = b.code;
        ObjectMap<String, Building> names = new ObjectMap<>();
        for(LogicLink k : b.links){
            Building o = world.build(k.x, k.y);
            if(o == null) continue;
            names.put(k.name, o);
            w.links.add(o);
        }
        int level = 0;
        boolean store = false;
        for(String l : b.code.split("\n")){
            String[] p = l.split(" ");
            if(l.startsWith(facts)){
                w.step = Strings.parseFloat(p[p.length - 1], 0f);
                w.calm = Strings.parseFloat(p[p.length - 2], 0f);
            }
            else if(l.startsWith("sensor in ")) w.meter = names.get(p[2]);
            else if(l.startsWith("kept:")) store = false;
            else if(l.startsWith("jump kept ")) store = true;
            else if(store && l.startsWith("control enabled ") && names.containsKey(p[2])) w.store.add(names.get(p[2]));
            else if(l.startsWith("jump own strictEqual")) w.up = names.containsKey(p[3]) ? names.get(p[3]).pos() : -2;
            else if(l.startsWith("op lessThan v L ")) level = Strings.parseInt(p[4], 0);
            else if(level > 0 && l.startsWith("control enabled ") && names.containsKey(p[2])) w.level.put(names.get(p[2]), level);
        }
        return w.step > 0 && level > 0 ? w : null;
    }

    /** What a machine that is off would use, when it was never seen running: its part of the step it belongs to, or like others of its kind. */
    private float guess(Building b){
        float use = Feeds.use(b) * 60f;
        for(Sent w : sent.values()){
            int k = w.level.get(b, 0);
            if(k == 0) continue;
            float sum = 0;
            for(Sent o : sent.values()) for(var e : o.level) if(e.value == k) sum += Feeds.use(e.key) * 60f;
            //more than its own number when it was sped up
            return Math.min(use * 3f, w.step * use / Math.max(sum, 1f));
        }
        return use * (full.get(b.block, 0f) > 0 ? real.get(b.block, 0f) / full.get(b.block, 0f) : 0.5f);
    }

    private boolean due(Grid g, Site s, long t, int most){
        Sent w = sent.get(s.b.pos());
        if(w == null) return true;
        //never hold on to something that has become vital or belongs to somebody else
        for(Building b : w.level.keys()) if(b.isValid() && !g.has.contains(b.id)) return true;
        //the grid came apart: it measures or follows on the other side
        if(w.meter != null && w.meter.isValid() && w.meter.power.graph != g.graph || w.up >= 0 && own(world.build(w.up)) && !g.sites.contains(o -> o.b != null && o.b.pos() == w.up)) return true;
        if(t - w.at < 60 * (s.store.size != w.store.size ? 20 : 120)) return false;
        //while machines are stopped only a lot that it doesn't know yet is worth starting over
        if(most > 0) return s.loads.sumf(l -> w.level.containsKey(l.b) ? 0f : l.use) > g.need * 0.05f;
        if(s.store.size != w.store.size || s.store.contains(b -> !w.store.contains(b))) return true;
        if(w.up != (s.up == null ? -1 : s.up.b == null ? -2 : s.up.b.pos()) || s.meter != null && !w.links.contains(s.meter)) return true;
        float moved = 0, sum = 0;
        for(Load l : s.loads){
            sum += l.use;
            if(!w.level.containsKey(l.b) || Math.abs(w.level.get(l.b, 0) - l.level) > steps / 7) moved += l.use;
        }
        return moved > Math.max(sum * 0.15f, g.need * 0.01f) || Math.abs(w.step - g.step) > g.step * 0.3f;
    }

    /** Code and links for one processor. */
    private byte[] letter(Grid g, Site s, int start, long t){
        Seq<LogicLink> links = new Seq<>();
        ObjectMap<Building, String> names = new ObjectMap<>();
        ObjectIntMap<String> count = new ObjectIntMap<>();
        StringBuilder c = new StringBuilder(mark).append('\n').append(facts).append((int)(g.calm > 0 ? g.calm : g.need)).append(' ').append(Strings.fixed(g.step, 1)).append('\n');
        if(s.meter != null) names.put(s.meter, link(s, s.meter.block, s.meter.tile.x, s.meter.tile.y, count, links));
        for(Load l : s.loads){
            if(!names.containsKey(l.b)) names.put(l.b, link(s, l.b.block, l.b.tile.x, l.b.tile.y, count, links));
            for(Building b : l.with) if(!names.containsKey(b)) names.put(b, link(s, b.block, b.tile.x, b.tile.y, count, links));
        }
        for(Building b : s.store) if(!names.containsKey(b)) names.put(b, link(s, b.block, b.tile.x, b.tile.y, count, links));
        String up = s.up == null ? null : link(s, s.up.type, s.up.x, s.up.y, count, links);
        //whatever it had until now and doesn't any more is let go first; it may be off without us being told
        Sent had = s.b == null ? null : sent.get(s.b.pos());
        if(s.b != null) for(LogicLink k : s.b.links){
            Building b = world.build(k.x, k.y);
            if(b == null || !switched(b) || names.containsKey(b) && (b != s.meter || s.store.contains(b)) || !s.reaches(b)) continue;
            //let go by the last letter already: another one may look after it now
            if(had != null && !had.level.containsKey(b) && !had.store.contains(b) && b.lastDisabler != s.b) continue;
            if(names.containsKey(b)){
                c.append("control enabled ").append(names.get(b)).append(" 1 0 0 0\n");
                continue;
            }
            c.append("control enabled ").append(link(s, b.block, b.tile.x, b.tile.y, count, links)).append(" 1 0 0 0\n");
        }
        c.append("set L ").append(start).append("\nset w 4\nset hold 0\nset last -99999\nset avg 0\nset go 0\nset ob 2\nset gone -99999\nset seen @tick\nset since @tick\nset t @tick\nloop:\n");
        if(up != null) c.append(follow.replace("METER", s.meter == null ? "null" : names.get(s.meter)).replace("UP", up));
        c.append(head.replace("GATES\n", gates(g)).replace("METER", s.meter == null ? "null" : names.get(s.meter)).replace("STEP", Strings.fixed(g.step, 1)).replace("LEVELS", g.levels + "").replace("SOFT", g.soft + "").replace("FIRM", g.firm + "").replace("RESERVE", share(g, reserve)).replace("FIGHT", (int)fight(g) + "").replace("BASE", (int)(g.need - g.loads.sumf(l -> l.by != null && l.tier == 0 ? l.use : 0f)) + "").replace("GUARDED", (int)guarded + "").replace("STORE", g.kept > 0 ? "1" : "0").replace("OPEN", Strings.fixed(g.graph.batteries.sumf(Power::room) - g.kept / 2f, 0)).replace("GO", g.go + "").replace("BURN", g.burn + "").replace("LIT", g.lit || g.fire > 0 ? "1" : "0").replace("COLD", (int)g.cold + "").replace("PACE", pace + "").replace("BATCH", steps / 5 + "").replace("BEAR", g.lit || g.fire > 0 ? "0" : "-0.25"));
        if(s.store.any()){
            //charged from what is left over only, and open only to start reactors
            String n = names.get(s.store.first());
            c.append("sensor c ").append(n).append(" @totalPower\nsensor y ").append(n).append(" @powerNetIn\nsensor z ").append(n).append(" @powerNetOut\njump full equal ob 1\nop mul z z 1.05\nfull:\nop lessThan v c ").append(Strings.fixed(s.store.first().block.consPower.capacity * 0.98f, 0)).append("\nop greaterThan h y z\nop land v v h\nop or v v go\njump kept equal v ob\nset ob v\n");
            for(Building b : s.store) c.append("control enabled ").append(names.get(b)).append(" v 0 0 0\n");
            c.append("kept:\n");
        }
        IntMap<Seq<Load>> by = new IntMap<>();
        for(Load l : s.loads) by.get(l.level, Seq::new).add(l);
        for(int k = 1; k <= g.levels; k++){
            Seq<Load> l = by.get(k);
            if(l == null) continue;
            if(l.contains(o -> lights(o.b))){
                //one that makes more than it takes stays on
                for(Load o : l){
                    String n = names.get(o.b);
                    c.append("op lessThan v L ").append(k).append("\nsensor h ").append(n).append(" @heat\nop greaterThan h h 0.72\nop or v v h\ncontrol enabled ").append(n).append(" v 0 0 0\n");
                    for(Building b : o.with) c.append("control enabled ").append(names.get(b)).append(" v 0 0 0\n");
                }
                continue;
            }
            c.append("op lessThan v L ").append(k).append("\njump do").append(k).append(" notEqual v o").append(k).append("\njump end").append(k).append(" equal v 1\ndo").append(k).append(":\nset o").append(k).append(" v\n");
            for(Load o : l) if(o.eyes == null) c.append("control enabled ").append(names.get(o.b)).append(" v 0 0 0\n");
            c.append("end").append(k).append(":\n");
            for(Load o : l) if(o.eyes != null){
                String n = names.get(o.b);
                Building e = o.eyes.find(x -> x.isValid() && s.reaches(x) && !foreign.contains(x.id));
                if(e != null && !names.containsKey(e)) names.put(e, link(s, e.block, e.tile.x, e.tile.y, count, links));
                c.append(watch.replace("EYE", e == null ? n : names.get(e)).replace("DOME", n).replace("SOFT", g.soft + "").replace("AT", k + ""));
            }
        }
        c.append("jump loop always\n");
        Sent w = new Sent();
        w.at = t;
        w.up = s.up == null ? -1 : s.up.b == null ? -2 : s.up.b.pos();
        w.code = c.toString();
        w.step = g.step;
        w.meter = s.meter;
        w.calm = g.calm > 0 ? g.calm : g.need;
        for(Load l : s.loads){
            w.level.put(l.b, l.level);
            for(Building b : l.with) w.level.put(b, l.level);
        }
        w.store.addAll(s.store);
        for(LogicLink k : links) w.links.add(world.build(k.x + s.x, k.y + s.y));
        sent.put(arc.math.geom.Point2.pack(s.x, s.y), w);
        return LogicBlock.compress(c.toString(), links);
    }

    /** Whether it is something that we switch. */
    private static boolean switched(Building b){
        return Feeds.use(b) > 0 || b.block instanceof Battery;
    }

    /**
     * What draws several steps at once would be off and on again all the time: off, there is a lot to spare, and with it too
     * little again. So it only comes back when what is to spare is enough for all of it, or the batteries are nearly full.
     */
    private static String gates(Grid g){
        StringBuilder s = new StringBuilder();
        Seq<Load> big = g.loads.select(l -> l.by != null && l.tier == 0 && l.use >= g.step * 2f);
        big.sort(l -> -l.level);
        for(int i = 0; i < Math.min(big.size, 12); i++){
            Load l = big.get(i);
            s.append("jump g").append(i).append(" lessThan L ").append(l.level).append("\nop sub x L n\njump g").append(i).append(" greaterThanEq x ").append(l.level)
                .append("\njump g").append(i).append(" greaterThanEq N ").append(Mathf.round(l.use / g.step)).append("\nop sub n L ").append(l.level).append("\ng").append(i).append(":\n");
        }
        return s.toString();
    }

    /** Turrets, shields and repair: what draws power in a fight. */
    private static boolean guard(Building b){
        return !(b.block instanceof OverdriveProjector) && Feeds.use(b) > 0 && (b.block instanceof BaseTurret || tier(b, Feeds.guard) == 1);
    }

    /** What the guards of a grid draw in a fight, per second: at most as many at once as were ever seen, with half as much again. */
    private float fight(Grid g){
        if(g.lit || g.fire > 0) return 1e8f;
        return g.graph.all.sumf(b -> b.isValid() && guard(b) ? Feeds.use(b) * 60f : 0f) * (fought > 0 ? Mathf.clamp(fought * 1.5f, 0.05f, 1f) : 0.25f);
    }

    /** A share of all batteries as a share of those that aren't locked. */
    private static String share(Grid g, float r){
        float all = 0;
        for(Building b : g.graph.batteries) all += b.block.consPower.capacity;
        return Strings.fixed(g.kept <= 0 ? r : Math.max(0.02f, (r * all - g.kept) / Math.max(1f, all - g.kept)), 3);
    }

    private static String link(Site s, Block k, int x, int y, ObjectIntMap<String> count, Seq<LogicLink> links){
        String n = LogicBlock.getLinkName(k);
        int i = count.get(n, 0) + 1;
        count.put(n, i);
        links.add(new LogicLink(x - s.x, y - s.y, n + i, true));
        return n + i;
    }

    /**
     * What the others do: they take the step of the one they follow, unless that is gone or has been on another grid for some
     * seconds. The batteries tell, or the generators where there are none; it looks at them a little earlier or later.
     */
    static String follow = """
        sensor cap METER @powerNetCapacity
        jump own strictEqual UP null
        read c UP "cap"
        jump far notEqual c cap
        jump same greaterThan cap 0
        sensor in METER @powerNetIn
        read c UP "in"
        op sub c c in
        op abs c c 0
        op mul x in 0.2
        jump same lessThanEq c x
        far:
        op sub y @tick seen
        jump own greaterThan y 120
        jump take always
        same:
        set seen @tick
        take:
        read L UP "L"
        read go UP "go"
        jump act always
        own:
        """;

    /**
     * What the first processor does: measures and picks the step L. All in power per second. Down to a share r of the
     * batteries nothing happens; then it sheds what is missing, at most to the end M of the tier it is in. Back on in
     * the opposite order while nothing is missing, a fifth every five seconds; looking at how much there is to spare,
     * or waiting longer after a start that was too early, brought nothing back sooner in the comparisons.
     * Processors that can't reach each other keep about the same step because the one that has stopped the least stops
     * first. With production, shields and reactors off (black) the batteries fill until they can light the reactors
     * one after the other, with twice as much in store each time that turns out too early. When it is short even then, the
     * locked batteries are opened (go) and the reactors start on them, with what feeds them and nothing else. Those that
     * can't reach the one that opened them notice that the grid suddenly holds more while it is short.
     * Where reactors depend on it, everything goes off at once when the batteries are empty: they lose half their output in
     * the first quarter of a second. Nothing comes back there before there is enough for two seconds in the batteries.
     */
    static String head = """
        sensor in METER @powerNetIn
        sensor out METER @powerNetOut
        sensor st METER @powerNetStored
        sensor cap METER @powerNetCapacity
        op sub dt @tick t
        set t @tick
        op sub b in out
        op div k dt 15
        op min k k 1
        op sub e b avg
        op mul e e k
        op add avg avg e
        jump act lessThan @tick hold
        jump shut equal go 0
        op mul y out 0.1
        jump lit greaterThan b y
        op sub y @tick gone
        jump act lessThan y BURN
        set go 0
        set L LEVELS
        op mul w w 2
        op min w w 600
        jump act always
        lit:
        set go 0
        set last @tick
        set since @tick
        jump act always
        shut:
        jump alone equal STORE 0
        jump alone lessThan cap OPEN
        jump alone greaterThanEq b 0
        jump open greaterThan L GO
        alone:
        op div f L LEVELS
        set M SOFT
        op sub x in BASE
        op max x x 0
        op sub x FIGHT x
        op mul x x GUARDED
        op div r x cap
        op max r r 0.03
        op min r r RESERVE
        set tol 0
        jump lim lessThan L SOFT
        op mul tol out BEAR
        set M FIRM
        op div r r 3
        jump lim lessThan L FIRM
        set M LEVELS
        set r 0.01
        lim:
        op mul x cap r
        op sub x st x
        op mul m out 0.02
        set q avg
        op mul y b -3
        jump calm greaterThan x y
        op min q avg b
        calm:
        op sub n q m
        op div n n STEP
        jump more greaterThanEq q 0
        jump act greaterThan q tol
        op mul y f 8
        op sub y y 16
        op mul y y q
        jump act greaterThan x y
        jump dark greaterThanEq L LEVELS
        op mul y q -4
        jump hard lessThan x y
        op div n n 2
        hard:
        op floor n n 0
        op sub L L n
        op min L L M
        jump some1 equal LIT 0
        op mul y cap 0.01
        jump some1 greaterThan st y
        set L LEVELS
        op add hold @tick 15
        jump act always
        some1:
        set since @tick
        op add hold @tick 50
        op sub y @tick last
        jump act greaterThan y 7200
        op mul w w 2
        op min w w 600
        jump act always
        dark:
        jump act equal STORE 0
        op sub y @tick gone
        op mul x w 300
        op min x x 3600
        jump act lessThan y x
        open:
        set go 1
        set gone @tick
        set L GO
        op add hold @tick 120
        jump act always
        more:
        op floor n n 0
        set N n
        op sub y @tick since
        jump least lessThan L LEVELS
        jump least equal STORE 0
        jump dark lessThan in COLD
        least:
        jump some greaterThan L 0
        jump act lessThan y 18000
        set w 4
        jump act always
        some:
        op mul e cap 0.9
        jump act lessThan y PACE
        jump safe equal LIT 0
        op mul x out 2
        op min x x e
        jump act lessThan st x
        safe:
        jump black greaterThan L FIRM
        jump tight lessThan cap 1
        op max n n 1
        jump tight lessThan st e
        set n BATCH
        set N LEVELS
        tight:
        jump act lessThan n 1
        op min n n BATCH
        jump back always
        black:
        jump warm equal STORE 0
        jump dark lessThan in COLD
        warm:
        op min n n BATCH
        jump back greaterThanEq n 1
        jump act lessThan cap 1
        op mul x STEP w
        op mul x x 5
        op min x x e
        jump act lessThan st x
        set n 1
        back:
        GATES
        op sub L L n
        op max L L 0
        set last @tick
        set since @tick
        op add hold @tick 50
        act:
        """;

    /** What a booster for turrets does: off early like the others, but while enemies are around and until five seconds later only with the shields. */
    static String watch = """
        op lessThan v L AT
        radar enemy any any distance EYE 1 h
        jump noDOME strictEqual h null
        set tDOME @tick
        noDOME:
        jump doDOME equal tDOME null
        op sub h @tick tDOME
        op lessThan h h 300
        op lessThanEq y L SOFT
        op land h h y
        op or v v h
        doDOME:
        control enabled DOME v 0 0 0
        """;

    /** Hands out one letter a second: the server counts settings, 25 in 6 seconds for all that this client does. */
    private void write(long t){
        if(letters.isEmpty() || t - wrote < 60) return;
        Site s = letters.first();
        Grid g = grids.find(x -> x.sites.contains(s));
        if(g == null || !own(s.b)){
            letters.remove(0);
            return;
        }
        if(!Gate.pass(false)) return;
        letters.remove(0);
        wrote = t;
        written++;
        tell(s.b, letter(g, s, level(g, s), t));
    }

    private void tell(LogicBuild b, byte[] letter){
        b.configure(letter);
        Deed.take(b, name);
    }

    // ---- everything else ----

    private static String key(Site s){
        return "power:" + s.x + "," + s.y;
    }

    /** Waits behind what is needed now, but not for ever: a busy base always has something else to do. Most when a shortage would put reactors out, and none stands yet. */
    private float urgency(Grid g, Site s, boolean low){
        if(low) return g.lit || g.fire > 0 ? 85 : 75;
        //a reactor that goes out stays out: these come before everything that only pays
        if(g.lit || g.fire > 0) return 80;
        if(asked == 0) asked = (long)state.tick;
        return Math.min(60, 35 + (s == g.sites.first() ? 5 : 0) + (float)(state.tick - asked) / 1200f);
    }

    /** Asks for the processors that don't stand yet. */
    private void ask(Board board){
        boolean wrote = false;
        //places that are not wanted any more, as long as nobody has begun there
        for(Board.Need n : board.all(Board.Kind.BUILD)) if(n.by.equals(name) && !n.key.startsWith("power:store") && !rejoin.asks(n.key) && !grids.contains(g -> g.sites.contains(s -> n.key.equals(key(s))))){
            //what is half up is finished, so that nothing is left lying about that nobody looks after
            if(world.build(n.x, n.y) instanceof ConstructBlock.ConstructBuild) n.until = state.tick + 120;
            else Works.withdraw(n);
        }
        for(Grid g : grids){
            boolean low = lacks(g);
            g.sites.removeAll(s -> s.lost);
            for(Site s : g.sites){
                if(own(s.b)) continue;
                String key = key(s);
                Building is = world.build(s.x, s.y);
                if(own(is) && is.block == s.type){
                    //it has just been finished
                    s.b = (LogicBuild)is;
                    urgent = true;
                    board.drop(key);
                    continue;
                }
                boolean begun = is instanceof ConstructBlock.ConstructBuild c && c.current == s.type;
                //somebody asked for the place since we chose it: whoever asked first has it
                if(!begun && board.get(key) == null && board.claimed(s.type, s.x, s.y, name) != null){
                    s.lost = true;
                    gaps++;
                    urgent = true;
                    continue;
                }
                if(!begun && taken(s)){
                    //somebody else's by now, or set by somebody else
                    if(sent.remove(arc.math.geom.Point2.pack(s.x, s.y)) != null) Auto.log(name, "the processor at " + s.x + "," + s.y + " is somebody else's or was changed", "hands off");
                    if(board.get(key) != null) Works.withdraw(board.get(key));
                    s.b = null;
                    s.lost = true;
                    gaps++;
                    urgent = true;
                    continue;
                }
                s.b = null;
                //somebody is at work there
                if(!begun && Role.busy(s.type, s.x, s.y)){
                    if(board.get(key) != null) Works.withdraw(board.get(key));
                    continue;
                }
                Board.Need n = board.post(name, key, Board.Kind.BUILD, s.x, s.y, urgency(g, s, low), 120, s.loads.isEmpty() ? "a processor that keeps " + s.store.size + " batteries full for starting the reactors" : "a processor that stops " + s.loads.size + " less important machines when power runs short");
                if(!n.plans.isEmpty()) continue;
                if(wrote) return;
                wrote = true;
                n.plans.add(new BuildPlan(s.x, s.y, 0, s.type, letter(g, s, 0, (long)state.tick)));
            }
        }
    }

    /** Whether the reactors could be started from nothing: says so once when they couldn't, and has batteries built where that is wanted. */
    private void stock(Board board, long t){
        for(Grid g : grids) if(g.fire > 0 && !g.sites.contains(s -> s.b == null)){
            Site s = g.sites.max(x -> x.store.size);
            if(g.lacks > 0){
                Block k = bigger(g);
                int n = k == null ? 0 : Mathf.ceil(g.lacks / k.consPower.capacity);
                String what = k == null ? (int)g.lacks + " more battery room" : n + " more " + k.name;
                board.post(name, "power:start " + s.x + "," + s.y, Board.Kind.TELL, s.x, s.y, 40, 120, "if the reactors ever go out, starting them takes " + (int)g.fire + ", " + (int)g.kept + " of that is locked away in batteries; " + what + " on this grid would do, auto power store lets me build them").amount = n;
                if(!saidLack){
                    saidLack = true;
                    Talk.say(Talk.tr("冲击堆要是全停了，现在留的电点不回来，还差 " + (k == null ? "" : n + " 个" + k.localizedName), "if the reactors ever go out there isn't enough kept to start them: " + what + " short"));
                }
                if(k != null && (wanted || Role.now == Role.ALONE)) more(board, g, k, n);
            }
            if(g.kept <= 0 || level(g) > 0) continue;
            float has = 0, room = 0;
            for(Site x : g.sites) for(Building b : x.store) if(b.isValid()){
                has += b.power.status * room(b);
                room += room(b);
            }
            if(has >= room * 0.9f) lowSince = t;
            else if(!saidLow && t - lowSince > 60 * 180){
                saidLow = true;
                Talk.say(Talk.tr("留给冲击堆点火的电池才充到 " + (int)(has / room * 100) + "%", "the batteries kept for starting the reactors are only at " + (int)(has / room * 100) + "%"));
            }
        }
    }

    /** The battery with the most room for its price that the core can spare. */
    private static @Nullable Block bigger(Grid g){
        Block best = null;
        for(Block k : content.blocks()){
            if(!(k instanceof Battery) || Plan.available(k) != null || best != null && k.consPower.capacity / price(k) <= best.consPower.capacity / price(best)) continue;
            if(state.rules.infiniteResources || player.team().core().items.has(k.requirements, state.rules.buildCostMultiplier / spend)) best = k;
        }
        return best;
    }

    /** A few batteries at a time, next to a processor, where they join this grid by themselves and no other. */
    private void more(Board board, Grid g, Block k, int n){
        String key = "power:store " + g.sites.first().x + "," + g.sites.first().y;
        Board.Need old = board.get(key);
        if(old != null){
            old.until = state.tick + 120;
            if(old.plans.contains(p -> world.build(p.x, p.y) == null || world.build(p.x, p.y).block != p.block)) return;
            board.drop(key);
            urgent = true;
            return;
        }
        n = Math.min(n, 8);
        if(!state.rules.infiniteResources) for(ItemStack i : k.requirements) n = Math.min(n, (int)(player.team().core().items.get(i.item) * spend / Math.max(1f, i.amount * state.rules.buildCostMultiplier)));
        Seq<BuildPlan> l = new Seq<>();
        for(Site s : g.sites){
            int r = (int)(s.type.range / tilesize * 0.7f);
            for(int turn = 0; turn < 2; turn++) for(int d = 2; d <= r && l.size < n; d++) for(int i = -d; i <= d && l.size < n; i++) for(int side = 0; side < 4 && l.size < n; side++){
                int x = s.x + (side == 0 ? i : side == 1 ? -i : side == 2 ? d : -d), y = s.y + (side == 0 ? d : side == 1 ? -d : i);
                Slice.breathe();
                Tile t = world.tile(x, y);
                //batteries are only a wish, never on ground that is worth something, and first where they touch something
                if(t == null || t.build != null || land(k, x, y, g) >= (l.contains(q -> beside(k, x, y, q)) ? dear : Math.min(dear, turn + 1.2f)) || !joins(g, k, t) || Plan.whyNot(k, x, y, 0, l) != null || Role.busy(k, x, y)) continue;
                boolean ghost = false;
                for(Teams.BlockPlan p : player.team().data().plans) ghost |= p.block != null && Plan.overlap(k, x, y, p.block, p.x, p.y);
                if(!ghost && Auto.board.claimed(k, x, y, name) == null) l.add(new BuildPlan(x, y, 0, k));
            }
            if(l.size >= n) break;
        }
        if(l.isEmpty()) return;
        Board.Need need = board.post(name, key, Board.Kind.BUILD, l.first().x, l.first().y, 40, 120, l.size + " batteries that are kept for starting the reactors");
        need.plans.addAll(l);
    }

    private static boolean beside(Block k, int x, int y, BuildPlan q){
        return Math.max(Math.abs(x - q.x), Math.abs(y - q.y)) <= (k.size + q.block.size) / 2 && (Math.abs(x - q.x) < k.size || Math.abs(y - q.y) < k.size);
    }

    /** Whether something with power there would be connected to this grid, and to no other. */
    private static boolean joins(Grid g, Block k, Tile t){
        boolean[] is = {false, true};
        for(var e : k.getEdges()){
            Building o = world.build(t.x + e.x, t.y + e.y);
            if(o == null || o.power == null || !o.block.connectedPower || !o.block.consumesPower && !o.block.outputsPower || o.block.insulated) continue;
            if(o.team == player.team() && o.power.graph == g.graph) is[0] = true;
            else is[1] = false;
        }
        if(!is[1]) return false;
        PowerNode.getNodeLinks(t, k, player.team(), o -> {
            if(o.power.graph == g.graph) is[0] = true;
            else is[1] = false;
        });
        return is[0] && is[1];
    }

    /** Whether something else stands on the ground of a processor that is to be built. */
    private static boolean taken(Site s){
        for(int x = Plan.lo(s.type, s.x); x <= Plan.hi(s.type, s.x); x++) for(int y = Plan.lo(s.type, s.y); y <= Plan.hi(s.type, s.y); y++) if(world.build(x, y) != null) return true;
        return false;
    }

    /** For tests: what it would do. */
    String plan(){
        StringBuilder s = new StringBuilder();
        for(Grid g : grids){
            s.append("grid of ").append(g.graph.all.size).append(": uses ").append((int)g.need).append("/s, ").append(g.loads.size).append(" machines may stop, ").append((int)g.can).append("/s; ").append(g.sites.size).append(" processors reach ").append((int)g.loads.sumf(l -> l.by == null || l.tier > 0 ? 0f : l.use)).append("+").append((int)g.loads.sumf(l -> l.by == null || l.tier != 1 ? 0f : l.use)).append("+").append((int)g.loads.sumf(l -> l.by == null || l.tier != 2 ? 0f : l.use)).append("/s in ").append(g.soft + "+" + (g.firm - g.soft) + "+" + (g.levels - g.firm)).append(" steps of ").append((int)g.step).append('\n');
            if(g.fire > 0) s.append("  to start the reactors ").append((int)g.fire).append(", locked away ").append((int)g.kept).append(" of ").append((int)g.graph.batteries.sumf(b -> b.block.consPower.capacity)).append(" in ").append(g.sites.sum(x -> x.store.size)).append(" batteries, from step ").append(g.go).append(" of ").append(g.levels).append(", at most ").append(g.burn / 60).append(" s\n");
            for(Site x : g.sites) s.append("  ").append(x.type.name).append('@').append(x.x).append(',').append(x.y).append(x.b == null ? " planned" : "").append(x.up == null ? " first" : " under " + x.up.x + "," + x.up.y).append(", ").append(x.loads.size).append(" machines, ").append((int)x.loads.sumf(l -> l.use)).append("/s").append(x.b == null ? "" : ", code " + x.b.code.length() + ", " + x.b.executor.instructions.length + " instructions, letter " + ((byte[])x.b.config()).length + " bytes").append('\n');
        }
        return s.toString();
    }

    /** For tests: what goes on drawing power when everything that may stop is off, by the reason. */
    String rest(){
        StringBuilder s = new StringBuilder();
        for(Grid g : grids){
            ObjectMap<String, ObjectFloatMap<String>> why = new OrderedMap<>();
            float all = 0;
            for(Building b : g.graph.all) if(b.isValid() && Feeds.use(b) > 0){
                Load l = g.loads.find(x -> x.b == b);
                if(l != null && l.by != null || g.boosters.contains(b)) continue;
                float u = usage.get(b.id, 0f) * slow.get(b.id, 1f);
                if(u <= 0) continue;
                all += u;
                String r = l != null ? "out of reach" : foreign.contains(b.id) ? "foreign" : spared.contains(b.id) ? "spared" : !b.enabled ? "off" : Feeds.use(b) * 60f < g.need * 0.0003f ? "small" : "kept";
                why.get(r, ObjectFloatMap::new).increment(b.block.name, 0f, u);
            }
            s.append("  boosters");
            for(Load l : g.loads) if(l.b.block instanceof OverdriveProjector) s.append(' ').append(l.b.tile.x).append(',').append(l.b.tile.y).append(l.by == null ? " out of reach" : " step " + l.level).append(" score ").append((int)l.score).append(" saves ").append((int)l.use).append(l.eyes == null ? "" : " watches").append(';');
            s.append(" with reactors ").append(g.boosters.size).append(", ").append(g.graph.all.count(b -> b.block instanceof OverdriveProjector)).append(" in all\n");
            s.append("  a fight draws ").append((int)fight(g)).append("/s, most seen ").append((int)(fought * 100)).append("% of");
            ObjectFloatMap<Block> kept = new ObjectFloatMap<>();
            for(Building b : g.graph.all) if(b.isValid() && guard(b)) kept.increment(b.block, 0f, Feeds.use(b) * 60f);
            for(var e : kept) s.append(' ').append(e.key.name).append('=').append((int)e.value);
            s.append('\n');
            s.append("  never off ").append((int)all).append("/s of ").append((int)g.need);
            for(var e : why){
                Seq<String> k = new Seq<>();
                for(var x : e.value) k.add(x.key);
                k.sort(x -> -e.value.get(x, 0f));
                s.append("; ").append(e.key).append(' ').append((int)k.sumf(x -> e.value.get(x, 0f))).append(':');
                for(int i = 0; i < Math.min(8, k.size); i++) s.append(' ').append(k.get(i)).append('=').append((int)e.value.get(k.get(i), 0f));
            }
            s.append('\n');
        }
        return s.toString();
    }

    private static boolean lacks(Grid g){
        return g.graph.getLastScaledPowerOut() > g.graph.getLastScaledPowerIn() * 1.01f && g.graph.getLastPowerStored() < g.graph.getLastCapacity() * 0.9f + 1f;
    }

    /** Every processor of ours lets go of everything it is linked to, whether we see it switched off or not, and then rests. Those of others go on. */
    @Override
    public void stop(){
        //one that is still to be built would start to work after this
        Works.withdraw(name);
        IntMap<String> begun = new IntMap<>(open);
        for(Grid g : grids) for(Site s : g.sites) if(s.b == null || !s.b.isValid()){
            Sent w = sent.get(arc.math.geom.Point2.pack(s.x, s.y));
            if(w != null && w.code != null) begun.put(arc.math.geom.Point2.pack(s.x, s.y), w.code);
        }
        reset();
        open.putAll(begun);
        int now = round, n = 0;
        for(Building b : player.team().data().buildings.copy()) if(own(b)){
            LogicBuild l = (LogicBuild)b;
            StringBuilder c = new StringBuilder(mark).append('\n').append(rest).append('\n');
            Seq<LogicLink> links = new Seq<>();
            for(LogicLink k : l.links){
                Building o = world.build(k.x, k.y);
                if(o == null) continue;
                links.add(new LogicLink(k.x - l.tile.x, k.y - l.tile.y, k.name, true));
                if(switched(o)) c.append("control enabled ").append(k.name).append(" 1 0 0 0\n");
            }
            c.append("stop\n");
            //told before: doing it again would change nothing
            if(same(c.toString(), l.code)) continue;
            byte[] letter = LogicBlock.compress(c.toString(), links);
            n++;
            resting++;
            Gate.run(() -> {
                if(round != now) return;
                resting--;
                if(own(l)) tell(l, letter);
            });
        }
        if(n > 0) Auto.log(name, "switched off", n + " processors let go of their machines" + (resting > 0 ? ", the last in " + seconds() + " s, stay until then" : ""));
        String more = left();
        if(more != null && n == 0) Auto.log(name, "switched off", more);
    }

    /** What still goes on although this was switched off, to be said with the answer. Null when nothing does. */
    public @Nullable String left(){
        StringBuilder s = new StringBuilder(resting > 0 ? resting + " processors still have to be told to let go, stay " + seconds() + " s" : "");
        Seq<LogicBuild> others = others();
        if(others.any()){
            int off = 0;
            for(Building b : player.team().data().buildings) if(!b.enabled && b.lastDisabler instanceof LogicBuild l && others.contains(l)) off++;
            if(s.length() > 0) s.append("; ");
            s.append(others.size).append(others.size == 1 ? " processor" : " processors").append(" from before we came back or of a teammate go on by themselves").append(off > 0 ? " and hold " + off + " machines" : "").append(", they are not touched. To look after them from here: auto power take").append(on && Auto.on ? "" : ", and while this is off that makes them let go");
        }
        return s.length() == 0 ? null : s.toString();
    }

    /** Going on without us is what the processors are for, so leaving a server stops nothing; only what isn't built yet is taken back. */
    @Override
    public void leave(){
        Works.withdraw(name);
        int n = player.team().data().buildings.count(Power::own);
        if(n > 0) Auto.log(name, "we leave", n + " processors stay and go on: stop what matters least when power runs short, and start it again; for an end to that, auto power off before leaving");
    }

    /** store: batteries for starting the reactors may be built, also while others play.
     * take: the processors of this kind that are not ours, from before we came back or a teammate's, are looked after from here from now on. */
    @Override
    public @Nullable String set(String w){
        if(w.equals("store")){
            wanted = true;
            return grids.contains(g -> g.lacks > 0) ? "asked for them" : "there is enough, or no reactor that needs it";
        }
        if(!w.equals("take")) return null;
        Seq<LogicBuild> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(ours(b) && !own(b)) l.add((LogicBuild)b);
        for(LogicBuild b : l) Deed.take(b, name);
        //switching off what is off already doesn't reach us, so they let go right away
        if(!on || !Auto.on){
            stop();
            return l.isEmpty() ? "there are no others to take over" : "took over " + l.size + " processors and tell them to let go, as this is off: " + l.toString("; ", b -> b.tile.x + "," + b.tile.y) + "; stay " + seconds() + " s";
        }
        urgent = true;
        planned = Math.min(planned, (long)state.tick - 301);
        return l.isEmpty() ? "there are no others to take over" : "took over " + l.size + " processors: " + l.toString("; ", b -> b.tile.x + "," + b.tile.y);
    }

    /** After switching off: how long to stay in the game until the last processor has let go of its machines. */
    int seconds(){
        return Mathf.ceil(resting / (float)Gate.limit) * Gate.window / 1000 + 1;
    }

    @Override
    public @Nullable String line(){
        String first = left();
        StringBuilder s = new StringBuilder(first == null ? "" : first);
        for(int i = 0; i < Math.min(3, grids.size); i++){
            Grid g = grids.get(i);
            if(g.sites.isEmpty()) continue;
            float in = g.graph.getLastScaledPowerIn() * 60, out = g.graph.getLastScaledPowerOut() * 60, st = g.graph.getLastPowerStored(), cap = g.graph.getLastCapacity();
            int l = level(g), up = g.sites.count(x -> x.b != null && x.b.isValid());
            if(s.length() > 0) s.append("; ");
            s.append("grid at ").append(g.sites.first().x).append(',').append(g.sites.first().y).append(": ");
            if(up < g.sites.size) s.append(up).append(" of ").append(g.sites.size).append(" processors stand, ");
            //what we are told about counts as stopped, the rest only as what that step stops at most
            ObjectIntMap<String> off = new ObjectIntMap<>(), most = new ObjectIntMap<>();
            float saved = 0;
            for(Load o : g.loads) if(o.by != null && o.b.isValid() && stopped(o.b) && (!seen(o.b) || ours(o.b.lastDisabler))){
                (seen(o.b) ? off : most).increment(o.b.block.name);
                saved += o.use;
            }
            float spare = in - out;
            if(off.isEmpty() && most.isEmpty()) s.append(spare < 0 ? "short " + (int)-spare : "spare " + (int)spare).append("/s of ").append((int)out).append("/s, ").append((int)(g.loads.sumf(x -> x.by == null ? 0 : x.use) / Math.max(1f, g.need) * 100)).append("% could stop");
            else s.append("short ").append((int)Math.max(0, g.calm > 0 ? g.calm - in : saved - spare)).append("/s, ").append(off.isEmpty() ? "" : "stopped " + Ctl.counts(off) + (net.client() ? " when the server last told" : "")).append(most.isEmpty() ? "" : (off.isEmpty() ? "" : ", ") + "at most " + Ctl.counts(most) + " that it doesn't tell about").append(" (step ").append(l).append(" of ").append(g.levels).append(")");
            if(g.kept > 0){
                float has = 0, room = 0;
                for(Site x : g.sites) for(Building b : x.store) if(b.isValid()){
                    has += b.power.status * room(b);
                    room += room(b);
                }
                s.append(", kept for starting the reactors ").append((int)has).append(" of ").append((int)g.fire);
            }
            if(cap > 1) s.append(", batteries ").append((int)(st / cap * 100)).append('%').append(spare < -1 ? ", empty in " + (int)(st / -spare) + " s" : "");
        }
        return s.length() == 0 ? trouble : s.toString();
    }
}
