package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.gen.*;
import mindustry.type.*;

import static mindustry.Vars.*;

/**
 * Who commands which unit. Algorithms claim units here before they order them about, so two never pull on the same one,
 * and nobody takes a unit from a person, a processor or a player. All orders go out through this class: only when they
 * change something, and never in a flood.
 */
public class Herd{
    /** priorities: a higher one may take a unit away from a lower one */
    public static final int MINE = 10, ARMY = 50, FIX = 60, HEAL = 90;
    /** ticks a unit is left alone after a person commanded it; after that it is taken once it has nothing to do */
    static int grace = 3 * 3600;
    private static final String mark = "\0claude";

    static class Hold{
        String by, job = "", last;
        int prio;
        /** last order sent, to say it only once */
        String order;
        double orderAt;
        int tries;
        /** until when a person has it */
        double person = -1;
        String who;
        String before;
        double beforeAt = -1e9;
        /** looked at once for orders it had before we knew it */
        boolean met;
        /** after the grace it needn't be idle, it only does what its kind does by itself */
        boolean soft;
    }

    /** when this match was entered */
    private static long since;

    private static final IntMap<Hold> holds = new IntMap<>();
    private static int round;
    /** units that got an order since the start, for tests */
    static int orders;
    /** how often a unit went from one algorithm to another, and straight back within ten seconds: that is two pulling on it */
    static int handed, tugged;
    static final ObjectIntMap<String> pulls = new ObjectIntMap<>();

    static void reset(){
        holds.clear();
        since = Time.millis();
    }

    private static Hold hold(Unit u){
        return holds.get(u.id, Hold::new);
    }

    /** Notices orders that people gave, forgets units that are gone. */
    static void tick(){
        if(++round % 10 != 0) return;
        for(Unit u : player.team().data().units) notice(u);
        if(round % 600 == 0){
            IntSeq gone = new IntSeq();
            for(var e : holds.entries()) if(Groups.unit.getByID(e.key) == null) gone.add(e.key);
            for(int i = 0; i < gone.size; i++) holds.remove(gone.get(i));
        }
    }

    /** Whether a person has just told it something. Asked before every claim and once more before every order, not only now and then. */
    private static void notice(Unit u){
        String c = u.lastCommanded;
        if(c != null && !c.equals(mark)){
            u.lastCommanded = mark;
            Hold h = holds.get(u.id);
            //our own orders come back from the server under our name; what comes under it without one was given by hand
            boolean own = player != null && c.equals(player.coloredName());
            if(own && h != null && (net.active() && state.tick - h.orderAt < 300 || h.person > state.tick && "cmd".equals(h.who))) return;
            taken(u, own ? "hand" : NetCtl.clean(c));
            if(!own) People.acted(NetCtl.clean(c));
        }
        if(u.controller() instanceof CommandAI ai && !hold(u).met) meet(u, ai);
    }

    /** The first look at a unit: what it is busy with, or was parked for, before we knew it is somebody's wish. */
    private static void meet(Unit u, CommandAI ai){
        Hold h = hold(u);
        h.met = true;
        if(h.person > 0) return;
        boolean busy = ai.targetPos != null || ai.attackTarget != null || ai.commandQueue.any(), other = u.type.defaultCommand != null && ai.currentCommand() != u.type.defaultCommand;
        boolean ore = ai.currentCommand() == UnitCommand.mineCommand && content.items().contains(i -> ItemUnitStance.getByItem(i) != null && ai.hasStance(ItemUnitStance.getByItem(i)));
        //right after joining nobody can tell whether it stands there because somebody put it there
        boolean parked = net.client() && Time.timeSinceMillis(since) < 10000 && ai.currentCommand() == UnitCommand.moveCommand;
        if(!busy && !other && !ore && !parked) return;
        taken(u, "somebody before we came");
        h.soft = !busy && !other;
        if(h.soft) h.who = "somebody before we came, perhaps";
    }

    private static void taken(Unit u, String who){
        Hold h = hold(u);
        h.soft = false;
        h.met = true;
        h.person = state.tick + grace;
        h.who = who;
        h.by = null;
        h.order = null;
    }

    /** Claude's own `cmd` counts like a person's order. */
    static void byHand(Seq<Unit> l){
        for(Unit u : l){
            taken(u, "cmd");
            u.lastCommanded = mark;
        }
    }

    /** Whether it can be commanded at all: not a player, not run by a processor, not a core unit or a missile. */
    public static boolean commandable(Unit u){
        return u.isValid() && u.team == player.team() && u.controller() instanceof CommandAI && !u.spawnedByCore && u.type.commands.size > 0 && u.type.playerControllable;
    }

