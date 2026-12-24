package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Test helpers that a normal player doesn't have. Each use is counted in the match itself and survives saving. */
public class Cheat{
    static final String key = "claude-control-cheats";

    static int count(){
        return arc.util.Strings.parseInt(state.rules.tags.get(key, "0"), 0);
    }

    static String suffix(){
        String s = "";
        if(count() > 0) s += " · CHEATS USED " + count() + "×";
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) s += " · infinite resources";
        return s;
    }

    static void run(Ctl.Batch b, Cmd.Args a){
        if(state.isMenu()) throw new CmdError("no match is running");
        if(net.active()) throw new CmdError("no cheats in multiplayer");
        if(a.has() && a.peek().equals("count")){
            a.next("");
            b.print(numbers());
            return;
        }
        String what = a.next("what to do: give, fill, set, spawn, kill, heal, hurt, fire, empty, ammo, free, clear, cover, smash, wound, probe, storm, tally, count, wave, rule, unlock");
        String done;
        CoreBuild core = player.team().core();
        switch(what){
            case "give" -> {
                if(core == null) throw new CmdError("you have no core");
                Item it = Cmd.item(a.next("item"));
                int n = a.integer("amount");
                int before = core.items.get(it);
                core.items.set(it, Mathf.clamp(before + n, 0, core.storageCapacity));
                done = "gave " + (core.items.get(it) - before) + " " + it.name + ", core has " + core.items.get(it) + "/" + core.storageCapacity;
            }
            case "fill" -> {
                if(core == null) throw new CmdError("you have no core");
                for(Item i : content.items()) if(i.isOnPlanet(state.getPlanet()) && !i.isHidden()) core.items.set(i, core.storageCapacity);
                done = "filled the core";
            }
            case "set" -> {
                Block k = Cmd.block(a.next("block"));
                int[] p = Cmd.pos(a.next("x,y"));
                int rot = 0;
                Team team = player.team();
                while(a.has()){
                    String s = a.next("");
                    Integer r = Cmd.rotOrNull(s);
                    if(r != null) rot = r;
                    else team = team(s);
                }
                Tile t = world.tile(p[0], p[1]);
                if(t == null) throw new CmdError("outside the map");
                t.setNet(k, team, rot);
                done = "set " + k.name + "@" + p[0] + "," + p[1] + " for " + team.name;
            }
            case "spawn" -> {
                UnitType u = Cmd.unit(a.next("unit type"));
                int n = 1;
                int[] p = null;
                Team team = state.rules.waveTeam;
                while(a.has()){
                    String s = a.next("");
                    if(p == null && Cmd.isPos(s)) p = Cmd.pos(s);
                    else if(s.matches("\\d+")) n = Mathf.clamp(Integer.parseInt(s), 1, 500);
                    else team = team(s);
                }
                if(p == null) throw new CmdError("say where: cheat spawn dagger 5 x,y [team]");
                for(int i = 0; i < n; i++) u.spawn(team, p[0] * 8 + Mathf.range(n > 1 ? 16 : 0), p[1] * 8 + Mathf.range(n > 1 ? 16 : 0));
                done = "spawned " + n + " " + u.name + " for " + team.name + " at " + p[0] + "," + p[1];
            }
            case "kill" -> {
                int n = 0;
                boolean mine = a.flag("me");
                for(Unit u : Groups.unit.copy(new Seq<>())) if(mine ? u.team == player.team() && !u.isPlayer() : u.team != player.team()){
                    if(mine) u.remove();
                    else u.kill();
                    n++;
                }
                done = "killed " + n + (mine ? " of your units" : " enemy units");
            }
            case "heal" -> {
                for(Building x : player.team().data().buildings) x.heal();
                done = "healed all your buildings";
            }
            case "hurt" -> {
                int[] p = Cmd.pos(a.next("x,y"));
                Building x = world.build(p[0], p[1]);
                if(x == null) throw new CmdError("no building there");
                x.health = Math.max(1f, x.maxHealth * (a.has() ? a.integer("percent") : 5) / 100f);
                done = "hurt " + x.block.name + "@" + x.tile.x + "," + x.tile.y + " down to " + (int)x.health;
            }
            case "fire" -> {
                int[] p = Cmd.pos(a.next("x,y"));
                for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++) if(world.tile(p[0] + dx, p[1] + dy) != null) mindustry.entities.Fires.create(world.tile(p[0] + dx, p[1] + dy));
                done = "set fire at " + p[0] + "," + p[1];
            }
            case "smash" -> {
                //the same number picks the same buildings again
                int[] p = Cmd.pos(a.next("x,y"));
                int r = a.integer("radius"), share = a.integer("percent");
                Rand rand = new Rand(a.has() ? a.integer("random number") : 1);
                Seq<Building> l = player.team().data().buildings.select(x -> !(x instanceof CoreBuild) && x.within(p[0] * 8f, p[1] * 8f, r * 8f)).sort(x -> x.pos());
                int n = 0;
                for(Building x : l) if(rand.chance(share / 100f)){
                    x.kill();
                    n++;
                }
                done = "destroyed " + n + " of " + l.size + " buildings";
            }
            case "wound" -> {
                int[] p = Cmd.pos(a.next("x,y"));
                int r = a.integer("radius"), left = a.integer("percent left"), n = 0;
                for(Building x : player.team().data().buildings) if(!(x instanceof CoreBuild) && x.within(p[0] * 8f, p[1] * 8f, r * 8f)){
                    x.health = Math.max(1f, x.maxHealth * left / 100f);
                    indexer.notifyHealthChanged(x);
                    n++;
                }
                done = "hurt " + n + " buildings";
            }
            case "probe" -> {
                //one line for scripts: what is ready, what is missing
                int turrets = 0, ready = 0, damaged = 0, hurt = 0;
                float missing = 0;
                for(Building x : player.team().data().buildings){
                    if(x.damaged() && !(x.block instanceof mindustry.world.blocks.ConstructBlock)){
                        damaged++;
                        missing += x.maxHealth - x.health;
                    }
                    if(!(x instanceof Turret.TurretBuild t)) continue;
                    turrets++;
                    if(x.healthf() < 0.95f) hurt++;
                    if(t.hasAmmo() && (x.block.consPower == null || x.power.status > 0.3f)) ready++;
                }
                ObjectIntMap<String> u = new ObjectIntMap<>();
                float hp = 0;
                for(Unit x : player.team().data().units) if(!x.spawnedByCore){
                    u.increment(x.type.name);
                    hp += x.health;
                }
                b.print("PROBE t=" + (long)state.tick + " ghosts=" + player.team().data().plans.size + " turrets=" + turrets + " ready=" + ready + " damaged=" + damaged + " missing=" + (int)missing + " hurt=" + hurt + " builds=" + player.team().data().buildings.size + " units=" + Ctl.counts(u).replace(' ', ',') + " hp=" + (int)hp + " enemies=" + Groups.unit.count(x -> x.team != player.team()) + " gone=" + Seq.with(player.team().data().plans).toString(",", x -> x.block.name + "@" + x.x + ":" + x.y));
                return;
            }
            case "empty" -> {
                int n = 0;
                for(Building x : player.team().data().buildings) if(x instanceof ItemTurret.ItemTurretBuild t){
                    t.ammo.clear();
                    t.totalAmmo = 0;
                    n++;
                }
                done = "emptied " + n + " turrets";
            }
            case "ammo" -> {
                int n = 0;
                Team team = a.has() && content.item(a.peek()) == null ? team(a.next("")) : player.team();
                //turrets of a team that cheats never run dry, like those of the bases on the game's own attack maps
                if(a.flag("always")) team.rules().cheat = true;
                Item only = a.has() ? Cmd.item(a.next("item")) : null;
                for(Building x : team.data().buildings) if(x instanceof ItemTurret.ItemTurretBuild t && x.block instanceof ItemTurret it){
                    Item best = only != null && it.ammoTypes.containsKey(only) ? only : it.ammoTypes.keys().toSeq().peek();
                    if(only != null){
                        t.ammo.clear();
                        t.totalAmmo = 0;
                    }
                    t.handleStack(best, t.acceptStack(best, 100, null), null);
                    n++;
                }
                done = "loaded " + n + " turrets";
            }
            case "free" -> {
                Team team = team(a.next("team"));
                boolean on = !a.flag("off");
                team.rules().cheat = on;
                done = team.name + (on ? " needs no power and no ammunition" : " needs power and ammunition again");
            }
            case "clear" -> {
                int[] p = Cmd.pos(a.next("x,y")), q = Cmd.pos(a.next("x,y"));
                Seq<Tile> changed = new Seq<>();
                for(int x = Math.min(p[0], q[0]); x <= Math.max(p[0], q[0]); x++) for(int y = Math.min(p[1], q[1]); y <= Math.max(p[1], q[1]); y++){
                    Tile t = world.tile(x, y);
                    if(t == null || t.block() == Blocks.air && t.floor() == Blocks.stone) continue;
                    if(t.build != null) t.build.tile.remove();
                    else if(t.block() != Blocks.air) t.setBlock(Blocks.air);
                    if(t.floor() != Blocks.stone) t.setFloor(Blocks.stone.asFloor());
                    changed.add(t);
                }
                //only now, each tile remembers what its neighbours are
                changed.each(t -> pathfinder.updateTile(t));
                //or their builders come and put everything up again
                for(var d : state.teams.present) d.plans.clear();
                done = "cleared the ground from " + p[0] + "," + p[1] + " to " + q[0] + "," + q[1];
            }
            case "storm" -> {
                //the same orders as an algorithm gives: along the route, then at the target
                Seq<Unit> l = Cmd.select(a.next("which units"));
                int[] p = Cmd.pos(a.next("target"));
                Building t = world.build(p[0], p[1]);
                if(l.isEmpty() || t == null) throw new CmdError("no such units or no building there");
                float cx = l.sumf(Unit::x) / l.size, cy = l.sumf(Unit::y) / l.size;
                Herd.attack(l, a.flag("direct") ? null : Fight.route(l.min(u -> u.type.speed).type, cx, cy, t.x, t.y), t);
                done = l.size + " units attack " + t.block.name;
            }
            case "tally" -> {
                int[] p = Cmd.pos(a.next("target"));
                Building t = world.build(p[0], p[1]);
                float mine = 0, theirs = 0;
                int n = 0, m = 0;
                for(Unit u : Groups.unit) if(!u.isPlayer() && !u.spawnedByCore && !u.type.weapons.isEmpty()){
                    if(u.team == player.team()){
                        mine += Math.max(0, u.health);
                        n++;
                    }else{
                        theirs += u.health;
                        m++;
                    }
                }
                done = "tally target " + (t == null || t.team == player.team() ? 0 : (int)Math.ceil(t.health)) + " mine " + n + " " + (int)mine + " theirs " + m + " " + (int)theirs + " @" + (int)(player.team().data().units.select(u -> !u.isPlayer()).sumf(Unit::x) / Math.max(1, n) / 8) + "," + (int)(player.team().data().units.select(u -> !u.isPlayer()).sumf(Unit::y) / Math.max(1, n) / 8);
            }
            case "cover" -> {
                Item it = Cmd.item(a.next("item"));
                int r = a.integer("tiles from the core"), n = 0;
                for(Tile t : world.tiles) if(t.drop() == it && t.block() == Blocks.air && core != null && t.within(core, r * 8f)){
                    t.setNet(Blocks.copperWall, player.team(), 0);
                    n++;
                }
                done = "covered " + n + " tiles of " + it.name + " ore";
            }
            case "wave" -> {
                state.wave = Math.max(1, a.integer("wave number"));
                done = "wave counter set to " + state.wave;
            }
            case "rule" -> {
                String k = a.next("rule name"), v = a.next("value");
                try{
                    var f = Rules.class.getField(k);
                    Class<?> t = f.getType();
                    if(t == boolean.class) f.setBoolean(state.rules, v.equals("true") || v.equals("on"));
                    else if(t == float.class) f.setFloat(state.rules, Float.parseFloat(v));
                    else if(t == int.class) f.setInt(state.rules, Integer.parseInt(v));
                    else throw new CmdError("only true/false and number rules can be set");
                    done = "rule " + k + " = " + f.get(state.rules);
                }catch(NoSuchFieldException e){
                    throw new CmdError("no rule called " + k);
                }catch(NumberFormatException e){
                    throw new CmdError(v + " isn't a number");
                }catch(IllegalAccessException e){
                    throw new CmdError("that rule can't be changed");
                }
            }
            case "unlock" -> {
                UnlockableContent c = Cmd.anyContent(a.next("name"));
                c.unlock();
                done = "unlocked " + c.name + " (kept in this game's profile, not only in this match)";
            }
            default -> throw new CmdError("unknown cheat " + what + ", there are: give, fill, set, spawn, kill, heal, hurt, fire, empty, ammo, free, clear, cover, smash, wound, probe, storm, tally, count, wave, rule, unlock");
        }
        state.rules.tags.put(key, "" + (count() + 1));
        Ctl.note("CHEAT " + done);
        b.print("[CHEAT] " + done);
    }

    /** One line for test scripts, changes nothing. */
    private static String numbers(){
        StringBuilder s = new StringBuilder("COUNT t=" + (long)state.tick + " orders=" + Herd.orders + " log=" + Auto.entries);
        for(Team t : new Team[]{player.team(), state.rules.waveTeam}){
            String k = t == player.team() ? "me" : "foe";
            var units = t.data().units.select(u -> !u.spawnedByCore);
            s.append(' ').append(k).append("Units=").append(units.size).append(' ').append(k).append("Health=").append((int)units.sumf(u -> u.health)).append(' ').append(k).append("Buildings=").append(t.data().buildings.size)
                .append(' ').append(k).append("Core=").append(t.core() == null ? 0 : (int)t.core().health);
        }
        return s.toString();
    }

    static Team team(String s){
        if(s.equals("me") || s.equals("mine")) return player.team();
        if(s.equals("enemy")) return state.rules.waveTeam;
        for(Team t : Team.baseTeams) if(t.name.equals(s)) return t;
        throw new CmdError("unknown team " + s + ", use me, enemy, " + new Seq<>(Team.baseTeams).toString(", ", t -> t.name));
    }
}
