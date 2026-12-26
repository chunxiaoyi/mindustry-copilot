package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Where overdrive, mend and force projectors are missing. Goes round and round over the base, a slice at a time: prices what
 * the machines do and what losing them costs, looks where one more projector would give the most, and posts it when it earns
 * its price back soon enough. Only fills gaps, nothing that stands is ever taken down.
 *
 * The server never tells a client whether a projector runs, how warm it is or what it holds. So whoever is in reach of a
 * standing one counts as covered, and what looks wrong with one is only mentioned after it looked wrong for several rounds.
 *
 * As a helper it proposes and keeps off what somebody is busy with. When it only keeps the base going, nothing goes up at a new
 * place; what was shot goes back to where it stood. When it is alone it does both.
 */
public class Aura extends Algo{
    /** nanoseconds a run may take; a slice that has begun is finished */
    private static final long slice = 1_000_000L;
    private static final int rest = 60 * 20, ttl = 60 * 15;
    /** at most this many places at a time, so that the core isn't emptied for them */
    private static final int most = 3;
    private static final String[] words = {"speed", "mend", "shield"};

    /** Something that was posted to be built. */
    private static class Want{
        /** the new projector; null for what helps or replaces one */
        @Nullable AuraHalo.Spot spot;
        /** goes back to where it stood before it was shot */
        boolean back;
        /** The crew gets only the walls until all of them really stand. */
        boolean screening;
        String key, what;
        int x, y;
        final Seq<BuildPlan> plans = new Seq<>();
        /** Withheld until the store is filled or the physical screen is complete. */
        final Seq<BuildPlan> later = new Seq<>();
        float urgency;
        /** what it brings a minute in the money of the account book, below 0 when nobody has worked it out, and what it draws a second */
        float brings = -1f, draws;
        /** something on the grid that it will hang on */
        @Nullable Building on;
        /** its store is filled, but the grid can't carry it any more: how much is missing */
        @Nullable String dim;
        /** what that grid made per tick when it began to run */
        float made;
        /** how many generators did, and for how many looks in a row it has made much less since */
        int gens, low;
        double since, worked;

        boolean has(Boolf<BuildPlan> what){
            return plans.contains(what) || later.contains(what);
        }
    }

    /** A store that only a hand fills, and what it feeds. */
    private static class Larder{
        Building store;
        /** the unloaders between the two */
        final Seq<Building> ways = new Seq<>();
        /** what comes out of this store; the rest gets there some other way */
        Seq<Item> items = new Seq<>();
        /** the projector, null while it isn't up yet */
        @Nullable Building eater;
        AuraHalo.Kind kind;
        float gain;
        int x, y;

        /** All of it was put up by this algorithm and nobody has changed it since. A mate's store is a mate's business. */
        boolean ours(){
            return Deed.holds(store) && !ways.contains(o -> !Deed.holds(o));
        }
    }

    /** A projector, or what gave it power or items, that was shot. */
    private static class Fallen{
        BuildPlan plan;
        int times;
        double first;
        /** not put back, because of what was said about it */
        boolean left;
        /** whether it might mix things, and when that was last looked at; it takes too long for every second */
        boolean mixes;
        double checked = Double.NEGATIVE_INFINITY;
    }

    private static Aura me;
    private final OrderedMap<Integer, Fallen> fallen = new OrderedMap<>();
    /** when what we asked for stood, and where and when something was shot within two minutes of that */
    private final ObjectMap<Integer, Double> rose = new ObjectMap<>();
    private final Seq<double[]> quick = new Seq<>();
    /** places of what gives power or items to a standing projector */
    private IntSet serving = new IntSet(), serves = new IntSet();
    private Role role = Role.HELP;
    /** new ones that stand but may not draw all of their power yet, or whose effect on the grid has yet to be seen */
    private final Seq<Want> warming = new Seq<>();
    /** no more speed until then: the grid makes less since the last one went up */
    private double sour;
    /** the part of its time that this client's unit may spend on carrying */
    private static final float hands = 1 / 3f;
    private Seq<Larder> larders = new Seq<>(), shelves = new Seq<>();
    /** the one thing that is being carried: where to, what and since when */
    private @Nullable Building to;
    private @Nullable Item load;
    private double sent;
    private @Nullable Board.Need errand;
    /** standing ones that lack something, by what it is; they reach nobody */
    private final OrderedMap<String, Integer> idle = new OrderedMap<>();
    private final Seq<AuraHalo.Spot> idles = new Seq<>();
    /** no more that has to be fed by hand, for the kind that is being looked at */
    private boolean full;
    /** a mate took over a store that was meant for a hand-fed one: until then no more of those, or stores would pile up */
    private double handsOff;
    private final AuraScars scars = new AuraScars();
    /** what the core held at the last look, and what came and went since, older minutes count less; by item */
    private int[] stock;
    private float[] came, left;
    private double counted;
    private float over;
    private final Seq<Want> wants = new Seq<>();
    /** places that didn't work out, until which tick they are left alone */
    private final ObjectMap<String, Double> shunned = new ObjectMap<>();
    /** projectors that somebody took down, until which tick nothing is to do their work instead */
    private final ObjectMap<String, Double> unwanted = new ObjectMap<>();
    /** standing projectors that look wrong: how many rounds in a row */
    private final IntIntMap wrong = new IntIntMap();
    /** minutes in which a projector has to earn its price */
    private float patience = 10f;

    int stage;
    private int at, pass, eye;
    private double wake, looked, refreshed;
    /** when it began to look at this map; right after loading nothing runs yet, and all of it would look worthless */
    private double began = -1;
    private static final int warm = 60 * 10;
    private Seq<Building> all = new Seq<>();
    private final Seq<Building> links = new Seq<>(), stands = new Seq<>();
    private final Seq<Block> blocks = new Seq<>();
    /** what has to be known about the free ground: where each projector fits, and one or two tiles more on every side, see {@link AuraSite#land} */
    private final IntSeq sizes = new IntSeq();
    private @Nullable AuraWorth worth;
    private @Nullable AuraDanger danger;
    AuraSite site;
    AuraPicker pick;
    private int cand;
    private @Nullable AuraHalo.Spot best;
    /** the best place for each kind of projector, and in how many minutes it earns its price */
    private final Seq<AuraHalo.Spot> found = new Seq<>();
    private final ObjectFloatMap<AuraHalo.Spot> backs = new ObjectFloatMap<>();
    private final String[] cover = new String[3];
    /** gap is what this round has found so far, shown what the last whole one did */
    /** what only lacks power, and where; stays on the board until a later round finds otherwise */
    private @Nullable String starved;
    private int starvedX, starvedY;
    private String gap = "", shown = "", note = "looking at the base";
    /** a round that asks how few would do; standing ones are thought away */
    private boolean asked, dry;
    private final double[] goal = new double[3];
    private final int[] had = new int[3];
    private String fewest = "";
    /** for the timing tests */
    long rounds;

    public Aura(){
        super("aura", 1, "puts overdrive, mend and force projectors where they give the most and still get power and items");
        patience = Core.settings == null ? 10f : Core.settings.getInt("claudectl-aura-patience", 10);
        Role.listen();
        if(me == null){
            Events.on(BlockDestroyEvent.class, e -> me.fell(e.tile.build));
            Events.on(BlockBuildEndEvent.class, e -> {
                if(player==null || e.team != player.team()) return;
                if(e.breaking) me.pulled(e.tile);
                else if(e.unit != null && e.unit.getPlayer() == null) me.helped(e.unit, e.tile.build);
            });
        }
        me = this;
    }

    @Override
    public void reset(){
        scars.clear();
        wants.clear();
        warming.clear();
        shunned.clear();
        unwanted.clear();
        wrong.clear();
        fallen.clear();
        rose.clear();
        quick.clear();
        serving.clear();
        serves.clear();
        stock = null;
        larders.clear();
        shelves.clear();
        idle.clear();
        idles.clear();
        to = null;
        errand = null;
        all = new Seq<>();
        links.clear();
        stands.clear();
        worth = null;
        danger = null;
        site = null;
        pick = null;
        stage = at = pass = eye = 0;
        wake = looked = refreshed = handsOff = sour = 0;
        began = -1;
        asked = dry = false;
        Arrays.fill(cover, null);
        gap = shown = fewest = "";
        starved = null;
        note = "looking at the base";
    }

    /** The switchboard takes back the needs and the queued plans, and with the need for it the crew ends its errand. */
    @Override
    public void stop(){
        to = null;
        errand = null;
        wants.clear();
        warming.clear();
        starved = null;
        stage = 0;
        wake = 0;
    }

