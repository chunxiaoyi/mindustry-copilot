package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/** Balances the whole factory: keeps the books, finds what holds a goal back, and asks for the one thing whose building reaches it soonest. */
public class Econ extends Algo{
    static final String build = "econ:build", ask = "econ:ask", mend = "econ:mend", undo = "econ:undo", tell = "econ:tell";
    /** no plan is worth less than this share of the time that is left */
    static final float worth = 0.1f;
    static final float never = 1e8f;
    /** ticks an idea is left alone after somebody else was seen working at its place */
    static final float leave = 60 * 60;
    /** ticks an order stays on the board by itself: longer than the longest round of anybody else, during which nobody gets a turn */
    static final int lasts = 60 * 60 * 5;

    /** tiles where a line may end, with the directions it may come from, and how much each can take */
    static final class Ends{
        final IntIntMap goals = new IntIntMap();
        final IntFloatMap room = new IntFloatMap();
        final Seq<Point2> points = new Seq<>();

        void add(int x, int y, int d, float r){
            int k = Point2.pack(x, y);
            if(goals.get(k, 0) == 0) points.add(new Point2(x, y));
            goals.put(k, goals.get(k, 0) | 1 << d);
            room.put(k, Math.max(r, room.get(k, 0f)));
        }
    }

    /** listens to every belt that finds no way, for tests */
    static @Nullable Cons<String> trace;
    /** where the blueprints come from; null for the game's own library */
    static @Nullable Seq<Schematic> library;
    static final ObjectMap<Schematic, EconPrint> prints = new ObjectMap<>();
    static volatile Thread reader;

    final EconBooks books = new EconBooks();
    private @Nullable EconUpgrade installed;
    @Nullable EconGround ground;
    Seq<EconSite.Danger> dangers = new Seq<>();
    @Nullable EconModel model;
    /** core sides somebody said may be used */
    final IntSet granted = new IntSet();
    /** what the core really gets, items a minute, whoever brings it */
    float[] income = new float[0];
    /** power a second the strongest grid can spare */
    float spare;
    /** the grid that makes most, null when there is none */
    private @Nullable Building hub;
    int little;

    /** The game makes new graphs whenever a wire changes, so it is looked up again every time. */
    @Nullable PowerGraph main(){
        return hub == null || !hub.isValid() || hub.power == null ? null : hub.power.graph;
    }

    /** what was asked for, null for its own choice */
    @Nullable Item goal;
    int amount;
    /** items a minute instead of a heap */
    float pace;
    @Nullable UnlockableContent feed;

    @Nullable Item now;
    private float until;
    /** what this round's sum is about: the goal, or what has to be there before anything for the goal can be paid */
    private Item aim;
    private float need;
    private final Seq<Item> chain = new Seq<>();
    private int stage;
    Seq<EconStep> steps = new Seq<>(), looked = new Seq<>();
    final ObjectSet<Item> asked = new ObjectSet<>();
    private int at, other, round;
    private @Nullable EconModel.Draft table;
    Seq<Plot> plots = new Seq<>();
    @Nullable Plot best, free;
    float idle, alone;
    EconFlow after;
    @Nullable EconStep doing, wish;
    private double since, rest, pondered;
    private SiteClearance.Clearing clearing;
    private String beforeClear;

    private static String describeSite(EconStep s){
        int transport=s.plans.count(p -> EconFlow.carrier(p.block));
        return s.what+" ["+transport+" transport tiles, "+s.plans.size+" pieces]";
    }
    final ObjectIntMap<String> failed = new ObjectIntMap<>();
    /** blueprints and places where they would have mixed something: the next best place is tried instead */
    final ObjectSet<String> barred = new ObjectSet<>();
    /** what is looked at before anybody is asked about it, and whether the last one didn't stand the look */
    private @Nullable EconStep asking;
    private boolean hasty;
    /** enemies are close and there isn't one turret */
    private boolean bare;
    /** what was built, what it was to bring and what it brought */
    final Seq<String> past = new Seq<>();
    private float hoped;

    /** What an item brought before a row of orders, what they promised, and whether it came true. */
    private static final class Proof{
        float before, promised;
        double at;
        final IntSeq orders = new IntSeq(), joins = new IntSeq();
    }

    private final ObjectMap<Item, Proof> proofs = new ObjectMap<>();
    /** ends of belts that took next to nothing more although there seemed to be room, and until when they are left alone */
    private final IntIntMap packed = new IntIntMap();
    /** how much the core's stock changed in each of the last looks, how many seconds each took, 0 while somebody was building and paid out of the core.
     * Not Ctl.digest: that counts gains and losses apart and knows no such gaps. */
    private int[][] ring;
    private float[] secs;
    private int second;
    private boolean powered;
    private String said = "";
    private @Nullable String hurdle;
    private int[] stock, promised = {};
    /** a minute: what comes in that no line explains, and what units and unloaders take out again */
    float[] more = {}, taken = {};
    private double settled;
    float[] flow;
    private double lastStock;
    private double nextSurvey;
    private final Seq<EconStep> attempted=new Seq<>();

    /** A stale quote is not a reason to discard all the other surveyed sites.
     * Keep the same deliverable and repeat the flow and permission checks. */
    private boolean retryCandidate(Board board,CoreBuild core,String reason){
        attempted.addUnique(doing);
        if(attempted.size>=3 || doing.item==null || !board.canExpand()) return false;
        Plot next=null;
        for(Plot candidate:plots){
            var other=candidate.steps.first();
            if(other.item!=doing.item || attempted.contains(s->s==other || s.what!=null && s.what.equals(other.what) &&
                s.plans.size==other.plans.size && sameFootprint(s.plans,other.plans)) || other.fail!=null ||
                other.loose || !(other.gain()>0) || (candidate.time>=idle*(1f-worth) && candidate.relief<=0) ||
                !candidate.allowed() || other.cost==null || other.needs>Math.max(0,spare)) continue;
            if(!state.rules.infiniteResources && !core.items.has(other.cost)) continue;
            if(next==null || candidate.time<next.time ||
                candidate.time==next.time && candidate.relief>next.relief) next=candidate;
        }
        if(next==null) return false;
        Auto.log(name,"rebook "+doing.item.name,reason+" -> "+next.steps.first().what);
        doing=next.steps.first();
        hoped=next.time;
        after=EconFlow.slowly(doing.plans,0);
        stage=6;
        return true;
    }

    private static boolean sameFootprint(Seq<BuildPlan> a,Seq<BuildPlan> b){
        for(int i=0;i<a.size;i++){
            var p=a.get(i);
            var q=b.get(i);
            if(p.x!=q.x || p.y!=q.y || p.block!=q.block || p.rotation!=q.rotation) return false;
        }
        return true;
    }

    /** One or two steps in a row and when the goal is reached that way. */
    static final class Plot{
        final Seq<EconStep> steps;
        float time = never, relief;

        Plot(EconStep... s){
            steps = Seq.with(s);
        }

        boolean allowed(){
            return !steps.contains(s -> !s.allowed());
        }
    }

    public Econ(){
        super("econ", 2, "balances the factory: what runs short and why, and which blueprint or drills to add next");
        //which of the pieces the own unit begins and finishes belong to an order of this one; whose they are and whether they are still the same, Deed knows
        Events.on(BlockBuildBeginEvent.class, e -> {
            if(e.unit == null || e.unit.getPlayer() != player || !(e.tile.build instanceof ConstructBuild c)) return;
            if(!e.breaking){
                if(ordered(c.current, c.tile.x, c.tile.y)) built.add(c);
            }else if(c.prevBuild != null && c.prevBuild.contains(b -> undoing.contains(b, true))){
                undoing.add(c);
            }
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(!e.breaking && e.unit != null && e.unit.getPlayer() == player && e.tile.build != null && ordered(e.tile.build.block, e.tile.build.tile.x, e.tile.build.tile.y)) built.add(e.tile.build);
        });
    }

    /** what it put up for the order that is open, and what it is taking down again; Deed is asked every time whether it still is what it was */
    private final Seq<Building> built = new Seq<>(), undoing = new Seq<>();
    private double undoneBy;
    /** an order that was taken back while the crew was at it: until it lets go, pieces may still get finished */
    private @Nullable EconStep late;
    private @Nullable Board.Need held;

    private boolean ordered(Block b, int x, int y){
        EconStep s = stage == 9 && doing != null ? doing : late;
        return s != null && s.plans.contains(p -> p.block == b && p.x == x && p.y == y);
    }

    private boolean mine(Building b){
        return b != null && built.contains(b, true) && Deed.holds(b, name);
    }

    /** Nothing that stands will be touched again by this one. Deed still knows that it is ours, for whoever asks. */
    private void release(){
        built.clear();
        undoing.clear();
        late = null;
        held = null;
    }

    @Override
    public void reset(){
        attempted.clear();
        books.reset();
        clearing=null;
        beforeClear=null;
        installed=null;
        ground = null;
        model = null;
        granted.clear();
        income = new float[0];
        stage = 0;
        steps = new Seq<>();
        looked = new Seq<>();
        plots = new Seq<>();
        best = free = null;
        doing = wish = saving = asking = null;
        hasty = bare = false;
        after = null;
        now = null;
        release();
        failed.clear();
        barred.clear();
        refused.clear();
        later.clear();
        dull.clear();
        past.clear();
        proofs.clear();
        packed.clear();
        ring = null;
        flow = null;
        second = 0;
        said = "";
        stock = null;
        rest = pondered = checked = 0;
        nextSurvey=0;
    }

    @Override
    public void stop(){
        clearing=null;
        beforeClear=null;
        if(doing != null && stage == 9){
            Seq<Building> l = built.select(this::mine);
            if(l.any()) Auto.log(name, doing.what, "switched off, " + l.size + " of " + doing.plans.size + " pieces stay, the first at " + l.first().tile.x + "," + l.first().tile.y);
        }
        //the switchboard takes the needs off the board and the plans out of the queue
        release();
        stage = 0;
        doing = wish = saving = asking = null;
        hasty = false;
        after = null;
    }

    // ---- who is in charge ----

    private Role role = Role.HELP;
    /** ideas that are left alone for now, because somebody works there, and until when */
    private final ObjectFloatMap<String> later = new ObjectFloatMap<>();
    /** items nothing could be done for without being asked, and until when they are passed over */
    private final ObjectFloatMap<Item> dull = new ObjectFloatMap<>();
    private double checked;
    /** why the last idea for an item was given up when it was looked at closely */
    private final ObjectMap<Item, String> refused = new ObjectMap<>();
    /** what it would build if the core could pay for it already */
    private @Nullable EconStep saving;

    /** Whether anything new may be built: always for a goal somebody set, for its own choice only when it is alone. */
    private boolean builds(){
        return role == Role.ALONE || role == Role.HELP && wanted;
    }

    /** Whether what it works for is what somebody asked for, and not its own choice once that is reached. */
    private boolean wanted;

    /** Somebody else took over: what is under way gets finished, what hasn't begun is taken back. */
    private void shift(Board board){
        role = Role.now;
        if(stage == 9 && doing != null){
            if(!begun(board)) giveUp(board);
        }else{
            stage = 0;
            doing = null;
            after = null;
        }
        saving = null;
        if(role == Role.KEEP){
            wish = null;
            board.drop(ask);
        }else if(board.get(mend) != null) board.drop(mend);
        rest = Math.min(rest, state.tick);
        dull.clear();
        Auto.log(name, "role " + role.name().toLowerCase(), stage == 9 ? "finishes " + doing.what : "nothing open");
    }

