package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.heat.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;
import mindustry.world.meta.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Watches every power grid and says when its batteries will run empty. In mode "act" it takes machines that can wait off the
 * grid before that happens, and puts them back when there is power for them again.
 *
 * The only wires a player can take away without demolishing anything are the laser links of power nodes. Whatever touches
 * something that conducts stays joined to it. So everything that touches is one lump here, the links are the edges between
 * lumps, and a cut is a set of links that has only machines that can wait behind it.
 */
public class Shed extends Algo{
    /** seconds before the batteries are empty: when it is said, when it is acted on with a reactor or a fight on the grid and without, when it is over again */
    static final float SOON = 60f, ACT = 30f, LATE = 12f, OVER = 90f;
    /** ImpactReactor, and what counts as fully served for everybody else */
    static final float FULL = 0.99f;
    /** share of the need that is to be left over after a cut, so that the batteries fill up again */
    static final float SPARE = 0.04f;
    /** putting back: seconds the surplus has to last, how much more than the machines use, charge of the batteries, seconds between two groups */
    static final float LAST = 15f, MORE = 1.1f, CHARGED = 0.4f, SETTLE = 1.5f;
    /** the server drops what goes over 25 settings in 6 s, counted for everything this player does; so much of it is ours */
    static final int BURST = 8, WINDOW = 16, SPAN = 60 * 6;
    /** a machine isn't cut off more often than twice in this time */
    static final int AGAIN = 60 * 60 * 5;
    /** a grid below this share of the team's need is not worth a word, unless a reactor hangs on it */
    static final float TINY = 0.02f;
    /** grids that are looked after at the same time, those that lack most; ticks between two looks at how one is built */
    static final int MANY = 3, AGO = 60 * 10;
    /** samples kept, two a second */
    private static final int KEPT = 40;
    /** nanoseconds a round may spend on taking a grid apart; the second one when it is about to fall */
    private static final long SLICE = 1_200_000, HURRY = 3_000_000;
    /** every link that goes makes the game walk the whole grid twice: no more of them in a round than fit into this */
    private static final long WALK = 1_500_000;
    /** pieces of belt or pipe to follow from a machine before it is taken for granted that its product gets there */
    private static final int FAR = 1500;

    private static class Grid{
        /** something that is never cut off, to find the grid again whatever is built or split */
        Building anchor;
        PowerGraph graph;
        /** by sample, the newest at n-1: what it makes less what it needs per second, what the batteries gain, satisfaction, charge from 0 to 1 */
        final float[] net = new float[KEPT], flow = new float[KEPT], sat = new float[KEPT], charge = new float[KEPT];
        int n;
        float made, need, stored, cap;
        /** the part of it that is made without needing power for it */
        float steady;
        /** its own generators less its own need; the grids whose batteries fill up those of this one through diodes */
        float own;
        final Seq<Grid> feeders = new Seq<>(0);
        boolean diode;
        /** what is missing per second and how long the batteries last; infinite while all is well */
        float drain, left = Float.POSITIVE_INFINITY;
        /** seconds this has been going on */
        float held;
        /** draw of each consumer, smoothed, in the order of graph.consumers */
        float[] draw = {};
        int drawn;
        PowerGraph drawnOf;
        /** a generator that needs power or cooling itself; turrets in a fight */
        boolean reactor, fight;
        boolean told;
        double calm, asked = -1e9, moved = -1e9;
        String key, could = "";
        /** chosen and not cut yet */
        final Seq<Cut> queue = new Seq<>();
        boolean none;
    }

    private static class Link{
        final int node, other;
        double sent = -1e9;
        int tries;

        Link(Building node, Building other){
            this.node = node.pos();
            this.other = other.pos();
        }

        /** What stands there now, also when it was rebuilt or replaced by something better. */
        @Nullable Building end(boolean first){
            int pos = first ? node : other;
            Building b = world.build(pos);
            return b != null && b.power != null && b.pos() == pos && b.team == player.team() && (!first || b.block instanceof PowerNode) ? b : null;
        }

        /** Asks the node: a client hears the other end's list from the server, and that can be a second old. */
        boolean on(){
            Building n = end(true);
            return n != null && n.power.links.contains(other);
        }
    }

    /** Machines that were taken off together, with the links that led to them in the order they were cut. */
    private static class Cut{
        final Seq<Link> links = new Seq<>(), todo = new Seq<>();
        final IntSeq machines = new IntSeq();
        float load;
        int x, y;
        String what;
        /** the grid it was cut from */
        Building home;
        /** being put back: since when, and why */
        double back = -1;
        String why = "no longer wanted off";
        boolean stuck;

        void back(String why){
            if(back >= 0) return;
            back = state.tick;
            this.why = why;
        }
    }

    private final Seq<Grid> grids = new Seq<>(), weak = new Seq<>();
    private final ObjectMap<PowerGraph, Grid> known = new ObjectMap<>();
    /** in the order they were made */
    private final Seq<Cut> cuts = new Seq<>();
    /** put back a moment ago: the server can still refuse */
    private final Seq<Link> fresh = new Seq<>();
    /** ticks of the settings sent */
    private final LongSeq sent = new LongSeq();
    /** when a machine was cut off, by position; and what a person wants to keep running */
    private final IntMap<LongSeq> before = new IntMap<>();
    private final IntSet hands = new IntSet();
    private final Cutter cutter = new Cutter();
    private @Nullable Seq<Block> diodes;
    private Team team;
    private boolean act, giving, waited;
    private static final String mode = "claudectl-power-act";
    private boolean loaded;

    public Shed(){
        super("power", 30, "says when a power grid runs dry; auto power act: takes factories off the grid first and puts them back later");
        //after stop() nobody calls run() any more, and not everything fits into one moment
        Events.run(Trigger.update, () -> {
            if(!giving) return;
            try{
                give();
            }catch(Throwable t){
                giving = false;
                Log.err("[claude-control] auto power", t);
            }
        });
    }

    private boolean act(){
        if(!loaded){
            loaded = true;
            act = Core.settings.getBool(mode, false);
        }
        return act;
    }

    @Override
    public void reset(){
        grids.clear();
        known.clear();
        cuts.clear();
        fresh.clear();
        sent.clear();
        before.clear();
        hands.clear();
        cutter.drop();
        giving = false;
    }

    @Override
    public void stop(){
        for(Grid g : grids) forget(g);
        if(cuts.isEmpty()) return;
        Auto.log(name, "switched off", "putting back " + links(cuts));
        giving = true;
        give();
    }

    @Override
    public String set(String words){
        String w = words.trim();
        if(!w.equals("act") && !w.equals("tell")) return null;
        act();
        act = w.equals("act");
        Core.settings.put(mode, act);
        if(act) giving = false;
        else if(cuts.any()) giving = true;
        for(Grid g : grids) drop(g);
        return act ? "takes machines off a grid before its batteries are empty, and puts them back" : "only says when a grid runs dry" + (cuts.any() ? "; puts back " + links(cuts) : "");
    }

    @Override
    public String line(){
        StringBuilder s = new StringBuilder();
        Grid w = worst();
        if(w != null) s.append(state(w)).append(" at ").append(w.anchor.tile.x).append(',').append(w.anchor.tile.y);
        else s.append(grids.isEmpty() ? "no power grid" : grids.size + (grids.size == 1 ? " grid" : " grids") + ", none running dry");
        if(cuts.any()) s.append("; ").append(count()).append(" machines rest (").append(amount(cuts.sumf(c -> c.load))).append("/s)");
        return s.append(act() ? "" : "; only tells").toString();
    }

    private int count(){
        return cuts.sum(c -> c.machines.size);
    }

    private static String links(Seq<Cut> l){
        int n = l.sum(c -> c.links.size + c.todo.size);
        return n + (n == 1 ? " link" : " links");
    }

    private static String amount(float v){
        return v >= 10000 ? Strings.autoFixed(v / 1000f, 1) + "k" : Math.round(v) + "";
    }

