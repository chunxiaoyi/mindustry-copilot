package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Does what the board asks for with this client's own unit: puts up, takes down, carries. One need at a time, the most urgent first. */
public class Crew extends Algo{
    private @Nullable Board.Need doing;
    private @Nullable Pilot.Errand errand;
    /** when it was begun, when something last moved, and what was left then */
    private long since, moved;
    private int left, again;
    /** needs that turned out to be impossible, and until when they aren't tried again */
    private final ObjectMap<String, Double> later = new ObjectMap<>();

    Crew(){
        super("crew", 20, "my own unit builds, removes and carries what the board asks for");
    }

    @Override
    public void reset(){
        doing = null;
        errand = null;
        later.clear();
    }

    @Override
    public void stop(){
        quit(true);
    }

    /**
     * The one way out of a need, however it ends: what was queued or fetched for it goes back, and nothing else.
     * @param dead nobody wants it any more, so what is half built goes too
     */
    private void quit(boolean dead){
        if(doing == null) return;
        Seq<BuildPlan> half = new Seq<>();
        if(dead && !player.dead()) for(BuildPlan p : player.unit().plans)
            if(!p.breaking && p.initialized && Plan.isFor(p, doing.by, doing.key) && world.build(p.x, p.y) instanceof ConstructBuild c && c.current == p.block && c.team == player.team()) half.add(new BuildPlan(p.x, p.y));
        Plan.retract(doing.by, doing.key);
        Auto.board.works.assign(doing.key,null,0);
        if(half.any()) Plan.commit(half, true, doing.by, null);
        if(errand != null) errand.cancel();
        errand = null;
        doing.taken = null;
        doing = null;
    }

    @Override
    public void run(Board board){
        if(player.dead()) return;
        if(doing != null){
            Board.Need d = doing;
            if(board.get(d.key) != d || !d.go()){
                Auto.log(name, d + (board.get(d.key) != d ? " isn't wanted any more" : " has to wait"), "stopped and took back what was queued for it");
                quit(board.get(d.key) != d && !(board.works.enabled() && d.key.equals(Econ.build)));
            }else if(finished(d)){
                boolean good = errand == null || errand.end.equals("done");
                Auto.log(name, d.toString(), good ? "done after " + (int)((state.tick - since) / 60) + " s" + (errand == null ? "" : ", " + errand.delivered + " " + d.item.name) : errand.end);
                if(!good) later.put(d.key, state.tick + 1200);
                quit(false);
                if(good) board.drop(d.key);
            }else if(errand == null && state.tick - moved > 90 && again < 3 && !queued(d)){
                //the server struck it off, or my unit died with it
                again++;
                String no = start(d);
                if(no != null){
                    Auto.log(name, d.toString(), "can't go on: " + no);
                    later.put(d.key, state.tick + 1800);
                    quit(false);
                }
                return;
            }else if(stuck(d)){
                Auto.log(name, d.toString(), "nothing moved for 45 s, put back");
                later.put(d.key, state.tick + 1800);
                quit(false);
            }else{
                //something more pressing came up
                Board.Need top = next(board);
                if(top == null || board.order(top) < board.order(d) + 15) return;
                quit(false);
            }
        }
        Board.Need n = next(board);
        if(n == null) return;
        String no = start(n);
        if(no != null){
            Auto.log(name, n.toString(), "left alone: " + no);
            later.put(n.key, state.tick + 1800);
            return;
        }
        doing = n;
        again = 0;
        since = moved = (long)state.tick;
        left = left(n);
        n.taken = "my own unit";
        board.works.assign(n.key,n.taken,1);
        Auto.log(name, n + ", urgency " + Math.round(board.order(n)), n.kind.name().toLowerCase() + (n.plans.isEmpty() ? "" : " " + n.plans.size + " pieces"));
    }