    // Matching block types alone would count an abandoned factory as
    // finished, or even count a neighbour's multiblock at the wrong anchor.
    static boolean stands(BuildPlan p){
        Building b=world.build(p.x,p.y);
        return b!=null && b.team==player.team() && b.block==p.block && b.tile.x==p.x && b.tile.y==p.y;
    }

    private boolean begun(Board board){
        Board.Need n = board.get(build);
        return n != null && n.taken != null || doing.plans.contains(p -> stands(p) ||
            world.build(p.x,p.y) instanceof ConstructBuild c && c.team==player.team() && c.current==p.block && !c.activeDeconstruct);
    }

    /** Takes an order back without leaving half a belt: the crew clears its queue and what is half up, and what it finished goes again. What anybody else put there stays. */
    void giveUp(Board board){
        board.works.cancel(build,"withdrawn",false);
        //two at once are never open, but the first may still be coming down
        if(late != null) release();
        late = doing;
        held = board.get(build);
        board.drop(build);
        undoneBy = state.tick + 60 * 60 * 5;
        doing = null;
        stage = 0;
    }

    private void keeps(Seq<Building> l){
        if(l.any()) Auto.log(name, l.size + " pieces it can't be sure are its own", "left alone: " + l.toString(" ", b -> b.block.name + "@" + b.tile.x + "," + b.tile.y));
    }

    /** What was taken back goes piece by piece. The crew and Deed look again before every blow whether the very building it put up still stands there. */
    private void undone(Board board){
        if(late != null){
            if(held != null && held.taken != null && state.tick < undoneBy) return;
            Seq<BuildPlan> gone = new Seq<>();
            Seq<Building> kept = new Seq<>();
            for(BuildPlan p : late.plans){
                Building b = world.build(p.x, p.y);
                if(mine(b)){
                    gone.add(new BuildPlan(b.tile.x, b.tile.y));
                    undoing.add(b);
                }else if(b != null && b.team == player.team() && !built.contains(b, true) && (b.block == p.block || b instanceof ConstructBuild c && c.current == p.block && !c.activeDeconstruct)) kept.add(b);
            }
            keeps(kept);
            String what = late.what;
            late = null;
            held = null;
            if(gone.any()){
                BuildPlan p = gone.first();
                board.post(name, undo, Board.Kind.REMOVE, p.x, p.y, 40, lasts, "take back " + what).plans.addAll(gone);
            }
        }
        Board.Need n = board.get(undo);
        if(n == null){
            forget();
            return;
        }
        n.until = state.tick + lasts;
        Seq<Building> kept = new Seq<>();
        n.plans.removeAll(p -> {
            Building b = world.build(p.x, p.y);
            if(b != null && undoing.contains(b, true) && (b instanceof ConstructBuild || Deed.holds(b, name)) && state.tick < undoneBy) return false;
            if(b != null) kept.add(b);
            return true;
        });
        keeps(kept);
        if(n.plans.isEmpty()){
            if(n.taken == null) board.drop(undo);
            forget();
        }
    }

    /** What came down is off the list; the next order may be half up already. */
    private void forget(){
        if(undoing.isEmpty()) return;
        built.removeAll(b -> !b.isValid() || undoing.contains(b, true));
        undoing.clear();
    }

    private static boolean busy(Seq<BuildPlan> l){
        return l.contains(p -> Role.busy(p.block, p.x, p.y));
    }

    /** Puts back what was shot away of belts, bridges, wires, pipes and what feeds them, just as it stood. Nothing else. */
    private void mend(Board board){
        Board.Need n = board.get(mend);
        if(n != null){
            //what the crew took on is in the own queue, so only the tiles themselves say how far it is
            n.plans.removeAll(Econ::stands);
            if(n.plans.isEmpty()) board.drop(mend);
            else{
                n.until = state.tick + lasts;
                if(n.taken != null || state.tick - n.posted < 60 * 15) return;
                if(busy(n.plans)) board.drop(mend);
                else return;
            }
        }
        CoreBuild core = player.team().core();
        Seq<BuildPlan> l = new Seq<>();
        Seq<Board.Need> others = board.all(Board.Kind.BUILD);
        for(Teams.BlockPlan p : player.team().data().plans){
            Block b = p.block;
            if(p.removed || !(EconFlow.moves(b) || b instanceof PowerNode || b instanceof mindustry.world.blocks.liquid.LiquidBlock || b instanceof Pump || b instanceof Drill)) continue;
            if(others.contains(o -> o.plans.contains(q -> q.block != null && Plan.overlap(b, p.x, p.y, q.block, q.x, q.y)))) continue;
            if(Role.busy(b, p.x, p.y) || !EconSite.safe(dangers, p.x, p.y, 1) || Plan.whyNot(b, p.x, p.y, p.rotation, l, name) != null) continue;
            l.add(new BuildPlan(p.x, p.y, p.rotation, b, p.config));
            if(l.size >= 60) break;
        }
        if(l.isEmpty()) return;
        l.sort(p -> Mathf.dst2(p.drawx(), p.drawy(), core.x, core.y));
        BuildPlan at = l.first();
        board.post(name, mend, Board.Kind.BUILD, at.x, at.y, 50, lasts, "put back " + l.size + " pieces of belts and wires that were shot away").plans.addAll(l);
    }

    // ---- words ----

    @Override
    public String set(String words){
        words = words.trim();
        //some versions hand over the name of the switch as well
        if(words.startsWith(name + " ")) words = words.substring(name.length() + 1).trim();
        if(words.isEmpty()) return null;
        if(words.equals("off") || words.equals("auto")){
            goal = null;
            feed = null;
            wanted = false;
            amount = 0;
            pace = 0;
            again();
            return "goal: its own choice, what runs out first";
        }
        if(words.equals("yes")){
            if(wish == null) return "there is no open question";
            for(Point2 p : wish.mouths) granted.add(Point2.pack(p.x, p.y));
            Auto.board.drop(ask);
            EconStep w = wish;
            wish = null;
            if(stage != 9 && builds() && w.cost != null){
                //that was the answer it waited for: no need to think it over again
                doing = w;
                after = EconFlow.slowly(doing.plans, 0);
                stage = 6;
            }
            rest = 0;
            return "allowed: " + w.what;
        }
        if(words.equals("report")) return report();
        String[] w = words.split("\\s+");
        Item i = item(w[0]);
        if(i != null){
            float n = 0;
            boolean per = false;
            if(w.length > 1) try{
                String v = w[1];
                per = v.endsWith("/min");
                n = Float.parseFloat(per ? v.substring(0, v.length() - 4) : v);
            }catch(NumberFormatException e){
                return null;
            }
            goal = i;
            wanted = true;
            feed = null;
            pace = per ? n : 0;
            amount = per ? 0 : (int)n;
            again();
            return "goal: " + aim();
        }
        UnlockableContent c = content.block(w[0]);
        if(c == null) c = content.unit(w[0]);
        if(c == null) return null;
        goal = null;
        feed = c;
        wanted = true;
        pace = 0;
        amount = 0;
        again();
        return "goal: enough of everything for " + c.name;
    }

    private static @Nullable Item item(String s){
        return content.items().find(i -> i.name.equals(s) || i.localizedName.equalsIgnoreCase(s));
    }

    private void again(){
        saving = null;
        failed.clear();
        barred.clear();
        rest = 0;
        dull.clear();
        if(stage != 9) stage = 0;
        else if(doing != null && !begun(Auto.board)) giveUp(Auto.board);
    }

    String aim(){
        if(feed != null) return "enough for " + feed.name + (now == null ? "" : ", first " + now.name);
        if(goal != null) return goal.name + (pace > 0 ? " " + Budget.amount(pace) + "/min" : amount > 0 ? " " + amount : "");
        return now == null ? "none yet" : now.name + " " + (int)until + " (own choice)";
    }

    @Override
    public String line(){
        CoreBuild core = player.team().core();
        if(said.isEmpty() || core == null) return null;
        if(!heads || now == null || core == null) return said;
        return now.name + " " + core.items.get(now) + "/" + (int)until + " " + clock(alone >= never ? never : Math.max(0, alone - (float)(state.tick - thought) / 3600f)) + said + (bare ? " · no defence: enemies close and no turret, half of the stock is kept" : "") + told();
    }

    /** What the steward holds the order back for, if there is one and it does. */
    private String told(){
        Board.Need n = doing == null ? null : Auto.board.get(build);
        return n == null || n.say == null || n.go() ? "" : " · has to wait" + (n.because.isEmpty() ? "" : ": " + n.because);
    }

    // ---- the rounds ----

    @Override
    public void run(Board board){
        board.works.enter(build);
        try{advance(board);}finally{board.works.leave();}
    }

