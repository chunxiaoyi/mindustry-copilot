package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/** Looks at the base once a second, so that a report can say what lasts and what was only a moment. */
public class Watch{
    /** seconds an idle share looks back */
    static final int window = 30;

    static class Idle{
        float share;
        int n;
        int seen;
    }

    static final IntMap<Idle> idle = new IntMap<>();
    /** turrets that had enough ammo at some time, and those that were already told to run low */
    static final IntSet armed = new IntSet(), told = new IntSet();
    static int round;
    private static float since;
    private static long lastAmmoCall;

    static class Loss{
        long at;
        int x, y;
        String cause, block;
    }

    static final Seq<Loss> losses = new Seq<>();

    static void reset(){
        idle.clear();
        armed.clear();
        told.clear();
        losses.clear();
        round = 0;
    }

    static void tick(){
        if((since += Time.delta) < 60f) return;
        since = 0;
        round++;
        for(Building b : player.team().data().buildings){
            if(b instanceof ItemTurret.ItemTurretBuild t) ammo(t);
            else if(works(b)){
                Idle i = idle.get(b.id, Idle::new);
                i.n = Math.min(i.n + 1, window);
                i.seen = round;
                i.share += ((rests(b) ? 1f : 0f) - i.share) / i.n;
            }
        }
        if(round % 60 == 0) {
            IntSeq gone = new IntSeq();
            for(var e : idle.entries()) if(e.value.seen < round) gone.add(e.key);
            for(int k = 0; k < gone.size; k++) idle.remove(gone.get(k));
        }
        losses.removeAll(l -> state.tick - l.at > 60 * 60 * 10 || state.tick < l.at);
    }

    /** Things that are supposed to do something all the time. */
    static boolean works(Building b){
        return b.block instanceof GenericCrafter || b.block instanceof Separator || b.block instanceof Drill || b.block instanceof PowerGenerator && b.block.consumers.length > 0
            || b.block instanceof UnitFactory || b.block instanceof Reconstructor || b.block instanceof BeamDrill;
    }

    private static boolean rests(Building b){
        if(!b.enabled) return true;
        if(b instanceof Reconstructor.ReconstructorBuild r && r.payload == null) return false;
        return !b.shouldConsume() || b.efficiency <= 0.01f;
    }

    /** @return share of the last half minute without work, or -1 when it wasn't watched long enough */
    static float share(Building b){
        Idle i = idle.get(b.id);
        return i == null || i.n < 8 ? -1f : i.share;
    }

    // ---- ammunition ----

    static float filled(ItemTurret.ItemTurretBuild t){
        return t.totalAmmo / (float)((ItemTurret)t.block).maxAmmo;
    }

    private static void ammo(ItemTurret.ItemTurretBuild t){
        float f = filled(t);
        if(f >= 0.5f){
            armed.add(t.id);
            told.remove(t.id);
        }else if(f < 0.25f && armed.contains(t.id) && told.add(t.id)){
            Ctl.digest.low.add(t.block.name + "@" + t.tile.x + "," + t.tile.y);
            if(Time.timeSinceMillis(lastAmmoCall) > 60000){
                lastAmmoCall = Time.millis();
                Listen.event("ammo runs low: " + t.block.name + "@" + t.tile.x + "," + t.tile.y + " has " + (int)(f * 100) + "%", true);
            }
        }
    }

    /** Turrets that need shells, by kind, with what fits and lies in the core. */
    static Seq<String> hungry(){
        ObjectMap<Block, Seq<Building>> by = new OrderedMap<>();
        for(Building b : player.team().data().buildings) if(b instanceof ItemTurret.ItemTurretBuild t && filled(t) < 0.25f) by.get(b.block, Seq::new).add(b);
        CoreBuild core = player.team().core();
        Seq<String> l = new Seq<>();
        for(var e : by){
            Seq<Item> fits = ((ItemTurret)e.key).ammoTypes.keys().toSeq();
            if(core != null) fits.sort(i -> -core.items.get(i));
            int none = e.value.count(b -> ((ItemTurret.ItemTurretBuild)b).totalAmmo == 0);
            l.add(e.key.name + "×" + e.value.size + (none == e.value.size ? " without ammo" : " low on ammo" + (none > 0 ? ", " + none + " empty" : "")) + " @ " + View.coords(e.value, 6) + ", takes " + fits.toString("/", i -> i.name + (core == null ? "" : " (core " + core.items.get(i) + ")")));
        }
        return l;
    }

    // ---- why something is gone ----

