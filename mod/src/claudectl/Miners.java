package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Keeps everything that can dig at the ore that helps most: how short the core will be of it in a few minutes, times how
 * fast this unit brings it. Lowest priority of all, so repairing, healing and fighting take units away and give them back.
 */
public class Miners extends Algo{
    /** minutes a choice looks ahead */
    static final float ahead = 3f;
    /** ticks a unit stays with its ore unless there is none, and ticks without enemies until an ore counts as safe again */
    static final int stay = 3600, calm = 300;
    static final String key = "claudectl-mine";

    /** The place where a miner digs an item for a core; the game always takes the tile closest to the core. */
    static class Vein{
        CoreBuild core;
        Item item;
        Tile ore;
        float dst;
        double unsafe, seen = -10000;
        String enemy;
        boolean units;

        boolean safe(){
            return state.tick >= unsafe;
        }
    }

    static class Dig{
        Vein at;
        double since;
        /** shot at: until when it stays away from everything */
        double away;
        float health;
        boolean waits, alone;
    }

    private final Seq<Vein> veins = new Seq<>();
    private final IntMap<Dig> digs = new IntMap<>();
    private final ObjectSet<Item> allow = new ObjectSet<>(), only = new ObjectSet<>();
    private final Bits full = new Bits(), lacks = new Bits();
    private float[] base = {}, dug = {};
    private Seq<Building> guns = new Seq<>(), theirs = new Seq<>();
    private int round, ghosts;
    private double ghostsAt, buildAt = -10000, hurtAt = -10000;
    private Seq<Unit> held = new Seq<>();

    Miners(){
        super("mine", 30, "every unit that can dig brings what the core needs most, when nobody else needs it");
        read();
    }

    // ---- settings ----

    private void read(){
        allow.clear();
        only.clear();
        for(String s : Core.settings.getString(key, "").split(" ")){
            Item i = s.length() < 2 ? null : content.item(s.substring(1));
            if(i != null) (s.charAt(0) == '+' ? allow : only).add(i);
        }
    }

    @Override
    public String set(String words){
        String[] w = words.trim().split("[ ,]+");
        if(!w[0].equals("allow") && !w[0].equals("only") && !w[0].equals("reset") || w.length < 2 != w[0].equals("reset")) return null;
        if(w[0].equals("reset")){
            allow.clear();
            only.clear();
        }else{
            Seq<Item> l = new Seq<>();
            for(int i = 1; i < w.length; i++) l.add(Cmd.item(w[i]));
            for(Item i : l) if(!content.blocks().contains(b -> b instanceof Floor && b.itemDrop == i) || !content.units().contains(u -> u.mineTier >= i.hardness && u.commands.contains(UnitCommand.mineCommand))) throw new CmdError("no unit can dig " + i.name);
            if(w[0].equals("only")) only.clear();
            (w[0].equals("only") ? only : allow).addAll(l);
        }
        Core.settings.put(key, (allow.toSeq().toString(" ", i -> "+" + i.name) + " " + only.toSeq().toString(" ", i -> "=" + i.name)).trim());
        round = 0;
        return rules();
    }

    private String rules(){
        return "miners dig " + (only.isEmpty() ? "copper, lead, titanium" + (allow.isEmpty() ? "" : ", " + allow.toSeq().toString(", ", i -> i.name)) + ", what helps most"
            : "only " + only.toSeq().toString(", ", i -> i.name) + "; units that can't dig that go on with the usual ores");
    }

    private boolean allowed(UnitType t, Item i){
        if(only.any() && only.toSeq().contains(o -> o.hardness <= t.mineTier && veins.contains(v -> v.item == o))) return only.contains(i);
        return t.mineItems.contains(i) || allow.contains(i);
    }

    @Override
    public void reset(){
        veins.clear();
        digs.clear();
        held.clear();
        full.clear();
        round = ghosts = 0;
        buildAt = hurtAt = -10000;
    }

