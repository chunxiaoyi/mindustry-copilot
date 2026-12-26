package claudectl;

import arc.*;
import arc.func.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/**
 * Asks for processors that aim the turrets this client built; see {@link AimCode} for what they do. Once written they run on the
 * server, with or without this client. A processor is put up empty: who aims which turret is looked up again when it stands,
 * and only then the program is written. Whatever somebody else's processor aims is left to it, at any time.
 */
public class Aim extends Algo{
    /** share of what an attack costs that these programs saved in the test fights */
    static final float saves = 0.15f;
    /** ticks without a new turret before a group counts as complete */
    static final int calm = 60 * 12;

    /** A processor that was asked for, and the turrets it is meant for. */
    private static class Order{
        String key;
        BuildPlan plan;
        /** the very buildings, not their places: what is put up there later is somebody's new decision */
        Seq<TurretBuild> turrets = new Seq<>();
        String what;
        boolean seen;
    }

    /** by the position of a group's first turret, so that a group keeps its spot while it waits */
    private final OrderedMap<String, Order> orders = new OrderedMap<>();
    /** when a processor was written last and what it held before, by its position: the answer of the server takes a moment */
    private final IntMap<double[]> wrote = new IntMap<>();
    private boolean all, resting;
    private double lastNew = -10000, planned = -10000;
    private String last;

    Aim(){
        super("aim", 60, "processors aim my turrets: next target the moment one dies, no five turrets on one dying dagger");
        all = Core.settings.getBool("claudectl-aim-all", false);
        Events.on(BlockBuildEndEvent.class, e -> {
            if(player != null && e.tile != null && e.team == player.team() && !e.breaking && AimCode.fits(e.tile.block())) lastNew = state.tick;
        });
    }

    @Override
    public void reset(){
        orders.clear();
        wrote.clear();
        last = null;
        resting = false;
        lastNew = planned = -10000;
    }

    /** Switched off: our programs stop aiming, and two seconds later the turrets are their own masters again. */
    @Override
    public void stop(){
        orders.clear();
        resting = false;
        for(LogicBuild l : mine()) if(!AimCode.idle(l)) Gate.run(() -> {
            if(Deed.holds(l, name) && !AimCode.idle(l)) l.configure(AimCode.nothing(l));
        });
    }

    /** They are made to go on without us. */
    @Override
    public void leave(){
        orders.clear();
    }

    @Override
    public void run(Board board){
        if(resting) return;
        IntSet theirs = AimCode.theirs(player.team());
        follow(board, theirs);
        if(tend(theirs)) return; //one change of a program per round
        if(state.tick - planned < 300 && state.tick >= planned) return;
        planned = state.tick;

        Seq<TurretBuild> todo = new Seq<>();
        IntSet taken = AimCode.linked(player.team());
        for(Building b : player.team().data().buildings){
            Slice.breathe();
            if(b instanceof TurretBuild t && AimCode.fits(b.block) && !taken.contains(b.pos()) && (all || own(t))) todo.add(t);
        }
        last = todo.isEmpty() ? null : todo.size + " turrets without one";
        if(todo.isEmpty() || !orders.isEmpty()) return; //one batch after the other: the spots of a new batch would not know those of the last

        //a free seat at a processor that stands already costs nothing
        Seq<LogicBuild> mine = mine();
        for(TurretBuild t : todo){
            LogicBuild l = AimCode.seat(player.team(), t, mine);
            if(l == null) continue;
            Seq<TurretBuild> g = AimCode.crew(l).add(t);
            g.removeAll(q -> theirs.contains(q.pos()));
            if(write(l, g)) Auto.log(name, at(t) + " stands next to a group", at(l) + " aims it too, now " + g.size);
            return;
        }
        if(state.tick - lastNew < calm && state.tick >= lastNew || !player.dead() && player.unit().plans.indexOf(p -> !p.breaking && p.block != null && AimCode.fits(p.block)) >= 0){
            last += ", waits until the group is complete";
            return;
        }
        Boolf<Block> can = b -> Plan.available(b) == null && affordable(b);
        LogicBlock proc = AimCode.processor(can);
        if(proc == null){
            last += ", no processor can be built here now";
            return;
        }
        for(BuildPlan p : AimCode.plan(player.team(), todo, proc, can, this::free)){
            Order o = new Order();
            p.block.pointConfig(p.config, q -> {
                if(world.build(p.x + q.x, p.y + q.y) instanceof TurretBuild t) o.turrets.add(t);
            });
            //the program is written once it stands, for the turrets that are still nobody's by then
            p.config = null;
            if(o.turrets.isEmpty()) continue;
            TurretBuild first = o.turrets.first();
            o.key = name + ":" + first.pos();
            o.plan = p;
            o.what = p.block.name + " to aim " + o.turrets.size + " " + first.block.name;
            orders.put(o.key, o);
            offer(board, o, group(o, theirs));
        }
    }