    private static String state(Grid g){
        if(g.left == Float.POSITIVE_INFINITY) return "batteries were running empty";
        if(g.left > 0) return "batteries empty in " + Math.max(1, Math.round(g.left)) + " s, " + amount(g.drain) + "/s short";
        return "only " + (int)(last(g.sat, g) * 100) + "% of the power needed, " + amount(g.drain) + "/s short";
    }

    private static float last(float[] ring, Grid g){
        return ring[Math.max(g.n - 1, 0) % KEPT];
    }

    private @Nullable Grid worst(){
        Grid w = null;
        for(Grid g : grids) if(g.told && (w == null || g.left < w.left)) w = g;
        return w;
    }

    private void forget(Grid g){
        g.told = false;
        drop(g);
        g.could = "";
        g.none = false;
    }

    // ---- every round ----

    @Override
    public void run(Board board){
        try{
            round(board);
        }catch(RuntimeException | Error e){
            //whoever switches this off after an error doesn't call stop()
            cutter.drop();
            for(Grid g : grids) g.queue.clear();
            if(cuts.any()) giving = true;
            throw e;
        }
    }

    private void round(Board board){
        long until = System.nanoTime() + SLICE;
        team = player.team();
        collect();
        if(cuts.any() || fresh.any()){
            confirm();
            follow(board);
            if(giving) give();
        }
        float all = 0;
        for(Grid g : grids) all += g.need;
        weak.clear();
        for(Grid g : grids){
            judge(g);
            if((g.left < SOON && look(g) || g.need >= all * TINY) && soon(g)) weak.add(g);
        }
        weak.sort(g -> -g.drain);
        weak.truncate(MANY);
        for(Grid g : grids) tell(board, g, weak.contains(g));
        Grid first = null;
        if(cutter.of != null && !cutter.done && weak.contains(cutter.of)) first = cutter.of;
        else for(Grid g : weak){
            if(g.queue.any() || state.tick - g.asked < AGO && (g.none || !act() || g.left > lead(g))) continue;
            if(first == null || g.left < first.left) first = g;
        }
        if(first != null) plan(first);
        else if(weak.isEmpty() && cutter.of != null) cutter.drop();
        for(Grid g : grids) if(g.told) say(board, g);
        if(cuts.any() && !giving) board.post(name, name + ":rest", Board.Kind.TELL, cuts.first().x, cuts.first().y, 30, every * 4, "power: " + count() + " machines rest, " + amount(cuts.sumf(c -> c.load)) + "/s more would bring them back");
        if(!act() || giving && cuts.contains(c -> !c.stuck)) return;
        //a round that was long enough already leaves the links to the next one
        waited = !waited && System.nanoTime() > until && !grids.contains(g -> g.queue.any() && g.left < 5f);
        if(waited) return;
        for(Grid g : grids) if(g.queue.any()){
            //the first ones were enough, or somebody else has helped
            if(g.n > 4 && g.left == Float.POSITIVE_INFINITY) drop(g);
            else cut(g);
        }
        restore();
    }

    /** Finds the grids of the round before again and takes one sample of each. */
    private void collect(){
        known.clear();
        for(int i = grids.size - 1; i >= 0; i--){
            Grid g = grids.get(i);
            if(!g.anchor.isValid() || g.anchor.team != team){
                Building b = g.graph.producers.find(p -> p.isValid() && p.team == team);
                if(b == null) b = g.graph.batteries.find(p -> p.isValid() && p.team == team);
                if(b == null){
                    grids.remove(i);
                    continue;
                }
                g.anchor = b;
            }
            g.graph = g.anchor.power.graph;
            Grid twin = known.get(g.graph);
            if(twin == null) known.put(g.graph, g);
            else{
                //two grids became one: the one that knows more goes on
                grids.remove(twin.n >= g.n ? g : twin);
                if(twin.n < g.n) known.put(g.graph, g);
            }
        }
        for(var e : Groups.powerGraph){
            PowerGraph p = e.graph();
            if(p.all.isEmpty() || p.consumers.isEmpty() || p.all.first().team != team || p.producers.isEmpty() && p.batteries.isEmpty()) continue;
            Grid g = known.get(p);
            if(p.consumers.first().cheating() || p.consumers.contains(b -> b.block instanceof PowerVoid)){
                if(g != null) grids.remove(g);
                continue;
            }
            if(g == null){
                g = new Grid();
                g.anchor = p.producers.any() ? p.producers.first() : p.batteries.first();
                g.graph = p;
                g.key = name + ":" + g.anchor.pos();
                known.put(p, g);
                grids.add(g);
            }
        }
        for(int i = grids.size - 1; i >= 0; i--) if(grids.get(i).graph.consumers.isEmpty()) grids.remove(i);
        for(Grid g : grids){
            g.feeders.clear();
            g.diode = false;
        }
        if(diodes == null) diodes = content.blocks().select(b -> b instanceof PowerDiode);
        for(Block b : diodes) for(Building d : team.data().getBuildings(b)){
            Grid to = side(d.front()), from = side(d.back());
            if(to != null) to.diode = true;
            if(from != null) from.diode = true;
            //without batteries on both sides nothing gets through
            if(to != null && from != null && to != from && to.graph.batteries.any() && from.graph.batteries.any()) to.feeders.addUnique(from);
        }
        for(Grid g : grids) measure(g);
        for(Grid g : grids) sample(g);
    }

    private @Nullable Grid side(@Nullable Building b){
        return b == null || b.power == null || b.team != team ? null : known.get(b.power.graph);
    }

    private void measure(Grid g){
        PowerGraph p = g.graph;
        g.need = p.getLastScaledPowerOut() * 60f;
        g.made = p.getLastScaledPowerIn() * 60f;
        g.stored = p.getLastPowerStored();
        g.cap = p.getLastCapacity();
        g.own = p.getPowerBalance() * 60f;
        if(!g.diode && !Float.isNaN(g.own) && !Float.isNaN(g.made)) return;
        //the game counts what a diode moves as made or used up, and divides zero by zero when there are no batteries beside it
        float in = 0;
        for(Building b : p.producers) in += b.getPowerProduction() * b.timeScale() * 60f;
        g.own = in - g.need;
        if(Float.isNaN(g.made)) g.made = in;
    }

    /** getLastPowerProduced() already holds what came out of the batteries, so the balance is taken instead: a mean over the last second. */
    private void sample(Grid g){
        PowerGraph p = g.graph;
        float wants = p.getLastPowerNeeded(), flow = p.getPowerBalance() * 60f;
        int i = g.n++ % KEPT;
        g.net[i] = g.feeders.isEmpty() ? g.own : behind(g, new ObjectSet<>());
        g.flow[i] = Float.isNaN(flow) ? g.own : flow;
        g.sat[i] = wants <= 0.0001f ? 1f : Mathf.clamp(p.getLastPowerProduced() / wants);
        g.charge[i] = g.cap > 0 ? g.stored / g.cap : 1f;
    }

    /** Balance of a grid together with all that feed it. */
    private static float behind(Grid g, ObjectSet<Grid> seen){
        if(!seen.add(g)) return 0;
        float sum = g.own;
        for(Grid f : g.feeders) sum += behind(f, seen);
        return sum;
    }

    /** What is missing and how long the batteries last, from the newest stretch of samples in which they were losing. */
    private static void judge(Grid g){
        int n = Math.min(g.n, KEPT), low = 0;
        while(low < n && g.sat[(g.n - 1 - low) % KEPT] < FULL) low++;
        g.drain = 0;
        g.left = Float.POSITIVE_INFINITY;
        g.held = 0;
        if(low > 0){
            g.left = 0;
            g.held = low / 2f;
            //what is missing right now, whatever it was before
            g.drain = Math.max(g.need - g.made, g.need * (1f - last(g.sat, g)));
            return;
        }
        if(g.cap <= 0) return;
        float drain = g.drain = losing(g, g.net);
        if(drain <= 0) return;
        //a grid that empties its batteries only into another one stands on its own feet
        int held = run;
        float flow = g.diode ? losing(g, g.flow) : drain;
        if(flow <= 0) return;
        g.left = g.stored / flow;
        g.held = Math.min(held, run) / 2f;
    }