    @Override
    public void stop(){
        Seq<Unit> own = Herd.held(name).select(u -> u.type.defaultCommand == UnitCommand.mineCommand);
        Herd.releaseAll(name);
        //they keep the order to mine, only the choice of the ore goes back to the game
        Herd.stance(own, UnitStance.mineAuto, true);
        digs.clear();
        held.clear();
    }

    // ---- one round ----

    @Override
    public void run(Board board){
        boolean choose = round++ % 10 == 0;
        if(round % 20 == 1) look();
        if(choose) need(board);
        enemies(board);

        Seq<Unit> mine = new Seq<>(), chores = new Seq<>();
        Team team = player.team();
        for(Unit u : team.data().units){
            Slice.breathe();
            if(!u.type.commands.contains(UnitCommand.mineCommand) || !u.type.mineFloor || !u.canMine()) continue;
            if(!Herd.free(u, name, Herd.MINE)) continue;
            if(chore(u)){
                if(digs.remove(u.id) != null) chores.add(u);
            }else mine.add(u);
        }
        if(chores.any()){
            for(UnitCommand c : new UnitCommand[]{UnitCommand.rebuildCommand, UnitCommand.repairCommand}){
                Seq<Unit> l = chores.select(u -> u.type.defaultCommand == c);
                if(l.isEmpty()) continue;
                Herd.command(l, c);
                for(Unit u : l) Herd.release(u, name);
                Auto.log(name, c == UnitCommand.repairCommand ? "damaged buildings" : ghosts > 0 ? "destroyed buildings" : "a long build queue with everything in stock", count(l) + " back to " + c.name);
            }
        }
        lost();

        //those with the least choice first, so that the others fill the gaps
        mine.sort(Structs.comps(Structs.comparingInt(u -> u.type.mineTier), Structs.comparingInt(u -> u.id)));
        dug = new float[content.items().size];
        for(Unit u : mine){
            Slice.breathe();
            Dig d = digs.get(u.id);
            if(d != null && d.at != null) dug[d.at.item.id] += rate(u.type, d.at);
        }
        ObjectMap<String, Seq<Unit>> news = new OrderedMap<>();
        for(Unit u : mine) pick(u, choose, news);
        order(mine);
        held = mine;
        for(var e : news){
            String[] s = e.key.split("\0");
            Auto.log(name, s[0], count(e.value) + " " + s[1]);
        }
    }

    /** Where the ores are, and what can shoot. */
    private void look(){
        Seq<Vein> now = new Seq<>();
        Seq<CoreBuild> cores = player.team().cores();
        for(CoreBuild c : cores) for(Item i : content.items()){
            Slice.breathe();
            if(!indexer.hasOre(i)) continue;
            Tile t = indexer.findClosestOre(c.x, c.y, i);
            //standing there a miner would work for the other core
            if(t == null || cores.contains(o -> o != c && o.dst2(t) < c.dst2(t))) continue;
            Vein v = veins.find(x -> x.core == c && x.item == i);
            if(v == null){
                v = new Vein();
                v.core = c;
                v.item = i;
            }
            v.ore = t;
            v.dst = c.dst(t);
            now.add(v);
        }
        for(Vein v : veins) if(!now.contains(v)) v.ore = null;
        veins.set(now);
        IntSeq gone = new IntSeq();
        for(var e : digs) if(Groups.unit.getByID(e.key) == null && !held.contains(u -> u.id == e.key)) gone.add(e.key);
        for(int i = 0; i < gone.size; i++) digs.remove(gone.get(i));
        guns.clear();
        for(Building b : View.turrets(player.team().data())) guns.add(b);
        theirs.clear();
        for(var d : state.teams.active) if(d.team != player.team() && d.team != Team.derelict) for(Building b : View.turrets(d)) if(((Turret)b.block).targetAir) theirs.add(b);
    }

