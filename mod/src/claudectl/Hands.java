package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.entities.units.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * More hands for a big building job. The core's own unit builds slowly (alpha 0.5, gamma 1.0, mega 2.6), so where a faster
 * builder flies about, the job is done out of that one; and when it is still a long job, others are called in to build along
 * and sent back afterwards. Everybody works on the same piece, their speeds add up.
 */
public class Hands extends Algo{
    /** below the army and the repairs: what is shot at or needed at the front goes there */
    static final int PRIO = 40;
    /** seconds a job may take before somebody is called, seconds it should take then, and how many come at most */
    static float patience = 8, aim = 10;
    static int most = 6;
    boolean body = true, call = true;

    private final Menders.Threats threats = new Menders.Threats();
    /** the unit we sit in, whether a processor had it, and when there was work last */
    private int in = -1;
    private boolean lent;
    private double busy = -1e9, switched = -1e9;
    private @Nullable String said;

    Hands(){
        super("hands", 30, "builds out of the fastest builder around and calls others in for a big job");
    }

    @Override
    public void reset(){
        in = -1;
        lent = false;
        busy = switched = -1e9;
        said = null;
    }

    @Override
    public void stop(){
        Herd.releaseAll(name);
        said = null;
        back();
    }

    @Override
    public @Nullable String set(String words){
        switch(words){
            case "body" -> body = !body;
            case "call" -> call = !call;
            default -> { return null; }
        }
        if(!body) back();
        if(!call) Herd.releaseAll(name);
        return "own body: " + (body ? "the fastest builder" : "the core's unit") + " · helpers: " + (call ? "called for big jobs" : "never called");
    }

    @Override
    public @Nullable String line(){
        return said;
    }

    @Override
    public void run(Board board){
        if(player.dead()){
            in = -1;
            Herd.releaseAll(name);
            return;
        }
        Unit me = player.unit();
        if(in != -1 && me.id != in) in = -1;
        //hurt: it flies home to be mended without us, we go on in the next one
        if(in != -1 && me.healthf() < 0.35f){
            back();
            return;
        }
        Seq<BuildPlan> jobs = jobs(board);
        float work = 0;
        for(BuildPlan p : jobs) work += seconds(p);
        BuildPlan at = jobs.isEmpty() ? null : jobs.first();
        if(at != null) busy = state.tick;
        else if(in != -1 && lent && state.tick - busy > 60 * 20) back();
        if(at == null || state.rules.infiniteResources && state.rules.instantBuild){
            if(state.tick - busy > 90) dismiss();
            return;
        }
        if(body) me = sit(me, at, work);
        if(call) muster(me, at, work / Math.max(0.1f, me.type.buildSpeed));
    }

    /** What is left to put up: our own queue, and what the board has granted us next. */
    private static Seq<BuildPlan> jobs(Board board){
        Seq<BuildPlan> l = new Seq<>();
        for(BuildPlan p : player.unit().plans) l.add(p);
        l.addAll(Pilot.waiting);
        for(Board.Need n : board.all(Board.Kind.BUILD)){
            Slice.breathe();
            if(l.size > 400) break;
            if(!n.go() || n.taken != null && l.any()) continue;
            for(BuildPlan p : n.plans) if(world.build(p.x, p.y) == null || world.build(p.x, p.y).block != p.block) l.add(p);
        }
        l.removeAll(p -> p.block == null && !p.breaking);
        return l;
    }

    private static float seconds(BuildPlan p){
        var b = p.breaking ? p.tile() == null ? null : p.tile().block() : p.block;
        if(b == null) return 0;
        float left = world.build(p.x, p.y) instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c && !p.breaking ? 1f - c.progress : 1f;
        return left * b.buildTime * state.rules.buildCostMultiplier / 60f / Math.max(0.01f, state.rules.buildSpeed(player.team()));
    }

    /** Seconds until this one would be through with it, the way there included. */
    private static float needs(Unit u, BuildPlan at, float work){
        float way = Math.max(0, u.dst(at) - u.type.buildRange * 0.8f);
        return way / Math.max(0.1f, u.speed()) / 60f + work / Math.max(0.01f, u.type.buildSpeed);
    }

    // ---- our own body ----