    /** samples in the stretch that losing() looked at */
    private static int run;

    /** Mean loss over the newest stretch in which most samples were a loss. One volley in a quiet stretch moves the mean, but not the middle one. */
    private static float losing(Grid g, float[] ring){
        int n = Math.min(g.n, KEPT / 2), minus = 0;
        float sum = 0, mean = 0;
        run = 0;
        for(int k = 1; k <= n; k++){
            float v = ring[(g.n - k) % KEPT];
            sum += v;
            if(v < 0) minus++;
            if(sum < 0 && minus >= k * 0.8f){
                run = k;
                mean = -sum / k;
            }
        }
        if(run == 0) return 0;
        float[] l = new float[run];
        for(int k = 0; k < run; k++) l[k] = -ring[(g.n - 1 - k) % KEPT];
        Arrays.sort(l);
        return Math.max(Math.min(mean, l[run / 2]), 0);
    }

    /** Half of the time that is left, at most 10 s: a turret that charges or a short volley is over by then. */
    private static float patience(Grid g){
        if(g.left > 0) return Mathf.clamp(g.left / 2f, 1f, 10f);
        return g.reactor ? 0.5f : 3f;
    }

    private static boolean soon(Grid g){
        return g.left < SOON && g.held >= patience(g);
    }

    /** What hangs on the grid. @return whether that makes a small grid important */
    private static boolean look(Grid g){
        g.reactor = g.fight = false;
        g.steady = 0;
        for(Building b : g.graph.producers){
            float p = b.getPowerProduction() * b.timeScale() * 60f;
            if(p <= 0) continue;
            boolean self = b.block.consPower != null && !b.block.consPower.buffered && b.block.consPower.usage > 0;
            if(!self) g.steady += p;
            if(self || b.block instanceof NuclearReactor) g.reactor = true;
        }
        for(Building b : g.graph.consumers) if(b instanceof Turret.TurretBuild t && (t.target != null || t.isShooting())) g.fight = true;
        return g.reactor || g.fight;
    }

    private void tell(Board board, Grid g, boolean soon){
        if(soon){
            g.calm = -1;
            if(!g.told){
                g.told = true;
                g.asked = -1e9;
            }
            return;
        }
        if(!g.told || g.left < OVER && g.held >= patience(g)) return;
        if(g.calm < 0) g.calm = state.tick;
        if(state.tick - g.calm < 60 * 5) return;
        forget(g);
        board.drop(g.key);
    }

    private void say(Board board, Grid g){
        float urgency = g.reactor || g.fight ? 75 : 50;
        String what = "power: " + state(g) + (g.reactor ? ", a reactor goes out with it" : g.fight ? ", turrets are fighting on it" : "");
        if(!g.could.isEmpty()) what += "; " + g.could;
        Board.Need n = board.get(g.key);
        if(n == null) Auto.log(name, what.substring(7), g.asked > 0 || !act() ? "told" : "told, looking for machines that can wait");
        board.post(name, g.key, Board.Kind.TELL, g.anchor.tile.x, g.anchor.tile.y, urgency, every * 4, what);
    }

    // ---- what to take off ----

    /** Takes the grid apart, over some rounds, and picks what can wait. */
    private void plan(Grid g){
        smooth(g);
        float goal = goal(g);
        boolean now = act() && g.left <= lead(g) && !(giving && cuts.contains(c -> !c.stuck));
        if(cutter.of != g || cutter.graph != g.graph || cutter.done && state.tick - cutter.at >= AGO) cutter.start(g);
        else if(cutter.done && now && (goal > cutter.goal * 1.1f || goal < cutter.goal * 0.85f)) cutter.again(cutter.rough);
        if(!cutter.done && !cutter.step(System.nanoTime() + (now && g.left < 5f ? HURRY : SLICE), goal)) return;
        Seq<Cut> l = cutter.result;
        if(now && !cutter.rough && l.sum(c -> c.todo.size) > WINDOW + g.left * 60f / SPAN * WINDOW){
            //the last of these links would go long after the batteries are empty
            cutter.again(true);
            if(!cutter.step(System.nanoTime() + SLICE, goal)) return;
            l = cutter.result;
        }
        float sum = l.sumf(c -> c.load);
        if(g.asked < cutter.at){
            g.asked = state.tick;
            g.could = l.isEmpty() ? cuts.any() ? "nothing more can be taken off" : "nothing here can wait" : words(l) + " could rest (" + amount(sum) + "/s)" + (sum < g.drain ? ", not enough" : "");
            if(!cutter.joined.isEmpty()) g.could = (l.isEmpty() ? "" : g.could + "; ") + cutter.joined;
        }
        if(!now || cutter.guards == 0) return;
        //with next to nothing left that makes power and no stock either nobody is helped by it
        float rest = g.need - sum, made = g.left <= 0 && g.reactor ? g.steady : g.made;
        if(l.isEmpty() || made < rest * 0.3f && g.stored < (rest - made) * ACT){
            g.asked = state.tick;
            if(!g.none) Auto.log(name, state(g) + " at " + g.anchor.tile.x + "," + g.anchor.tile.y, l.isEmpty() ? "nothing left that can wait" : "far too little is made to help anybody by taking machines off");
            g.none = true;
            return;
        }
        g.queue.addAll(l);
        Auto.log(name, state(g) + " at " + g.anchor.tile.x + "," + g.anchor.tile.y, "takes off " + words(l) + " (" + amount(sum) + "/s, " + links(l) + ")");
        cutter.drop();
    }

    /** Seconds before the end at which it has to start: many links take a while, and only a reactor or a fight can't take a short dip. */
    private float lead(Grid g){
        int links = cutter.of == g && cutter.done ? cutter.result.sum(c -> c.todo.size) : 0;
        return (g.reactor || g.fight ? ACT : LATE) + Math.max(links - 1, 0) / WINDOW * (SPAN / 60f);
    }

    /** How much has to go, per second. */
    private static float goal(Grid g){
        //its reactors go out while we count: only what doesn't need them can start them again
        float miss = g.left <= 0 && g.reactor ? Math.max(g.drain, g.need - g.steady) : g.drain;
        return miss + g.need * SPARE;
    }

    static String words(Seq<Cut> l){
        ObjectIntMap<String> n = new ObjectIntMap<>();
        for(Cut c : l) for(int i = 0; i < c.machines.size; i++){
            Building b = world.build(c.machines.get(i));
            if(b != null) n.increment(b.block.name);
        }
        Seq<String> k = n.keys().toSeq();
        k.sort(s -> -n.get(s));
        int more = 0;
        for(int i = 4; i < k.size; i++) more += n.get(k.get(i));
        k.truncate(4);
        return k.toString(", ", s -> n.get(s) + " " + s) + (more > 0 ? ", " + more + " more" : "");
    }

    /** Units per second a consumer takes from its grid right now. */
    static float draw(Building b){
        return b.shouldConsumePower ? b.block.consPower.requestedPower(b) * b.timeScale() * 60f : 0f;
    }

    /** Factories stop and go: a mean over some seconds says more than one look. */
    private static void smooth(Grid g){
        Seq<Building> l = g.graph.consumers;
        if(g.drawnOf != g.graph || g.draw.length < l.size){
            if(g.draw.length < l.size) g.draw = new float[l.size + 64];
            g.drawnOf = g.graph;
            g.drawn = 0;
        }
        float a = Math.max(0.15f, 1f / ++g.drawn);
        for(int i = 0; i < l.size; i++) g.draw[i] += (draw(l.get(i)) - g.draw[i]) * a;
    }

    // ---- links ----