    /** What the core will have of everything in a few minutes without miners. */
    private void need(Board board){
        CoreBuild core = player.team().core();
        int n = content.items().size, cap = core.storageCapacity;
        ItemSeq queued = new ItemSeq();
        if(!state.rules.infiniteResources){
            Seq<BuildPlan> plans = new Seq<BuildPlan>().addAll(Pilot.waiting);
            for(Player p : Groups.player) if(p.team() == core.team && !p.dead()) for(BuildPlan b : p.unit().plans) plans.add(b);
            for(Board.Need x : board.all(Board.Kind.BUILD)) if(x.taken == null) plans.addAll(x.plans);
            queued = Plan.cost(plans);
        }
        float[] own = new float[n];
        for(Unit u : held){
            Slice.breathe();
            Dig d = digs.get(u.id);
            if(d != null && d.at != null && !d.waits) own[d.at.item.id] += rate(u.type, d.at) * Mathf.clamp((float)(state.tick - d.since) / 3600f);
        }
        base = new float[n];
        lacks.clear();
        for(Item i : content.items()){
            int have = core.items.get(i), out = Ctl.digest.spentPerMinute(i), q = queued.get(i);
            if(q > have) lacks.set(i.id);
            base[i.id] = Math.max(have - q + ahead * Math.max(0, Ctl.digest.perMinute(i) - own[i.id]) - (Ctl.digest.drains(i) ? ahead : 1f) * out, -cap / 10f);
            if(have >= cap) full.set(i.id);
            else if(have < cap * 0.92f) full.clear(i.id);
        }

        //what polys and megas do without us is only left to them while there is some of it
        boolean mended = Auto.algos.contains(a -> a.on && a.name.equals("fix"));
        int g = player.team().data().plans.size;
        if(g != ghosts) ghostsAt = state.tick;
        ghosts = mended ? 0 : g;
        if(!mended && indexer.getDamaged(player.team()).contains(b -> b.healthf() < 0.9f)) hurtAt = state.tick;
        if(lacks.isEmpty() && Groups.player.contains(p -> p.team() == core.team && !p.dead() && p.unit().activelyBuilding() && p.unit().plans.size + (p == player ? Pilot.waiting.size : 0) >= 10)) buildAt = state.tick;
    }

    private boolean chore(Unit u){
        UnitCommand c = u.type.defaultCommand;
        if(c == UnitCommand.rebuildCommand) return u.activelyBuilding() || ghosts > 0 && state.tick - ghostsAt < stay || state.tick - buildAt < 2700;
        return c == UnitCommand.repairCommand && state.tick - hurtAt < calm;
    }

    // ---- danger ----

    private void enemies(Board board){
        Seq<Unit> armed = new Seq<>();
        for(Unit u : Groups.unit) if(u.team != player.team() && u.team != Team.derelict && u.type.canAttack && u.hasWeapons() && u.type.targetAir) armed.add(u);
        for(Unit u : held){
            Slice.breathe();
            Dig d = digs.get(u.id);
            if(d == null) continue;
            if(u.health < d.health - 1f && u.healthf() < 0.7f && armed.any()) d.away = state.tick + calm;
            d.health = u.health;
        }
        for(Vein v : veins){
            Slice.breathe();
            //far ores also have a way that miners fly again and again
            float back = Math.min(20f, v.dst) / Math.max(1f, v.dst), from = v.dst > mineTransferRange ? mineTransferRange / v.dst : 1f - back;
            float x = Mathf.lerp(v.core.x, v.ore.worldx(), from), y = Mathf.lerp(v.core.y, v.ore.worldy(), from), x2 = Mathf.lerp(v.ore.worldx(), v.core.x, back), y2 = Mathf.lerp(v.ore.worldy(), v.core.y, back);
            Building gun = theirs.find(b -> b.isValid() && Intersector.distanceSegmentPoint(x, y, x2, y2, b.x, b.y) < ((Turret)b.block).range + 24f);
            Seq<Unit> near = gun != null || armed.isEmpty() ? null : armed.select(u -> Intersector.distanceSegmentPoint(x, y, x2, y2, u.x, u.y) < u.range() + 24f + Math.min(u.type.speed * 60f, 60f));
            if(near != null && near.any()){
                v.seen = state.tick;
                //flares fly over them all the time and rarely hit one: only who gets hurt leaves, not everybody
                if(v.safe() && near.sumf(u -> u.type.circleTarget ? 0 : u.type.estimateDps()) < 50f) continue;
                float help = 0;
                for(Building b : guns) if(b.isValid() && b.within(x2, y2, ((Turret)b.block).range)) help += Fight.dps(b);
                //our turrets finish them within a few seconds
                if(help * 6f > near.sumf(u -> u.health + u.shield)) near = null;
            }
            if(gun == null && (near == null || near.isEmpty())) continue;
            v.unsafe = Math.max(v.unsafe, state.tick + calm);
            v.units = gun == null;
            v.enemy = gun != null ? gun.block.name : count(near);
            if(v.units && held.contains(u -> digs.get(u.id) != null && digs.get(u.id).at == v)) board.post(name, "guard:" + v.ore.x + "," + v.ore.y, Board.Kind.GUARD, v.ore.x, v.ore.y, 45, 600, v.enemy + " keep miners off the " + v.item.name);
        }
    }