    /** Nothing to do and nowhere to go. */
    public static boolean idle(Unit u){
        if(!(u.controller() instanceof CommandAI ai)) return false;
        UnitCommand c = ai.currentCommand();
        if(c == UnitCommand.moveCommand) return ai.targetPos == null && ai.attackTarget == null && ai.commandQueue.isEmpty();
        if(c == UnitCommand.mineCommand) return u.mineTile == null && u.stack.amount == 0;
        if(c == UnitCommand.rebuildCommand || c == UnitCommand.assistCommand) return !u.activelyBuilding();
        if(c == UnitCommand.repairCommand) return indexer.getDamaged(u.team).isEmpty();
        return false;
    }

    /** Whether an algorithm with this priority could have it now. */
    public static boolean free(Unit u, String by, int prio){
        Slice.breathe();
        if(!commandable(u) || u instanceof Payloadc p && p.hasPayload()) return false;
        notice(u);
        Hold h = hold(u);
        //stood about when we came, and now somebody has called all to arms
        if(h.person > state.tick && h.soft && prio == ARMY && Army.instance != null && Army.instance.callsAll()) h.person = -1;
        if(h.person > state.tick) return false;
        if(h.person > 0){
            if(!h.soft && !idle(u)) return false;
            h.person = -1;
        }
        if(by.equals(h.by)) return true;
        //whoever let it go to another job a moment ago doesn't pull it back at once
        if(prio < (h.by == null ? FIX : HEAL) && by.equals(h.before) && state.tick - h.beforeAt < (h.by == null ? 600 : 1200)) return false;
        return h.by == null || h.prio < prio;
    }

    /** Takes a unit. @param job what it is doing there, for the status line. @return false when somebody else has it */
    public static boolean claim(Unit u, String by, int prio, String job){
        if(!free(u, by, prio)) return false;
        Hold h = hold(u);
        if(!by.equals(h.by)){
            h.order = null;
            if(h.last != null && !by.equals(h.last)){
                handed++;
                if(by.equals(h.before) && state.tick - h.beforeAt < 600){
                    tugged++;
                    pulls.increment(h.last + " and " + by);
                }
                h.before = h.last;
                h.beforeAt = state.tick;
            }
            h.last = by;
        }
        h.by = by;
        h.prio = prio;
        h.job = job;
        return true;
    }

    /** Lets a unit go without ordering it anywhere; whoever claims it next gives it something to do. */
    public static void release(Unit u, String by){
        Hold h = holds.get(u.id);
        if(h != null && by.equals(h.by)){
            h.by = null;
            h.order = null;
        }
    }

    /** Releases everything an algorithm holds and gives the units back what they do by default. */
    public static void releaseAll(String by){
        ObjectMap<UnitCommand, Seq<Unit>> back = new ObjectMap<>();
        for(Unit u : held(by)){
            UnitCommand c = u.type.defaultCommand == null ? UnitCommand.moveCommand : u.type.defaultCommand;
            back.get(c, Seq::new).add(u);
        }
        for(var e : back) command(e.value, e.key);
        for(Seq<Unit> l : back.values()) for(Unit u : l) release(u, by);
    }

    public static boolean holds(Unit u, String by){
        Hold h = holds.get(u.id);
        return h != null && by.equals(h.by);
    }

    /** A person sent it somewhere not long ago, or another algorithm holds it: not for a processor to take. */
    public static boolean personal(Unit u){
        Hold h = holds.get(u.id);
        return h != null && (h.person > state.tick || h.by != null);
    }

    public static Seq<Unit> held(String by){
        return player.team().data().units.select(u -> {
            Hold h = holds.get(u.id);
            return h != null && by.equals(h.by) && commandable(u);
        });
    }

    // ---- orders ----

    /** Those that haven't got this order yet, or show no sign of it after a while. */
    private static int[] fresh(Seq<Unit> l, String order, boolean[] shows){
        IntSeq ids = new IntSeq();
        for(int i = 0; i < l.size; i++){
            Unit u = l.get(i);
            notice(u);
            Hold h = hold(u);
            //somebody was quicker than we were
            if(h.person > state.tick) continue;
            if(order.equals(h.order)){
                if(shows[i]){
                    h.tries = 0;
                    continue;
                }
                double wait = h.tries > 3 ? 1800 : 150;
                if(state.tick - h.orderAt < wait) continue;
                h.tries++;
            }else h.tries = 0;
            h.order = order;
            h.orderAt = state.tick;
            ids.add(u.id);
        }
        return ids.toArray();
    }

    private static void sent(int[] ids){
        orders += ids.length;
        //on a server the order comes back only as a changed unit, here the game wrote our own name on it
        for(int id : ids){
            Unit u = Groups.unit.getByID(id);
            if(u != null && !net.client()) u.lastCommanded = mark;
        }
    }

    private static boolean[] shows(Seq<Unit> l, Boolf2 test){
        boolean[] r = new boolean[l.size];
        for(int i = 0; i < l.size; i++) r[i] = l.get(i).controller() instanceof CommandAI ai && test.get(l.get(i), ai);
        return r;
    }