    /** Settings that may be sent now. */
    private int free(int round){
        while(sent.size > 0 && (state.tick - sent.first() >= SPAN || sent.first() > state.tick)) sent.removeIndex(0);
        return Math.min(round, WINDOW - sent.size);
    }

    private void toggle(Link l){
        l.sent = state.tick;
        sent.add((long)state.tick);
        l.end(true).configure(l.other);
    }

    private void cut(Grid g){
        int free = free(BURST);
        long until = System.nanoTime() + WALK;
        while(g.queue.any()){
            Cut c = g.queue.first();
            if(!cuts.contains(c, true)){
                //somebody was faster, or something was hit
                if(c.todo.contains(l -> !l.on())){
                    g.queue.remove(0);
                    continue;
                }
                if(free <= 0 || System.nanoTime() > until) return;
                c.home = g.anchor;
                cuts.add(c);
            }
            c.todo.removeAll(l -> !l.on());
            while(c.todo.any() && free > 0 && (free == BURST || System.nanoTime() < until)){
                Link l = c.todo.remove(0);
                c.links.add(l);
                toggle(l);
                free--;
            }
            if(c.todo.any()) return;
            g.queue.remove(0);
            for(int i = 0; i < c.machines.size; i++) before.get(c.machines.get(i), LongSeq::new).add((long)state.tick);
            g.moved = state.tick;
            g.n = 0;
        }
        g.none = false;
    }

    /** Half of the links are off and the rest is no longer wanted. */
    private void drop(Grid g){
        g.queue.clear();
        for(Cut c : cuts) if(c.todo.any()){
            c.todo.clear();
            c.back("no longer wanted off");
        }
    }

    /** Looks after what was cut: who else changed something there. */
    private void follow(Board board){
        for(int i = cuts.size - 1; i >= 0; i--){
            Cut c = cuts.get(i);
            if(c.back >= 0 || c.todo.any()) continue;
            boolean mine = true, refused = false, joined = false;
            for(Link l : c.links){
                if(!l.on()) continue;
                if(state.tick - l.sent < 60 * 3) refused = true;
                else mine = false;
            }
            if(refused){
                //the server didn't take it, most likely too many at once
                c.links.removeAll(Link::on);
                if(c.links.isEmpty()) cuts.remove(i);
                else c.back("the server refused a part of it");
                continue;
            }
            if(mine) for(Link l : c.links){
                Building a = l.end(true), b = l.end(false);
                if(a != null && b != null && a.power.graph == b.power.graph) joined = true;
            }
            if(mine && !joined) continue;
            hands.addAll(c.machines);
            Auto.log(name, c.what + " at " + c.x + "," + c.y + " got power again from somebody", "leaves it alone");
            c.links.removeAll(Link::on);
            //the other links have no purpose any more
            if(c.links.isEmpty()) cuts.remove(i);
            else c.back("somebody gave it power again");
        }
        settle(board);
    }

    /** Sends what is still to be put back, the last cut first, and forgets what is done. */
    private void settle(@Nullable Board board){
        int free = free(BURST);
        for(int i = cuts.size - 1; i >= 0; i--){
            Cut c = cuts.get(i);
            if(c.back < 0) continue;
            boolean open = false, full = false;
            for(int k = c.links.size - 1; k >= 0; k--){
                Link l = c.links.get(k);
                if(l.on()) continue;
                Building a = l.end(true), b = l.end(false);
                open = true;
                //destroyed: wait for the rebuilding
                if(a == null || b == null || state.tick - l.sent < 60 * 3 && (l.sent >= c.back || l.tries > 0)) continue;
                if(a.power.links.size >= ((PowerNode)a.block).maxNodes || !((PowerNode)a.block).linkValid(a, b)){
                    full = true;
                    continue;
                }
                if(free <= 0) continue;
                free--;
                toggle(l);
                open = !l.on();
            }
            for(Link l : c.links) if(!l.on()) open = true;
            if(!open){
                cuts.remove(i);
                fresh.addAll(c.links);
                if(board != null) board.drop(name + ":link:" + c.links.first().node);
                Auto.log(name, c.why, c.what + " at " + c.x + "," + c.y + " back on the grid");
                continue;
            }
            if(full && !c.stuck){
                c.stuck = true;
                Auto.log(name, "the node at " + Point2.x(c.links.first().node) + "," + Point2.y(c.links.first().node) + " has no line to spare any more", c.what + " stays off until one is free");
            }
            if(full && board != null) board.post(name, name + ":link:" + c.links.first().node, Board.Kind.TELL, c.x, c.y, 40, every * 4, c.what + " is off the grid and its power node is full: free one line");
            if(state.tick - c.back > 60 * 60 * 10) cuts.remove(i);
        }
    }

    /** A link that is gone again within three seconds was refused: once more, when the server is in a better mood. */
    private void confirm(){
        for(int i = fresh.size - 1; i >= 0; i--){
            Link l = fresh.get(i);
            boolean lost = !l.on() && l.end(true) != null && l.end(false) != null;
            if(!lost && state.tick - l.sent < 60 * 3) continue;
            fresh.remove(i);
            if(!lost || state.tick - l.sent > 60 * 4 || ++l.tries > 4) continue;
            Cut c = new Cut();
            c.links.add(l);
            c.x = Point2.x(l.other);
            c.y = Point2.y(l.other);
            c.what = l.end(false).block.name;
            c.back("the server refused it before");
            cuts.add(c);
        }
    }

    /** Everything back, as fast as the server allows. */
    private void give(){
        if(!state.isGame() || player == null){
            giving = false;
            return;
        }
        if(state.isPaused()) return;
        confirm();
        for(Cut c : cuts) c.back("switched off");
        if(free(BURST) > 0) settle(null);
        if(cuts.isEmpty() && fresh.isEmpty()) giving = false;
    }

    /** One group at a time, the last one first, when there is power for it. */
    private void restore(){
        if(cuts.isEmpty() || cuts.contains(c -> c.back >= 0 && !c.stuck)) return;
        for(Grid g : grids){
            float room = g.queue.any() ? 0 : room(g);
            Cut best = null;
            for(int i = cuts.size - 1; i >= 0; i--){
                Cut c = cuts.get(i);
                if(c.back >= 0 || c.todo.any() || !c.home.isValid() || c.home.power.graph != g.anchor.power.graph) continue;
                //nothing makes power any more and the batteries are empty: what it was taken off for is gone
                if(g.feeders.isEmpty() && g.anchor.power.graph.producers.isEmpty() && g.stored < g.cap * 0.01f || load(c) <= room){
                    best = c;
                    break;
                }
            }
            if(best == null) continue;
            best.back(best.home.power.graph.producers.isEmpty() ? "its grid is dead anyway" : "power for " + amount(load(best)) + "/s more");
            g.moved = state.tick;
            //what it uses is no longer spare, also not in the seconds before
            float load = load(best);
            for(int k = 0; k < KEPT; k++) g.net[k] -= load;
        }
        for(Cut c : cuts) if(c.back < 0 && c.todo.isEmpty() && (!c.home.isValid() || !grids.contains(g -> g.anchor.power.graph == c.home.power.graph))) c.back("its grid is gone");
        settle(null);
    }

    /** What it took before, or what it asks for now that its stores are full. */
    private static float load(Cut c){
        float now = 0;
        PowerGraph last = null;
        for(int i = 0; i < c.machines.size; i++){
            Building b = world.build(c.machines.get(i));
            if(b == null || b.power == null || b.power.graph == last || b.power.graph.producers.any()) continue;
            last = b.power.graph;
            now += last.getLastScaledPowerOut() * 60f;
        }
        return Math.max(c.load, now);
    }

    /** The most that can be put back, going by the balance of the last seconds; 0 while it isn't sure. */
    private static float room(Grid g){
        int n = (int)(LAST * 2);
        if(g.n < n || state.tick - g.moved < SETTLE * 60) return 0;
        float sum = 0;
        float[] l = new float[n];
        for(int k = 1; k <= n; k++){
            int i = (g.n - k) % KEPT;
            if(g.sat[i] < FULL || g.cap > 0 && g.charge[i] < CHARGED) return 0;
            sum += l[k - 1] = g.net[i];
        }
        Arrays.sort(l);
        return Math.max(Math.min(sum / n / MORE, l[n / 5]), 0);
    }