    private void advance(Board board){
        CoreBuild core = player.team().core();
        if(core == null || EconStep.belt(60) == null || EconStep.bridge() == null) return;
        if(board.managed && state.tick>=nextSurvey){
            nextSurvey=state.tick+600;
            var wanted=board.supply.goals.map(SupplyPlan.Goal::item);
            wanted.truncate(5);
            SupplyMeter.outages(core.team,wanted,2);
            board.supply.outages(core,wanted,9);
            if(wanted.any() || core.team.data().plans.size>0) board.recovery.survey(core,wanted.toArray(Item.class));
        }
        if(board.works.enabled() && stage==9 && doing!=null && board.works.get(build)==null){
            // A lost receiver, permissions change or timeout ended this attempt.
            // Preserve completed structures and let Crew release only its own queue.
            release();
            doing=null;
            stage=0;
            rest=state.tick+60;
        }
        // Measurements continue even when the frontline has paused construction.
        if(board.managed && stage==0 && (state.tick<60*90 || !board.canExpand())){
            books.sample(System.nanoTime()+500_000);
            return;
        }
        undone(board);
        // Searches are spread across many ticks. Even one started while the
        // last ruin stood must not commit its preview after the site opens.
        if(clearing!=null && stage!=9){
            if(clearing.clear()){
                ground=null;
                after=null;
                doing=saving=asking=null;
                stage=0;
                rest=0;
                clearing=null;
            }else if(state.tick>clearing.deadline || board.clearance.work!=clearing){
                board.works.cancel(build,"clearance expired",false);
                clearing=null;
                beforeClear=null;
            }else if(board.works.enabled()){
                return;
            }
        }
        //nothing to think about: every other round is enough for the books
        if(stage == 0 && state.tick < rest || stage == 9) if((round++ & 1) == 0) return;
        long end = System.nanoTime() + 1_800_000;
        books.sample(System.nanoTime() + 500_000);
        if(Role.now != role) shift(board);
        measure(core);
        keep(board);
        if(role != Role.HELP && state.tick - checked > 60 * 5 && stage != 9){
            checked = state.tick;
            mend(board);
        }
        if(stage == 0){
            if(state.tick < rest || !books.look(end)) return;
            if(installed!=null && installed.finish(books,core,board)) installed=null;
            //the first minute the machines were hardly watched
            if(books.machs.size > 0 && !books.machs.values().toArray().contains(m -> m.n >= EconBooks.enough) || flow == null || state.tick < 60 * 30) return;
            //with a factory running, the first minute tells who takes what out of the core again
            if(model == null && books.lines.size > 8 && state.tick < settled) return;
            table = null;
            stage = 1;
        }else if(stage == 1){
            little = Math.min(500, core.storageCapacity / 20);
            if(table == null) table = new EconModel.Draft(books, little);
            if(!table.step(end)) return;
            model = table.m;
            table = null;
            learn(core);
            aimAt(core);
            var previous=board.works.get(build);
            if(previous!=null && previous.goal!=null && goal==null && feed==null){
                if(core.items.get(previous.goal)<previous.target){
                    now=previous.goal;
                    until=previous.target;
                    wanted=true;
                }else board.works.cancel(build,"demand met elsewhere",false);
            }
            if(now == null){
                heads = false;
                said = "nothing to balance here yet";
                rest = state.tick + 60 * 20;
                stage = 0;
                return;
            }
            dangers = EconSite.dangers();
            bare = bare(core);
            // Recompute the local solution first. Its route has already
            // bought a clearance window. Reloaded flow, budget, permissions,
            // live blocks and destinations must all pass again in stage 7.
            if(previous!=null && previous==board.works.get(build) && previous.selected!=null &&
                previous.clearing!=null && previous.clearing.clear() && previous.goal==now &&
                board.canExpand() && !board.recovery.waiting(now) && previous.valid(core) &&
                previous.selected.allowed() && waitFor(previous.selected.cost)<=600 && previous.watts<=Math.max(0,spare)){
                doing=previous.selected;
                previous.selected=null;
                aim=now;
                attempted.clear();
                after=EconFlow.slowly(doing.plans,0);
                stage=6;
                return;
            }
            if(role == Role.KEEP){
                //says what is wrong, and leaves everything as it is
                aim = now;
                alone = idle = until <= core.items.get(now) ? 0 : income[now.id] <= 0.5f ? never : (until - core.items.get(now)) / income[now.id];
                steps.clear();
                plots.clear();
                say();
                rest = state.tick + 60 * 30;
                stage = 0;
                return;
            }
            stage = 8;
        }else if(stage == 8){
            ground = new EconGround(books.flow, stores());
            read();
            stage = 2;
        }else if(stage == 2){
            if(reader != null || !ground.step(end)) return;
            steps = new Seq<>();
            asked.clear();
            powered = false;
            chain.clear();
            chain.add(now);
            aim = now;
            need = until;
            ideas(now, core);
            if(board.managed && goal==null && feed==null && board.shortOf==now){
                for(var g:board.supply.goals){
                    if(asked.size>=3) break;
                    if(g.item()!=now && board.supply.available(g,core) && !board.recovery.waiting(g.item()))
                        ideas(g.item(),core);
                }
            }
            at = 0;
            stage = 3;
        }else if(stage == 3){
            while(at < steps.size){
                EconStep s = steps.get(at);
                String who = rival(s);
                if(who == null && !s.search(end)) return;
                //what a blueprint gives is only known once it has been looked at
                if(who == null && s.fail == null) who = rival(s);
                if(who != null) s.fail = "somebody is at it already, " + who;
                if(SupplyPlan.trace && s instanceof EconStep.Make plan) plan.surveyTrace();
                s.done = true;
                at++;
                if(System.nanoTime() > end) return;
            }
            //what would hold these up has to be won first
            if(asked.size < 4){
                Item more = hurdle(core);
                if(more != null){
                    ideas(more, core);
                    return;
                }
            }
            looked = steps;
            if(board.managed && goal==null && feed==null && chain.size==1){
                board.supply.compare(this,looked,core);
                if(SiliconStart.enabled && board.silicon.pending() && asked.contains(Items.silicon)){
                    int cheapest=Integer.MAX_VALUE;
                    for(var k:looked) if(k instanceof EconStep.Make && k.item==Items.silicon &&
                        k.fail==null && !k.loose && k.cost!=null && k.gain()>0 && k.allowed() &&
                        k.needs<=spare && waitFor(k.cost)==0 && BridgeIntake.valid(k))
                        cheapest=Math.min(cheapest,k.cost.get(Items.silicon));
                    board.silicon.surveyed(cheapest==Integer.MAX_VALUE?0:cheapest);
                }
                // A failed site search must not lock every other material
                // behind it. Keep the winning survey and its prerequisites.
                var next=board.supply.fallback(now,core);
                if(next!=null && !looked.contains(s->s.item==now && s.fail==null)){
                    String why=blocker(now,looked);
                    board.works.delay(now,why);
                    board.works.cancel(build,"no supplier after survey",false);
                    board.supply.delay(now,25,why);
                    now=aim=next.item();
                    until=need=next.target();
                    chain.set(0,aim);
                }
            }
            steps = steps.select(s -> s.fail == null);
            plots = steps.map(Plot::new);
            at = 0;
            other = -1;
            idle = time(new Plot(), core);
            if(chain.size == 1) alone = idle;
            stage = 4;
        }else if(stage == 4){
            while(at < plots.size){
                Plot p = plots.get(at);
                p.time = time(p, core);
                at++;
                if(System.nanoTime() > end) return;
            }
            if(other < 0){
                //one that pays for the next
                other = 0;
                Seq<Plot> one = new Seq<>(plots);
                for(Plot a : one) for(Plot b : one) if(a != b && plots.size < 160 && a.steps.first().apart(b.steps.first())) plots.add(new Plot(a.steps.first(), b.steps.first()));
                return;
            }
            if(other == 0){
                //and one that pays for the best of those
                other = 1;
                Seq<Plot> top = plots.select(p -> p.steps.size == 2 && p.time < never * 0.5f);
                top.sort(p -> p.time);
                for(int i = 0; i < Math.min(4, top.size); i++) for(EconStep k : steps) if(plots.size < 220 && !top.get(i).steps.contains(o -> o == k || !o.apart(k))) plots.add(new Plot(k, top.get(i).steps.get(0), top.get(i).steps.get(1)));
                return;
            }
            choose();
            stage = 5;
            if(best != null && best.time < never * 0.5f || idle < never * 0.5f || chain.size > 5 ||
                free!=null && free.relief>0) return;
            if(redirect(board,core)) return;
            //nothing gets there: first what the likeliest one is short of
            //when somebody else sees to it there is nothing to prepare for
            Item i = rival(aim) == null ? missing(core) : null;
            if(i == null) return;
            chain.add(i);
            aim = i;
            if(asked.contains(i)){
                steps = looked;
                at = steps.size;
            }else{
                steps = looked;
                at = steps.size;
                ideas(i, core);
            }
            stage = 3;
        }else if(stage == 5){
            Plot take = free != null && (free.time < idle * (1f - worth) || free.relief>0) ? free : null;
            if(!builds()){
                //people play and nobody set a goal: it only says what it would do
                wish = null;
                board.drop(ask);
                say();
                take = best != null && best.time < idle * (1f - worth) ? best : null;
                rest = state.tick + 60 * 30;
                stage = 0;
                if(take == null) return;
                said += " · would add: " + take.steps.first().what + " (auto econ " + now.name + " to have it built)";
                return;
            }
            if(best != null && !best.allowed() && best.time < Math.min(idle, take == null ? idle : take.time) * (1f - worth)){
                EconStep s = best.steps.find(o -> !o.allowed());
                //nobody should say yes to something that turns out not to work
                if(!s.clean && !(wish != null && fits(wish))){
                    asking = s;
                    after = EconFlow.slowly(s.plans, 0);
                    stage = 10;
                    return;
                }
                question(best);
            }else if(wish != null && best != null && best.allowed()) wish = null;
            if(take == null && redirect(board,core)) return;
            if(take == null){
                if(SupplyPlan.trace && board.managed && now!=null)
                    Auto.log("industry","declined",now.name+" aim="+aim.name+" idle="+idle+
                        " best="+(best==null?"none":best.time)+" permitted="+(free==null?"none":free.time));
                saving = null;
                say();
                //nothing it could place: whoever plays should know what is missing
                if(wish == null && alone >= 1 && !hasty) board.post(name, tell, Board.Kind.TELL, core.tile.x, core.tile.y, 15, 60 * 90, line());
                //its own choice may as well be the next one
                if(goal == null && feed == null && role == Role.ALONE){
                    dull.put(now, (float)state.tick + 60 * 60 * 4);
                    if(board.managed){
                        String why=blocker(now,looked);
                        String reason=board.recovery.reason(now);
                        if(reason!=null) why=reason+" "+why;
                        board.works.delay(now,why);
                        board.works.cancel(build,"no improving order",false);
                        board.supply.delay(now,30,why+" candidates="+looked.count(s->s.item==now));
                    }
                }
                rest = state.tick + 60 * (hasty ? 2 : dull.isEmpty() ? 30 : 5);
                hasty = false;
                stage = 0;
                return;
            }
            hasty = false;
            if(board.get(tell) != null) board.drop(tell);
            attempted.clear();
            doing = take.steps.first();
            if(board.managed && goal==null && feed==null &&
                (board.recovery.waiting(now) || core.items.get(now)>=until)){
                board.works.cancel(build,"demand covered",false);
                doing=null;
                rest=state.tick+120;
                stage=0;
                return;
            }
            if(take.relief>0 && take.time>=never)
                Auto.log("strategy","partial",aim.name+" protected~"+Math.round(take.relief)+" no refill ETA");
            hoped = take.time;
            after = EconFlow.slowly(doing.plans, 0);
            stage = 6;
        }else if(stage == 10){
            if(!after.step(end)) return;
            String bad = harm(asking);
            after = null;
            if(bad == null) bad = taken(asking, board);
            if(bad == null) asking.clean = true;
            else{
                refuse(asking, "not asked for: ", bad);
                if(wish != null && !fits(wish)){
                    wish = null;
                    board.drop(ask);
                }
                //what needs no answer may go on, and the next place gets its look soon
                best = free;
                hasty = true;
            }
            asking = null;
            stage = 5;
        }else if(stage == 6){
            if(!after.step(end)) return;
            stage = 7;
        }else if(stage == 7){
            String bad = harm(doing), who = rival(doing);
            after = null;
            if(bad == null && (who != null || busy(doing.plans))){
                board.works.clash(doing.item,who==null?"occupied":who);
                board.works.cancel(build,"occupied",false);
                Auto.log(name, doing.what, "not posted: " + (who == null ? "somebody works there" : "somebody is at it already, " + who));
                later.put(doing.key, (float)state.tick + leave);
                doing = null;
                rest = state.tick + 60 * 2;
                stage = 0;
                return;
            }
            if(bad==null && beforeClear!=null && clearing==null){
                Auto.log(name,"replan after clearance",beforeClear+" -> "+describeSite(doing));
                beforeClear=null;
            }
            var prior=board.clearance.work;
            Seq<Building> ruins=new Seq<>();
            if(bad==null) bad=board.managed ? board.clearance.inspect(doing.plans,ruins) : taken(doing,board);
            if(bad==null && !BridgeIntake.valid(doing)) bad="bridge destination changed";
            if(bad==null && board.managed && IndustryWindow.enabled &&
                    (!board.canExpand() || !board.window.fits(core,doing.plans,true))){
                board.works.cancel(build,"return for defense",false);
                doing=null;
                stage=0;
                rest=state.tick+180;
                return;
            }
            if(bad==null && board.works.enabled()){
                if(!board.canExpand() || Role.now!=Role.ALONE || !Role.handed){
                    rest=state.tick+60;
                    stage=0;
                    doing=null;
                    return;
                }
                if(ruins.any() && board.clearance.pending()) bad="another site clearing";
                else bad=board.works.select(doing,core,speed(),spare,now,until);
            }
            if(bad==null && board.managed && board.clearance.schedule(doing.plans,ruins)){
                // Keep the selected footprint while clearance is in progress.
                if(prior!=board.clearance.work){
                    clearing=board.clearance.work;
                    board.works.clearing(clearing);
                    beforeClear=describeSite(doing);
                    Auto.log(name,doing.what,"preparing site, "+clearing.ruins.size+" blockers");
                }
                doing=null;
                rest=state.tick+300;
                stage=0;
                return;
            }
            if(bad != null){
                if(IndustryWindow.trace && board.managed) Auto.log("strategy","review",aim.name+" "+bad);
                if(trace != null) trace.get("refused, " + bad + ": " + doing.plans.toString(" ", p -> p.block.name + "@" + p.x + "," + p.y + ">" + p.rotation));
                if(board.works.enabled()){
                    board.works.clash(doing.item,bad);
                    board.works.cancel(build,"replan",false);
                    if(retryCandidate(board,core,bad)) return;
                }
                refuse(doing, "not posted: ", bad);
                doing = null;
                rest = state.tick + 60 * 2;
                stage = 0;
                return;
            }
            float w = waitFor(doing.cost);
            if(w > 60 * 10){
                //an order that can't be paid yet would only stand in the way of something better that comes up meanwhile
                if(saving == null || !saving.key.equals(doing.key)) Auto.log(name, doing.what, "saves up for it, " + (int)(w / 60) + " s");
                saving = doing;
                board.works.cancel(build,"waiting for budget",false);
                say();
                doing = null;
                rest = state.tick + Math.min(w - 60 * 5, 60 * 20);
                stage = 0;
                return;
            }
            saving = null;
            since = state.tick;
            if(board.managed) board.supply.ordered(doing,speed());
            if(doing instanceof EconStep.Make m && m.upgrade!=null)
                Auto.log(name,"blueprint upgrade",m.upgrade.report());
            if(doing.item != null){
                Proof p = proofs.get(doing.item, Proof::new);
                //orders that follow each other closely can only be judged together
                if(p.orders.isEmpty()) p.before = income[doing.item.id];
                p.at = Double.MAX_VALUE;
            }
            say();
            Auto.log(name, doing.what + ", " + aim.name + " " + (hoped>=never && idle>=never ?
                "partial, no refill ETA" : clock(idle) + " → " + clock(hoped)), "asked for " + doing.plans.size + " pieces");
            stage = 9;
            board.drop(build);
            keep(board);
        }else if(stage == 9){
            Board.Need n = board.get(build);
            if(doing == null){
                stage = 0;
                return;
            }
            boolean stands = !doing.plans.contains(p -> !stands(p));
            if(!stands && state.tick - checked > 60){
                checked = state.tick;
                String who = rival(doing);
                if((who != null || busy(doing.plans)) && !begun(board)){
                    Auto.log(name, doing.what, "taken back: " + (who == null ? "somebody works there" : "somebody is at it already, " + who));
                    later.put(doing.key, (float)state.tick + leave);
                    giveUp(board);
                    rest = state.tick + 60 * 2;
                    return;
                }
                //the crew would take it if it could: when it doesn't, there may be something in the way that wasn't there before
                if(n != null && n.taken == null && n.go() && state.tick - since > 60 * 20 && state.tick - pondered > 60 * 20 && paid(core, n)){
                    pondered = state.tick;
                    String no = blocked(doing.plans);
                    if(no != null){
                        refuse(doing, "taken back, the crew can't place it: ", no);
                        giveUp(board);
                        rest = state.tick + 60 * 2;
                        return;
                    }
                }
            }
            if(stands){
                if(board.managed) board.supply.built(doing,core,since,speed(),board.works.built(build));
                //the crew ends what it has taken on by itself, and says so in the diary
                if(n != null && n.taken == null) board.drop(build);
                //it stands as ordered and is everybody's now: nothing of it will be taken down again
                if(late == null && undoing.isEmpty()) release();
                if(installed==null && doing instanceof EconStep.Make m && m.upgrade!=null)
                    installed=new EconUpgrade(m.upgrade,doing.plans,core);
                if(doing.item != null){
                    Proof p = proofs.get(doing.item, Proof::new);
                    p.promised += doing.gain();
                    p.orders.add(past.size);
                    p.joins.add(doing.joins());
                    p.at = state.tick + 60 * (90 + doing.delay);
                }
                settled = state.tick + 60 * (75 + doing.delay);
                past.add(doing.what + ", " + (int)((state.tick - since) / 60) + " s");
                doing = null;
                stage = 0;
                //the belts fill while it thinks
                rest = state.tick + 60 * 3;
            }else if(state.tick - since > 60 * 60 * 6 && (n == null || n.taken == null)){
                //nobody can or wants to; when the steward only gave the material to something else, the idea is as good as before
                if(n == null || n.go()) failed.increment(doing.key, 1);
                Auto.log(name, doing.what, "taken back, nobody took it up in six minutes" + (n == null || n.go() ? "" : ": " + n.because));
                giveUp(board);
            }
        }
    }