    /** A miner that died where nothing was seen: something is there. */
    private void lost(){
        for(Unit u : held){
            Slice.breathe();
            Dig d = digs.get(u.id);
            if(d == null || u.isValid()) continue;
            digs.remove(u.id);
            if(d.at == null || d.waits || !d.at.safe() || state.tick - d.at.seen < 300) continue;
            d.at.unsafe = state.tick + 1200;
            d.at.enemy = "something unseen";
        }
    }

    // ---- who digs what ----

    /** Items per minute one such unit brings. */
    static float rate(UnitType t, Vein v){
        float fill = t.itemCapacity * (50f + (t.mineHardnessScaling ? v.item.hardness * 15f : 15f)) / (t.mineSpeed * state.rules.unitMineSpeed(player.team()));
        //close to the core the items fly in by themselves, from further away it goes there and back
        if(v.dst - t.mineRange / 2f > mineTransferRange) fill += Math.max(0, 2f * v.dst - 1.5f * t.mineRange - 2f * t.range) / speed(t) + 60f;
        return 3600f * t.itemCapacity / fill;
    }

    private static float speed(UnitType t){
        return t.flying ? Math.min(t.speed, t.accel / t.drag) : t.speed * t.boostMultiplier;
    }

    /** What it is worth that this unit digs there, with everybody else where they are. */
    private float value(Unit u, Dig d, Vein v, CoreBuild at){
        if(d != null && state.tick < d.away || v.ore == null || !v.safe() || !u.canMine(v.item) || !allowed(u.type, v.item)) return 0;
        CoreBuild core = v.core;
        int have = core.items.get(v.item), cap = core.storageCapacity;
        if(have >= cap) return 0;
        float r = rate(u.type, v), k = cap * 0.05f, p = Math.max(0, base[v.item.id] + ahead * dug[v.item.id]);
        if(core != at) r *= Math.max(0, 1f - u.dst(core) / speed(u.type) / (ahead * 3600f));
        //the last quarter of the store counts less and less
        float room = Math.min(1f, 4f * (1f - have / (float)cap)) * (full.get(v.item.id) ? 0.01f : 1f);
        return room * (lacks.get(v.item.id) ? 3f : 1f) * (k / (p + k) - k / (p + ahead * r + k));
    }

    private double awayOf(Unit u){
        Dig d = digs.get(u.id);
        return d == null ? 0 : d.away;
    }