    // ---- what can wait ----

    /** 0 goes first, -1 stays on whatever happens. Everything this doesn't know stays on. */
    private static int rank(Building b, @Nullable CoreBlock.CoreBuild core){
        Block k = b.block;
        if(k.outputsPower || k.consPower == null || k.consPower.buffered) return -1;
        if(k instanceof OverdriveProjector) return 0;
        if(k instanceof UnitBlock || k instanceof UnitAssembler) return 4;
        if(k instanceof PayloadDeconstructor || k instanceof BlockProducer || k instanceof LaunchPad) return 2;
        if(b instanceof HeatBlock) return -1;
        if(!(k instanceof GenericCrafter || k instanceof Separator || k instanceof Drill || k instanceof BeamDrill || k instanceof WallCrafter || k instanceof Fracker)) return -1;
        Seq<Item> l = items(b);
        if(l.isEmpty() || core == null || liquids(b) != null) return 2;
        return l.contains(i -> core.items.get(i) < core.storageCapacity * 0.95f) ? 2 : 1;
    }

    private static float[] worth;

    /** What went into an item, in raw materials: read from the recipes the game knows. */
    private static float[] worth(){
        if(worth != null && worth.length == content.items().size) return worth;
        worth = new float[content.items().size];
        Arrays.fill(worth, Float.POSITIVE_INFINITY);
        Seq<GenericCrafter> l = content.blocks().select(b -> b instanceof GenericCrafter c && c.outputItems != null && c.outputItems.length == 1).as();
        for(Item i : content.items()) if(!l.contains(c -> c.outputItems[0].item == i)) worth[i.id] = 1f;
        //recipes build on each other, a few times over is enough for the longest chain
        for(int k = 0; k < 8; k++) for(GenericCrafter c : l){
            float in = 0;
            for(var u : c.nonOptionalConsumers) if(u instanceof ConsumeItems x) for(ItemStack q : x.items) in += q.amount * worth[q.item.id];
            Item o = c.outputItems[0].item;
            if(in > 0) worth[o.id] = Math.min(worth[o.id], in / c.outputItems[0].amount);
        }
        for(int i = 0; i < worth.length; i++) if(Float.isInfinite(worth[i])) worth[i] = 1f;
        return worth;
    }

    /** Raw materials worked per unit of power, less when the core has plenty of the product. Negative when that can't be told. */
    private static float yields(Building b, @Nullable CoreBlock.CoreBuild core){
        float use = b.block.consPower.usage, sum = 0;
        if(use <= 0) return -1f;
        if(b.block instanceof GenericCrafter c && c.outputItems != null) for(ItemStack s : c.outputItems) sum += s.amount / c.craftTime * yields(s.item, core);
        else if(b instanceof Drill.DrillBuild d && d.dominantItem != null) sum = d.dominantItems / ((Drill)d.block).getDrillTime(d.dominantItem) * yields(d.dominantItem, core);
        else return -1f;
        return sum / use;
    }

    private static float yields(Item i, @Nullable CoreBlock.CoreBuild core){
        return worth()[i.id] * (core == null ? 1f : Math.max(1f - (float)core.items.get(i) / core.storageCapacity, 0.05f));
    }

    private static final Seq<Item> tmp = new Seq<>();

    /** What a machine makes. */
    private static Seq<Item> items(Building b){
        tmp.clear();
        if(b.block instanceof GenericCrafter c){
            if(c.outputItems != null) for(ItemStack s : c.outputItems) tmp.add(s.item);
        }else if(b.block instanceof Separator c){
            for(ItemStack s : c.results) tmp.add(s.item);
        }else if(b instanceof Drill.DrillBuild d){
            if(d.dominantItem != null) tmp.add(d.dominantItem);
        }else if(b instanceof BeamDrill.BeamDrillBuild d){
            if(d.lastItem != null) tmp.add(d.lastItem);
        }else if(b.block instanceof WallCrafter c) tmp.add(c.output);
        return tmp;
    }

    private static @Nullable Liquid[] liquids(Building b){
        if(b.block instanceof GenericCrafter c && c.outputLiquids != null){
            Liquid[] l = new Liquid[c.outputLiquids.length];
            for(int i = 0; i < l.length; i++) l[i] = c.outputLiquids[i].liquid;
            return l;
        }
        return b.block instanceof SolidPump p ? new Liquid[]{p.result} : null;
    }

    /** Takes one grid apart into lumps and links and finds every set of links with only machines that can wait behind it. */
    private class Cutter{
        Grid of;
        PowerGraph graph;
        boolean done;
        double at;
        /** consumers that must not lose power, whatever they are */
        int guards;
        /** what was picked, and to free how much */
        Seq<Cut> result = new Seq<>();
        float goal;
        /** things that could wait, but touch something that can't, or hang on beams: only their owner can stop them */
        String joined = "";
        /** the game counts something to this grid that no link leads to, as on some maps with links that only one end knows: any change would split it */
        boolean odd;
        /** no time to be choosy: the biggest first, whatever they make */
        boolean rough;
        private int phase, cur, beat;

        /** buildings of the grid; a tile leads to them by at[] (one more than the index) */
        private int n;
        private Building[] bs = {};
        private int[] spot = {}, up = {}, lump = {}, next = {}, tiles = {};
        private float[] uses = {};
        private byte[] ranks = {};
        /** links: the node, the other end, and the lumps of both */
        private int e;
        private int[] ea = {}, eb = {}, la = {}, lb = {};
        /** lumps */
        private int m;
        private boolean[] keep = {}, good = {}, dead = {};
        private float[] load = {}, sub = {}, grp = {};
        private int[] first = {}, rank = {}, subRank = {}, grpRank = {}, head = {}, adj = {}, it = {}, disc = {}, low = {}, last = {}, par = {}, child = {}, sib = {}, stack = {}, ties = {};
        private boolean[] subKeep = {}, seen = {};
        private int top, clock;
        private long[] order = {};
        private int goods;
        private final IntSeq picks = new IntSeq();
        private float open;
        private int pass, grade;

        /** following products to generators */
        /** how many overdrive projectors reach a machine */
        private final IntIntMap cover = new IntIntMap();
        private final Seq<Building> drives = new Seq<>();
        private final IntSeq makers = new IntSeq();
        private final IntSet fuels = new IntSet();
        private IntSet wanted = new IntSet(), more = new IntSet();
        private boolean[] items = {}, liquids = {}, moreItems = {}, moreLiquids = {};
        private int[] itemToken = {}, liquidToken = {};
        private int token, level;
        private final IntIntMap memo = new IntIntMap(), back = new IntIntMap();
        private final Seq<Building> front = new Seq<>();

        void drop(){
            for(int i = 0; i < n; i++) if(spot[i] < tiles.length) tiles[spot[i]] = 0;
            Arrays.fill(bs, 0, n, null);
            n = 0;
            of = null;
            graph = null;
            done = false;
            result = new Seq<>();
            joined = "";
        }

        void start(Grid g){
            drop();
            of = g;
            graph = g.graph;
            phase = cur = e = m = goods = guards = 0;
            rough = false;
            int size = world.width() * world.height(), all = graph.all.size;
            if(tiles.length != size) tiles = new int[size];
            if(bs.length < all){
                int c = all + all / 4 + 16;
                bs = new Building[c];
                spot = new int[c];
                up = new int[c];
                lump = new int[c];
                next = new int[c];
                uses = new float[c];
                ranks = new byte[c];
            }
        }

        /** Picks once more for another amount, or with fewer links and less of a choice. */
        void again(boolean rough){
            this.rough = rough;
            phase = 8;
            cur = 0;
            done = false;
        }

        private boolean late(long until){
            return (++beat & 31) == 0 && System.nanoTime() > until;
        }