    @Override
    public String set(String words){
        String[] w = words.trim().split("\\s+");
        //some versions of the command hand the name of the algorithm over too
        int i = w.length > 1 && w[0].equals(name) ? 1 : 0;
        if(w[i].equals("fewest")){
            asked = true;
            fewest = "";
            wake = 0;
            return "counts how few would cover as much, the answer comes with the next `auto`";
        }
        if(w[i].equals("take")){
            //after joining again nothing is ours by itself; this is somebody saying so
            Seq<String> l = new Seq<>();
            for(Building b : player.team().data().buildings) if(AuraHalo.family(b.block) >= 0) for(Item it : new AuraHalo.Kind(b.block, false).must()){
                Building s = AuraSite.pantry(b, it);
                if(s == null || !AuraSite.byHand(s)) continue;
                Deed.take(s, name);
                for(Building o : b.proximity) if(o.block instanceof Unloader && o.proximity.contains(s)) Deed.take(o, name);
                l.addUnique(s.block.name + "@" + s.tile.x + "," + s.tile.y);
            }
            wake = 0;
            return l.isEmpty() ? "there is no projector with a store that has to be filled by hand" : "keeps these filled from now on: " + l.toString(" ");
        }
        if(w[i].equals("patience") && i + 1 < w.length){
            int m = Strings.parseInt(w[i + 1], -1);
            if(m < 1) return null;
            patience = m;
            Core.settings.put("claudectl-aura-patience", m);
            wake = 0;
            return "a projector has to earn its price in " + m + " min";
        }
        return null;
    }

    @Override
    public String line(){
        StringBuilder s = new StringBuilder();
        for(int f = 0; f < 3; f++) if(cover[f] != null) s.append(s.length() == 0 ? "" : ", ").append(words[f]).append(' ').append(cover[f]);
        if(s.length() == 0) return note;
        int down = fallen.values().toSeq().count(f -> !f.left);
        Want dim = wants.find(w -> w.dim != null);
        if(dim != null) s.append(" · ").append(dim.what).append(", its store is full, waits for ").append(dim.dim).append(" more power");
        else if(wants.any()) s.append(" · building: ").append(wants.first().what);
        else if(role == Role.KEEP) s.append(" · keeps what is there").append(down == 0 ? "" : ", " + down + " to put back");
        else if(!shown.isEmpty()) s.append(" · ").append(shown);
        if(!fewest.isEmpty()) s.append(" · ").append(fewest);
        return s.toString();
    }

    @Override
    public void run(Board board){
        long until = System.nanoTime() + slice;
        if(role != Role.now){
            role = Role.now;
            refreshed = 0;
            wake = 0;
        }
        Seq<Building> now = player.team().data().buildings;
        //every building once a second, whatever else is going on
        for(int i = 0, n = now.size / 60 + 1; i < n && eye < now.size; i++) scars.look(now.get(eye++));
        if(eye >= now.size && state.tick - looked >= 60){
            scars.passed((float)(state.tick - looked) / 60f);
            looked = state.tick;
            eye = 0;
        }
        if(state.tick - refreshed >= 60 || state.tick < refreshed){
            tally();
            refresh(board);
            if(role != Role.HELP) restore(board);
            carry(board);
            //last, so that a failure comes again at once; the good ticks in between would make the switchboard forget it
            refreshed = state.tick;
        }
        if(began < 0 || state.tick < began) began = state.tick;
        if(stage == 0 && (state.tick < wake || state.tick < began + warm)) return;
        while(step(board, until) && System.nanoTime() < until) Slice.breathe();
    }

    private void say(String saw, String did){
        Auto.log(name, saw, did);
    }

    private void go(int to){
        stage = to;
        at = 0;
    }

    /** One slice of the round. @return whether there is more to do right now */
    private boolean step(Board board, long until){
        switch(stage){
            case 0 -> {
                if(!begin()) return false;
                go(1);
            }
            case 1 -> {
                if(worth == null) worth = new AuraWorth(true);
                if(worth.price()){
                    worth.fresh();
                    go(2);
                }
            }
            case 2 -> {
                for(int end = Math.min(all.size, at + 300); at < end; at++){
                    Building b = all.get(at);
                    if(!b.isValid() || !AuraWorth.link(b)) continue;
                    links.add(b);
                    worth.stake(b);
                }
                if(at >= all.size){
                    pass = 0;
                    go(3);
                }
            }
            case 3 -> {
                for(int end = Math.min(links.size, at + 100); at < end; at++) if(links.get(at).isValid()) worth.lean(links.get(at));
                if(at >= links.size){
                    worth.settle();
                    at = 0;
                    if(++pass >= 5){
                        danger = new AuraDanger(scars, danger);
                        go(4);
                    }
                }
            }
            case 4 -> {
                if(danger.step(until)) go(5);
            }
            case 5 -> {
                for(int end = Math.min(all.size, at + 150); at < end; at++) if(all.get(at).isValid()) take(all.get(at));
                if(at >= all.size) go(6);
            }
            case 6 -> {
                site.rows(at, at + 12);
                if((at += 12) >= site.h) go(7);
            }
            case 7 -> {
                int size = sizes.get(at / site.h), row = at % site.h;
                site.fits(size, row, row + 12);
                at += Math.min(12, site.h - row);
                if(at >= site.h * sizes.size) go(8);
            }
            case 8 -> {
                if(at == 0) others();
                for(int end = Math.min(stands.size, at + 8); at < end; at++) if(stands.get(at).isValid()) stand(board, stands.get(at));
                if(at >= stands.size){
                    serves = serving;
                    larders = shelves;
                    summary();
                    if(role == Role.KEEP && !dry){
                        go(12);
                        return true;
                    }
                    go(13);
                }
            }
            case 9 -> {
                AuraHalo h = pick.halo[pass];
                //the rows count on from the last target, so it has to stop right there
                if(at < h.n) h.fill(at, at = Math.min(at + 150, h.n));
                else{
                    int row = at - h.n;
                    h.sum(row, row + 30);
                    at += 30;
                    if(row + 30 >= h.h){
                        at = 0;
                        if(++pass >= 3){
                            cand = 0;
                            best = null;
                            found.clear();
                            go(dry ? 11 : 10);
                        }
                    }
                }
            }
            case 10 -> {
                return choose(board, until);
            }
            case 11 -> count(until);
            case 13 -> {
                //each of them is as big as the map
                if(at < blocks.size) pick.prepare(blocks.get(at++));
                else{
                    pass = 0;
                    go(9);
                }
            }
            default -> {
                rounds++;
                //the arrays are big, nobody needs them until the next round
                for(AuraHalo h : pick.halo) h.done();
                site.done();
                site = null;
                pick = null;
                all = new Seq<>();
                links.clear();
                stands.clear();
                dry = false;
                wake = asked ? 0 : state.tick + rest;
                stage = 0;
                return false;
            }
        }
        return true;
    }

    private boolean begin(){
        blocks.clear();
        sizes.clear();
        for(Block b : content.blocks()) if(AuraHalo.family(b) >= 0 && Plan.available(b) == null){
            blocks.add(b);
            for(int s = b.size; s <= b.size + 4; s += 2) if(!sizes.contains(s)) sizes.add(s);
        }
        all = player.team().data().buildings.copy();
        links.clear();
        stands.clear();
        serving = new IntSet();
        shelves = new Seq<>();
        idle.clear();
        idles.clear();
        full = false;
        for(var p : player.team().data().plans) if(AuraHalo.family(p.block) >= 0 && !fallen.containsKey(Point2.pack(p.x, p.y)) && !unwanted.containsKey(key(p.block, p.x, p.y))) fell(new BuildPlan(p.x, p.y, p.rotation, p.block, p.config));
        phase = enough = 0;
        gap = "";
        if(blocks.isEmpty() && !all.contains(b -> AuraHalo.family(b.block) >= 0)){
            note = "no projector it knows can be built here";
            Arrays.fill(cover, null);
            all = new Seq<>();
            wake = state.tick + 60 * 60;
            return false;
        }
        dry = asked;
        asked = false;
        site = new AuraSite(scars);
        site.enough = 0.25f;
        site.through = dry;
        pick = new AuraPicker(site);
        pick.careful = !dry;
        for(int f = 0; f < 3; f++) pick.halo[f] = new AuraHalo(f, all.size);
        if(sizes.isEmpty()) for(Building b : all) if(AuraHalo.family(b.block) >= 0){
            sizes.add(b.block.size);
            break;
        }
        return true;
    }