    /** Looks after what was asked for: writes the program where it stands by now, withdraws what is no use any more. */
    private void follow(Board board, IntSet theirs){
        for(Order o : orders.values().toSeq()){
            Seq<TurretBuild> g = group(o, theirs);
            Building b = world.build(o.plan.x, o.plan.y);
            Board.Need n = board.get(o.key);
            if(b instanceof LogicBuild l && b.block == o.plan.block){
                if(!Deed.holds(b, name)){
                    //the game may show it a moment before it says who built it
                    if(o.seen) drop(board, o, "it isn't ours: " + Deed.why(b));
                    o.seen = true;
                }else if(g.isEmpty()){
                    drop(board, o, "its turrets are gone or aimed by somebody else, it comes down again");
                    remove(l);
                }else if(write(l, g)){
                    orders.remove(o.key);
                    //whoever built it ticks it off by itself
                    if(n != null && n.taken == null) board.drop(o.key);
                    Auto.log(name, o.what + " stands at " + at(l), "wrote the program for " + g.size);
                }
            }else if(g.isEmpty()) drop(board, o, "its turrets are gone or aimed by somebody else by now");
            else if((n == null || n.taken == null) && !free(o.plan)) drop(board, o, "the spot is taken");
            else offer(board, o, g);
        }
    }

    private void drop(Board board, Order o, String why){
        orders.remove(o.key);
        board.drop(o.key);
        Plan.retract(name, o.key);
        Auto.log(name, o.what + " @ " + o.plan.x + "," + o.plan.y, "given up: " + why);
    }

    /** The turrets of an order that still need it: the same buildings, still ours to aim, and aimed by nobody else. */
    private Seq<TurretBuild> group(Order o, IntSet theirs){
        return o.turrets.select(t -> t.isValid() && world.build(t.pos()) == t && t.team == player.team() && (all || own(t)) && !theirs.contains(t.pos()));
    }

    /** Whether we built this turret and nobody has touched it since. A turret turns its rotation by itself while it aims (Turret.java, updateTile), a person who turns it ends the proof. */
    private static boolean own(TurretBuild t){
        String no = Deed.why(t);
        return no == null || no.equals("somebody turned it");
    }

    /** Our processors: leaves turrets to others that aim them, writes old or idle programs anew. @return whether one was changed */
    private boolean tend(IntSet theirs){
        for(LogicBuild l : mine()){
            double[] w = wrote.get(l.pos());
            if(w != null && state.tick - w[0] < 180 && state.tick >= w[0] && w[1] == mark(l)) continue;
            Seq<TurretBuild> g = AimCode.crew(l);
            int was = g.size;
            g.removeAll(t -> theirs.contains(t.pos()));
            if(was == 0 || was == g.size && !AimCode.old(l) && !AimCode.idle(l)) continue;
            if(g.isEmpty()){
                //first out of the way, then down
                if(AimCode.idle(l)) remove(l);
                else if(Gate.pass(false)){
                    wrote.put(l.pos(), new double[]{state.tick, mark(l)});
                    l.configure(AimCode.nothing(l));
                    Auto.log(name, "somebody else's processor aims all turrets of " + at(l), "left them to it");
                }
                return true;
            }
            boolean old = was == g.size;
            if(!write(l, g)) return true;
            Auto.log(name, old ? at(l) + " had no program or an old one" : "somebody else's processor aims " + (was - g.size) + " of the turrets of " + at(l), old ? "wrote it" : "left them to it");
            return true;
        }
        return false;
    }

    private boolean write(LogicBuild l, Seq<TurretBuild> g){
        if(!Deed.holds(l, name) || !Gate.pass(false)) return false;
        wrote.put(l.pos(), new double[]{state.tick, mark(l)});
        l.configure(AimCode.config(l, g));
        return true;
    }

    private static double mark(LogicBuild l){
        double h = l.code.hashCode();
        for(LogicLink k : l.links) h = h * 31 % 1e9 + arc.math.geom.Point2.pack(k.x, k.y);
        return h;
    }

    private void remove(LogicBuild l){
        String no = Deed.remove(l, name, name + "-off:" + l.pos());
        if(no != null) Auto.log(name, at(l) + " isn't needed any more", "left it standing: " + no);
    }