        /** Goes on until the time is up. @return whether it is finished */
        boolean step(long until, float goal){
            while(phase < 9){
                boolean over = switch(phase){
                    case 0 -> index(until);
                    case 1 -> join(until);
                    case 2 -> gather(until);
                    case 3 -> cover(until);
                    case 4 -> weigh(until);
                    case 5 -> fuel(until);
                    case 6 -> wire();
                    case 7 -> walk(until);
                    default -> pick(until, goal);
                };
                if(!over) return false;
                phase++;
                cur = 0;
            }
            done = true;
            at = state.tick;
            return true;
        }

        private boolean index(long until){
            for(; cur < graph.all.size && n < bs.length; cur++){
                if(late(until)) return false;
                Building b = graph.all.get(cur);
                if(!b.isValid() || b.team != team) continue;
                bs[n] = b;
                spot[n] = b.tile.array();
                tiles[spot[n]] = n + 1;
                up[n] = n;
                n++;
            }
            return true;
        }

        private int id(@Nullable Building b){
            return b == null || b.tile == null || b.team != team ? -1 : tiles[b.tile.array()] - 1;
        }

        private int root(int i){
            while(up[i] != i) i = up[i] = up[up[i]];
            return i;
        }

        /** Same as Building.getPowerConnections: these two stay joined as long as both stand. */
        private static boolean touch(Building a, Building b){
            Block p = a.block, q = b.block;
            return !(p.consumesPower && q.consumesPower && !p.outputsPower && !q.outputsPower && !p.conductivePower && !q.conductivePower) && a.conductsTo(b) && b.conductsTo(a);
        }

        private boolean join(long until){
            for(; cur < n; cur++){
                if(late(until)) return false;
                Building b = bs[cur];
                boolean node = b.block instanceof PowerNode;
                for(int k = 0; k < b.proximity.size; k++){
                    Building o = b.proximity.get(k);
                    if(o.power == null) continue;
                    int j = id(o);
                    if(j > cur && touch(b, o)) up[root(j)] = root(cur);
                }
                IntSeq l = b.power.links;
                for(int k = 0; k < l.size; k++){
                    Building o = world.build(l.get(k));
                    int j = id(o);
                    if(j < 0 || j == cur || o.power == null) continue;
                    boolean other = o.block instanceof PowerNode;
                    if(node){
                        //two nodes both know their link
                        if(other && j < cur && o.power.links.contains(b.pos())) continue;
                        if(e == ea.length){
                            ea = Arrays.copyOf(ea, e * 2 + 64);
                            eb = Arrays.copyOf(eb, e * 2 + 64);
                        }
                        ea[e] = cur;
                        eb[e++] = j;
                    }else if(!other) up[root(j)] = root(cur); //beams can't be switched
                }
            }
            return true;
        }

        /** Numbers the lumps. */
        private boolean gather(long until){
            if(cur == 0) m = 0;
            for(; cur < n; cur++) if(root(cur) == cur) lump[cur] = m++;
            for(int i = 0; i < n; i++) lump[i] = lump[root(i)];
            if(keep.length < m){
                int c = m + m / 4 + 16;
                keep = new boolean[c];
                good = new boolean[c];
                dead = new boolean[c];
                subKeep = new boolean[c];
                seen = new boolean[c];
                load = new float[c];
                sub = new float[c];
                grp = new float[c];
                first = new int[c];
                rank = new int[c];
                subRank = new int[c];
                grpRank = new int[c];
                head = new int[c + 1];
                it = new int[c];
                disc = new int[c];
                low = new int[c];
                last = new int[c];
                par = new int[c];
                child = new int[c];
                sib = new int[c];
                stack = new int[c];
                ties = new int[c];
                order = new long[c];
            }
            Arrays.fill(keep, 0, m, false);
            Arrays.fill(good, 0, m, false);
            Arrays.fill(load, 0, m, 0f);
            Arrays.fill(rank, 0, m, -1);
            Arrays.fill(first, 0, m, -1);
            Arrays.fill(disc, 0, m, 0);
            Arrays.fill(child, 0, m, -1);
            for(int i = 0; i < n; i++) if(bs[i].block.outputsPower) keep[lump[i]] = true;
            //what hangs on a diode feeds another grid, or is fed by one
            for(Block b : diodes) for(Building d : team.data().getBuildings(b)){
                int f = id(d.front()), k = id(d.back());
                if(f >= 0) keep[lump[f]] = true;
                if(k >= 0) keep[lump[k]] = true;
            }
            makers.clear();
            fuels.clear();
            cover.clear();
            drives.clear();
            for(Block b : content.blocks()) if(b instanceof OverdriveProjector) drives.addAll(team.data().getBuildings(b));
            return true;
        }

        private boolean cover(long until){
            while(cur < drives.size){
                Building q = drives.get(cur++);
                indexer.eachBlock(team, q.x, q.y, ((OverdriveProjector)q.block).range, b -> b.block.canOverdrive && b.power != null, b -> cover.increment(b.pos(), 0, 1));
                if(System.nanoTime() > until && cur < drives.size) return false;
            }
            return true;
        }

        private boolean weigh(long until){
            var core = team.core();
            Seq<Building> l = graph.consumers;
            for(; cur < l.size; cur++){
                if(late(until)) return false;
                Building b = l.get(cur);
                int i = id(b);
                if(i < 0) continue;
                float use = of.drawnOf == graph && cur < of.draw.length ? of.draw[cur] : draw(b);
                int r = rank(b, core), u = lump[i];
                if(r == 0){
                    use += boost((OverdriveProjector.OverdriveBuild)b);
                    if(use <= 0) r = -1;
                }
                ranks[i] = (byte)r;
                uses[i] = use;
                if(r < 0){
                    keep[u] = true;
                    guards++;
                    continue;
                }
                if(hands.contains(b.pos()) || often(b.pos())) keep[u] = true;
                load[u] += use;
                rank[u] = Math.max(rank[u], r);
                next[i] = first[u];
                first[u] = i;
                if(r == 1 || r == 2) makers.add(i);
                if(r == 0 && System.nanoTime() > until){
                    cur++;
                    return false;
                }
            }
            sift(core);
            return true;
        }

        /** Of those that make something, the half of the power that yields least goes first. */
        private void sift(@Nullable CoreBlock.CoreBuild core){
            int k = 0;
            float all = 0, half = 0;
            long[] l = new long[makers.size];
            for(int j = 0; j < makers.size; j++){
                int i = makers.get(j);
                if(ranks[i] != 2 || uses[i] <= 0) continue;
                float y = yields(bs[i], core);
                if(y < 0) continue;
                l[k++] = (long)Float.floatToIntBits(y) << 32 | i;
                all += uses[i];
            }
            Arrays.sort(l, 0, k);
            for(int j = 0; j < k; j++){
                int i = (int)l[j];
                if((half += uses[i]) <= all / 2f) continue;
                ranks[i] = 3;
                rank[lump[i]] = Math.max(rank[lump[i]], 3);
            }
        }

        private boolean often(int pos){
            LongSeq l = before.get(pos);
            if(l == null) return false;
            int k = 0;
            for(int i = 0; i < l.size; i++) if(state.tick - l.get(i) < AGAIN) k++;
            return k >= 2;
        }

        /** What else is saved when machines go back to their normal speed. Negative when it drives a generator: that would make less at once. */
        private float boost(OverdriveProjector.OverdriveBuild o){
            OverdriveProjector k = (OverdriveProjector)o.block;
            float[] sum = {0};
            indexer.eachBlock(team, o.x, o.y, k.range, b -> b.block.canOverdrive && b.power != null, b -> {
                if(b.block.consPower != null && b.block.consPower.buffered) return;
                if(b.block.outputsPower) sum[0] = Float.NEGATIVE_INFINITY;
                //a second one over the same machine goes on driving it
                else if(b.power.graph == graph && b.block.consPower != null && cover.get(b.pos(), 0) < 2) sum[0] += draw(b) * (1f - 1f / b.timeScale());
            });
            return sum[0];
        }

