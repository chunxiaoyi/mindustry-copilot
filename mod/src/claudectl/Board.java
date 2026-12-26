package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;

import static mindustry.Vars.*;

/**
 * What needs doing, shared by all algorithms. Each one only posts what it wants and why; whoever can do it takes it.
 * A need can wait for another one, and then hands its urgency on to it: fire, wave turret, conduit, pump, power.
 */
public class Board{
    public enum Kind{
        /** put up {@link Need#plans} */
        BUILD,
        /** take down {@link Need#plans}, only what this client built itself */
        REMOVE,
        /** heal damaged buildings around x,y */
        REPAIR,
        /** bring {@link Need#item} to the building at x,y by hand */
        SUPPLY,
        /** armed units have to be at x,y */
        GUARD,
        /** nothing that can be done automatically, but somebody should know */
        TELL,
        /** the one who posts it does it with its own means, as soon as {@link Need#go()} says so */
        OWN,
        /** units that rebuild keep away from here, {@link Need#amount} tiles around x,y */
        HOLD
    }

    /** What the steward answered to a need. */
    public enum Say{GO, WAIT, STOP}

    /** last tick the steward gave answers, below 0 while there is none */
    double beat = -1;

    /** Whether somebody decides here at the moment. */
    public boolean led(){
        double d = state.tick - beat;
        return beat >= 0 && d >= 0 && d < 180;
    }

    /** Only the autonomous arena hands the unoccupied mouths of the core to Solo.
     * Never authorise this for the mod on somebody else's server. */
    boolean managed;
    final SiliconStart silicon=new SiliconStart();
    final IndustryWindow window=new IndustryWindow();
    final SiteClearance clearance=new SiteClearance();
    final TerritoryPlan territory=new TerritoryPlan();
    final SupplyPlan supply=new SupplyPlan();
    final SupplyRecovery recovery=new SupplyRecovery();
    final WorkOrders works=new WorkOrders(this);
    // The dedicated production line owns one discharge tile. The reservation
    // survives completion of the build queue, until the line is lost.
    BuildPlan discharge;
    /** Set by the combat planner once per decision, read by the other jobs.
     * Maintenance and emergencies remain eligible while expansion is paused. */
    private double expandUntil=-1;
    private int expandWave;
    Item shortOf;
    int target;

    void outlook(boolean secure,@Nullable Item item,int count){
        expandUntil=secure?state.tick+180:-1;
        expandWave=state.wave;
        shortOf=item;
        target=count;
    }

    boolean canExpand(){
        return !managed || (state.tick<=expandUntil && Role.now==Role.ALONE &&
            (!IndustryWindow.enabled || !state.rules.waves || !state.rules.waveTimer ||
                expandWave==state.wave && window.open()));
    }

    boolean defer(Need n){
        if(!managed || n.kind!=Kind.BUILD || urgency(n)>=80 || !(n.by.equals("aura") || n.key.equals(Econ.build))) return false;
        if(!canExpand() || !Pilot.queueEmpty()) return true;
        for(Need other:needs.values()) if(other!=n && urgency(other)>=80) return true;
        return false;
    }

    boolean planned(mindustry.world.Block block){
        for(Need n:needs.values()) if(n.kind==Kind.BUILD && n.plans.contains(p -> !p.breaking && p.block==block)) return true;
        return false;
    }

    boolean freeMouth(int x,int y){
        return managed && Role.handed && Role.now==Role.ALONE && mindustry.Vars.world.tile(x,y)!=null &&
            !reserved(x,y) &&
            SiteClearance.space(mindustry.Vars.world.tile(x,y));
    }

    boolean reserved(int x,int y){
        return managed && (works.occupied(x,y) || DefenseSafety.blocked(DefenseSafety.Use.industry,x,y));
    }

    boolean reserved(mindustry.world.Block b,int x,int y){
        return managed && (works.occupied(x,y) || DefenseSafety.blocked(DefenseSafety.use(b),x,y));
    }

    /** It was on and has gone silent: what it allowed goes on, what it refused stays refused, and reflexes work. */
    public boolean lost(){
        return beat >= 0 && !led();
    }

    /** The steward leaves in good order: from now on everybody goes by urgency again, as before it came. */
    void unlead(){
        beat = -1;
        for(Need n : needs.values()){
            n.say = null;
            n.because = "";
            n.rank = -1f;
        }
    }