    /** What the step for the aim that is nearest to being paid needs and nothing brings; sets how much of it. */
    private @Nullable Item missing(CoreBuild core){
        Item best = null;
        float least = Float.MAX_VALUE;
        for(EconStep s : looked){
            if(s.item != aim && !(s.item == null && spare < 1)) continue;
            ItemSeq c = s.fail == null ? s.cost : s.lack;
            if(c == null) continue;
            float all = 0, most = 0;
            Item worst = null;
            for(ItemStack k : c){
                float miss = k.amount - free(k.item);
                if(miss <= 0) continue;
                if(chain.contains(k.item) || k.amount > core.storageCapacity){
                    all = Float.MAX_VALUE;
                    break;
                }
                all += miss;
                if(income[k.item.id] <= 1 && miss > most){
                    most = miss;
                    worst = k.item;
                }
            }
            if(worst == null || all >= least) continue;
            least = all;
            best = worst;
            need = c.get(worst);
        }
        return best;
    }

    // A failed core-attached design does not explain why an independent,
    // routed blueprint was deferred. Prefer evidence from the furthest stage.
    String blocker(Item product,Seq<EconStep> options){
        EconStep.Make waiting=null;
        String denied=null, failed=null;
        for(var s:options){
            if(s.item!=product) continue;
            if(s.fail!=null){
                if(failed==null || s instanceof EconStep.Make) failed=s.fail;
                continue;
            }
            if(!(s instanceof EconStep.Make make) || s.cost==null || s.gain()<=0) continue;
            if(!s.allowed()){
                denied="permission for "+s.mouths.size+" storage ports";
                continue;
            }
            if(waitFor(s.cost)>0){
                denied="material budget for routed blueprint";
                continue;
            }
            if(!s.loose && (s.needs<=1 || s.needs<=spare)){
                // Neither space nor power is blocking this design.
                return "routed blueprint, no improving order";
            }
            if(waiting==null || s.needs<waiting.needs || s.needs==waiting.needs && s.gain()>waiting.gain())
                waiting=make;
        }
        if(waiting!=null){
            if(IntakeReserve.enabled) Auto.board.supply.approach.pending(waiting);
            return "routed blueprint needs "+Math.round(waiting.needs)+"/s power, spare "+Math.round(spare)+"/s";
        }
        return denied!=null?denied:failed!=null?failed:"no improving plan";
    }

    /** Rerank only surveyed direct supplies. Never transfer the old
     * product's score, authority, budget, or an existing site to a new one. */
    private boolean redirect(Board board,CoreBuild core){
        if(!SupplyRelief.enabled || !board.managed || !builds() || goal!=null || feed!=null ||
            chain.size!=1 || wish!=null || board.works.get(build)!=null || aim!=now ||
            !board.supply.goals.contains(g->g.item()==now)) return false;
        for(var g:board.supply.goals){
            if(g.item()==now || !board.supply.available(g,core) || board.recovery.waiting(g.item())) continue;
            var alternatives=new Seq<Plot>();
            for(var k:looked) if(k.item==g.item() && k.fail==null && k.allowed() && !k.loose &&
                k.cost!=null && k.gain()>0 && k.plans.any()) alternatives.add(new Plot(k));
            if(alternatives.isEmpty()) continue;
            var old=aim;
            float prior=need;
            float wait;
            try{
                aim=g.item();
                need=g.target();
                wait=time(new Plot(),core);
                for(var p:alternatives) p.time=time(p,core);
            }finally{
                aim=old;
                need=prior;
            }
            if(!alternatives.contains(p->p.time<wait*(1f-worth) || p.relief>0)) continue;
            Auto.log("strategy","redirect",now.name+" -> "+g.item().name+" after scoring");
            board.supply.delay(now,25,"no improving score");
            now=aim=g.item();
            until=need=g.target();
            chain.set(0,aim);
            plots=alternatives;
            alone=idle=wait;
            choose();
            stage=5;
            return true;
        }
        return false;
    }

    void choose(){
        best = plots.min(p -> p.time);
        EconStep q = best == null || best.time >= idle * (1f - worth) ? null : best.steps.find(o -> !o.allowed());
        var eligible=plots.select(p->p.allowed() && (q==null || spares(p.steps.first(),q)));
        free=ProductionStrategy.choose(eligible,aim,idle,Auto.board.managed && installed==null);
        if(SupplyRelief.enabled && idle>=never && (free==null || free.time>=never))
            for(Plot p:eligible) if(p.relief>0 && (free==null || p.relief>free.relief)) free=p;
        if(trace != null){
            Seq<Plot> l = plots.copy();
            l.sort(p -> p.time);
            for(int i = 0; i < Math.min(8, l.size); i++) trace.get(clock(l.get(i).time) + (l.get(i).allowed() ? " " : " ask ") + l.get(i).steps.toString(" + ", o -> o.what + " for " + o.cost.toString().replace("\n", " ") + (o.loose ? " loose" : "")));
            for(EconStep k : looked) if(k.fail != null) trace.get("no " + k.key + ": " + k.fail);
        }
    }

    /** Keeps what it asked for on the board. */
    private void keep(Board board){
        if(doing != null && stage == 9){
            boolean stands = !doing.plans.contains(p -> !stands(p));
            if(!stands){
                BuildPlan p = doing.plans.first();
                Board.Need n = board.post(name, build, Board.Kind.BUILD, p.x, p.y, board.works.urgency(build), lasts, doing.what);
                if(n.plans.isEmpty()) n.plans.addAll(doing.plans);
                board.works.posted(build);
                //prices change, so the offer is made anew every time; what the book can't put a figure on goes by its urgency
                float brings = (doing.item == null ? 0 : Book.flow(doing.item, doing.gain())) + (doing.gives > 0 ? Book.power(doing.gives) : 0);
                n.bid(brings > 0 ? brings : -1).draws(doing.needs > 1 ? doing.needs : 0).grid(doing.needs > 1 ? hub : null);
            }
        }
        if(wish != null){
            Point2 m = wish.mouths.first();
            board.post(name, ask, Board.Kind.TELL, m.x, m.y, 30, lasts, "may I use the core for " + wish.asks.toString(" and ") + "? " + wish.what + " (auto econ yes)");
        }
    }

    /** While somebody may still answer, the price of what it asks for isn't spent on something else: the last copper for the copper drills is worth more than one more drill. */
    private boolean spares(EconStep s, EconStep q){
        if(wish != null && state.tick - wished > 60 * 120) return true;
        for(ItemStack k : q.cost) if(free(k.item) >= k.amount && free(k.item) - s.cost.get(k.item) < k.amount) return false;
        return true;
    }

    /** tick of the first of the questions that are open since then */
    private double wished;