    /** One building of ours: what stands around it for the places, and what it is worth to be reached. */
    private void take(Building b){
        site.look(b, wanted());
        if(AuraHalo.family(b.block) >= 0){
            stands.add(b);
            return;
        }
        if(b.block.privileged || b instanceof ConstructBlock.ConstructBuild) return;
        float risk = danger.at(b);
        if(b.block.canOverdrive) pick.halo[AuraHalo.SPEED].add(b, worth.speed(b, risk), 0f);
        float pain = worth.pain(b) / 10f, lasts = danger.lasts(b);
        float any = pain * danger.gone(b, false), shot = pain * danger.gone(b, true);
        if(any > 0f) pick.halo[AuraHalo.MEND].add(b, any, lasts);
        if(shot > 0f) pick.halo[AuraHalo.SHIELD].add(b, shot, lasts);
    }

    private long wantedBits = -1;

    private long wanted(){
        if(wantedBits == -1){
            wantedBits = 0;
            for(Block b : content.blocks()) if(AuraHalo.family(b) >= 0) wantedBits |= Flow.filter(b);
        }
        return wantedBits;
    }

    /** What isn't there yet but on its way: my own places, ghosts, what others are building. */
    private void others(){
        if(dry) return;
        ObjectSet<String> seen = new ObjectSet<>();
        for(Want w : wants){
            if(w.spot != null){
                seen.add(key(w.spot.kind.block, w.spot.x, w.spot.y));
                Building b = world.build(w.spot.x, w.spot.y);
                if(b == null || b.block != w.spot.kind.block) pick.halo[w.spot.kind.family].place(w.spot, true);
                reserve(grid(w), w.spot.asks);
            }
            pick.plans.addAll(w.plans);
            pick.plans.addAll(w.later);
            for(BuildPlan p : w.plans) site.block(p.block, p.x, p.y, 1);
            for(BuildPlan p : w.later) site.block(p.block, p.x, p.y, 1);
        }
        for(Want w : warming) if(state.tick - w.since < 60 * 10) reserve(grid(w), w.spot.asks);
        for(var p : player.team().data().plans) coming(p.block, p.x, p.y, seen, true);
        for(Board.Need n : Auto.board.all(Board.Kind.BUILD)) if(!n.by.equals(name)) for(BuildPlan p : n.plans) if(!p.breaking && p.block != null) coming(p.block, p.x, p.y, seen, true);
        for(Fallen f : fallen.values()) if(!f.left && role != Role.HELP) coming(f.plan.block, f.plan.x, f.plan.y, seen, true);
        for(Building b : all) if(b instanceof ConstructBlock.ConstructBuild c && c.current != null) coming(c.current, b.tile.x, b.tile.y, seen, true);
        for(Unit u : Groups.unit) if(u.team == player.team() && u.plans != null) for(BuildPlan p : u.plans) if(!p.breaking && p.block != null) coming(p.block, p.x, p.y, seen, true);
        for(var e : unwanted) if(state.tick < e.value){
            String[] k = e.key.split("[@,]");
            Block b = content.block(k[0]);
            if(b != null) coming(b, Strings.parseInt(k[1], -1), Strings.parseInt(k[2], -1), seen, false);
        }
        for(var e : shunned) if(state.tick < e.value){
            String[] k = e.key.split("[@,]");
            Block b = content.block(k[0]);
            int x = Strings.parseInt(k[1], -1), y = Strings.parseInt(k[2], -1);
            if(b != null && x >= 0 && y >= 0 && x < site.w && y < site.h && site.taken[b.size] != null) site.taken[b.size][x + y * site.w]++;
        }
    }

    private static String key(Block b, int x, int y){
        return b.name + "@" + x + "," + y;
    }

    /** @param draws it will be there, and take power */
    private void coming(Block b, int x, int y, ObjectSet<String> seen, boolean draws){
        int f = AuraHalo.family(b);
        if(f < 0 || !seen.add(key(b, x, y))) return;
        AuraHalo.Spot s = new AuraHalo.Spot(new AuraHalo.Kind(b, false), x, y, null);
        PowerGraph g = draws && !pick.cheat ? site.near(b, x, y) : null;
        if(g != null) reserve(g, s.kind.draw + pick.halo[f].thirst(s.kind, x, y, g));
        pick.halo[f].place(s, true);
    }

    /** What is on its way has first claim on what a grid has to spare. */
    private void reserve(@Nullable PowerGraph g, float draw){
        if(g != null) site.spare.put(g, site.spare(g) - draw);
    }

    private static @Nullable PowerGraph grid(Want w){
        return w.on == null || !w.on.isValid() || w.on.power == null ? null : w.on.power.graph;
    }

    /** How much too little the grid has now for something that was asked for a while ago, per tick; 0 when it carries it. */
    private float miss(Want w){
        PowerGraph g = grid(w);
        if(g == null || pick != null && pick.cheat) return 0f;
        float have = AuraSite.surplus(g) - AuraSite.made(g) * 0.05f;
        //what stands for longer than that draws its share already
        for(Want o : new Seq<>(wants).addAll(warming.select(o -> state.tick - o.since < 60 * 10))) if(o != w && o.spot != null && grid(o) == g) have -= o.spot.asks;
        return Math.max(0f, w.spot.needs - have);
    }

    private static String watts(float perTick){
        return Math.round(perTick * 60f) + "/s";
    }

    /** A projector that stands: whom it reaches, and whether something is wrong with it that doesn't pass. */
    private void stand(Board board, Building b){
        AuraHalo h = pick.halo[AuraHalo.family(b.block)];
        AuraHalo.Kind k = AuraHalo.now(b);
        AuraHalo.Spot s = new AuraHalo.Spot(k, b.tile.x, b.tile.y, b);
        if(!dry) serve(b);
        if(!dry && role==Role.ALONE && b.block instanceof ForceProjector shield && Deed.holds(b)){
            String key="aura:screen:"+b.pos();
            if(!wants.contains(w->w.key.equals(key))){
                Seq<BuildPlan> walls=AuraScreen.propose(site,shield,b.tile.x,b.tile.y,pick.plans);
                if(walls!=null && walls.any() && free(walls) && lacks(walls,1)==null)
                    ask(board,null,key,"cover "+b.block.name+"@"+s.x+","+s.y,walls,50f,s.x,s.y,-1f,0f);
            }
        }
        if(!dry && !pick.cheat){
            float gain = h.gain(k, s.x, s.y);
            shelve(b, k, gain);
            health(board, b, k, gain);
            String lack = lack(b, k);
            if(lack != null){
                lack = k.family + lack;
                idle.put(lack, idle.get(lack, 0) + 1);
                idles.add(s);
                return;
            }
        }
        h.place(s, true);
        if(dry){
            long got = 0;
            for(Item i : k.must()) got |= Flow.bit(i);
            if(k.fed) for(Item i : k.extra()) got |= Flow.bit(i);
            site.known.get(b.block, IntMap::new).put(b.tile.x + b.tile.y * site.w, got);
            site.wired.get(b.block, IntMap::new).put(b.tile.x + b.tile.y * site.w, b.power == null ? null : b.power.graph);
            //it is thought away, and what it draws is free again
            if(b.power != null) site.spare.put(b.power.graph, site.spare(b.power.graph) + k.draw * b.power.status);
        }
    }

    /** Whether it hangs on a grid and whether somebody brings its items; both can be seen from outside, on a client too. */
    private void health(Board board, Building b, AuraHalo.Kind k, float gain){
        PowerGraph g = b.power == null ? null : b.power.graph;
        boolean dark = b.block.consPower != null && g != null && g.producers.isEmpty() && g.batteries.isEmpty();
        Seq<Item> must = k.must();
        long got = AuraSite.gets(b);
        boolean hungry = must.contains(i -> !b.items.has(i) && (got & Flow.bit(i)) == 0);
        if(!dark && !hungry || gain <= 0f){
            wrong.remove(b.pos());
            return;
        }
        if(wrong.increment(b.pos(), 0) + 1 < 3){
            wrong.put(b.pos(), wrong.get(b.pos(), 0) + 1);
            return;
        }
        int x = b.tile.x, y = b.tile.y;
        String key = "aura:" + (dark ? "dark:" : "hungry:") + x + "," + y;
        if(wants.contains(o -> o.key.equals(key))) return;
        if(dark){
            AuraSite.Wire w = site.wire(b.block, x, y, pick.plans, new ObjectMap<>(), k.draw);
            if(role != Role.KEEP && w != null && w.node != null && free(Seq.with(w.node)) && lacks(Seq.with(w.node), 2) == null) ask(board, null, key, w.node.block.name + " for the " + b.block.name + "@" + x + "," + y + " that has no power", Seq.with(w.node), 40f, w.node.x, w.node.y, money(gain, b.block), k.draw);
            else board.post(name, key, Board.Kind.TELL, x, y, 25f, ttl + rest * 2, b.block.name + " hangs on no power" + (w != null ? ", a node with a free link is in reach" : ""));
            return;
        }
        if(must.contains(i -> AuraSite.pantry(b, i) != null)) return;
        Seq<BuildPlan> l = role == Role.KEEP || must.contains(i -> !lasts(i, k)) || carrying() + haul(b.x, b.y, k) > hands ? null : site.larder(b.block, x, y, must, pick.plans);
        if(l != null && lacks(l, 2) == null && free(l) && Flow.check(l, false).isEmpty()) ask(board, null, key, "a store for the " + b.block.name + " that gets no " + must.toString("+", i -> i.name), l, 40f, x, y, money(gain, b.block), 0f);
        else board.post(name, key, Board.Kind.TELL, x, y, 25f, ttl + rest * 2, b.block.name + " gets no " + must.toString("+", i -> i.name) + ", it needs " + must.toString(" and ", i -> Budget.amount(eats(b.block, i)) + " " + i.name) + " a minute");
    }