    private Board.Need next(Board board){
        for(Board.Need n : board.all(null)){
            Slice.breathe();
            if(n == doing || n.taken != null || !n.go() || later.get(n.key, -1.0) > state.tick) continue;
            if(board.defer(n)) continue;
            //what a person queued goes first, unless it burns
            if(n.kind != Board.Kind.SUPPLY && board.urgency(n) < 80f && !player.dead() && player.unit().plans.indexOf(p -> "cmd".equals(Plan.owner(p))) >= 0) continue;
            if(n.kind == Board.Kind.BUILD && player.unit().canBuild() && affordable(board, n) &&
                n.plans.contains(p -> todo(p) && Plan.whyNot(p.block,p.x,p.y,p.rotation,null,n.by,null,emergency(n))==null)) return n;
            if(n.kind == Board.Kind.REMOVE && player.unit().canBuild()){
                if(n.plans.contains(Crew::todo)) return n;
                BuildPlan p = n.plans.find(q -> world.build(q.x, q.y) != null);
                if(p != null){
                    Auto.log(name, n.toString(), "left alone, " + p.build().block.name + "@" + p.x + "," + p.y + ": " + Deed.why(p.build()));
                    later.put(n.key, state.tick + 1800);
                }
            }
            if(n.kind == Board.Kind.SUPPLY && n.item != null && core().items.has(n.item) && room(n) > 0) return n;
        }
        return null;
    }

    private static boolean queued(Board.Need d){
        for(BuildPlan p : player.unit().plans) if(Plan.isFor(p, d.by, d.key)) return true;
        return Pilot.waiting.any() || Pilot.held.any() || Pilot.last.any();
    }

    private static CoreBuild core(){
        return player.team().core();
    }

    /** With a steward the material was counted already; without one the floor is left alone unless it burns. */
    private static boolean affordable(Board board, Board.Need n){
        if(state.rules.infiniteResources) return true;
        boolean pressing = n.reflex || board.urgency(n) >= 80f;
        for(ItemStack s : Judge.cost(n)) if(core().items.get(s.item) - (pressing || board.led() ? 0 : Book.floor(s.item)+board.works.held(s.item,n.key)) < s.amount) return false;
        return true;
    }

    /** Whether nothing got further for a while. */
    private boolean stuck(Board.Need n){
        int now = left(n);
        if(now != left){
            left = now;
            moved = (long)state.tick;
        }
        return state.tick - moved > 60 * 45;
    }

    private int left(Board.Need n){
        if(n.kind == Board.Kind.SUPPLY) return errand == null ? 0 : -errand.delivered;
        float s = 0;
        for(BuildPlan p : n.plans) if(todo(p)) s += world.build(p.x, p.y) instanceof ConstructBuild c && !p.breaking ? 100f - c.progress * 50f : 100f;
        return (int)s;
    }

    private static int room(Board.Need n){
        Building b = world.build(n.x, n.y);
        return b == null || b.team != player.team() ? 0 : b.acceptStack(n.item, 999, player.unit());
    }

    private static boolean todo(BuildPlan p){
        Building b = world.build(p.x, p.y);
        //only what is still ours comes down; activeDeconstruct is off again in every frame until the next blow
        if(p.breaking) return b != null && b.team == player.team() && (Deed.holds(b) || b instanceof ConstructBuild c && !c.wasConstructing);
        return b == null || b.block != p.block || b.block.rotate && b.rotation != p.rotation;
    }

    private boolean finished(Board.Need n){
        if(n.kind == Board.Kind.SUPPLY) return errand == null || !errand.end.isEmpty();
        return !n.plans.contains(Crew::todo);
    }

    /** @return why nothing was begun, null when it was */
    private @Nullable String start(Board.Need n){
        if(n.kind == Board.Kind.SUPPLY){
            int room = room(n);
            if(room <= 0) return "it takes nothing any more";
            errand = Pilot.bring(n.key, world.build(n.x, n.y), n.item, n.amount > 0 ? Math.min(n.amount, room) : Math.min(room, player.unit().type.itemCapacity));
            return null;
        }
        if(n.kind == Board.Kind.REMOVE){
            String no = null;
            int n2 = 0;
            for(BuildPlan p : n.plans){
                Building b = p.build();
                if(!todo(p) || b instanceof ConstructBuild) continue;
                String w = Deed.remove(b, n.by, n.key);
                if(w == null) n2++;
                else no = b.block.name + "@" + p.x + "," + p.y + ": " + w;
            }
            return n2 > 0 ? null : no == null ? "nothing of ours stands there" : no;
        }
        return Plan.order(n.plans.select(Crew::todo),true,n.by,n.key,emergency(n));
    }

    private static boolean emergency(Board.Need n){
        return !n.key.equals(Econ.build) && (n.reflex || Auto.board.urgency(n)>=80);
    }
}