    private void question(Plot p){
        EconStep s = p.steps.find(o -> !o.allowed());
        if(wish == null) wished = state.tick;
        //one question at a time, and the same one as long as it can still be done
        if(wish != null && fits(wish)) return;
        wish = s;
    }

    private boolean fits(EconStep s){
        if(Auto.board.managed) return Auto.board.clearance.inspect(s.plans,new Seq<>())==null;
        return !s.plans.contains(b -> Plan.whyNot(b.block, b.x, b.y, b.rotation, null, name) != null);
    }

    /** What stands in the way, or is meant to: the ground was read some seconds ago, somebody may have asked for the same spot since. */
    private @Nullable String taken(EconStep s, Board board){
        if(board.managed) return board.clearance.inspect(s.plans,new Seq<>());
        for(BuildPlan p : s.plans){
            String bad = Plan.whyNot(p.block, p.x, p.y, p.rotation, null, name);
            if(bad != null) return bad;
            Board.Need his = board.claimed(p.block, p.x, p.y, name);
            if(his != null) return p.block.name + "@" + p.x + "," + p.y + " is meant for " + his.by + ": " + his.what;
        }
        return null;
    }

    private void refuse(EconStep s, String how, String why){
        if(s.at == null || !barred.add(s.at)) failed.increment(s.key, 1);
        refused.put(s.item == null ? aim : s.item, s.what + ": " + why);
        Auto.log(name, s.what, how + why);
    }

    /** Whether something armed could be at the core within half a minute, and nothing there would shoot at it. */
    private static boolean bare(CoreBuild core){
        if(View.turrets(player.team().data()).any()) return false;
        //what waves bring has no core, and so isn't among the active ones
        for(var d : state.teams.present) if(d.team != player.team() && d.team != Team.derelict)
            for(Unit u : d.units) if(!u.spawnedByCore && u.type.canAttack && u.type.hasWeapons() && u.dst(core) < u.speed() * 60 * 30) return true;
        return false;
    }

    /** What builds on the board still have to take out of the core, whoever asked for them. */
    int promised(Item i){
        return i.id < promised.length ? promised[i.id] : 0;
    }

    /** What the core holds and nobody has been promised. */
    int left(Item i){
        CoreBuild core = player.team().core();
        return core == null ? 0 : Math.max(0, core.items.get(i) - promised(i));
    }

    /** What the book keeps back for repairs, ammunition and goals: the crew doesn't begin anything that would go below. */
    private int kept(Item i){
        if(state.rules.infiniteResources) return 0;
        int n = Book.floor(i) + Book.kept.get(i) + Book.commissioning.get(i);
        return bare ? Math.max(n, player.team().core().items.get(i) / 2) : n;
    }

    /** All that new plans may count on. */
    int free(Item i){
        return Math.max(0, left(i) - kept(i));
    }

    /** Whether the crew has all it wants to see in the core before it begins. */
    private boolean paid(CoreBuild core, Board.Need n){
        if(!state.rules.infiniteResources) for(ItemStack s : Judge.cost(n)) if(core.items.get(s.item) - kept(s.item) < s.amount) return false;
        return true;
    }

    /** Why the crew leaves an order alone, by the same questions it asks itself; null when it is only a matter of time. */
    private @Nullable String blocked(Seq<BuildPlan> plans){
        Seq<BuildPlan> open = plans.select(p -> !stands(p)), ok = new Seq<>();
        for(BuildPlan p : open){
            Slice.breathe();
            String no = Plan.whyNot(p.block, p.x, p.y, p.rotation, ok, name);
            if(no != null) return p.block.name + "@" + p.x + "," + p.y + ": " + no;
            ok.add(p);
        }
        return open.isEmpty() ? null : Flow.jam(open, new Seq<>());
    }

    private void promises(){
        int[] n = new int[content.items().size];
        for(Board.Need b : Auto.board.all(Board.Kind.BUILD)) for(BuildPlan p : b.plans){
            Building o = world.build(p.x, p.y);
            if(p.breaking || p.block == null || stands(p)) continue;
            //what is half up is half paid
            float left = o instanceof ConstructBuild c && c.team==player.team() && c.current==p.block && !c.activeDeconstruct ? 1f-c.progress : 1f;
            for(ItemStack s : p.block.requirements) n[s.item.id] += Math.round(s.amount * state.rules.buildCostMultiplier * left);
        }
        promised = n;
    }

    private void measure(CoreBuild core){
        if(stock != null && state.tick - lastStock < 60) return;
        int n = content.items().size;
        if(stock == null || stock.length != n){
            stock = new int[n];
            for(int i = 0; i < n; i++) stock[i] = core.items.get(i);
            lastStock = state.tick;
            settled = state.tick + 60 * 45;
            more = new float[n];
            taken = new float[n];
            income = new float[n];
            return;
        }
        if(flow == null) flow = new float[n];
        if(ring == null){
            ring = new int[60][n];
            secs = new float[60];
        }
        boolean pays = Groups.unit.contains(u -> u.team == player.team() && u.activelyBuilding());
        int k = second++ % 60;
        secs[k] = pays ? 0 : (float)(state.tick - lastStock) / 60f;
        lastStock = state.tick;
        for(int i = 0; i < n; i++){
            int now = core.items.get(i);
            ring[k][i] = now - stock[i];
            stock[i] = now;
        }
        promises();
        float calm = calm();
        if(calm >= 20) for(int i = 0; i < n; i++){
            int sum = 0, drops = 0;
            for(int j = 0; j < 60; j++) if(secs[j] > 0 && ring[j][i] < 0) drops++;
            //now and then a lot in one go is somebody paying for something, not a leak
            float time = 0;
            for(int j = 0; j < 60; j++) if(secs[j] > 0 && (drops >= 10 || ring[j][i] >= 0)){
                sum += ring[j][i];
                time += secs[j];
            }
            flow[i] = time <= 0 ? 0 : sum * 60f / time;
        }
        if(calm >= 45) for(var e : proofs) if(state.tick > e.value.at) prove(e.key, e.value);
    }

    /** Seconds of the last minute in which nobody built. */
    private float calm(){
        float n = 0;
        if(secs != null) for(float f : secs) n += f;
        return n;
    }

    /** Did what was built bring what it promised? A belt that took next to nothing more is left alone for a while. */
    private void prove(Item i, Proof p){
        if(p.orders.isEmpty()) return;
        CoreBuild core = player.team().core();
        boolean full = core.items.get(i) >= core.storageCapacity;
        String s = i.name + " " + Budget.amount(p.before) + " → " + (full ? "full" : Budget.amount(flow[i.id]) + "/min") + ", promised +" + Budget.amount(p.promised) + (p.orders.size > 1 ? " by " + p.orders.size + " orders" : "");
        int last = p.orders.peek();
        if(last < past.size) past.set(last, past.get(last) + ": " + s);
        Auto.log(name, s, "counted");
        if(!full && flow[i.id] - p.before < p.promised * 0.5f) for(int k = 0; k < p.joins.size; k++) if(p.joins.get(k) != -1) packed.put(p.joins.get(k), (int)state.tick + 60 * 60 * 10);
        p.orders.clear();
        p.joins.clear();
        p.promised = 0;
        p.at = Double.MAX_VALUE;
    }

    /** What really comes in: the lines as they settle, and what units and hands bring on top. */
    private void learn(CoreBuild core){
        boolean settledFlow=state.tick>settled && calm()>=20;
        for(int i = 0; i < income.length; i++){
            //while new belts still fill, or somebody builds all the time, the count says nothing
            boolean full=core.items.get(i)>=core.storageCapacity;
            if(settledFlow || full){
                float d = full ? 0 : ProductionLedger.correction(model.core[i],flow[i]);
                more[i] = Math.max(0, d);
                taken[i] = Math.max(0,-d);
            }
            income[i] = model.core[i] + more[i] - taken[i];
        }
        PowerGraph main = null;
        hub = null;
        float most = 1f;
        for(EconBooks.Mach m : books.machs.values()) if(m.full != null && m.full.power > 0 && m.b.isValid() && m.b.power != null && m.b.power.graph != main){
            float made = EconSite.made(m.b.power.graph);
            if(made > most){
                most = made;
                main = m.b.power.graph;
                hub = m.b;
            }
        }
        spare = main == null ? 0 : EconSite.spare(main);
    }

    /** Whether whatever comes in is taken out again at once. */
    boolean thirsty(Item i){
        return taken[i.id] > 60 && left(i) < player.team().core().storageCapacity * 0.01f && income[i.id] < taken[i.id] * 0.2f;
    }

    /** Settles on an item and a number for this round. */
    private void aimAt(CoreBuild core){
        now = goal;
        Board board=Auto.board;
        if(board.managed && goal==null && feed==null && board.shortOf!=null &&
            !board.recovery.waiting(board.shortOf) && core.items.get(board.shortOf)<board.target){
            now=board.shortOf;
            until=Math.min(board.target,core.storageCapacity);
            wanted=true;
            return;
        }
        if(goal != null) until = pace > 0 ? core.items.get(goal) + pace * 10 : amount > 0 ? amount : core.storageCapacity * 0.5f;
        if(goal != null && pace <= 0 && core.items.get(goal) >= until || goal != null && pace > 0 && income[goal.id] >= pace) now = null;
        if(feed != null){
            EconRate r = feed instanceof Block b ? EconRate.of(b, 1f, null, 0, false) : null;
            float worst = Float.MAX_VALUE;
            for(Item i : content.items()){
                float need = r != null ? -r.item[i.id] : 0;
                if(r != null && feed instanceof Block b && need <= 0) for(ItemStack s : b.requirements) if(s.item == i) need = s.amount;
                if(feed instanceof mindustry.type.UnitType u) for(ItemStack s : u.getTotalRequirements()) if(s.item == i) need = s.amount;
                if(need <= 0) continue;
                float have = income[i.id] / need + core.items.get(i) / need * 0.1f;
                if(have < worst){
                    worst = have;
                    now = i;
                    until = core.items.get(i) + need * 10;
                }
            }
        }
        wanted = now != null;
        if(now != null) until = Math.min(until, core.storageCapacity);
        if(now != null || goal != null && pace <= 0 && amount == 0 && core.items.get(goal) < core.storageCapacity / 2) return;
        // Negative net flow still comes before discretionary upgrades.
        float soon = Float.MAX_VALUE;
        for(Item i : content.items()){
            int have = core.items.get(i);
            if(i == Items.sand || i == Items.scrap || i == Items.sporePod || have >= core.storageCapacity * 0.5f || dull.get(i, 0f) > state.tick ||
                board.managed && (board.recovery.waiting(i) || board.supply.get(i).commissioning>state.tick)) continue;
            float net = income[i.id];
            //only what this base knows at all
            if(net <= 0 && have == 0 && model.core[i.id] <= 0) continue;
            float left = net < 0 ? have / -net : 1000f + have * 1000f / core.storageCapacity;
            if(left < soon){
                soon = left;
                now = i;
                until = Math.min(core.storageCapacity, Math.max(have * 2, core.storageCapacity * 0.5f));
            }
        }
        if(goal==null && feed==null && board.managed && board.canExpand() && installed==null &&
            (now==null || income[now.id]>=0) && state.rules.schematicsAllowed && reader==null){
            Item upgrade=ProductionStrategy.opportunity(this,core,dull);
            if(upgrade!=null){
                now=upgrade;
                until=core.storageCapacity*.5f;
            }
        }
    }

    // ---- ideas ----