    /** Posts something to be built and keeps an eye on it until it stands. */
    private void ask(Board board, @Nullable AuraHalo.Spot s, String key, String what, Seq<BuildPlan> plans, float urgency, int x, int y, float brings, float draws){
        Want w = new Want();
        if(s != null && s.wire != null && s.wire.grid != null){
            PowerGraph g = s.wire.grid;
            w.on = s.wire.through.any() ? s.wire.through.first() : g.producers.any() ? g.producers.first() : g.batteries.any() ? g.batteries.first() : null;
        }
        w.brings = brings;
        w.draws = draws * 60f;
        w.spot = s;
        w.key = key;
        w.what = what;
        w.x = x;
        w.y = y;
        if(s!=null && s.kind.family==AuraHalo.SHIELD && plans.contains(p->p.block instanceof Wall)){
            w.screening=true;
            for(BuildPlan p:plans) (p.block instanceof Wall ? w.plans : w.later).add(p);
        }else w.plans.addAll(plans);
        w.urgency = urgency;
        w.since = state.tick;
        wants.add(w);
        post(board, w);
        if(s == null && pick != null){
            pick.plans.addAll(plans);
            for(BuildPlan p : plans) site.block(p.block, p.x, p.y, 1);
        }
    }

    private static boolean busy(Building b){
        return Role.busy(b.block, b.tile.x, b.tile.y);
    }

    /** nobody is busy there, and the game takes all of it */
    private static boolean free(Seq<BuildPlan> plans){
        return !plans.contains(p -> claimed(p) || Role.busy(p.block, p.x, p.y) || Plan.whyNot(p.block, p.x, p.y, p.rotation, null) != null);
    }

    /** Another algorithm has asked for something else on this spot, and nobody has begun it. */
    private static boolean claimed(BuildPlan p){
        Board.Need n = Auto.board.claimed(p.block, p.x, p.y, "aura");
        return n != null && !n.plans.contains(q -> same(p, q));
    }

    /** What keeps it from running, as far as it can be seen from outside; null when nothing does. */
    private @Nullable String lack(Building b, AuraHalo.Kind k){
        for(Item i : k.must()){
            Building s = AuraSite.pantry(b, i);
            //its own store can be seen on a client too, and what it holds itself lasts less than a minute
            if(s != null ? s.items.get(i) == 0 : wrong.get(b.pos(), 0) >= 2 && !b.items.has(i)) return i.name;
        }
        return wrong.get(b.pos(), 0) >= 2 && b.power != null && b.power.graph.producers.isEmpty() && b.power.graph.batteries.isEmpty() ? "power" : null;
    }

    // ---- what has to be carried ----

    /** Notes the store beside a projector when nobody but a hand fills it. */
    private void shelve(Building b, AuraHalo.Kind k, float gain){
        for(Item i : k.must()){
            Building s = AuraSite.pantry(b, i);
            if(s == null || !AuraSite.byHand(s)) continue;
            Larder l = new Larder();
            l.store = s;
            l.eater = b;
            l.ways.addAll(b.proximity.select(o -> o.block instanceof Unloader && o.proximity.contains(s)));
            l.items = k.must().select(o -> AuraSite.pantry(b, o) == s);
            l.kind = k;
            l.gain = gain;
            l.x = b.tile.x;
            l.y = b.tile.y;
            shelves.add(l);
            return;
        }
    }

    private static mindustry.type.UnitType carrier(){
        if(!player.dead()) return player.unit().type;
        var core = player.team().core();
        return core == null ? null : ((CoreBlock)core.block).unitType;
    }

    /** seconds this client's unit needs to fetch one load from the core and bring it there */
    private static float trip(float x, float y){
        var core = player.team().core();
        var u = carrier();
        if(core == null || u == null || u.itemCapacity <= 0 || u.speed <= 0f) return Float.POSITIVE_INFINITY;
        //it stops half the reach of its hands away, on both ends
        return 2f * Math.max(0f, core.dst(x, y) - itemTransferRange) / (u.speed * 60f) + 2f + state.rules.itemDepositCooldown;
    }

    /** the part of its time that goes into keeping one of these fed */
    private static float haul(float x, float y, AuraHalo.Kind k){
        float n = 0f, t = trip(x, y);
        if(t == Float.POSITIVE_INFINITY) return t;
        for(Item i : k.must()) n += eats(k.block, i);
        return n / carrier().itemCapacity * t / 60f;
    }

    /** and for all that are fed by hand already or are about to be */
    private float carrying(){
        float n = 0f;
        for(Larder l : larders) if(l.store.isValid()) n += haul(l.store.x, l.store.y, l.kind);
        for(Want w : wants) if(w.spot != null && w.has(p -> p.block instanceof StorageBlock) && !larders.contains(l -> l.x == w.spot.x && l.y == w.spot.y)) n += haul(w.x * tilesize, w.y * tilesize, w.spot.kind);
        return n;
    }

    /** minutes that the store lasts for */
    private static float minutes(Building store, AuraHalo.Kind k, Item i){
        return store.items.get(i) / Math.max(eats(k.block, i), 0.001f);
    }

    /** too little to count on; one of these missing is as bad as all */
    private static boolean low(Building store, AuraHalo.Kind k, Item i){
        return minutes(store, k, i) < 1f;
    }

    /** the store that belongs to something posted, once it stands with all its unloaders */
    private static @Nullable Larder larder(Want w){
        Larder l = new Larder();
        for(BuildPlan p : w.plans){
            if(!stands(p)) return null;
            Building b = world.build(p.x, p.y);
            if(p.block instanceof StorageBlock) l.store = b;
            else if(p.block instanceof Unloader) l.ways.add(b);
        }
        if(l.store == null) return null;
        l.kind = w.spot.kind;
        l.items = w.spot.kind.must();
        l.gain = w.spot.gain;
        l.x = w.x;
        l.y = w.y;
        return l;
    }

    /**
     * One thing at a time: whatever lacks the fewest of its items first, until it has all of them, and of those the one that
     * is shortest. Only when all of them run is anything topped up.
     */
    private void carry(Board board){
        Seq<Larder> l = larders.select(o -> {
            if(!o.store.isValid() || !o.eater.isValid()) return false;
            if(o.ours()) return true;
            //whoever set it up or changed it knows why; only say so when it runs dry
            Item out = o.items.min(i -> minutes(o.store, o.kind, i));
            if(out != null && low(o.store, o.kind, out)) board.post(name, "aura:theirs:" + o.store.pos(), Board.Kind.TELL, o.store.tile.x, o.store.tile.y, 25f, 60 * 5, "the " + o.store.block.name + " that feeds the " + o.kind.block.name + "@" + o.x + "," + o.y + " runs out of " + out.name + ", it isn't mine or somebody changed it, so I leave it alone (auto aura take: I fill it from now on)");
            return false;
        });
        for(Want w : wants) if(w.later.any() && larder(w) != null && larder(w).ours()) l.add(larder(w));
        var core = player.team().core();
        //the errand under way goes on until the crew has brought it, which takes the need off the board
        if(to != null){
            boolean on = to.isValid() && l.contains(o -> o.store == to && o.items.contains(load)) && !busy(to) && core != null && board.get(errand.key) == errand && state.tick - sent < 60 * 90;
            if(on){
                supply(board, l.find(o -> o.store == to), load);
                return;
            }
            home(board);
        }
        if(core == null || pick != null && pick.cheat) return;
        Larder top = null;
        Item bring = null;
        float best = Float.MAX_VALUE;
        for(Larder o : l){
            if(busy(o.store)) continue;
            int lows = 0;
            Item least = null;
            for(Item i : o.items){
                if(low(o.store, o.kind, i)) lows++;
                if(core.items.has(i) && o.store.items.get(i) < o.store.block.itemCapacity * 0.6f && (least == null || minutes(o.store, o.kind, i) < minutes(o.store, o.kind, least))) least = i;
            }
            if(least == null) continue;
            //those that stand still come first, among them the one that is nearest to running, then the one that gives the most
            float score = lows > 0 ? lows * 1000f - 900f * o.gain / (o.gain + 1e5f) : 1e6f + minutes(o.store, o.kind, least);
            if(lows == 0 && minutes(o.store, o.kind, least) > 5f) continue;
            if(score < best){
                best = score;
                top = o;
                bring = least;
            }
        }
        if(top == null) return;
        to = top.store;
        load = bring;
        sent = state.tick;
        supply(board, top, bring);
    }