    static String cause(Building b){
        int x0 = Plan.lo(b.block, b.tile.x) - 1, x1 = Plan.hi(b.block, b.tile.x) + 1, y0 = Plan.lo(b.block, b.tile.y) - 1, y1 = Plan.hi(b.block, b.tile.y) + 1;
        boolean fire = false;
        for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) fire |= Fires.has(x, y);
        Unit[] near = {null};
        float[] best = {Float.MAX_VALUE};
        for(Unit u : Groups.unit){
            if(u.team == b.team || u.team == Team.derelict || u.type.weapons.isEmpty()) continue;
            float d = u.dst(b);
            if(d < u.range() + b.hitSize() / 2f + 40f && d < best[0]){
                best[0] = d;
                near[0] = u;
            }
        }
        if(near[0] != null) return near[0].type.name + (fire ? "+fire" : "");
        for(var d : state.teams.active) if(d.team != b.team && d.team != Team.derelict) for(Building t : View.turrets(d)) if(t.within(b, ((Turret.TurretBuild)t).range() + b.hitSize() / 2f)) return t.block.name + (fire ? "+fire" : "");
        if(Groups.bullet.contains(s -> s.team != b.team && s.team != Team.derelict && s.within(b, 80f))) return "shot" + (fire ? "+fire" : "");
        if(fire){
            String fuel = fuel(b);
            return fuel == null ? "fire" : "fire, it held " + fuel;
        }
        //something that blew up beside it a moment ago
        for(int i = losses.size - 1; i >= 0; i--){
            Loss l = losses.get(i);
            if(state.tick - l.at > 90) break;
            if(Mathf.dst(l.x, l.y, b.tile.x, b.tile.y) < 8 + b.block.size) return l.cause.startsWith("fire") || l.cause.startsWith("explosion") ? l.cause.contains("explosion") ? l.cause : "explosion of " + l.block : l.cause;
        }
        return "unknown";
    }

    static @Nullable String fuel(Building b){
        if(b.items == null) return null;
        Item best = null;
        for(Item i : content.items()) if(i.flammability > 0.2f && b.items.get(i) > 0 && (best == null || b.items.get(i) * i.flammability > b.items.get(best) * best.flammability)) best = i;
        return best == null ? null : best.name;
    }

    static String lost(Building b){
        Loss l = new Loss();
        l.cause = cause(b);
        l.at = (long)state.tick;
        l.x = b.tile.x;
        l.y = b.tile.y;
        l.block = b.block.name;
        losses.add(l);
        if(losses.size > 2000) losses.remove(0);
        return l.cause;
    }

    /** Places that lose buildings again and again, with the reason. */
    static Seq<String> trouble(){
        Seq<String> l = new Seq<>();
        Seq<Loss> left = losses.select(x -> state.tick - x.at < 60 * 60 * 5);
        while(left.any() && l.size < 3){
            Loss a = left.peek();
            Seq<Loss> here = left.select(x -> Mathf.dst(x.x, x.y, a.x, a.y) < 25);
            left.removeAll(here);
            if(here.size < 3) continue;
            ObjectIntMap<String> why = new ObjectIntMap<>();
            for(Loss x : here) why.increment(x.cause);
            l.add(here.size + " buildings lost around " + a.x + "," + a.y + " in the last " + Math.max(1, Mathf.ceil((float)(state.tick - here.min(x -> x.at).at) / 3600f)) + " min: " + Ctl.counts(why));
        }
        return l;
    }

    /** Fires that touch our buildings, one line per place, with what feeds them. */
    static Seq<String> fires(){
        Seq<Building> hot = new Seq<>();
        for(Building b : player.team().data().buildings){
            boolean on = false;
            for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x) && !on; x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y) && !on; y++) on = Fires.has(x, y);
            if(on) hot.add(b);
        }
        Seq<String> l = new Seq<>();
        while(hot.any() && l.size < 3){
            Building a = hot.first();
            Seq<Building> here = hot.select(b -> b.within(a, 20 * 8f));
            hot.removeAll(here);
            ObjectIntMap<String> fuel = new ObjectIntMap<>();
            for(Building b : here){
                String f = fuel(b);
                if(f != null) fuel.increment(f);
            }
            l.add("fire at " + here.size + " buildings around " + a.tile.x + "," + a.tile.y + ": " + kinds(here) + (fuel.isEmpty() ? "" : "; fed by " + fuel.keys().toSeq().toString("/")));
        }
        return l;
    }

    // ---- power ----

    static Seq<String> power(){
        Seq<String> l = new Seq<>();
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        Seq<PowerGraph> all = new Seq<>();
        for(Building b : player.team().data().buildings) if(b.power != null && b.power.graph != null && seen.add(b.power.graph)) all.add(b.power.graph);
        float frame = Time.delta;
        Time.delta = 1f;
        try{
            Seq<Building> dead = new Seq<>();
            float gap = Float.MAX_VALUE;
            String hint = "";
            PowerGraph main = all.isEmpty() ? null : all.max(g -> g.producers.size * 1000f + g.all.size);
            for(PowerGraph g : all){
                Seq<Building> users = new Seq<>();
                for(Building b : g.consumers) if(b.block.consPower != null && !b.block.consPower.buffered) users.add(b);
                if(users.isEmpty()) continue;
                Building u = users.first();
                if(g.producers.isEmpty() && g.getBatteryStored() < 1f){
                    dead.addAll(users);
                    Building near = main == null || main == g || main.producers.isEmpty() ? null : closest(main, u);
                    float d = near == null ? Float.MAX_VALUE : near.dst(u);
                    if(near != null && d < gap){
                        gap = d;
                        hint = u.block.name + "@" + u.tile.x + "," + u.tile.y + " is only " + (int)(d / 8) + " tiles from " + near.block.name + "@" + near.tile.x + "," + near.tile.y;
                    }
                    continue;
                }
                float need = g.getPowerNeeded() * 60, make = g.getPowerProduced() * 60;
                if(need < 1f || make >= need * 0.97f || g.getBatteryStored() > need * 30f) continue;
                ObjectMap<String, Seq<Building>> why = new OrderedMap<>();
                float could = 0;
                for(Building p : g.producers){
                    float full = ((PowerGenerator)p.block).powerProduction * 60f;
                    String w = p.block.consumers.length > 0 ? View.why(p) : null;
                    if(w != null){
                        could += full;
                        why.get(p.block.name + " " + w, Seq::new).add(p);
                    }
                }
                StringBuilder s = new StringBuilder("too little power near " + u.tile.x + "," + u.tile.y + ": makes " + (int)make + "/s of " + (int)need + "/s" + (g.getTotalBatteryCapacity() > 0 ? ", batteries " + (g.getBatteryStored() > need ? "last " + (int)(g.getBatteryStored() / Math.max(1f, need - make)) + " s" : "empty") : ""));
                if(why.size > 0){
                    var k = why.keys().toSeq().sort(x -> -why.get(x).size);
                    s.append("; ").append(why.get(k.first()).size).append(' ').append(k.first()).append(" @ ").append(View.coords(why.get(k.first()), 4)).append(could + make >= need ? ", that would be enough" : "");
                }else s.append("; every generator runs, it needs more of them");
                l.add(s.toString());
            }
            if(dead.any()) l.insert(0, "no power at all: " + kinds(dead) + " @ " + View.coords(dead, 5) + " hang on no generator" + (hint.isEmpty() ? "" : ", " + hint + " on the main grid"));
        }finally{
            Time.delta = frame;
        }
        return l;
    }

    private static Building closest(PowerGraph g, Building to){
        return g.all.min(b -> b.dst2(to));
    }

    private static String kinds(Seq<Building> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(Building b : l) m.increment(b.block.name);
        return Ctl.counts(m);
    }

    // ---- the short list ----

    /** What a player would look at first, the most pressing on top. */
    static Seq<String> first(){
        Seq<String> l = new Seq<>();
        Team team = player.team();
        CoreBuild core = team.core();
        if(core != null && core.healthf() < 0.95f) l.add("the core is at " + (int)(core.healthf() * 100) + "%");
        l.addAll(fires());
        l.addAll(trouble());
        l.addAll(hungry());
        l.addAll(power());
        Flow f = new Flow(null, null);
        Seq<Flow.Jam> jams = f.jams().select(j -> j.at.build != null && (Flow.present(j.at.build) & j.stuck) != 0);
        for(int i = 0; i < Math.min(2, jams.size); i++) l.add("jam: " + jams.get(i) + " (see: mix)");
        if(jams.size > 2) l.add((jams.size - 2) + " more jams, see: mix");
        if(core != null && !state.rules.infiniteResources) for(Item i : content.items()){
            int out = Ctl.digest.spentPerMinute(i), in = Ctl.digest.perMinute(i), have = core.items.get(i);
            if(out <= in || !Ctl.digest.drains(i) || have > (out - in) * 10) continue;
            l.add(i.name + " runs out " + (have < out / 4 ? "now" : "in " + Strings.autoFixed(have / (float)(out - in), 1) + " min") + ": " + have + " left, −" + out + " +" + in + " per minute");
        }
        idleLines(l, 3);
        int ghosts = team.data().plans.size;
        if(ghosts > 0) l.add(ghosts + " destroyed buildings can be put back: rebuild");
        return l;
    }

    /** Machines that stood still for most of the last half minute, one line per kind and reason. */
    static void idleLines(Seq<String> l, int max){
        ObjectMap<String, Seq<Building>> by = new OrderedMap<>();
        for(Building b : player.team().data().buildings){
            if(!works(b) || share(b) < 0.7f) continue;
            String w = View.why(b);
            if(w == null) continue;
            by.get(b.block.name + ": " + w, Seq::new).add(b);
        }
        Seq<String> k = by.keys().toSeq().sort(x -> -by.get(x).size);
        for(int i = 0; i < Math.min(max, k.size); i++) l.add(by.get(k.get(i)).size + " " + k.get(i) + " @ " + View.coords(by.get(k.get(i)), 4));
        if(k.size > max) l.add((k.size - max) + " more reasons why machines stand still, see: builds idle");
    }
}