    /** Steps that could give more of an item. */
    void ideas(Item i, CoreBuild core){
        if(!asked.add(i)) return;
        Seq<EconModel.Pool> todo = model.pools.select(p -> p.item == i && p.cap > 0), seen = new Seq<>();
        Seq<EconBooks.Mach> dark = new Seq<>();
        for(int k = 0; k < todo.size && k < 40; k++){
            EconModel.Pool p = todo.get(k);
            if(seen.contains(p, true)) continue;
            seen.add(p);
            for(EconModel.Unit u : model.units) if(u.out.contains(p, true) && u.mach != null){
                if(u.mach.lost[EconBooks.POWER] > 0.5f && u.mach.full.power < 0) dark.add(u.mach);
                for(int j = 0; j < u.in.size; j++){
                    EconModel.Pool q = u.in.get(j);
                    if(q.met < 0.95f && !q.fromCore){
                        add(new EconStep.Mine(this, q.item, q.line, Math.max(60, (q.demand - q.supply) * 1.05f), false));
                        todo.add(q);
                    }
                }
            }
        }
        if(dark.any()) groups(i, dark);
        //more of the ore itself
        if(diggable(i)){
            Seq<EconBooks.Line> into = books.lines.select(l -> l.item == i && l.into.any() && !l.mixed && packed.get(Point2.pack(l.into.first().x, l.into.first().y), 0) < state.tick);
            into.sort(l -> l.gives - l.cap());
            for(int k = 0; k < Math.min(2, into.size); k++) if(into.get(k).cap() > into.get(k).gives + 60) add(new EconStep.Mine(this, i, into.get(k), into.get(k).cap() - into.get(k).gives, false));
            //sand only stops the core's belts, nothing is built from it
            if(i != Items.sand){
                add(new EconStep.Mine(this, i, null, 600, false));
                add(new EconStep.Mine(this, i, null, 600, true));
                add(new EconStep.Mine(this, i, null, 600, 1f));
                if(into.any() && into.first().cap() > into.first().gives + 60) add(new EconStep.Mine(this, i, into.first(), into.first().cap() - into.first().gives, true));
            }
        }
        Seq<EconPrint> l = new Seq<>();
        if(!state.rules.schematicsAllowed) return;
        for(EconPrint p : prints.values()) if(p.read && p.rate.item[i.id] > 20) l.add(p);
        l.sort(p -> guess(p, i, core));
        // An integrated design can run even if all nearby ore is already
        // spoken for. Give the best such option its own feasibility check.
        if(Auto.board.managed){
            // Never spend the entire search budget on high-output designs
            // that must touch an already crowded core.
            var compact=l.select(p->p.trouble==null && p.dry() && !p.in.isEmpty() &&
                p.out.contains(q->q.item==i) && guess(p,i,core)<never);
            compact.sort(p->p.effort+waitFor(price(p)));
            for(int j=0;j<Math.min(2,compact.size);j++) add(new EconStep.Make(this,compact.get(j),i));
            EconPrint self=l.find(p->p.trouble==null && p.dry() && p.in.isEmpty() &&
                p.out.contains(q->q.item==i) && guess(p,i,core)<never);
            if(self!=null) add(new EconStep.Make(this,self,i));
        }
        int n = 0;
        for(EconPrint p : l){
            Slice.breathe();
            if(n >= 5) break;
            if(guess(p, i, core) >= never) break;
            boolean alloy = i == Items.surgeAlloy;
            if(spare < -p.rate.power) watts(core);
            if(p.trouble == null && p.dry() && p.out.contains(q -> q.item == i)) add(new EconStep.Make(this, p, i));
            //the sides of the core are kept for alloy, anything else has to ask
            else if(p.atCore && p.dry()) add(new EconStep.Attach(this, p, i, alloy));
            else continue;
            n++;
        }
    }

    /** Blueprints that make power, for the ones that need more than there is. */
    private void watts(CoreBuild core){
        if(powered || !state.rules.schematicsAllowed) return;
        powered = true;
        Seq<EconPrint> l = new Seq<>();
        for(EconPrint p : prints.values()) if(p.read && p.rate.power > 100 && p.trouble == null && p.dry() && !p.cost.toSeq().contains(s -> s.amount * state.rules.buildCostMultiplier > core.storageCapacity)) l.add(p);
        l.sort(p -> (waitFor(price(p)) + p.effort * state.rules.buildCostMultiplier / speed() + 3600f) / p.rate.power);
        for(int k = 0; k < Math.min(4, l.size); k++) add(new EconStep.Make(this, l.get(k), null));
    }

    private static ItemSeq price(EconPrint p){
        ItemSeq c = new ItemSeq();
        for(ItemStack s : p.cost) c.add(s.item, Math.round(s.amount * state.rules.buildCostMultiplier));
        return c;
    }

    void add(EconStep s){
        if(failed.get(s.key, 0) < 2 && later.get(s.key, 0f) < state.tick && !steps.contains(o -> o.key.equals(s.key))) steps.add(s);
    }

    /** One wire job for machines that stand together. */
    private void groups(Item i, Seq<EconBooks.Mach> dark){
        Seq<EconBooks.Mach> left = new Seq<>(dark);
        for(int n = 0; n < 3 && left.any(); n++){
            EconBooks.Mach a = left.first();
            Seq<EconBooks.Mach> g = left.select(m -> m.b.within(a.b, 20 * tilesize) && EconSite.spare(m.b.power.graph) < 0);
            left.removeAll(g);
            left.remove(a, true);
            if(g.any()) add(new EconStep.Wire(this, i, g));
        }
    }

    private boolean diggable(Item i){
        for(byte b : ground.ore) if(b == i.id + 1) return true;
        return false;
    }

    /**
     * Who is about to bring more of the same: a wish that is open, or an order that puts up what makes it. Two at once would
     * pay twice for it. What was shot away and only goes back up doesn't count.
     */
    private @Nullable String rival(EconStep s){
        return rival(s.item, s.gives);
    }

    private @Nullable String rival(Item item){
        return rival(item, 0);
    }

    private @Nullable String rival(@Nullable Item item, float gives){
        if(item != null) for(Goal g : Goal.open.values()) if(g.item == item && !g.paused) return "for " + g.key;
        for(Board.Need n : Auto.board.all(Board.Kind.BUILD)) if(!n.by.equals(name) && n.plans.contains(p -> brings(p, item, gives))) return n.by + ": " + n.what;
        return null;
    }

    private static boolean brings(BuildPlan p, @Nullable Item item, float gives){
        Block b = p.block;
        if(p.breaking || b == null || !(item == null ? gives > 0 && b instanceof PowerGenerator : b instanceof Drill d ? EconFlow.digs(d, p.x, p.y) == item : b instanceof GenericCrafter c && c.outputItems != null && Structs.contains(c.outputItems, o -> o.item == item))) return false;
        if(stands(p)) return false;
        for(Teams.BlockPlan l : player.team().data().plans) if(l.x == p.x && l.y == p.y && l.block == b) return false;
        return true;
    }

    /** Rough time to the goal, to look at the promising ones first. */
    private float guess(EconPrint p, Item i, CoreBuild core){
        for(ItemStack s : p.cost) if(s.amount * state.rules.buildCostMultiplier > core.storageCapacity) return never;
        float out=ProductionLoad.output(p,i,EconBooks.carries(EconStep.belt(9999)));
        //somebody has to make that power first
        out *= spare < -p.rate.power ? 0.5f : 1f;
        float wait=waitFor(price(p));
        // A missing building material may itself be the next production
        // goal. Rank that design last but keep it for hurdle() to inspect.
        if(out<=0) return never;
        return (wait + p.effort * state.rules.buildCostMultiplier / speed()) / 3600f + (until - core.items.get(i)) / Math.max(1, income[i.id] + out);
    }

    /** The item that costs the best steps the most waiting and isn't being looked after yet. */
    private @Nullable Item hurdle(CoreBuild core){
        ObjectFloatMap<Item> wait = new ObjectFloatMap<>();
        for(EconStep s : steps){
            if(s.fail != null) continue;
            Item worst = null;
            float most = 60 * 60;
            for(ItemStack c : s.cost){
                float t = wait(c.item, c.amount, core);
                if(t > most){
                    most = t;
                    worst = c.item;
                }
            }
            if(worst != null && !asked.contains(worst)) wait.increment(worst, 0, 1);
        }
        Item best = null;
        for(var e : wait) if(best == null || e.value > wait.get(best, 0)) best = e.key;
        return best;
    }

    // ---- the sum ----

    /** ticks until the core holds this much */
    private float wait(Item i, float n, CoreBuild core){
        return ProductionBudget.ticks(ProductionBudget.minutes(n,left(i),kept(i),core.storageCapacity,income[i.id],false));
    }

    /** What the core never gets together for a step, null when it does. */
    @Nullable String lacks(EconStep s){
        CoreBuild core = player.team().core();
        if(state.rules.infiniteResources || s.cost == null) return null;
        for(ItemStack c : s.cost) if(wait(c.item, c.amount, core) >= never) return c.amount > core.storageCapacity ? c.amount + " " + c.item.name + " is more than the core holds" : (c.amount - free(c.item)) + " " + c.item.name + " missing and none comes in";
        return s.needs > 1 && spare < s.needs ? "needs " + Budget.amount(s.needs) + "/s power, the grid has " + Budget.amount(Math.max(0, spare)) + " to spare" : null;
    }

    float waitFor(ItemSeq c){
        if(state.rules.infiniteResources) return 0;
        float t = 0;
        for(ItemStack s : c) t = Math.max(t, wait(s.item, s.amount, player.team().core()));
        for(ItemStack s : c) if(!ProductionBudget.retained(s.amount,left(s.item),kept(s.item),income[s.item.id],t/3600f)) return never;
        return t;
    }

    /** How fast the own unit builds, as a share of a plain builder. */
    float speed(){
        float s = player.dead() ? ((CoreBlock)player.team().core().block).unitType.buildSpeed : player.unit().type.buildSpeed;
        return Math.max(0.1f, s * state.rules.buildSpeed(player.team()));
    }

    /** How many of these the core can pay for now, with something left for the belts. */
    int now(Block b, float minutes){
        if(state.rules.infiniteResources) return 99;
        float n = 99;
        for(ItemStack s : b.requirements) n = Math.min(n, (free(s.item) + Math.max(0, income[s.item.id]) * minutes) * 0.7f / Math.max(1f, s.amount * state.rules.buildCostMultiplier));
        return (int)n;
    }

    boolean payable(Block b){
        for(ItemStack s : b.requirements) if(free(s.item) < s.amount * 1.2f * state.rules.buildCostMultiplier && income[s.item.id] <= 1) return false;
        return true;
    }

    private float rejected(Plot p,String reason,Item material){
        if(IndustryWindow.trace && Auto.board.managed && p.steps.size==1 &&
            p.steps.first() instanceof EconStep.Make k && k.item==aim)
            Auto.log("strategy","reject",aim.name+" "+reason+" "+material.name+
                " left="+left(material)+" keep="+kept(material)+" cost="+k.cost.get(material));
        return never;
    }