    /** The errand is over: off the board. The crew ends its trip once the need is gone, and what it holds goes back into the core. */
    private void home(Board board){
        if(errand != null && board.get(errand.key) == errand) board.drop(errand.key);
        errand = null;
        to = null;
    }

    /** One load at a time, so that a dome that lacks both of its items gets the other one next. */
    private void supply(Board board, Larder l, Item i){
        String key = "aura:feed:" + l.store.pos() + ":" + i.name;
        boolean fresh = board.get(key) == null;
        Board.Need n = board.post(name, key, Board.Kind.SUPPLY, l.store.tile.x, l.store.tile.y, low(l.store, l.kind, i) ? 45f : 30f, 60 * 5, i.name + " into the " + l.store.block.name + " that feeds the " + l.kind.block.name);
        errand = n;
        if(!fresh) return;
        n.item = i;
        n.amount = Math.min(carrier().itemCapacity, l.store.block.itemCapacity - l.store.items.get(i));
        //it keeps the projector going for as long as the load lasts
        n.bid(money(l.gain, l.kind.block) * Math.min(Book.horizon, n.amount / Math.max(eats(l.kind.block, i), 0.001f)));
    }

    /** So much a minute by the prices used here, in the money of the account book. */
    private float money(float gain, Block b){
        return worth == null ? -1f : gain * Book.value(b) / Math.max(worth.price(b), 0.001f);
    }

    /**
     * What comes into the core and what leaves it, by the clock of the match. The digest of the mod counts frames, and twice as
     * much for a client that draws thirty of them.
     */
    private void tally(){
        var core = player.team().core();
        int n = content.items().size;
        if(core == null){
            stock = null;
            return;
        }
        if(stock == null || stock.length != n || state.tick < counted){
            stock = new int[n];
            came = new float[n];
            left = new float[n];
            over = 0f;
        }else{
            float t = (float)(state.tick - counted) / 3600f, keep = Mathf.pow(0.5f, t / 2f);
            over = over * keep + t;
            for(int i = 0; i < n; i++){
                int d = core.items.get(i) - stock[i];
                came[i] = came[i] * keep + Math.max(d, 0);
                left[i] = left[i] * keep + Math.max(-d, 0);
            }
        }
        counted = state.tick;
        for(int i = 0; i < n; i++) stock[i] = core.items.get(i);
    }

    /** items a minute that come into the core */
    float income(Item i){
        return stock == null || over <= 0f ? 0f : came[i.id] / over;
    }

    /** what is left of that after everything that is taken out again */
    float net(Item i){
        return stock == null || over <= 0f ? 0f : (came[i.id] - left[i.id]) / over;
    }

    /** items a minute that it uses up */
    private static float eats(Block b, Item i){
        float t = Budget.period(b), n = 0f;
        if(t <= 0f) return 0f;
        for(var c : b.consumers) if(c instanceof mindustry.world.consumers.ConsumeItems s) for(ItemStack a : s.items) if(a.item == i) n += a.amount;
        return n * 3600f / t;
    }

    /** Whether the core can keep one more of these going: what comes in and what is there last for twenty minutes, and the store gets filled as well. */
    private boolean lasts(Item i, AuraHalo.Kind k){
        if(state.rules.infiniteResources) return true;
        var core = player.team().core();
        if(core == null) return false;
        float net = net(i), need = eats(k.block, i);
        return core.items.get(i) + Math.min(net, need) * 20f >= need * 20f + (site == null || site.box == null ? 0 : site.box.itemCapacity / 2);
    }