    public static class Need{
        /** the same key is the same need: posting it again only refreshes it */
        public final String key, by;
        public final Kind kind;
        public int x, y;
        /** 0 to 100: 20 would be nice, 50 costs output, 80 buildings are being lost, 100 the core */
        public float urgency;
        public String what;
        /** key of the need that can't go on before this one is done; its urgency counts for this one too */
        public @Nullable String after;
        /** tick at which it lapses when nobody posts it again */
        public double until;
        public Seq<BuildPlan> plans = new Seq<>();
        public @Nullable Item item;
        public int amount;
        /** who works on it, null while it is open */
        public @Nullable String taken;
        public double posted;

        // ---- the offer: optional, a need without it is ranked by its urgency ----

        /** what doing it brings within {@link Book#horizon}, in the money of {@link Book}; below 0: not said */
        public float worth = -1f;
        /** what it uses up besides {@link #plans}, which are counted by themselves */
        public @Nullable ItemSeq items;
        /** power per second it draws from then on */
        public float power;
        /** how many units it would like to hold, of which kind (null: any), and for how many seconds */
        public int units;
        public @Nullable UnitType unit;
        public float seconds = 60f;
        /** acts first and tells afterwards; only for what is lost within seconds otherwise */
        public boolean reflex;
        /** the goal it is a step of, null for everyday work */
        public @Nullable String goal;
        /** a building of the grid it will draw from, null: the grid nearest to x,y */
        public @Nullable Building grid;

        /** the answer, with the reason and the units it may hold; null while nobody has decided */
        public @Nullable Say say;
        public String because = "";
        public int allowed;
        /** 0 to 100, the order in which things get done: 50 is worth exactly what it costs, 10 more is twice as much */
        public float rank = -1f;
        /** what the answer was given for, and since when it has been waiting */
        long answered;
        @Nullable ItemSeq granted;
        float grantedPower;
        int grantedUnits, grantedX, grantedY;
        double waits = -1;
        final Board board;

        Need(Board board, String by, String key, Kind kind){
            this.board = board;
            this.by = by;
            this.key = key;
            this.kind = kind;
        }

        /** Says what it is worth. Post it again every round like the rest, prices change. */
        public Need bid(float worth){
            this.worth = worth;
            return this;
        }

        public Need takes(@Nullable ItemSeq items){
            this.items = items;
            return this;
        }

        public Need draws(float perSecond){
            power = perSecond;
            return this;
        }

        public Need crew(@Nullable UnitType type, int count, float seconds){
            unit = type;
            units = count;
            this.seconds = seconds;
            return this;
        }

        public Need reflex(){
            reflex = true;
            return this;
        }

        /** Names the goal this is a step of. The goal alone has a worth, so a step doesn't bid. */
        public Need step(String goal){
            this.goal = goal;
            return this;
        }

        /** Where it hangs on the power grid, when that isn't plain from x,y. */
        public Need grid(@Nullable Building at){
            grid = at;
            return this;
        }

        /** Everything the answer was given for; when it changes, the answer is void. */
        long mark(){
            long h = kind.ordinal() * 31L + x * 7919L + y * 104729L + Float.floatToIntBits(power) * 13L + units * 17L + (unit == null ? 0 : unit.id * 19L) + (item == null ? 0 : item.id * 23L) + amount * 29L;
            if(items != null) for(ItemStack s : items) h = h * 31 + s.item.id * 4099L + s.amount;
            for(BuildPlan p : plans) h = h * 31 + p.x * 5003L + p.y * 3L + p.rotation * 7L + (p.breaking ? 11L : 0L) + (p.block == null ? 0 : p.block.id * 65537L);
            return h;
        }

        /** Whether to do it now. Ask every round: once it is false again, stop and give back what it holds. */
        public boolean go(){
            if(reflex || board.beat < 0) return true;
            if(say != Say.GO) return false;
            long now = mark();
            if(now == answered) return true;
            //less than what was allowed, or a few tiles aside, is still the same thing
            if(granted == null || power > grantedPower + 0.01f || units > grantedUnits || Math.abs(x - grantedX) + Math.abs(y - grantedY) > 12 || !within(Judge.cost(this), granted)) return false;
            answered = now;
            return true;
        }

        private static boolean within(ItemSeq a, ItemSeq b){
            for(ItemStack s : a) if(s.amount > b.get(s.item)) return false;
            return true;
        }