    /** Minutes until the goal is reached when these are built one after the other, each as soon as the core can pay. */
    private float time(Plot p, CoreBuild core){
        p.relief=0;
        int n = content.items().size;
        float[] s = new float[n], r = income.clone();
        for(int i = 0; i < n; i++) s[i] = left(content.item(i));
        float t = 0, grid = spare;
        EconModel m = null;
        if(p.steps.any()){
            IntSet groups = new IntSet();
            for(EconStep k : p.steps) k.touches(model, groups);
            m = model.part(groups);
        }
        for(EconStep k : p.steps){
            Slice.breathe();
            if(k.needs > 1 && grid < k.needs || k.loose && k == p.steps.first()) return rejected(p,"power",aim);
            grid += k.gives - k.needs;
            float wait = 0;
            if(!state.rules.infiniteResources) for(ItemStack c : k.cost){
                wait = Math.max(wait,ProductionBudget.minutes(c.amount,s[c.item.id],kept(c.item),
                    core.storageCapacity,r[c.item.id],k!=p.steps.first()));
                if(wait>=never) return rejected(p,"price",c.item);
            }
            BuildPlan a = k.plans.first();
            float work = EconRate.effort(k.plans) / speed() / 3600f + Mathf.dst(a.drawx(), a.drawy(), core.x, core.y) / 2.7f / 3600f;
            //every further step has to be thought over and asked for
            float all = Math.max(k == p.steps.first() ? 0 : 0.5f, wait);
            if(r[aim.id] > 0 && s[aim.id] + r[aim.id] * all >= need) return t + (need - s[aim.id]) / r[aim.id];
            if(!state.rules.infiniteResources) for(ItemStack c:k.cost)
                if(!ProductionBudget.retained(c.amount,s[c.item.id],kept(c.item),r[c.item.id],all))
                    return rejected(p,"margin",c.item);
            for(int i = 0; i < n; i++) s[i] = Mathf.clamp(s[i] + r[i] * all,0,core.storageCapacity);
            if(!state.rules.infiniteResources) for(ItemStack c : k.cost) s[c.item.id] -= c.amount;
            for(int i = 0; i < n; i++) s[i] = Mathf.clamp(s[i] + r[i] * work, 0, core.storageCapacity);
            t += all + work;
            k.apply(m);
            m.settle();
            for(int i = 0; i < n; i++){
                float d = m.core[i] - model.core[i], was = r[i];
                //who takes everything there is takes this too
                // Continuous actual withdrawals already reduce income. Do not
                // discard a new supplier just because its first batch is needed.
                if(d > 0 && thirsty(content.item(i)) && !Auto.board.managed) d = 0;
                r[i] = income[i] + d;
                s[i] -= Math.max(0, r[i] - was) * k.delay / 60f;
            }
        }
        float miss = need - s[aim.id];
        if(SupplyRelief.enabled && Auto.board.managed && goal==null && feed==null &&
            chain.size==1 && miss>0 && r[aim.id]<=.5f && p.steps.size==1 &&
            p.steps.first() instanceof EconStep.Make k && k.item==aim && k.allowed() &&
            !state.rules.infiniteResources && waitFor(k.cost)==0){
            var quote=SupplyPlan.quote(k,speed());
            float first=t+(quote.startup()+quote.transit())/60;
            float added=Math.min(k.gain(),r[aim.id]-income[aim.id]);
            float horizon=SupplyRelief.horizon();
            p.relief=SupplyRelief.value(left(aim),kept(aim),k.cost.get(aim),
                -income[aim.id],added,first,horizon);
            // Avoid trading this shortage for a new deficit of another
            // input shared with an established consumer.
            for(int i=0;i<n && p.relief>0;i++) if(i!=aim.id && r[i]<income[i] && r[i]<0 &&
                s[i]+r[i]*Math.max(0,horizon-t)<kept(content.item(i))) p.relief=0;
            if(IndustryWindow.trace) Auto.log("strategy","score",aim.name+" net="+Math.round(income[aim.id])+
                " delta="+Math.round(added)+" first="+Math.round(first*60)+"s credit="+Math.round(p.relief));
        }
        return miss <= 0 ? t : r[aim.id] <= 0.5f ? never : Math.min(never, t + miss / r[aim.id]);
    }

    /** What got worse on the belts, null when nothing did. */
    @Nullable String harm(EconStep doing){
        ObjectSet<String> old = new ObjectSet<>();
        for(EconFlow.Meeting m : books.flow.meetings()) old.add(m.toString());
        for(EconFlow.Jam j : books.flow.jams()) old.add(j.at + ":" + j.stuck);
        //what goes on in the rest of the factory changes from one look to the next and has nothing to do with it: only where its own things get to counts
        boolean[] ours = reached(after);
        CoreBuild core = player.team().core();
        //something the core never had may come out of it again anywhere
        long first = doing.item != null && core != null && !core.items.has(doing.item) ? EconFlow.bit(doing.item) : 0;
        for(EconFlow.Meeting m : after.meetings()) if((ours[m.at.at] || ((m.carries | m.adds) & first) != 0) && !old.contains(m.toString())) return "mixes: " + m;
        for(EconFlow.Jam j : after.jams()) if((ours[j.at.at] || (j.stuck & first) != 0) && !old.contains(j.at + ":" + j.stuck)) return "jams: " + j;
        return null;
    }

    /** By place in the list: what an order puts up, and all that something from there flows on to, as far as the core. */
    private static boolean[] reached(EconFlow f){
        int n = f.nodes.size;
        boolean[] r = new boolean[n];
        IntSeq[] to = new IntSeq[n];
        IntSeq open = new IntSeq();
        for(int i = 0; i < n; i++){
            EconFlow.Node o = f.nodes.get(i);
            o.at = i;
            if(o.fresh){
                r[i] = true;
                open.add(i);
            }
        }
        for(int i = 0; i < n; i++){
            Slice.breathe();
            for(EconFlow.Node o : f.nodes.get(i).from){
                if(to[o.at] == null) to[o.at] = new IntSeq(4);
                to[o.at].add(i);
            }
        }
        while(!open.isEmpty()){
            Slice.breathe();
            int i = open.pop();
            if(to[i] == null || f.nodes.get(i).block instanceof CoreBlock || f.nodes.get(i).build instanceof StorageBlock.StorageBuild b && b.linkedCore != null) continue;
            for(int k = 0; k < to[i].size; k++){
                int t = to[i].get(k);
                if(r[t]) continue;
                r[t] = true;
                open.add(t);
            }
        }
        return r;
    }

    // ---- where lines can end ----