    /** What the core has too little of to pay this many times over, null when it can. Twice leaves as much for others. */
    private @Nullable String lacks(Seq<BuildPlan> plans, int times){
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) return null;
        var core = player.team().core();
        if(core == null) return "everything";
        StringBuilder s = new StringBuilder();
        for(ItemStack i : Plan.cost(plans).toSeq()){
            int need = Math.max(i.amount, Math.min(i.amount * times, core.storageCapacity)), has = core.items.get(i.item);
            if(has < need) s.append(s.length() == 0 ? "" : ", ").append(need - has).append(' ').append(i.item.name).append(" (has ").append(has).append(" of ").append(need).append(income(i.item) > 0f ? ")" : ", none coming in)");
        }
        return s.length() == 0 ? null : s.toString();
    }

    private void summary(){
        for(int f = 0; f < 3; f++){
            AuraHalo h = pick.halo[f];
            goal[f] = h.total();
            had[f] = h.spots.count(s -> s.build != null);
            if(dry){
                for(AuraHalo.Spot s : h.spots.copy()) h.place(s, false);
                continue;
            }
            AuraHalo.Kind top = null;
            for(Block b : blocks) if(AuraHalo.family(b) == f){
                AuraHalo.Kind k = new AuraHalo.Kind(b, false);
                if(top == null || k.strength > top.strength) top = k;
            }
            if(top == null) for(AuraHalo.Spot s : h.spots) if(top == null || s.kind.strength > top.strength) top = s.kind;
            double max = top == null ? 0 : h.most(top);
            StringBuilder wait = new StringBuilder();
            for(var e : idle) if(e.key.charAt(0) == '0' + f) wait.append(", ").append(e.value).append(e.value == 1 ? " waits for " : " wait for ").append(e.key.substring(1));
            cover[f] = max <= 0 ? null : Math.min(100, Math.round(goal[f] / max * 100)) + "% (" + h.reached() + " reached by " + had[f] + wait + ")";
        }
        //no second one goes to where one only waits for its items
        for(AuraHalo.Spot s : idles) pick.halo[s.kind.family].place(s, true);
    }

    /**
     * Looks at one more kind of projector; when all have been looked at, posts the one that earns its price back first. When the
     * core can't pay that one yet the next may go ahead, as long as it takes nothing that the first one waits for.
     */
    private boolean choose(Board board, long until){
        if(cand < blocks.size){
            Block b = blocks.get(cand);
            if(state.tick < sour && AuraHalo.family(b) == AuraHalo.SPEED){
                gap = "no more speed for now, the grid makes less since the last one";
                cand++;
                return true;
            }
            AuraHalo.Kind k = pick.plain(b);
            pick.larder = !full && !pick.cheat && k.must().any() && !k.must().contains(i -> !lasts(i, k));
            AuraHalo.Spot s = pick.find(b, until);
            if(pick.more) return true;
            if(s != null && byHand(s) && (state.tick < handsOff ? 1f : 0f) + carrying() + haul(k.cx(s.x), k.cx(s.y), k) > hands){
                //nobody could keep it fed; there may be a place where its items come by themselves
                full = true;
                return true;
            }
            full = false;
            cand++;
            if(s == null) return true;
            found.add(s);
            backs.put(s, payback(s));
            return true;
        }
        Seq<AuraHalo.Spot> l = found.copy().sort(s -> backs.get(s, 0f));
        cand = 0;
        found.clear();
        if(l.isEmpty() && gap.isEmpty()) gap = wants.any() ? "" : "nothing left worth filling";
        ObjectSet<Item> saved = new ObjectSet<>();
        boolean held = false;
        for(AuraHalo.Spot s : l){
            float back = backs.get(s, 0f);
            Seq<BuildPlan> plans = Seq.with(new BuildPlan(s.x, s.y, 0, s.kind.block));
            plans.addAll(s.with);
            String what = s.kind.block.name + "@" + s.x + "," + s.y + " for " + target(s) + ", " + (back == Float.POSITIVE_INFINITY ? "never earns its price" : "earns its price in " + Strings.autoFixed(back, back < 10 ? 1 : 0) + " min"), lacks = lacks(plans, 2);
            boolean pays = back <= patience;
            if(gap.isEmpty()) gap = "best gap: " + what + (!pays ? ", too slow" : lacks == null ? "" : ", waits until the core has twice its price and lacks " + lacks);
            if(!pays || role == Role.KEEP || wants.count(w -> w.spot != null) >= (role == Role.ALONE ? most * 2 : most)) break;
            Seq<ItemStack> cost = Plan.cost(plans).toSeq();
            //the next one that is fed by hand waits until the last one runs, and nothing lesser takes its place meanwhile
            boolean turn = byHand(s) && (wants.contains(w -> w.later.any()) || larders.contains(o -> o.store.isValid() && o.kind.must().contains(i -> low(o.store, o.kind, i))));
            if(held && s.kind.family == AuraHalo.SPEED) continue;
            if(turn){
                held = true;
                gap = "next: " + what + ", once the last one has its items";
            }
            if(lacks != null || turn){
                for(ItemStack i : cost) if(player.team().core() != null && player.team().core().items.get(i.item) < i.amount * 2) saved.add(i.item);
                continue;
            }
            if(cost.contains(i -> saved.contains(i.item))) continue;
            //somebody may have built there while this round went on, or is about to
            Seq<BuildPlan> ok = new Seq<>(pick.plans);
            int wait = 0;
            for(BuildPlan p : plans){
                if(claimed(p) || Role.busy(p.block, p.x, p.y) || Plan.whyNot(p.block, p.x, p.y, 0, ok) != null) wait = 60 * 60;
                ok.add(p);
            }
            if(!plans.contains(p->p.block instanceof Wall) && !AuraScreen.covered(s.kind.block,s.x,s.y)) wait=60*60;
            if(wait == 0) wait = Mathf.ceil(hold(s.x, s.y));
            if(wait == 0 && site.stirs(plans) && !Flow.check(plans, false).isEmpty()) wait = 60 * 60 * 10;
            if(wait > 0){
                shunned.put(key(s.kind.block, s.x, s.y), state.tick + wait);
                site.taken[s.kind.block.size][s.x + s.y * site.w]++;
                return true;
            }
            pick.put(s);
            Seq<BuildPlan> first = byHand(s) ? plans.select(p -> p.block instanceof StorageBlock || p.block instanceof Unloader) : plans;
            ask(board, s, "aura:" + key(s.kind.block, s.x, s.y), what, first, Mathf.lerp(45f, 20f, Mathf.clamp(back / patience)), s.x, s.y, money(Math.max(0f, s.gain - eats(s)), s.kind.block), s.asks);
            if(first != plans){
                wants.peek().later.addAll(plans.select(p -> !first.contains(p)));
                hold(board, wants.peek());
            }
            say(what, "asked for it" + (plans.size > 1 ? " with " + plans.select(p -> p.block != s.kind.block).toString(", ", p -> p.block.name) : "") + ground(s, plans));
            return true;
        }
        dim(board);
        shown = gap;
        go(12);
        return true;
    }

    /** says so when it had to take ground that others could use */
    private String ground(AuraHalo.Spot s, Seq<BuildPlan> plans){
        int good = site.rich(plans);
        if(good > 0) return ", takes " + good + (good == 1 ? " tile" : " tiles") + " of ore or heat, " + (s.land <= 0.5f ? "no place beside it is half as good" : "for what goes up with it");
        return s.land <= 0.5f ? ", stands alone in the open, no place beside something is half as good" : "";
    }

    /** Minutes until it has earned what it costs, power and items it eats counted against it. */
    private float payback(AuraHalo.Spot s){
        float cost = worth.price(s.kind.block);
        for(BuildPlan p : s.with) cost += worth.price(p.block);
        float eat = s.asks * worth.power * 3600f + eats(s);
        if(pick.cheat) eat = 0f;
        float net = s.gain - eat;
        //a load of each has to be there before it does anything
        return net <= 0f ? Float.POSITIVE_INFINITY : cost / net + (byHand(s) ? s.kind.must().size * trip(s.kind.cx(s.x), s.kind.cx(s.y)) / 60f : 0f);
    }

    /** The best one that only power is missing for: says how much, and that this comes first. */
    private void dim(Board board){
        AuraHalo.Spot s = pick.dim;
        if(s != null) s.gain = pick.halo[s.kind.family].gain(s.kind, s.x, s.y);
        //what went up in the last seconds is counted twice for that long, once kept for it and once as drawn: the number would be too high
        if(s == null || role == Role.KEEP || warming.contains(w -> state.tick - w.since < 60 * 10) || pick.plans.contains(p -> Plan.overlap(s.kind.block, s.x, s.y, p.block, p.x, p.y)) || payback(s) > patience
            || byHand(s) && (state.tick < handsOff || carrying() + haul(s.kind.cx(s.x), s.kind.cx(s.y), s.kind) > hands)){
            starved = null;
            starve(board);
            return;
        }
        String lacks = lacks(Seq.with(new BuildPlan(s.x, s.y, 0, s.kind.block)), 1);
        String what = s.kind.block.name + "@" + s.x + "," + s.y + " for " + target(s) + " needs " + watts(pick.dimLacks) + " more power first: takes " + watts(s.asks) + (s.asks > s.kind.draw ? " with what the machines draw on top" : "")
            + (s.needs < s.asks ? ", " + watts(s.asks - s.needs) + " of it comes back from the generators it reaches" : "") + (pick.dimHas < 0f ? ", and the grid lacks " + watts(-pick.dimHas) + " already, with a twentieth kept free" : ", the grid can spare " + watts(pick.dimHas)) + (lacks == null ? "" : "; the core lacks " + lacks);
        gap = starved = what;
        starvedX = s.x;
        starvedY = s.y;
        starve(board);
    }

    private void starve(Board board){
        if(starved == null || role == Role.KEEP) board.drop("aura:power");
        else board.post(name, "aura:power", Board.Kind.TELL, starvedX, starvedY, 35f, ttl, starved);
    }

    /** the items it eats a minute, by what they are worth here */
    private float eats(AuraHalo.Spot s){
        float eat = 0f;
        for(Item i : s.kind.must()) eat += eats(s.kind.block, i) * worth.item[i.id];
        if(s.kind.fed) for(Item i : s.kind.extra()) eat += eats(s.kind.block, i) * worth.item[i.id];
        return eat;
    }

    /** comes with a store that somebody has to fill */
    private static boolean byHand(AuraHalo.Spot s){
        return s.with.contains(p -> p.block instanceof StorageBlock);
    }

    /** the two kinds of buildings that gain the most from it */
    private String target(AuraHalo.Spot s){
        AuraHalo h = pick.halo[s.kind.family];
        ObjectFloatMap<Block> by = new ObjectFloatMap<>();
        ObjectIntMap<Block> n = new ObjectIntMap<>();
        float px = s.kind.cx(s.x), py = s.kind.cx(s.y);
        for(int i = 0; i < h.n; i++) if(h.kindGain(i, s.kind) > 0f && s.kind.covers(px, py, h.bx[i], h.by[i], h.half[i])){
            by.increment(h.who[i].block, 0f, h.kindGain(i, s.kind));
            n.increment(h.who[i].block);
        }
        Seq<Block> k = new Seq<>();
        for(var e : by) k.add(e.key);
        k.sort(b -> -by.get(b, 0f));
        k.truncate(2);
        return k.isEmpty() ? "nothing" : k.toString(" and ", b -> n.get(b) + " " + b.name);
    }

    private void post(Board board, Want w){
        Board.Need n = board.post(name, w.key, Board.Kind.BUILD, w.x, w.y, w.urgency, ttl, w.what);
        n.plans = w.plans;
        n.bid(w.brings < 0f ? -1f : w.brings * Book.horizon).draws(w.draws);
        hold(board, w);
    }

    /** What goes up later is on the board as well, so that the others see that the place is spoken for. Taken by us: the crew leaves it alone. */
    private void hold(Board board, Want w){
        if(w.later.isEmpty()) return;
        Board.Need n = board.post(name, w.key + ":later", Board.Kind.BUILD, w.spot.x, w.spot.y, w.urgency, ttl, "the place of the " + w.spot.kind.block.name + "@" + w.spot.x + "," + w.spot.y + (w.screening ? ", waits for the walls" : ", goes up once its store is full"));
        n.plans = w.later;
        n.taken = name;
    }

    private static boolean same(BuildPlan p, BuildPlan q){
        return !q.breaking && q.block == p.block && q.x == p.x && q.y == p.y;
    }

    private static boolean stands(BuildPlan p){
        Building b = world.build(p.x, p.y);
        return b != null && b.block == p.block && b.tile.x == p.x && b.tile.y == p.y;
    }

    private static boolean begun(BuildPlan p){
        return stands(p) || world.build(p.x, p.y) instanceof ConstructBlock.ConstructBuild c && c.current == p.block && c.tile.x == p.x && c.tile.y == p.y;
    }

    /** Why something that was asked for can't go up any more, null while it can. */
    private static @Nullable String gone(BuildPlan p){
        if(begun(p)) return null;
        boolean queued = Pilot.waiting.contains(q -> same(p, q));
        if(!player.dead()) for(BuildPlan q : player.unit().plans) queued |= same(p, q);
        if(!queued) return Plan.whyNot(p.block, p.x, p.y, p.rotation, null);
        //the crew has it, and whyNot would take its own order for somebody else's
        if(Build.validPlaceIgnoreUnits(p.block, player.team(), p.x, p.y, p.rotation, true, true)) return null;
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
            Tile t = world.tile(x, y);
            if(t != null && t.build != null) return t.block().name + " in the way at " + x + "," + y;
        }
        return "the game refuses this spot";
    }

    /**
     * A minute after a new one began to speed things up: does the grid still make what it made? Machines that run faster drink more
     * of what a generator may need as well, and nobody can tell beforehand from which pipe.
     */
    private void prove(Board board){
        for(Want w : warming.copy()){
            if(state.tick - w.since < 60 * 60 && state.tick >= w.since) continue;
            PowerGraph g = grid(w);
            //overdriven generators on a grid that is only just carried swing from second to second
            if(state.tick >= sour && g != null && AuraSite.made(g) <= w.made * 0.85f && ++w.low < 10) continue;
            warming.remove(w, true);
            if(state.tick < sour || w.spot.kind.family != AuraHalo.SPEED || g == null || w.made <= 0f || !stands(new BuildPlan(w.spot.x, w.spot.y, 0, w.spot.kind.block))) continue;
            float now = AuraSite.made(g);
            if(now > w.made * 0.85f) continue;
            sour = state.tick + 60 * 60 * 10;
            String what = "the grid makes " + watts(w.made - now) + " less than when " + w.spot.kind.block.name + "@" + w.spot.x + "," + w.spot.y + " went up: " + why(g, w) + "; no more speed for ten minutes";
            say(w.what, what);
            board.post(name, "aura:sour", Board.Kind.TELL, w.spot.x, w.spot.y, 60f, 60 * 60 * 10, what);
        }
    }

    /** What may have become of the power, as far as one can see it. */
    private static String why(PowerGraph g, Want w){
        int lost = Watch.losses.count(l -> l.at >= w.since && content.block(l.block) instanceof PowerGenerator), less = w.gens - g.producers.size;
        if(lost > 0) return lost + (lost == 1 ? " generator was" : " generators were") + " lost";
        if(less > 0) return "the grid has " + less + (less == 1 ? " generator" : " generators") + " less";
        if(g.producers.contains(b -> Fires.has(b.tile.x, b.tile.y))) return "its generators are on fire";
        return "a generator may lack fuel or coolant";
    }

    /** Keeps what was asked for on the board until it stands, somebody else took the place, or nobody gets it done. */
    private void refresh(Board board){
        prove(board);
        starve(board);
        for(Want w : wants.copy()){
            if(w.plans.contains(p->!begun(p) && !AuraScreen.covered(p.block,p.x,p.y))){
                drop(board,w,60*5);
                continue;
            }
            if(!w.plans.contains(p -> !stands(p)) && w.later.any()){
                if(w.screening){
                    if(!AuraScreen.covered(w.spot.kind.block,w.spot.x,w.spot.y) || !free(w.later)
                        || lacks(w.later,1)!=null || miss(w)>0f){
                        drop(board,w,60*5);
                        continue;
                    }
                    off(board,w);
                    w.plans.clear();
                    w.plans.addAll(w.later);
                    w.later.clear();
                    w.screening=false;
                    w.since=state.tick;
                    w.worked=0;
                    post(board,w);
                    continue;
                }
                Larder s = larder(w);
                off(board, w);
                hold(board, w);
                float miss = miss(w);
                if(s != null && miss > 0f && !s.items.contains(i -> low(s.store, s.kind, i))){
                    if(w.dim == null) say(w.what, "the store is filled, but the grid lacks " + watts(miss) + " for it now, waits");
                    w.dim = watts(miss);
                    w.since = state.tick;
                }else if(s != null && !s.items.contains(i -> low(s.store, s.kind, i))){
                    say(w.what, "the store is filled, now the " + w.spot.kind.block.name);
                    w.dim = null;
                    w.plans.addAll(w.later);
                    w.later.clear();
                    off(board, w);
                    w.since = state.tick;
                    w.worked = 0;
                    post(board, w);
                }else if(s != null && !s.ours()){
                    say(w.what, "somebody else had a hand in the store, left to them");
                    handsOff = state.tick + 60 * 60 * 10;
                    drop(board, w, 60 * 60 * 10);
                }else if(state.tick - w.since > 60 * 60 * 6){
                    say(w.what, "nobody filled the store in six minutes, dropped");
                    drop(board, w, 60 * 60 * 10);
                }
                continue;
            }
            if(!w.plans.contains(p -> !stands(p))){
                for(BuildPlan p : w.plans) rose.put(Point2.pack(p.x, p.y), state.tick);
                say(w.what, "stands after " + (int)((state.tick - w.since) / 60) + " s");
                drop(board, w, 0);
                if(w.spot != null && w.spot.asks > 0f){
                    PowerGraph g = grid(w);
                    w.made = g == null ? 0f : AuraSite.made(g);
                    w.gens = g == null ? 0 : g.producers.size;
                    w.since = state.tick;
                    warming.add(w);
                }
                wake = Math.min(wake, state.tick + 60 * 5);
                continue;
            }
            String no = null;
            for(BuildPlan p : w.plans.copy().addAll(w.later)) if(no == null && (no = gone(p)) != null) no = p.block.name + "@" + p.x + "," + p.y + ": " + no;
            Board.Need n = board.get(w.key);
            if(n != null && n.taken != null) w.worked += 60;
            boolean begun = w.plans.contains(p -> begun(p));
            if(no != null){
                say(w.what, "the place is gone, dropped (" + no + ")");
                drop(board, w, 60 * 60);
            }else if(!begun && (role == Role.KEEP && !w.back || role == Role.HELP && w.back)){
                say(w.what, "not begun, taken back: " + (role == Role.KEEP ? "only keeps what is there now" : "somebody is playing again"));
                drop(board, w, 0);
            }else if(begun && w.plans.contains(p -> !begun(p) && Role.busy(p.block, p.x, p.y))){
                //what is up already gets finished, but not while somebody works beside it
                off(board, w);
            }else if(!begun && w.plans.contains(p -> Role.busy(p.block, p.x, p.y))){
                say(w.what, "somebody is busy there, taken back");
                drop(board, w, 60 * 60);
            }else if(w.worked > 60 * 60 * 4){
                say(w.what, "not built in four minutes of work, dropped");
                drop(board, w, 60 * 60 * 10);
            }else if(!begun && (n == null || n.taken == null && state.tick - w.since > 60 * 60 * 3)){
                //nobody had time for it; the next round may see things differently
                drop(board, w, 0);
            }else post(board, w);
        }
        if(shunned.size > 0) for(String k : shunned.keys().toSeq()) if(state.tick > shunned.get(k)) shunned.remove(k);
    }

    private void drop(Board board, Want w, int shun){
        wants.remove(w, true);
        off(board, w);
        if(shun > 0 && w.spot != null) shunned.put(key(w.spot.kind.block, w.spot.x, w.spot.y), state.tick + shun);
    }

    /** Off the board, and out of the queue of this client's unit where the crew may have put it. */
    private void off(Board board, Want w){
        board.drop(w.key);
        board.drop(w.key + ":later");
        Plan.retract(name, w.key);
    }

    // ---- what was shot ----

    /** Remembers what gives this projector its power and items, so that it can go back as well. */
    private void serve(Building b){
        if(b.power != null) for(int i = 0; i < b.power.links.size; i++){
            Building o = world.build(b.power.links.get(i));
            if(o != null && o.block instanceof PowerNode) serving.add(o.pos());
        }
        long eats = Flow.filter(b.block);
        if(eats != 0) for(Building o : b.proximity) if((AuraSite.gives(o) & eats) != 0){
            serving.add(o.pos());
            if(o.block instanceof Unloader) for(Building s : o.proximity) if(s instanceof StorageBlock.StorageBuild t && t.linkedCore == null) serving.add(s.pos());
        }
    }

    private void fell(@Nullable Building b){
        if(b == null || b.team != player.team() || b instanceof ConstructBlock.ConstructBuild) return;
        boolean projector = AuraHalo.family(b.block) >= 0;
        if(!projector && !serving.contains(b.pos()) && !serves.contains(b.pos())) return;
        //its links are still there now, and gone a moment later
        if(projector) serve(b);
        fell(new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block, b.config()));
    }

    /**
     * Units without a player, polys above all, lend a hand wherever our unit builds. What our unit began is written down as ours
     * whoever lays the last piece; what they began for it is only known here. It counts when our unit has it in its queue and no
     * other person has, and nobody else sent the unit.
     */
    private void helped(Unit u, @Nullable Building b){
        if(b == null || Deed.holds(b) || player.dead() || u.lastCommanded != null && !u.lastCommanded.equals(player.coloredName())) return;
        BuildPlan mine = null;
        for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block == b.block && p.x == b.tile.x && p.y == b.tile.y && name.equals(Plan.owner(p))) mine = p;
        if(mine == null || b.block instanceof Unloader && mine.config != b.config()) return;
        for(Player o : Groups.player) if(o != player && !o.dead()) for(BuildPlan p : o.unit().plans) if(!p.breaking && p.block != null && Plan.overlap(p.block, p.x, p.y, b.block, b.tile.x, b.tile.y)) return;
        Deed.take(b, name);
    }

    /** Somebody took something down on purpose: whatever was shot there before isn't wanted back either. */
    private void pulled(Tile t){
        Block b = t.build instanceof ConstructBlock.ConstructBuild c && c.current != null ? c.current : t.block();
        for(Integer at : fallen.keys().toSeq()){
            BuildPlan p = fallen.get(at).plan;
            if(Plan.overlap(p.block, p.x, p.y, b, t.x, t.y)) fallen.remove(at);
        }
        for(Want w : wants.copy()) if(w.plans.contains(p -> Plan.overlap(p.block, p.x, p.y, b, t.x, t.y))){
            say(w.what, "somebody took down " + b.name + "@" + t.x + "," + t.y + ", dropped");
            drop(Auto.board, w, 60 * 60 * 30);
        }
        if(AuraHalo.family(b) >= 0) unwanted.put(key(b, t.x, t.y), state.tick + 60 * 60 * 30);
    }

    private static boolean mixes(Fallen f, Seq<Fallen> all){
        if(state.tick - f.checked > 60 * 60 || state.tick < f.checked){
            f.checked = state.tick;
            f.mixes = !Flow.check(all.select(o -> !stands(o.plan)).map(o -> o.plan), false).isEmpty();
        }
        return f.mixes;
    }

    /** something else stands on part of its place or is being put up there */
    private static boolean replaced(BuildPlan p){
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(world.build(x, y) != null) return true;
        return false;
    }

    /** ticks to wait before anything goes up there again: none, unless what we put up around there was shot at once, then longer each time */
    private float hold(float x, float y){
        int n = 0;
        double last = 0;
        for(double[] s : quick) if(Mathf.dst(x, y, (float)s[0], (float)s[1]) <= 8f){
            n++;
            last = Math.max(last, s[2]);
        }
        return n == 0 ? 0f : (float)Math.max(0, last + (20 << Math.min(n - 1, 3)) * 60 - state.tick);
    }

    private void fell(BuildPlan p){
        int at = Point2.pack(p.x, p.y);
        Double since = rose.remove(at);
        quick.removeAll(s -> state.tick - s[2] > 60 * 60 * 5);
        if(since != null && state.tick - since < 60 * 60 * 2) quick.add(new double[]{p.x, p.y, state.tick});
        Fallen f = fallen.get(at);
        if(f == null || state.tick - f.first > 60 * 60 * 10){
            f = new Fallen();
            f.first = state.tick;
            fallen.put(at, f);
        }
        f.plan = p;
        f.times++;
    }

    /** Puts back what was shot, to where it stood: the projector first, then what gives it power and items. */
    private void restore(Board board){
        if(fallen.isEmpty()) return;
        int open = wants.count(w -> w.back);
        Seq<AuraSite.Fire> fire = AuraSite.fire(scars);
        Seq<Fallen> l = fallen.values().toSeq().sort(f -> AuraHalo.family(f.plan.block) >= 0 ? 0f : f.plan.block instanceof PowerNode ? 1f : f.plan.block instanceof StorageBlock ? 2f : 3f);
        for(Fallen f : l){
            BuildPlan p = f.plan;
            String name = p.block.name + "@" + p.x + "," + p.y, key = "aura:back:" + p.x + "," + p.y;
            if(stands(p)){
                //how often it fell is kept for a while
                if(state.tick - f.first > 60 * 60 * 10) fallen.remove(Point2.pack(p.x, p.y));
                f.left = true;
                continue;
            }
            if(!begun(p) && replaced(p)){
                fallen.remove(Point2.pack(p.x, p.y));
                continue;
            }
            f.left = false;
            String why = null;
            if(Plan.available(p.block) != null) why = Plan.available(p.block);
            else if(p.block instanceof PowerNode && Neck.exposedRelay(p.block,p.x,p.y)) why = "relay outside the current walls";
            else if(!AuraScreen.covered(p.block,p.x,p.y)) why = "no wall in front of the projector";
            else if(AuraSite.landing(p.block, p.x, p.y)) why = "every wave that lands breaks it again";
            else if(AuraSite.shot(fire, p.block, p.x, p.y)) why = "a turret of an enemy base reaches it";
            else if(f.times > 3) why = "it fell " + f.times + " times in ten minutes";
            else if(p.block instanceof Unloader && p.config == null) why = "it had no item set and would mix things";
            else if(AuraHalo.family(p.block) < 0 && !(p.block instanceof PowerNode) && mixes(f, l)) why = "it might mix things";
            else{
                String lacks = lacks(Seq.with(p), 1);
                if(lacks != null) why = "the core lacks " + lacks;
            }
            if(why != null){
                f.left = !why.startsWith("the core");
                board.post(this.name, key, Board.Kind.TELL, p.x, p.y, 30f, 60 * 5, name + " was shot and stays down: " + why);
                continue;
            }
            if(open >= most * 2 || wants.contains(w -> w.key.equals(key)) || !free(Seq.with(p))) continue;
            //it wouldn't last
            if(hold(p.x, p.y) > 0f) continue;
            //whoever shot it is still around
            if(Units.closestEnemy(player.team(), p.x * tilesize, p.y * tilesize, 30f * tilesize, u -> u.type.hasWeapons()) != null) continue;
            ask(board, null, key, name + " was shot, back to its place", Seq.with(p), 50f, p.x, p.y, -1f, 0f);
            wants.peek().back = true;
            open++;
        }
    }

    /** where the count of one family is: putting up, moving about, looking for the least useful one */
    private int phase, turn, moved;
    private Seq<AuraHalo.Spot> line = new Seq<>();
    private float low;
    private int enough;

    /**
     * How few of the same kinds reach as much as the standing ones. Puts them up in thought, the best place first, moves them
     * about, and then takes the least useful one away again and again for as long as the rest can make up for it.
     */
    private void count(long until){
        while(at < 3){
            AuraHalo h = pick.halo[at];
            if(goal[at] <= 0 || had[at] == 0) next(null);
            else if(phase == 0){
                if(h.total() < goal[at] && h.spots.size < had[at]){
                    for(; cand < blocks.size; cand++){
                        Block b = blocks.get(cand);
                        if(AuraHalo.family(b) != at || !stands.contains(s -> s.block == b) || h.spots.count(s -> s.kind.block == b) >= stands.count(s -> s.block == b)) continue;
                        AuraHalo.Spot s = pick.find(b, until);
                        if(pick.more) return;
                        if(s != null && (best == null || s.gain > best.gain)) best = s;
                    }
                    cand = 0;
                }
                if(best != null) pick.put(best);
                else move();
                best = null;
            }else if(phase == 1){
                if(turn < line.size){
                    if(pick.nudge(line.get(turn++))) moved++;
                }else if(moved > 0 && h.total() < goal[at] && pass++ < 4) move();
                else if(h.total() < goal[at]) next(enough == 0 ? "no fewer found than the " + had[at] : enough < had[at] ? enough + " would do instead of " + had[at] : "the " + had[at] + " are needed");
                else{
                    enough = h.spots.size;
                    line = h.spots.copy();
                    low = Float.MAX_VALUE;
                    turn = 0;
                    phase = 2;
                }
            }else if(turn < line.size){
                AuraHalo.Spot s = line.get(turn++);
                pick.take(s);
                float v = h.gain(s.kind, s.x, s.y);
                pick.put(s);
                if(v < low){
                    low = v;
                    best = s;
                }
            }else{
                pick.take(best);
                best = null;
                pass = 3;
                move();
            }
            if(System.nanoTime() > until) return;
        }
        go(12);
    }

    private void move(){
        phase = 1;
        turn = moved = 0;
        line = pick.halo[at].spots.copy();
        pick.again();
    }

    private void next(@Nullable String said){
        if(said != null) fewest += (fewest.isEmpty() ? "" : ", ") + words[at] + ": " + said;
        phase = pass = enough = 0;
        at++;
    }
}