        /** Writes down what is allowed. Only the steward does this. */
        void answer(Say to, String why, @Nullable ItemSeq cost, int hold){
            if(say != to && to != Say.GO) waits = state.tick;
            say = to;
            because = why;
            allowed = hold;
            answered = mark();
            granted = cost;
            grantedPower = power;
            grantedUnits = units;
            grantedX = x;
            grantedY = y;
        }

        /** How many units it may hold right now. */
        public int mayHold(){
            return !go() ? 0 : reflex || board.beat < 0 ? units : Math.min(units, allowed);
        }

        /** Its priority for {@link Herd}, or the fixed one while nobody decides. */
        public int prio(int otherwise){
            return board.led() && rank >= 0 ? Math.round(rank) : otherwise;
        }

        @Override
        public String toString(){
            return what + " @ " + x + "," + y;
        }
    }

    /** Seconds since any other person on our team did anything (moved, built, spoke, gave an order); infinite when nobody is there. */
    public float quiet(){
        return People.quiet();
    }

    final OrderedMap<String, Need> needs = new OrderedMap<>();

    /** Posts or refreshes a need. @param ttl ticks it stays valid without being posted again */
    public Need post(String by, String key, Kind kind, int x, int y, float urgency, int ttl, String what){
        Need n = needs.get(key);
        if(n == null || n.kind != kind || !n.by.equals(by)){
            n = new Need(this, by, key, kind);
            n.posted = state.tick;
            needs.put(key, n);
        }
        n.x = x;
        n.y = y;
        n.urgency = urgency;
        n.what = what;
        n.until = state.tick + ttl;
        return n;
    }

    public @Nullable Need get(String key){
        return needs.get(key);
    }

    /** Reservations count before the crew accepts a job. */
    public @Nullable Need claimed(mindustry.world.Block b,int x,int y,String by){
        var lease=works.claim(b,x,y,by);
        if(lease!=null) return lease;
        for(Need n:needs.values()) if(n.kind==Kind.BUILD && !n.by.equals(by))
            for(BuildPlan p:n.plans) if(!p.breaking && p.block!=null && Plan.overlap(b,x,y,p.block,p.x,p.y)) return n;
        return null;
    }

    public void drop(String key){
        needs.remove(key);
    }

    void dropAll(String by){
        for(Need n : needs.values().toSeq()) if(n.by.equals(by)) needs.remove(n.key);
    }

    /** Its own urgency or that of the most urgent need that waits for it, however long the chain is. */
    public float urgency(Need n){
        return urgency(n, 0);
    }

    private float urgency(Need n, int depth){
        float u = n.urgency;
        if(depth > 8) return u;
        Need w = n.after == null ? null : needs.get(n.after);
        return w == null || w == n ? u : Math.max(u, urgency(w, depth + 1));
    }

    /** What comes first: the steward's order, or the urgency while there is none. */
    public float order(Need n){
        float u=urgency(n);
        if(!led()) return u;
        float r=n.rank<0 || n.reflex ? u : n.rank;
        return u>=80f ? Math.max(r,u)+20f : r;
    }

    /** Open and taken needs of a kind, the first ones first. Null for all kinds. */
    public Seq<Need> all(@Nullable Kind kind){
        Seq<Need> l = new Seq<>();
        for(Need n : needs.values()) if(kind == null || n.kind == kind) l.add(n);
        l.sort(n -> -order(n));
        return l;
    }

    void tidy(){
        for(Need n : needs.values().toSeq()) if(state.tick > n.until) needs.remove(n.key);
    }

    void clear(){
        works.reset();
        supply.reset();
        SupplyMeter.reset();
        recovery.reset();
        discharge=null;
        territory.reset();
        clearance.reset();
        managed=false;
        silicon.reset();
        window.reset();
        outlook(false,null,0);
        needs.clear();
        beat = -1;
    }

    String text(int max){
        Seq<Need> l = all(null);
        if(l.isEmpty()) return "";
        StringBuilder s = new StringBuilder();
        for(int i = 0; i < Math.min(max, l.size); i++){
            Need n = l.get(i);
            s.append("  ").append(Math.round(order(n))).append("  ").append(n).append(" (").append(n.by).append(n.after == null ? "" : ", for: " + n.after).append(")").append(n.taken == null ? "" : " · " + n.taken).append(beat >= 0 && n.say != null && !n.reflex ? " · " + n.say.name().toLowerCase() + (n.because.isEmpty() ? "" : ", " + n.because) : "").append('\n');
        }
        if(l.size > max) s.append("  … ").append(l.size - max).append(" more\n");
        return s.toString();
    }
}