    /** Processors with our program that we can prove to be ours; those from before this connection only go on by themselves. */
    private Seq<LogicBuild> mine(){
        return AimCode.all(player.team()).select(l -> Deed.holds(l, name));
    }

    /** What an attack costs where these turrets stand: all that was lost within their reach in the last ten minutes, or a tenth of the turrets while nothing was. */
    static float stake(Seq<TurretBuild> g){
        float lost = 0, own = 0;
        for(TurretBuild t : g) own += Book.value(t.block);
        for(Watch.Loss l : Watch.losses){
            Slice.breathe();
            Block b = content.block(l.block);
            if(b != null && g.contains(t -> t.within(l.x * tilesize, l.y * tilesize, t.range()))) lost += Book.value(b);
        }
        return Math.max(lost, own * 0.1f);
    }

    /** Posts it, again and again until it stands, with what it is worth. */
    private void offer(Board board, Order o, Seq<TurretBuild> g){
        Board.Need n = board.post(name, o.key, Board.Kind.BUILD, o.plan.x, o.plan.y, 30, 600, o.what);
        if(n.plans.isEmpty()) n.plans = Seq.with(o.plan);
        n.bid(saves * stake(g));
    }

    /** Free ground only: the game would let it replace a friend's memory cell or processor. Not at the core, where only what has to be there belongs, not in front of a belt, not where somebody is building. */
    private boolean free(BuildPlan p){
        if(Auto.board.claimed(p.block,p.x,p.y,name)!=null) return false;
        int lo = -(p.block.size - 1) / 2 - 1, hi = p.block.size / 2 + 1;
        for(int dx = lo; dx <= hi; dx++) for(int dy = lo; dy <= hi; dy++){
            Building o = world.build(p.x + dx, p.y + dy);
            boolean edge = dx == lo || dx == hi || dy == lo || dy == hi;
            if(!edge){
                Tile t=world.tile(p.x+dx,p.y+dy);
                if(t==null || t.drop()!=null && !t.drop().lowPriority ||
                    t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0) return false;
            }
            if(o == null) continue;
            if(!edge) return false;
            if((dx == lo || dx == hi) && (dy == lo || dy == hi)) continue;
            if(o instanceof CoreBlock.CoreBuild || o instanceof StorageBlock.StorageBuild s && s.linkedCore != null) return false;
            if(o.block.rotate && o.block.hasItems && o.front() == null && inside(p, o)) return false;
        }
        return Plan.whyNot(p.block, p.x, p.y, 0, null) == null && !Role.busy(p.block, p.x, p.y);
    }

    private static boolean inside(BuildPlan p, Building o){
        int lo = -(p.block.size - 1) / 2, hi = p.block.size / 2;
        int fx = o.tileX() + arc.math.geom.Geometry.d4x(o.rotation) - p.x, fy = o.tileY() + arc.math.geom.Geometry.d4y(o.rotation) - p.y;
        return fx >= lo && fx <= hi && fy >= lo && fy <= hi;
    }

    private static boolean affordable(Block b){
        return state.rules.infiniteResources || player.team().core() != null && player.team().core().items.has(b.requirements, state.rules.buildCostMultiplier);
    }

    private static String at(Building b){
        return b.block.name + "@" + b.tileX() + "," + b.tileY();
    }

    @Override
    public String line(){
        int n = 0, t = 0, old = 0;
        for(LogicBuild l : AimCode.all(player.team())){
            if(AimCode.idle(l)) continue;
            n++;
            t += AimCode.crew(l).size;
            if(!Deed.holds(l, name)) old++;
        }
        return n + " processors aim " + t + " turrets" + (old > 0 ? " (" + old + " from before this connection or changed by somebody, they go on but I don't touch them)" : "") + (last == null ? "" : ", " + last) + (all ? ", the whole team's" : ", only what I built (auto aim all)");
    }

    @Override
    public String set(String words){
        switch(words.trim()){
            case "all", "mine" -> {
                all = words.trim().equals("all");
                resting = false;
                Core.settings.put("claudectl-aim-all", all);
                return line() + "\n";
            }
            case "clear" -> {
                int n = 0, left = 0;
                for(LogicBuild l : AimCode.all(player.team())){
                    if(Deed.remove(l, name, name + "-off:" + l.pos()) == null) n++;
                    else left++;
                }
                for(String k : orders.keys()) Auto.board.drop(k);
                orders.clear();
                resting = true;
                last = "taken down, goes on with auto aim mine or all";
                return n + " processors come down; two seconds later the turrets aim by themselves again" + (left > 0 ? ". " + left + " more can't be proved to be ours, take them down by hand" : "") + "\n";
            }
        }
        return null;
    }
}