    Seq<Building> stores(){
        CoreBuild core = player.team().core();
        Seq<Building> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b == core || b instanceof StorageBlock.StorageBuild s && s.linkedCore == core) l.add(b);
        return l;
    }

    /** Where the main grid can be tapped. */
    Seq<Point2> grid(){
        Seq<Point2> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b.power != null && b.power.graph == main() && b.block instanceof PowerNode) l.add(new Point2(b.tile.x, b.tile.y));
        while(l.size > 60) for(int i = l.size - 1; i >= 0; i -= 2) l.remove(i);
        return l.isEmpty() ? sides() : l;
    }

    Seq<Point2> sides(){
        Seq<Point2> l = new Seq<>();
        for(Building b : stores()) l.add(new Point2(b.tile.x, b.tile.y));
        return l;
    }

    /** Free tiles beside the core and what belongs to it. */
    Ends mouths(Item item){
        Ends e = new Ends();
        float most = EconBooks.carries(EconStep.belt(9999));
        if(CoreHub.on && Auto.board.managed) return CoreHub.mouths(ground,item,most);
        for(Building b : stores()) around(b, (x, y, d) -> {
            int i = x + y * ground.w;
            if(ground.free[i] && (ground.beside[i] & EconGround.SPILL) == 0 && (ground.dumps[i] & ~EconFlow.bit(item)) == 0) e.add(x, y, d, most);
        });
        return e;
    }

    interface Side{
        void at(int x, int y, int d);
    }

    /** Every tile that touches a building, with the direction towards it. */
    private void around(Building b, Side s){
        int x0 = Plan.lo(b.block, b.tile.x), x1 = Plan.hi(b.block, b.tile.x), y0 = Plan.lo(b.block, b.tile.y), y1 = Plan.hi(b.block, b.tile.y);
        for(int x = x0; x <= x1; x++){
            if(ground.in(x, y0 - 1)) s.at(x, y0 - 1, 1);
            if(ground.in(x, y1 + 1)) s.at(x, y1 + 1, 3);
        }
        for(int y = y0; y <= y1; y++){
            if(ground.in(x0 - 1, y)) s.at(x0 - 1, y, 0);
            if(ground.in(x1 + 1, y)) s.at(x1 + 1, y, 2);
        }
    }

    /** Free tiles from which a belt can run into a line, where it still has room all the way to its end. */
    Ends joins(EconBooks.Line l, float least){
        Ends e = new Ends();
        ObjectMap<EconFlow.Node, Float> load = new ObjectMap<>(), room = new ObjectMap<>();
        ObjectMap<EconFlow.Node, Seq<EconFlow.Node>> to = new ObjectMap<>();
        long bit = EconFlow.bit(l.item);
        for(EconFlow.Node n : l.nodes) for(int j = 0; j < n.from.size; j++) if((n.fromItems.get(j) & bit) != 0) to.get(n.from.get(j), Seq::new).add(n);
        for(EconBooks.Mach m : l.makers){
            Slice.breathe();
            EconFlow.Node a = books.flow.at(m.b.tile.x, m.b.tile.y);
            if(a == null) continue;
            float r = m.full.item[l.item.id] * Math.max(m.work, 1f - m.lost[EconBooks.POWER] - m.lost[EconBooks.DRY]);
            ObjectSet<EconFlow.Node> seen = new ObjectSet<>();
            Seq<EconFlow.Node> open = Seq.with(a);
            for(int k = 0; k < open.size && k < 600; k++){
                Seq<EconFlow.Node> next = to.get(open.get(k));
                if(next != null) for(EconFlow.Node n : next) if(seen.add(n)){
                    load.put(n, load.get(n, 0f) + r);
                    open.add(n);
                }
            }
        }
        for(EconFlow.Node n : l.nodes){
            Slice.breathe();
            if(!(n.block instanceof Conveyor) || n.items != bit || n.build == null) continue;
            float r = roomAt(n, to, load, room, 0);
            if(r < least) continue;
            for(int d = 0; d < 4; d++){
                if(d == (n.rot + 2) % 4) continue;
                int x = n.x - Geometry.d4x(d), y = n.y - Geometry.d4y(d);
                if(!ground.in(x, y)) continue;
                int i = x + y * ground.w;
                if(!ground.free[i] || (ground.dumps[i] & ~bit) != 0) continue;
                //beside no other line than this one
                boolean only = true;
                for(int k = 0; k < 4; k++){
                    EconFlow.Node o = books.flow.at(x + Geometry.d4x(k), y + Geometry.d4y(k));
                    if(o != null && o != n && EconFlow.carrier(o.block) && !l.nodes.contains(o, true)) only = false;
                }
                if(only && (!CoreHub.on || !Auto.board.managed || CoreHub.feed(l,n.build,x,y,d))) e.add(x, y, d, r);
            }
        }
        return e;
    }

    private float roomAt(EconFlow.Node n, ObjectMap<EconFlow.Node, Seq<EconFlow.Node>> to, ObjectMap<EconFlow.Node, Float> load, ObjectMap<EconFlow.Node, Float> room, int depth){
        Float known = room.get(n);
        if(known != null) return known;
        float r = EconBooks.carries(n.block) - load.get(n, 0f);
        room.put(n, r);
        Seq<EconFlow.Node> next = to.get(n);
        if(next != null && depth < 400) for(EconFlow.Node o : next) r = Math.min(r, roomAt(o, to, load, room, depth + 1));
        room.put(n, r);
        return r;
    }

    /** Unloaders that could stand beside the core for one item, turned the way the belt leaves them. */
    Seq<BuildPlan> taps(Item item, EconGround.Over over){
        Block un = null;
        for(Block b : content.blocks()) if(b instanceof Unloader && Plan.available(b) == null && (un == null || b.buildTime < un.buildTime)) un = b;
        Seq<BuildPlan> l = new Seq<>();
        if(un == null) return l;
        Block u = un;
        for(Building b : stores()) around(b, (x, y, d) -> {
            int i = x + y * ground.w, k = Point2.pack(x, y);
            if(!ground.free[i] || (ground.beside[i] & EconGround.BELT) != 0 || ground.dumps[i] != 0 || over.taken.contains(k) || over.beside.contains(k)) return;
            int out = (d + 2) % 4, nx = x + Geometry.d4x(out), ny = y + Geometry.d4y(out);
            if(!ground.in(nx, ny) || !ground.open(nx + ny * ground.w) || over.taken.contains(Point2.pack(nx, ny)) || over.beside.contains(Point2.pack(nx, ny))) return;
            l.add(new BuildPlan(x, y, out, u, item));
        });
        return l;
    }

    // ---- blueprints ----

    /** Reads new blueprints on a thread of its own: it needs nothing of the running game, and some take a tenth of a second. */
    private void read(){
        if(reader != null) return;
        Seq<Schematic> l = library != null ? library : schematics == null ? new Seq<>() : schematics.all();
        Seq<EconPrint> fresh = new Seq<>();
        for(Schematic s : l) if(!prints.containsKey(s)){
            EconPrint p = new EconPrint(s);
            prints.put(s, p);
            fresh.add(p);
        }
        if(fresh.isEmpty()) return;
        reader = Threads.daemon("econ-prints", () -> {
            for(EconPrint p : fresh) try{
                p.look();
                if(p.trouble==null && (p.rate.power>100 || content.items().contains(i->p.rate.item[i.id]>0))) p.read();
            }catch(Throwable t){
                p.trouble = "can't be read: " + t;
            }
            reader = null;
        });
    }

    // ---- words for people ----

    static String clock(float minutes){
        return minutes >= never * 0.5f ? "never" : minutes < 1 ? (int)(minutes * 60) + " s" : minutes < 90 ? Strings.autoFixed(minutes, 1) + " min" : Strings.autoFixed(minutes / 60, 1) + " h";
    }

    /** the line starts with the stock of now and the time left, and when that was worked out */
    private boolean heads;
    private double thought;
    /** the item at the root of what holds the goal back, how much of it is short a minute, and who makes it */
    private @Nullable Item root;
    private float shortBy;
    private Seq<EconModel.Unit> roots = new Seq<>();

    /** Why it has no next step: how much more of what would help, and what kept each idea from being one. */
    private String stuck(){
        if(role == Role.KEEP || alone < 1) return "";
        StringBuilder s = new StringBuilder();
        Item i = root == null ? aim : root;
        if(root != null && shortBy > 0){
            s.append(" · it takes ").append(Budget.amount(shortBy)).append("/min more ").append(root.name);
            float one = 0;
            for(EconModel.Unit u : roots) one += u.mach.full.item[root.id] / roots.size;
            if(one > 1) s.append(", as much as ").append(Mathf.ceil(shortBy / one)).append(' ').append(roots.first().mach.b.block.name);
        }
        Seq<EconStep> no = looked.select(k -> k.fail != null && k.item == i);
        if(no.isEmpty() && root != null) no = looked.select(k -> k.fail != null && k.item == aim);
        if(refused.containsKey(i)) s.append(" · gave up ").append(refused.get(i));
        else if(no.any()) s.append(" · can't ").append(no.first().key).append(": ").append(no.first().fail);
        else if(looked.any()) s.append(" · nothing pays off before the goal is reached");
        else s.append(" · no drill and no blueprint here can add to it");
        return s.toString();
    }

    private void say(){
        heads = true;
        thought = state.tick;
        StringBuilder s = new StringBuilder();
        if(!wanted && (goal != null || feed != null)) s.append(" · its own choice, ").append(aim()).append(" is reached");
        if(taken[now.id] > 60) s.append(" · units and unloaders take ").append(Budget.amount(taken[now.id])).append("/min of it out again");
        root = null;
        String w = why(now, 0);
        if(w != null) s.append(" · ").append(w);
        if(aim != now) s.append(" · first ").append((int)need).append(' ').append(aim.name);
        if(doing != null) s.append(" · next: ").append(doing.what).append(", then ").append(clock(hoped));
        else if(saving != null) s.append(" · saves up for ").append(saving.what).append(", then ").append(clock(hoped));
        else if(wish != null) s.append(" · waits for an answer: ").append(wish.what);
        else if(builds() || best == null || best.time >= idle * (1f - worth)) s.append(stuck());
        said = s.append(full()).toString();
    }

    /** What the lines bring although there is no room for it, or won't be within ten minutes; the most of it first. */
    private String full(){
        CoreBuild core = player.team().core();
        Seq<Item> l = content.items().select(i -> i != now && model.core.length > i.id && model.core[i.id] > 60 && core.items.get(i) + Math.max(0, income[i.id]) * 10 >= core.storageCapacity);
        if(l.isEmpty()) return "";
        l.sort(i -> -model.core[i.id]);
        StringBuilder s = new StringBuilder(" · full or soon full: ");
        for(int k = 0; k < Math.min(3, l.size); k++) s.append(k > 0 ? ", " : "").append(l.get(k).name).append(" (").append(Budget.amount(model.core[l.get(k).id])).append("/min)");
        return s.append(l.size > 3 ? " and " + (l.size - 3) + " more" : "").toString();
    }

    /** What holds an item back, followed up to its root. */
    private @Nullable String why(Item i, int depth){
        return why(i, depth, null);
    }

    /** @param line only what feeds this one: the same machines somewhere else say nothing about it */
    private @Nullable String why(Item i, int depth, @Nullable EconModel.Pool line){
        if(model == null || depth > 5) return null;
        Seq<EconModel.Unit> makers = model.units.select(u -> u.mach != null && (line == null ? u.out.contains(p -> p.item == i && p.cap > 0) : u.out.contains(line, true)));
        if(makers.isEmpty()) return depth == 0 ? "no line brings " + i.name + " to the core" : null;
        float[] lost = new float[5];
        for(EconModel.Unit u : makers) for(int k = 0; k < 5; k++) lost[k] += u.mach.lost[k] * u.mach.full.item[i.id];
        int k = 0;
        for(int j = 1; j < 5; j++) if(lost[j] > lost[k]) k = j;
        float all = makers.sumf(u -> u.mach.full.item[i.id]);
        String kind = makers.first().mach.b.block.name;
        if(lost[k] < all * 0.05f) return i.name + ": all " + makers.size + " " + kind + " run, more of them is the only way";
        int stand = makers.count(u -> u.mach.work < 0.5f);
        String head = i.name + " -" + Budget.amount(lost[k]) + "/min";
        //none stands still, all of them are a little slow
        String slow = stand > 0 ? null : head + ": " + makers.size + " " + kind + " run at " + (int)((1f - lost[k] / all) * 100f) + " %, ";
        if(slow != null && k != EconBooks.HUNGRY) return slow + (k == EconBooks.POWER ? "short of power" : k == EconBooks.DRY ? "short of liquid" : k == EconBooks.FULL ? "the way out is full at times" : "switched off at times");
        if(k == EconBooks.POWER) return head + ": " + stand + " " + kind + " short of power";
        if(k == EconBooks.DRY){
            EconModel.Unit u = makers.find(o -> o.mach.liquid != null);
            return head + ": " + stand + " " + kind + " short of " + (u == null ? "liquid" : u.mach.liquid.name);
        }
        if(k == EconBooks.FULL) return head + ": " + stand + " " + kind + " blocked, the way out is full";
        if(k == EconBooks.OFF) return head + ": " + stand + " " + kind + " switched off";
        EconModel.Pool worst = null;
        for(EconModel.Unit u : makers) for(EconModel.Pool p : u.in) if(worst == null || p.met < worst.met) worst = p;
        if(worst == null || worst.met > 0.97f) return slow != null ? slow + "input is short at times" : head + ": " + stand + " " + kind + " wait for input";
        root = worst.item;
        shortBy = worst.demand - worst.supply;
        Item at = worst.item;
        EconModel.Pool from = worst;
        roots = model.units.select(u -> u.mach != null && u.out.contains(from, true));
        if(roots.isEmpty()) roots = model.units.select(u -> u.mach != null && u.mach.full.item[at.id] > 0);
        String s = head + ": " + worst.item.name + " short by " + Budget.amount(worst.demand - worst.supply) + "/min";
        String deeper = why(worst.item, depth + 1, from);
        return deeper == null || deeper.contains("only way") ? s : s + " ← " + deeper;
    }

    int stage(){
        return stage;
    }

    String debug(){
        return "stage " + stage + " at " + at + "/" + steps.size + " rest " + rest + " reader " + reader + " now " + now + " until " + until + " idle " + idle + " plots " + plots.size;
    }

    String report(){
        if(model == null) return "still counting";
        CoreBuild core = player.team().core();
        if(core == null) return "no core";
        StringBuilder s = new StringBuilder("goal: ").append(aim()).append('\n').append(line()).append('\n');
        for(Item i : content.items()){
            if(books.could.length == 0 || books.could[i.id] + books.wanted[i.id] + Math.abs(income[i.id]) < 1) continue;
            s.append(i.name).append(": core ").append(core.items.get(i)).append(promised(i) > 0 ? " (" + promised(i) + " promised, " + free(i) + " free)" : "").append(income[i.id] < 0 ? " " : " +").append(Budget.amount(income[i.id])).append("/min").append(state.tick > settled && core.items.get(i) < core.storageCapacity && Math.abs(income[i.id] - model.core[i.id]) > Math.max(60, Math.abs(income[i.id]) * 0.2f) ? " counted, though its lines should bring " + Budget.amount(model.core[i.id]) : "").append(", made ").append(Budget.amount(books.made[i.id])).append(" of ").append(Budget.amount(books.could[i.id])).append(", used ").append(Budget.amount(books.eaten[i.id])).append(" of ").append(Budget.amount(books.wanted[i.id]));
            if(core.items.get(i) >= core.storageCapacity) s.append(model.core[i.id] > 1 ? ", full, " + Budget.amount(model.core[i.id]) + "/min comes in for nothing" : ", full");
            else if(income[i.id] > 1) s.append(", full in ").append(clock((core.storageCapacity - core.items.get(i)) / income[i.id]));
            else if(income[i.id] < -1) s.append(", empty in ").append(clock(core.items.get(i) / -income[i.id]));
            s.append('\n');
        }
        s.append("power: ").append(Budget.amount(books.power)).append(" of ").append(Budget.amount(books.powerCould)).append("/s made, ").append(Budget.amount(books.powerWanted)).append(" wanted, ").append(Budget.amount(spare)).append(" to spare\n");
        for(EconStep k : looked) s.append(k.fail != null ? "can't " + k.key + ": " + k.fail : "could " + k.what + ", " + clock(plots.select(q -> q.steps.size == 1 && q.steps.first() == k).sumf(q -> q.time)) + (lacks(k) == null ? "" : ", " + lacks(k)) + (k.allowed() ? "" : ", needs " + k.asks.toString(" and "))).append('\n');
        for(String p : past) s.append("built: ").append(p).append('\n');
        return s.toString().trim();
    }
}