        // ---- fuel and cooling ----

        /** A machine whose product gets to a generator stays on, and so does what feeds that machine directly. */
        private boolean fuel(long until){
            if(cur == 0 && level == 0){
                wanted.clear();
                more.clear();
                items = new boolean[content.items().size];
                liquids = new boolean[content.liquids().size];
                moreItems = new boolean[items.length];
                moreLiquids = new boolean[liquids.length];
                for(Building b : indexer.getFlagged(team, BlockFlag.generator)) want(b, wanted, items, liquids);
                fresh();
            }
            while(level < 3){
                for(; cur < makers.size; cur++){
                    int i = makers.get(cur);
                    Building b = bs[i];
                    if(b == null || more.contains(b.pos()) || wanted.contains(b.pos())) continue;
                    if(late(until)) return false;
                    if(!feeds(b)) continue;
                    keep[lump[i]] = true;
                    fuels.add(b.pos());
                    want(b, more, moreItems, moreLiquids);
                    if(System.nanoTime() > until){
                        cur++;
                        return false;
                    }
                }
                if(more.isEmpty()) break;
                IntSet w = wanted;
                wanted = more;
                more = w;
                more.clear();
                items = moreItems;
                liquids = moreLiquids;
                moreItems = new boolean[items.length];
                moreLiquids = new boolean[liquids.length];
                fresh();
                cur = 0;
                level++;
            }
            level = 0;
            return true;
        }

        private void fresh(){
            itemToken = new int[items.length];
            liquidToken = new int[liquids.length];
            memo.clear();
            token = 0;
        }

        private static void want(Building b, IntSet to, boolean[] items, boolean[] liquids){
            Block k = b.block;
            to.add(b.pos());
            for(int i = 0; i < Math.min(items.length, k.itemFilter.length); i++) items[i] |= k.itemFilter[i];
            for(int i = 0; i < Math.min(liquids.length, k.liquidFilter.length); i++) liquids[i] |= k.liquidFilter[i];
        }

        private boolean feeds(Building b){
            for(Item i : items(b)) if(items[i.id]){
                if(itemToken[i.id] == 0) itemToken[i.id] = ++token;
                if(reaches(b, i, null, itemToken[i.id])) return true;
            }
            Liquid[] l = Shed.liquids(b);
            if(l != null) for(Liquid q : l) if(liquids[q.id]){
                if(liquidToken[q.id] == 0) liquidToken[q.id] = ++token;
                if(reaches(b, null, q, liquidToken[q.id])) return true;
            }
            return false;
        }

        private boolean found;
        private int here;

        /** Follows belts and pipes downstream. What was found out on the way is kept for the next machine on the same belt. */
        private boolean reaches(Building from, @Nullable Item item, @Nullable Liquid liquid, int token){
            back.clear();
            front.clear();
            found = false;
            back.put(from.pos(), from.pos());
            front.add(from);
            for(int i = 0; i < front.size && !found; i++){
                if(i > FAR) return true;
                here = front.get(i).pos();
                spread(front.get(i), item, liquid, token);
            }
            if(found) for(int p = here; ; p = back.get(p, p)){
                memo.put(p, token * 2 + 1);
                if(back.get(p, p) == p) break;
            }else for(Building b : front) memo.put(b.pos(), token * 2);
            return found;
        }

        private void visit(@Nullable Building o, @Nullable Item item, @Nullable Liquid liquid, int token){
            if(o == null || o.team != team || found || back.containsKey(o.pos())) return;
            int was = memo.get(o.pos(), 0);
            if(was == token * 2) return;
            if(was == token * 2 + 1 || wanted.contains(o.pos()) && (item != null ? o.block.itemFilter[item.id] : o.block.liquidFilter[liquid.id])){
                found = true;
                return;
            }
            Block k = o.block;
            if(k.group != (item != null ? BlockGroup.transportation : BlockGroup.liquids) || k instanceof Pump || k instanceof ItemVoid || k instanceof LiquidVoid) return;
            //a core that is well stocked bridges the time; of what goes into a store only an unloader brings something out again
            if(k instanceof StorageBlock && (level > 0 || o.items.get(item) > ((StorageBlock)k).itemCapacity / 4)) return;
            back.put(o.pos(), here);
            front.add(o);
        }

        private void spread(Building b, @Nullable Item item, @Nullable Liquid liquid, int token){
            Block k = b.block;
            if(b instanceof ItemBridge.ItemBridgeBuild r && ((ItemBridge)k).linkValid(b.tile, world.tile(r.link))){
                visit(world.build(r.link), item, liquid, token);
                return;
            }
            if(b instanceof MassDriver.MassDriverBuild d && world.build(d.link) instanceof MassDriver.MassDriverBuild o){
                visit(o, item, liquid, token);
                return;
            }
            if(b instanceof DirectionBridge.DirectionBridgeBuild d) visit(d.findLink(), item, liquid, token);
            else if(k.rotate && (k.group == BlockGroup.transportation || k.group == BlockGroup.liquids)){
                visit(b.front(), item, liquid, token);
                return;
            }
            boolean store = k instanceof StorageBlock;
            for(int i = 0; i < b.proximity.size; i++){
                Building o = b.proximity.get(i);
                if(store && !(o.block instanceof StorageBlock) && !(o instanceof Unloader.UnloaderBuild u && (u.sortItem == null || u.sortItem == item))) continue;
                if(o.block.rotate && o.front() == b && (o.block.group == BlockGroup.transportation || o.block.group == BlockGroup.liquids)) continue;
                visit(o, item, liquid, token);
            }
        }

        // ---- where to cut ----

        /** Lists the links at each lump. */
        private boolean wire(){
            if(la.length < e){
                la = new int[ea.length];
                lb = new int[ea.length];
            }
            Arrays.fill(head, 0, m + 1, 0);
            int k = 0;
            for(int i = 0; i < e; i++){
                int a = lump[ea[i]], b = lump[eb[i]];
                if(a == b) continue;
                ea[k] = ea[i];
                eb[k] = eb[i];
                la[k] = a;
                lb[k++] = b;
                head[a]++;
                head[b]++;
            }
            e = k;
            if(adj.length < e * 2) adj = new int[e * 2 + 64];
            int sum = 0;
            for(int i = 0; i <= m; i++){
                int h = i < m ? head[i] : 0;
                head[i] = sum;
                sum += h;
            }
            for(int i = 0; i < m; i++) it[i] = head[i];
            for(int i = 0; i < e; i++){
                adj[it[la[i]]++] = i;
                adj[it[lb[i]]++] = i;
            }
            for(int i = 0; i < m; i++) it[i] = head[i];
            top = clock = 0;
            int r = id(of.anchor);
            if(r >= 0) enter(lump[r], -1);
            return true;
        }

        private void enter(int v, int from){
            par[v] = from;
            disc[v] = low[v] = ++clock;
            stack[top++] = v;
        }

        /** Depth first from the generators: a lump that nothing behind it can reach around takes everything behind it along. */
        private boolean walk(long until){
            while(top > 0){
                if(late(until)) return false;
                int v = stack[top - 1];
                if(it[v] < head[v + 1]){
                    int i = adj[it[v]++], w = la[i] == v ? lb[i] : la[i];
                    if(disc[w] == 0){
                        sib[w] = child[v];
                        child[v] = w;
                        enter(w, v);
                    }else low[v] = Math.min(low[v], disc[w]);
                    continue;
                }
                top--;
                leave(v);
            }
            goods = 0;
            odd = false;
            for(int v = 0; v < m; v++) if(disc[v] == 0 && (keep[v] || load[v] > 0)) odd = true;
            if(odd) return true;
            for(int v = 0; v < m; v++) if(good[v]) order[goods++] = (long)Float.floatToIntBits(Math.max(grp[v] - ties[v] * 0.01f, 0f)) << 32 | v;
            Arrays.sort(order, 0, goods);
            return true;
        }