    private void pick(Unit u, boolean choose, ObjectMap<String, Seq<Unit>> news){
        Dig d = digs.get(u.id);
        CoreBuild at = u.closestCore();
        if(at == null) return;
        Vein was = d == null ? null : d.at;
        if(was != null) dug[was.item.id] -= rate(u.type, was);
        float now = was == null ? 0 : value(u, d, was, at);
        Vein to = was;
        boolean may = now == 0 || choose && state.tick - d.since > stay && u.stack.amount <= u.type.itemCapacity * 0.2f;
        if(may || full.get(was.item.id)){
            float best = now * 1.25f;
            for(Vein v : veins){
                Slice.breathe();
                if(v == was || !may && full.get(v.item.id)) continue;
                float w = value(u, d, v, at);
                //what it carries already gets dropped for that
                if(was == null && u.stack.amount > 0 && u.stack.item == v.item) w *= 1.25f;
                if(w > best){
                    best = w;
                    to = v;
                }
            }
            if(best == 0) to = null;
        }
        if(d == null) digs.put(u.id, d = new Dig());
        if(to != null) dug[to.item.id] += rate(u.type, to);
        boolean wait = to == null && veins.contains(v -> (!v.safe() || state.tick < awayOf(u)) && u.canMine(v.item) && allowed(u.type, v.item) && v.core.items.get(v.item) < v.core.storageCapacity);
        if(to == was && wait == d.waits) return;
        //one that was shot at goes and comes back without a word, that happens all the time
        boolean alone = state.tick < d.away;
        if(!alone && !d.alone && (to != was || d.waits)){
            String why = d.waits ? "it is safe again" : was == null ? "free to work" : !was.safe() ? was.enemy + " at the " + was.item.name : full.get(was.item.id) ? was.item.name + " is full" : was.ore == null ? "no " + was.item.name + " ore left" : "the core will need it more than " + was.item.name;
            if(to != null) news.get(why + "\0dig " + to.item.name + (to.core == at ? "" : " at the core " + to.core.tile.x + "," + to.core.tile.y), Seq::new).add(u);
            else if(wait) news.get(why + "\0wait near the core", Seq::new).add(u);
        }
        d.at = to;
        d.waits = wait;
        d.alone = alone && wait;
        d.since = state.tick;
    }

    private void order(Seq<Unit> l){
        ObjectMap<Vein, Seq<Unit>> by = new OrderedMap<>();
        ObjectMap<CoreBuild, Seq<Unit>> go = new OrderedMap<>(), hide = new OrderedMap<>();
        for(Unit u : l){
            Slice.breathe();
            Dig d = digs.get(u.id);
            CoreBuild at = u.closestCore();
            if(d == null || at == null) continue;
            if(d.waits){
                if(Herd.claim(u, name, Herd.MINE, "wait for the enemies to go")) hide.get(at, Seq::new).add(u);
            }else if(d.at == null){
                if(Herd.claim(u, name, Herd.MINE, "nothing to dig")) Herd.command(Seq.with(u), u.type.defaultCommand);
            }else if(Herd.claim(u, name, Herd.MINE, "dig " + d.at.item.name)) (d.at.core == at ? by.get(d.at, Seq::new) : go.get(d.at.core, Seq::new)).add(u);
        }
        for(var e : by) Herd.mine(e.value, e.key.item);
        for(var e : go) Herd.move(e.value, e.key.x, e.key.y);
        for(var e : hide){
            CoreBuild c = e.key;
            Vein v = veins.find(x -> x.core == c && !x.safe());
            float a = v == null ? 0 : c.angleTo(v.ore) + 180f;
            Herd.move(e.value, c.x + Angles.trnsx(a, 40f), c.y + Angles.trnsy(a, 40f));
        }
    }

    // ---- words ----

    static String count(Seq<Unit> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(Unit u : l) m.increment(u.type.name);
        return Ctl.counts(m);
    }

    @Override
    public String line(){
        ObjectMap<String, Seq<Unit>> by = new OrderedMap<>();
        for(Unit u : held){
            Slice.breathe();
            Dig d = digs.get(u.id);
            if(d != null && u.isValid()) by.get(d.waits ? "wait near the core" : d.at == null ? "nothing to dig" : d.at.item.name, Seq::new).add(u);
        }
        if(by.isEmpty()) return "nobody to send, " + rules();
        StringBuilder s = new StringBuilder();
        for(var e : by) s.append(s.length() == 0 ? "" : ", ").append(count(e.value)).append(' ').append(e.key);
        for(Item i : content.items()) if(full.get(i.id) && held.contains(u -> u.canMine(i) && allowed(u.type, i))) s.append("; ").append(i.name).append(" is full");
        for(Vein v : veins) if(!v.safe()) s.append("; ").append(v.enemy).append(" at the ").append(v.item.name);
        if(only.any() || allow.any()) s.append("; ").append(rules());
        return s.toString();
    }
}