    private interface Boolf2{
        boolean get(Unit u, CommandAI ai);
    }

    /** repair, rebuild, assist, mine (by itself) or move. */
    public static void command(Seq<Unit> l, UnitCommand c){
        l = l.select(u -> u.type.commands.contains(c));
        int[] ids = fresh(l, "c:" + c.name, shows(l, (u, ai) -> ai.currentCommand() == c));
        if(ids.length == 0) return;
        Call.setUnitCommand(player, ids, c);
        sent(ids);
    }

    /** Dig this one kind of ore. */
    public static void mine(Seq<Unit> l, Item item){
        UnitStance st = ItemUnitStance.getByItem(item);
        l = l.select(u -> u.type.commands.contains(UnitCommand.mineCommand) && u.canMine(item));
        int[] ids = fresh(l, "m:" + item.name, shows(l, (u, ai) -> ai.currentCommand() == UnitCommand.mineCommand && ai.hasStance(st)));
        if(ids.length == 0) return;
        IntSeq miners = new IntSeq();
        for(int id : ids) if(!(Groups.unit.getByID(id).controller() instanceof CommandAI ai && ai.currentCommand() == UnitCommand.mineCommand)) miners.add(id);
        if(miners.size > 0) Call.setUnitCommand(player, miners.toArray(), UnitCommand.mineCommand);
        //one item stance doesn't push another one out
        for(ItemUnitStance o : ItemUnitStance.all()){
            if(o == st) continue;
            IntSeq off = new IntSeq();
            for(int id : ids) if(Groups.unit.getByID(id).controller() instanceof CommandAI ai && ai.hasStance(o)) off.add(id);
            if(off.size > 0) Call.setUnitStance(player, off.toArray(), o, false);
        }
        Call.setUnitStance(player, ids, st, true);
        sent(ids);
    }

    /** Go somewhere, over way points if there are any, and stay there. */
    public static void move(Seq<Unit> l, Seq<Vec2> way){
        Vec2 to = way.peek();
        String o = "g:" + Mathf.round(to.x / 24f) + "," + Mathf.round(to.y / 24f);
        int[] ids = fresh(l, o, shows(l, (u, ai) -> ai.attackTarget == null && (u.within(to, 60f + 3f * Mathf.sqrt(l.size) * u.hitSize) || ai.targetPos != null)));
        if(ids.length == 0) return;
        for(int i = 0; i < way.size; i++) Call.commandUnits(player, ids, null, null, way.get(i), i > 0, true);
        sent(ids);
    }

    public static void move(Seq<Unit> l, float x, float y){
        move(l, Seq.with(new Vec2(x, y)));
    }

    /** Go over the way points and then fight this unit or building. */
    public static void attack(Seq<Unit> l, @Nullable Seq<Vec2> way, Teamc target){
        String o = "a:" + (target instanceof Building b ? b.pos() + "b" : target.id() + "u");
        int[] ids = fresh(l, o, shows(l, (u, ai) -> ai.attackTarget != null || ai.targetPos != null || !ai.commandQueue.isEmpty()));
        if(ids.length == 0) return;
        boolean queue = false;
        if(way != null) for(Vec2 p : way){
            Call.commandUnits(player, ids, null, null, p, queue, true);
            queue = true;
        }
        Call.commandUnits(player, ids, target instanceof Building b ? b : null, target instanceof Unit u ? u : null, null, queue, true);
        sent(ids);
    }

    public static void stance(Seq<Unit> l, UnitStance st, boolean on){
        IntSeq ids = new IntSeq();
        for(Unit u : l) if(u.controller() instanceof CommandAI ai && ai.hasStance(st) != on && u.type.allowStance(u, st)) ids.add(u.id);
        if(ids.isEmpty()) return;
        Call.setUnitStance(player, ids.toArray(), st, on);
        sent(ids.toArray());
    }

    /** What everybody does, one line per holder. */
    static String text(){
        ObjectMap<String, ObjectIntMap<String>> by = new OrderedMap<>();
        for(Unit u : player.team().data().units){
            if(u.spawnedByCore || !u.type.playerControllable) continue;
            Hold h = holds.get(u.id);
            String k = u.controller() instanceof LogicAI ? "run by processors" : u.isPlayer() ? null : h != null && h.person > state.tick ? "left alone, commanded by " + h.who : h != null && h.by != null ? h.by + ", " + h.job : "free";
            if(k != null) by.get(k, ObjectIntMap::new).increment(u.type.name);
        }
        StringBuilder s = new StringBuilder();
        for(var e : by) s.append("  ").append(e.key).append(": ").append(Ctl.counts(e.value)).append('\n');
        return s.toString();
    }
}