        private void leave(int v){
            last[v] = clock;
            sub[v] = grp[v] = load[v];
            subRank[v] = grpRank[v] = rank[v];
            subKeep[v] = keep[v];
            boolean clean = !keep[v];
            for(int c = child[v]; c >= 0; c = sib[c]){
                sub[v] += sub[c];
                subRank[v] = Math.max(subRank[v], subRank[c]);
                subKeep[v] |= subKeep[c];
                if(low[c] < disc[v]) continue;
                grp[v] += sub[c];
                grpRank[v] = Math.max(grpRank[v], subRank[c]);
                clean &= !subKeep[c];
            }
            if(par[v] < 0) return;
            low[par[v]] = Math.min(low[par[v]], low[v]);
            good[v] = clean && grp[v] > 0 && (ties[v] = outside(v)) <= BURST;
        }

        /** Whether w goes off together with v. */
        private boolean with(int w, int v){
            if(w == v) return true;
            if(disc[w] < disc[v] || disc[w] > last[v]) return false;
            for(int c = child[v]; c >= 0; c = sib[c]) if(disc[w] >= disc[c] && disc[w] <= last[c]) return low[c] >= disc[v];
            return false;
        }

        /** Links that lead from v and what goes with it to the rest of the grid. */
        private int outside(int v){
            int k = 0;
            for(int j = head[v]; j < head[v + 1]; j++){
                int i = adj[j], w = la[i] == v ? lb[i] : la[i];
                if(!with(w, v)) k++;
            }
            return k;
        }

        /** Picks sets that free this much per second: those that can wait best first, then as few as possible with as little too much as possible. */
        private boolean pick(long until, float want){
            if(cur == 0){
                cur = 1;
                goal = open = want;
                pass = grade = 0;
                picks.clear();
                Arrays.fill(dead, 0, m, false);
            }
            while(open > 0 && pass < 2){
                if(System.nanoTime() > until) return false;
                int big = -1, fit = -1;
                for(int i = goods - 1; i >= 0; i--){
                    int v = (int)order[i];
                    //the second time also things that hardly matter
                    if(pass == 0 && grp[v] < goal * 0.02f) break;
                    if(dead[v] || (rough && grpRank[v] > 1 && grpRank[v] < 4 ? 1 : grpRank[v]) > grade) continue;
                    if(grp[v] < open){
                        big = v;
                        break;
                    }
                    //the smallest that is enough; of two that are alike the one with fewer links, which comes first
                    if(fit < 0 || grp[v] < grp[fit] - 1f) fit = v;
                }
                int v = fit >= 0 && (big < 0 || grp[fit] <= open * 1.25f) ? fit : big;
                if(v < 0){
                    if(++grade > 4){
                        pass++;
                        grade = 4;
                    }
                    continue;
                }
                if(ties[v] > 1 && through(v) && breaks(v)){
                    dead[v] = true;
                    continue;
                }
                picks.add(v);
                open -= grp[v];
                bury(v);
            }
            //something bigger that came later can make an earlier one needless
            for(int r = 4; r >= 0; r--) for(int i = 0; i < picks.size; i++){
                int v = picks.get(i);
                if(grpRank[v] != r || grp[v] > -open) continue;
                open += grp[v];
                picks.removeIndex(i--);
            }
            Arrays.fill(seen, 0, m, false);
            for(int i = 0; i < picks.size; i++) mark(picks.get(i), seen);
            result = new Seq<>();
            for(int i = 0; i < picks.size; i++) if(seen[picks.get(i)]){
                Cut c = make(picks.get(i));
                if(c != null) result.add(c);
            }
            joined = odd ? "its links don't fit together, so nothing is touched here" : "";
            if(open <= 0 || odd) return true;
            Cut rest = new Cut();
            for(int j = 0; j < graph.consumers.size; j++){
                Building b = graph.consumers.get(j);
                int i = id(b);
                if(i < 0 || ranks[i] < 0 || uses[i] <= 0 || !keep[lump[i]] || hands.contains(b.pos()) || often(b.pos()) || fuels.contains(b.pos())) continue;
                rest.machines.add(b.pos());
                rest.load += uses[i];
            }
            if(rest.load > 0) joined = words(Seq.with(rest)) + " (" + amount(rest.load) + "/s) could rest, but no link leads to them alone: stop them by hand";
            return true;
        }

        /** Whether the way from one part of the grid to another can lead through what goes off with v. */
        private boolean through(int v){
            int one = -1;
            for(int j = head[v]; j < head[v + 1]; j++){
                int i = adj[j], w = la[i] == v ? lb[i] : la[i];
                if(with(w, v)) continue;
                if(one >= 0 && one != w) return true;
                one = w;
            }
            return false;
        }

        /** Whether something would be cut off that isn't meant, because its other way in goes off as well. */
        private boolean breaks(int v){
            Arrays.fill(seen, 0, m, false);
            for(int i = 0; i < picks.size; i++) mark(picks.get(i), seen);
            mark(v, seen);
            int r = id(of.anchor);
            top = 0;
            if(r >= 0 && !seen[lump[r]]){
                stack[top++] = lump[r];
                seen[lump[r]] = true;
            }
            while(top > 0){
                int x = stack[--top];
                for(int j = head[x]; j < head[x + 1]; j++){
                    int i = adj[j], w = la[i] == x ? lb[i] : la[i];
                    if(seen[w]) continue;
                    seen[w] = true;
                    stack[top++] = w;
                }
            }
            for(int i = 0; i < m; i++) if(!seen[i] && disc[i] > 0 && (keep[i] || load[i] > 0)) return true;
            return false;
        }

        /** Neither what goes with it nor what it would go with can be picked any more. */
        private void bury(int v){
            for(int x = v; par[x] >= 0; x = par[x]) if(low[x] >= disc[par[x]]) dead[par[x]] = true;
            mark(v, dead);
        }

        private void mark(int v, boolean[] in){
            top = 0;
            stack[top++] = v;
            while(top > 0){
                int x = stack[--top];
                in[x] = true;
                for(int c = child[x]; c >= 0; c = sib[c]) if(x != v || low[c] >= disc[v]) stack[top++] = c;
            }
        }

        /** One cut out of all that is picked and hangs together: links between two of them can stay. */
        private @Nullable Cut make(int v){
            Cut c = new Cut();
            top = 0;
            int size = 0;
            stack[top++] = v;
            seen[v] = false;
            it[size++] = v;
            while(top > 0){
                int x = stack[--top];
                c.load += load[x];
                for(int i = first[x]; i >= 0; i = next[i]) if(bs[i].isValid()) c.machines.add(bs[i].pos());
                for(int j = head[x]; j < head[x + 1]; j++){
                    int i = adj[j], w = la[i] == x ? lb[i] : la[i];
                    if(!seen[w]) continue;
                    seen[w] = false;
                    it[size++] = w;
                    stack[top++] = w;
                }
            }
            for(int k = 0; k < size; k++) sub[it[k]] = -1f;
            boolean gone = false;
            for(int k = 0; k < size; k++) for(int j = head[it[k]]; j < head[it[k] + 1]; j++){
                int i = adj[j];
                if(sub[la[i]] < 0 && sub[lb[i]] < 0) continue;
                Building a = bs[ea[i]], b = bs[eb[i]];
                //from the node that stays on the grid, if both are nodes
                if(b.block instanceof PowerNode && la[i] == it[k]){
                    Building t = a;
                    a = b;
                    b = t;
                }
                Link l = new Link(a, b);
                if(!l.on()) gone = true;
                c.todo.add(l);
            }
            for(int k = 0; k < size; k++) sub[it[k]] = 0;
            if(gone || c.todo.isEmpty() || c.machines.isEmpty()) return null;
            c.what = words(Seq.with(c));
            c.x = Point2.x(c.machines.first());
            c.y = Point2.y(c.machines.first());
            return c;
        }
    }
}
