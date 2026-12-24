package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * One raid of units that carry explosives: gather beside the core, fill up, go round the guns, wait for each other, dive onto
 * the target together. Whoever is left, or everybody when it is called off, brings the load back into the core.
 * It decides nothing about whether; see {@link Blast#best} for that.
 */
public class Sortie{
    /** first words of the program, so that we know our own processor again */
    static final String sign = "# claude-dive";

    public enum Phase{GATHER, LOAD, MARCH, WAIT, DIVE, HOME, UNLOAD, DONE}

    /** What it can't do itself. Orders go to one unit at a time: a group would spread out into a formation. */
    public interface Out{
        void move(Unit u, Vec2 to, boolean queue);

        void attack(Unit u, Building b);

        void write(LogicBuild p, String code, Seq<LogicLink> links);

        /** not ours any more: gone, taken by a person or a processor of somebody else */
        boolean lost(Unit u);

        void log(String saw, String did);
    }

    public final Team team;
    public final UnitType type;
    public final Item item;
    public final Seq<Unit> units = new Seq<>();
    public final LogicBuild proc;
    public CoreBuild core;
    /** null: only fill the holds, or only empty them */
    public @Nullable Blast.Aim aim;
    public Phase phase = Phase.GATHER;
    /** what came of it, for the diary */
    public String result = "";
    public final int started;
    final Out out;
    private final Vec2 spot = new Vec2();
    private float spotR;
    /** others of this kind stand about everywhere, and the processor can't tell them from ours */
    private boolean crowded;
    /** ours that fell behind: they still have to be brought home */
    private final Seq<Unit> behind = new Seq<>();
    private final ObjectIntMap<Unit> leg = new ObjectIntMap<>();
    private final IntIntMap over = new IntIntMap();
    private final ObjectFloatMap<Building> before = new ObjectFloatMap<>();
    private float each;
    private double since, first = -1;
    private int again;
    private boolean onlyFill;

    public Sortie(Team team, Seq<Unit> units, Item item, LogicBuild proc, @Nullable Blast.Aim aim, Out out){
        this.team = team;
        this.units.set(units);
        this.type = units.first().type;
        this.item = item;
        this.proc = proc;
        this.aim = aim;
        this.out = out;
        onlyFill = aim == null;
        started = units.size;
        each = Blast.price(type) + type.itemCapacity * item.cost;
        core = home(units.first());
        since = state.tick;
        rendezvous();
        for(Unit u : units) go(u, spot);
    }

    /** Empties the holds of these. */
    public static Sortie back(Team team, Seq<Unit> units, Item item, LogicBuild proc, Out out){
        Sortie s = new Sortie(team, units, item, proc, null, out);
        s.enter(Phase.HOME);
        return s;
    }

    private CoreBuild home(Position p){
        //the core the processor stands beside
        CoreBuild c = null;
        for(CoreBuild k : team.data().cores) if(c == null || proc.dst2(k) < proc.dst2(c)) c = k;
        return c;
    }

    /** A place beside the core where no other units of this kind stand about: whoever is there gets loaded. */
    private void rendezvous(){
        spotR = 1.5f + Mathf.sqrt(units.size) * type.hitSize / tilesize * 0.75f;
        float best = Float.MAX_VALUE;
        for(int far = 0; far < 7; far++) for(int a = 0; a < 360; a += 30){
            float d = core.block.size * tilesize / 2f + 48 + far * 64 + spotR * tilesize * 0.5f, x = core.x + Angles.trnsx(a, d), y = core.y + Angles.trnsy(a, d);
            if(!Blast.inside(x, y)) continue;
            float v = units.sumf(u -> u.dst(x, y)) / units.size / 80f + far;
            for(Unit u : team.data().units) if(u.type == type && !units.contains(u) && u.within(x, y, (spotR + 6) * tilesize)) v += 50;
            if(v < best){
                best = v;
                spot.set(x, y);
            }
        }
        crowded = best >= 50;
        if(best == Float.MAX_VALUE) spot.set(core.x, core.y);
    }

    /** Their own places around a point, close together. */
    private Vec2 place(Vec2 at, int k){
        float d = Mathf.sqrt(k) * type.hitSize * 0.75f;
        return new Vec2(at.x + Angles.trnsx(k * 137.5f, d), at.y + Angles.trnsy(k * 137.5f, d));
    }

    private void go(Unit u, Vec2 at){
        out.move(u, place(at, units.indexOf(u)), false);
    }

    private void enter(Phase p){
        phase = p;
        since = state.tick;
        first = -1;
        if(p == Phase.HOME){
            for(Unit u : behind) if(loaded(u)) units.addUnique(u);
            behind.clear();
            rendezvous();
            travel(spot);
        }
        if(p == Phase.DONE) out.write(proc, sign + "\nstop\n", new Seq<>());
    }

    public Vec2 spot(){
        return spot;
    }

    public float reach(){
        return spotR + 2;
    }

    /** The processor sees only those at the meeting place: whoever was pushed out of it goes back. */
    private void gather(Boolf<Unit> who){
        if((int)(secs() * 4) % 8 != 7) return;
        for(Unit u : units) if(who.get(u) && u.controller() instanceof CommandAI ai && !ai.hasCommand() && !u.within(spot, spotR * tilesize)) go(u, spot);
    }

    private void leave(Boolf<Unit> who){
        //also those that seem empty: on a client the news comes late, the processor may just have filled them
        for(Unit u : units) if(who.get(u)) behind.add(u);
        units.removeAll(who);
    }

    private float secs(){
        return (float)(state.tick - since) / 60f;
    }

    private boolean loaded(Unit u){
        return u.stack.amount > 0 && u.item() == item;
    }

    /** Called off: everybody home, the load goes back into the core. */
    public void cancel(String why){
        if(phase == Phase.HOME || phase == Phase.UNLOAD || phase == Phase.DONE) return;
        result = "called off: " + why;
        out.log(why, units.size + " " + type.name + "s take the " + item.name + " back");
        enter(units.contains(this::loaded) || phase == Phase.LOAD ? Phase.HOME : Phase.DONE);
    }

    /** Nobody will call tick any more: everybody is on the way home already, the processor does the rest and stops by itself after two minutes. */
    public void homeAlone(){
        if(phase == Phase.HOME && units.contains(this::loaded)) program(false);
    }

    /** Several times a second. */
    public void tick(){
        if(phase == Phase.DONE) return;
        behind.removeAll(u -> !u.isValid() || out.lost(u));
        if(crowded && phase == Phase.GATHER){
            cancel("other " + type.name + "s stand all around the core, they would get the load too");
            return;
        }
        units.removeAll(u -> !u.isValid() || phase != Phase.LOAD && phase != Phase.UNLOAD && out.lost(u));
        if(units.isEmpty()){
            if(phase == Phase.DIVE) report();
            else if(result.isEmpty()) result = "nobody left";
            enter(behind.contains(this::loaded) ? Phase.HOME : Phase.DONE);
            return;
        }
        if(!proc.isValid() && phase.ordinal() <= Phase.LOAD.ordinal()){
            cancel("the processor is gone");
            return;
        }
        if(!core.isValid()) core = home(proc);
        if(core == null) return;
        switch(phase){
            case GATHER -> {
                int there = units.count(u -> u.within(spot, (spotR + 2) * tilesize));
                if(there == units.size || secs() > 60 && there > 0){
                    leave(u -> !u.within(spot, (spotR + 2) * tilesize));
                    program(true);
                    enter(Phase.LOAD);
                }else if(secs() > 90) cancel("they don't get to the core");
            }
            case LOAD -> {
                gather(u -> !loaded(u));
                int full = units.count(u -> loaded(u) && u.stack.amount >= type.itemCapacity * 0.9f && u.controller() instanceof CommandAI);
                if(full == units.size || secs() > 10 + units.size * 1.2f){
                    out.write(proc, sign + "\nstop\n", new Seq<>());
                    leave(u -> !loaded(u));
                    if(units.isEmpty()) return;
                    if(aim != null && full < aim.need - 1){
                        replan("only " + full + " got a full hold");
                        return;
                    }
                    if(onlyFill){
                        result = full + " " + type.name + "s carry " + item.name;
                        phase = Phase.DONE;
                        return;
                    }
                    march();
                }
            }
            case MARCH, WAIT -> {
                if(aim.target == null || !aim.target.isValid()){
                    replan("the target is gone");
                    return;
                }
                float r = (6 + Mathf.sqrt(units.size) * type.hitSize / tilesize) * tilesize;
                int there = units.count(u -> u.within(aim.way.x, aim.way.y, r));
                if(there > 0 && first < 0) first = state.tick;
                if(there >= units.size * 0.9f || first >= 0 && state.tick - first > 20 * 60){
                    //look once more before nobody can turn back
                    leave(u -> !u.within(aim.way.x, aim.way.y, r * 2));
                    Blast.Fire f = new Blast.Fire(team, type);
                    int need = Blast.send(type, aim.hits, along(f, false), along(f, true)) - 1;
                    if(need > units.size){
                        replan("more fire than there was");
                        return;
                    }
                    remember();
                    out.log(units.size + " " + type.name + "s with " + item.name + " are at " + (int)(aim.way.x / tilesize) + "," + (int)(aim.way.y / tilesize), "dive onto the " + aim.target.block.name + " at " + aim.target.tile.x + "," + aim.target.tile.y);
                    for(Unit u : units){
                        leg.put(u, 0);
                        out.move(u, next(u), false);
                    }
                    enter(Phase.DIVE);
                }else if(secs() > 180) cancel("they don't get to the waiting place");
            }
            case DIVE -> {
                boolean hit = !aim.target.isValid();
                for(Unit u : units){
                    int k = leg.get(u, 0);
                    if(k < aim.way.path.size && u.within(aim.way.path.get(k), 56)){
                        leg.put(u, k + 1);
                        out.move(u, next(u), false);
                    }else if(!hit && k == aim.way.path.size && u.within(aim.target, 16)){
                        //nobody shoots at it up there: then it may as well shoot itself
                        int t = over.increment(u.id, 0, 1);
                        if(t == 8) out.attack(u, aim.target);
                    }
                }
                if(hit || secs() > 90){
                    report();
                    replan(null);
                }
            }
            case HOME -> {
                if(units.count(u -> u.within(spot, (spotR + 2) * tilesize)) == units.size || secs() > 120){
                    if(units.contains(this::loaded)) program(false);
                    enter(Phase.UNLOAD);
                }
            }
            case UNLOAD -> {
                gather(this::loaded);
                if(!units.contains(this::loaded) && !units.contains(u -> u.controller() instanceof LogicAI) || secs() > 15 + units.size) enter(Phase.DONE);
            }
        }
    }

    private void program(boolean load){
        Haul.Made m = Blast.arm(proc, core, Seq.with(type), item, load, spot.x, spot.y, spotR + 2);
        out.write(proc, sign + m.code.substring(m.code.indexOf('\n')), m.links);
    }

    /** Round the guns, all the same way. */
    private void travel(Vec2 to){
        if(units.isEmpty()) return;
        float x = units.sumf(u -> u.x) / units.size, y = units.sumf(u -> u.y) / units.size;
        Seq<Vec2> p = new Blast.Fire(team, type).flood(x, y, type.speed).to(to.x, to.y);
        for(int k = 0; k < p.size; k++) for(int i = 0; i < units.size; i++) out.move(units.get(i), place(p.get(k), i), k > 0);
    }

    private void march(){
        travel(new Vec2(aim.way.x, aim.way.y));
        enter(Phase.MARCH);
    }

    private float along(Blast.Fire f, boolean wide){
        float x = aim.way.x, y = aim.way.y, sum = 0;
        for(Vec2 q : aim.way.path){
            sum += wide ? f.wide(x, y, q.x, q.y, type.speed) : f.line(x, y, q.x, q.y, type.speed);
            x = q.x;
            y = q.y;
        }
        return sum + (wide ? f.wide(x, y, aim.target.x, aim.target.y, type.speed) : f.line(x, y, aim.target.x, aim.target.y, type.speed));
    }

    private Vec2 next(Unit u){
        int k = leg.get(u, 0);
        return k < aim.way.path.size ? aim.way.path.get(k) : new Vec2(aim.target.x, aim.target.y);
    }

    /** Something else for those that are left, or home. */
    private void replan(@Nullable String why){
        units.removeAll(u -> !loaded(u));
        //the ones behind may have caught up
        for(Unit u : behind) if(loaded(u)) units.addUnique(u);
        behind.clear();
        Blast.Aim a = null;
        if(units.any() && again++ < 3 && Blast.cant(team) == null){
            Unit u = units.first();
            a = Blast.best(new Blast.Fire(team, type), type, item, u.x, u.y, team, units.size, each);
        }
        if(a == null){
            if(why != null && units.any()) cancel(why);
            else enter(units.isEmpty() ? Phase.DONE : Phase.HOME);
            return;
        }
        aim = a;
        if(why != null) out.log(why, "go for the " + a.target.block.name + " at " + a.target.tile.x + "," + a.target.tile.y + " instead");
        over.clear();
        march();
    }

    private void remember(){
        before.clear();
        for(var d : state.teams.present) if(d.team != team && d.team != Team.derelict) for(Building b : d.buildings) before.put(b, b.health);
    }

    private void report(){
        float v = 0;
        int n = 0;
        for(var e : before) if(!e.key.isValid()){
            v += Blast.worth(e.key.block);
            n++;
        }
        String s = (aim.target.isValid() ? "the " + aim.target.block.name + " stands with " + (int)(aim.target.healthf() * 100) + "%" : "the " + aim.target.block.name + " is gone") + ", " + n + " buildings destroyed worth " + (int)v + " for " + (int)((started - units.size) * each);
        result = result.isEmpty() ? s : result + "; " + s;
        out.log(aim.need + " were meant to be enough, expected " + (int)aim.value, s);
        before.clear();
    }

    public String line(){
        return switch(phase){
            case GATHER -> units.size + " " + type.name + "s gather at the core";
            case LOAD -> units.count(this::loaded) + " of " + units.size + " " + type.name + "s have their " + item.name;
            case MARCH, WAIT -> units.size + " " + type.name + "s on the way round to " + (int)(aim.way.x / tilesize) + "," + (int)(aim.way.y / tilesize) + ", for the " + aim.target.block.name;
            case DIVE -> units.size + " " + type.name + "s dive onto the " + aim.target.block.name;
            case HOME, UNLOAD -> units.size + " " + type.name + "s bring their " + item.name + " back";
            case DONE -> result;
        };
    }
}