    private Unit sit(Unit me, BuildPlan at, float work){
        //not with something in the hands or on the way to somebody who waits for it
        if(me.stack.amount > 0 || Pilot.jobs.any() || Pilot.fleeing || state.tick - switched < 60 * 6 || !state.rules.possessionAllowed) return me;
        float now = needs(me, at, work), best = now;
        Unit to = null;
        for(Unit u : player.team().data().units){
            Slice.breathe();
            if(u == me || u.type.buildSpeed < me.type.buildSpeed * 1.25f || !takeable(u)) continue;
            //somebody set up that processor for a reason: only when it is worth it
            float t = needs(u, at, work) + (u.controller() instanceof LogicAI ? 5f : 0f);
            if(t < best){
                best = t;
                to = u;
            }
        }
        if(to == null || now - best < 3f || best > now * 0.8f) return me;
        lent = to.controller() instanceof LogicAI;
        Seq<BuildPlan> queue = new Seq<>();
        for(BuildPlan p : me.plans) queue.add(p);
        Herd.release(to, name);
        Call.unitControl(player, to);
        switched = state.tick;
        in = to.id;
        Auto.log(name, "a job of " + Math.round(now) + " s in the " + me.type.name, "went over to the " + to.type.name + (lent ? " of a processor" : "") + ", " + Math.round(best) + " s");
        //a client gets its queue back from the game itself, once the server has let it over
        if(player.unit() == to){
            to.plans.clear();
            for(BuildPlan p : queue) to.addBuild(p);
        }
        return player.unit();
    }

    private static boolean takeable(Unit u){
        if(!u.isValid() || !u.isAI() || u.spawnedByCore || !u.type.flying || !u.type.playerControllable || !u.canBuild() || u.healthf() < 0.5f || u instanceof Payloadc p && p.hasPayload()) return false;
        //a processor belongs to whoever built it: not while others play
        if(u.controller() instanceof LogicAI) return Role.now == Role.ALONE && !Herd.personal(u);
        return Herd.free(u, "hands", PRIO);
    }

    /** Back into the core's unit. The game gives the other one its last order again, a processor simply takes it back. */
    private void back(){
        if(in == -1) return;
        boolean mine = !player.dead() && player.unit().id == in;
        in = -1;
        if(!mine) return;
        for(BuildPlan p : player.unit().plans) Pilot.waiting.add(p);
        player.unit().plans.clear();
        Call.unitClear(player);
    }

    // ---- the others ----

    private void muster(Unit me, BuildPlan at, float left){
        Seq<Unit> here = Herd.held(name);
        if(left < (here.any() ? 2f : patience)){
            if(here.any()) dismiss();
            return;
        }
        threats.look();
        if(!threats.safe(at.drawx(), at.drawy(), 400f)){
            dismiss();
            said = "a big job lies under fire, nobody is called there";
            return;
        }
        float want = left * me.type.buildSpeed / aim, have = me.type.buildSpeed;
        for(Unit u : here) have += u.type.buildSpeed;
        if(have < want && here.size < most){
            Seq<Unit> free = player.team().data().units.select(u -> u != me && u.type.buildSpeed >= 1f && u.type.flying && u.type.commands.contains(UnitCommand.assistCommand) && !here.contains(u) && u.healthf() > 0.5f);
            free.sort(u -> needs(u, at, 1f) - u.type.buildSpeed);
            for(Unit u : free){
                Slice.breathe();
                if(have >= want || here.size >= most) break;
                //it would only get there when the others are through
                if(needs(u, at, 0) > left * me.type.buildSpeed / have * 0.6f) continue;
                //the game lets a helper follow whichever player is nearest
                if(!nearest(u) || !Herd.claim(u, name, PRIO, "builds along")) continue;
                here.add(u);
                have += u.type.buildSpeed;
            }
        }
        if(here.isEmpty()){
            said = null;
            return;
        }
        Herd.command(here, UnitCommand.assistCommand);
        said = here.size + " build along, " + Math.round(left * me.type.buildSpeed / have) + " s instead of " + Math.round(left);
    }

    private static boolean nearest(Unit u){
        for(Player p : Groups.player) if(p != player && !p.dead() && p.team() == u.team && p.isBuilder() && p.dst2(u) < player.dst2(u)) return false;
        return true;
    }

    private void dismiss(){
        said = null;
        if(Herd.held(name).any()) Herd.releaseAll(name);
    }
}
