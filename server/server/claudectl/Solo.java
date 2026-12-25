package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/** The simple way to play alone, the one that better ones have to beat: drills on what the core lacks, turrets where the enemy comes in, ammunition carried by hand. */
public class Solo extends Algo{
    private Ctl.Batch sent;
    private String what;
    private double busySince = -1, lastRebuild;
    private int leftBefore;
    private final ObjectMap<String, Double> notBefore = new ObjectMap<>();
    private final ObjectIntMap<String> misses = new ObjectIntMap<>();

    Solo(){
        super("solo", 60, "plays alone in the simplest way: drills, turrets towards the enemy, ammunition by hand");
        on = false;
    }

    @Override
    public void reset(){
        sent = null;
        busySince = -1;
        lastRebuild = 0;
        notBefore.clear();
        misses.clear();
    }

    @Override
    public String line(){
        return player.team().core() == null ? null : drills(null) + " drills, " + turrets().size + " turrets" + (what == null ? "" : ", " + what);
    }

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        if(core == null || player.dead()) return;
        for(ItemTurret.ItemTurretBuild t : turrets()) if(!Pilot.supplies.containsKey(t)){
            Item a = ammo((ItemTurret)t.block, core);
            if(a != null) Pilot.supplies.put(t, Seq.with(a));
        }
        if(sent != null){
            if(sent.done.getCount() > 0) return;
            boolean bad = sent.failed || sent.out.indexOf("✗") >= 0;
            if(bad) misses.increment(what);
            boolean field = what.startsWith("mine ") && misses.get(what, 0) < 4;
            notBefore.put(what, state.tick + (bad ? field ? 120 : 1200.0 * misses.get(what, 1) : 300));
            Auto.log(name, what, bad ? "did not work: " + first(sent.out.toString()) : "ordered: " + first(sent.out.toString()));
            sent = null;
        }
        if(!Pilot.queueEmpty()){
            int left = Pilot.waiting.size + Pilot.held.size + player.unit().plans.size;
            if(busySince < 0 || left < leftBefore) busySince = state.tick;
            leftBefore = left;
            if(state.tick - busySince < 60 * 90) return;
            busySince = -1;
            order("cancel all", "cancel all");
            return;
        }
        busySince = -1;

        if(player.team().data().plans.size > 0 && state.tick - lastRebuild > 1800){
            lastRebuild = state.tick;
            if(order("rebuild", "rebuild")) return;
        }
        int copper = drills(content.item("copper")), lead = drills(content.item("lead")), guns = turrets().size;
        if(copper < 6 && dig("copper", 6) || lead < 3 && dig("lead", 3)) return;
        //copper pays for drills, belts, turrets and ammunition alike: it comes before lead until twenty drills dig it
        if(guns >= 2 + state.wave / 2 && copper < 20 && dig("copper", 6)) return;
        if(guns < Math.min(40, 3 + state.wave) && gun(core)) return;
        int cu = core.items.get(content.item("copper")), pb = core.items.get(content.item("lead"));
        if(copper < 60 && cu < core.storageCapacity / 2 && (cu <= pb || copper < 2 * lead) && dig("copper", 6)) return;
        if(lead < 30 && pb < core.storageCapacity / 2 && pb < 2 * cu + 200 && dig("lead", 6)) return;
        if(drills(content.item("titanium")) < 10 && dig("titanium", 5)) return;
        if(guns < 40) gun(core);
    }

    private static String first(String s){
        s = s.trim();
        int n = s.indexOf('\n');
        s = n < 0 ? s : s.substring(0, n);
        return s.length() > 150 ? s.substring(0, 150) + "…" : s;
    }

    private boolean order(String key, String line){
        if(state.tick < notBefore.get(key, -1e9)) return false;
        what = key;
        sent = new Ctl.Batch(line);
        Ctl.submit(sent);
        return true;
    }

    /** Only with a drill that the core can pay right now: a queue that waits for something nobody makes blocks everything behind it. */
    private boolean dig(String item, int n){
        CoreBuild core = player.team().core();
        Item i = content.item(item);
        if(!indexer.hasOre(i)) return false;
        Drill best = null;
        for(Block b : content.blocks()){
            if(!(b instanceof Drill d) || d.tier < i.hardness || d.size > 3 || d.buildVisibility != BuildVisibility.shown || d.consPower != null) continue;
            boolean can = true;
            for(ItemStack s : d.requirements) if(core.items.get(s.item) < s.amount * 2 * state.rules.buildCostMultiplier) can = false;
            if(can && (best == null || d.drillTime < best.drillTime)) best = d;
        }
        //a field close by is soon full: look further each time nothing was found
        return best != null && order("mine " + item, "mine " + item + " " + n + " drill=" + best.name + " r=" + Math.min(40, 14 + 9 * misses.get("mine " + item, 0)));
    }

    private static int drills(@Nullable Item i){
        int n = 0;
        for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && (i == null || d.dominantItem == i)) n++;
        return n;
    }

    private static Seq<ItemTurret.ItemTurretBuild> turrets(){
        Seq<ItemTurret.ItemTurretBuild> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b instanceof ItemTurret.ItemTurretBuild t) l.add(t);
        return l;
    }

    private static float worth(BulletType b, ItemTurret t){
        return (b.damage + b.splashDamage) * t.shoot.shots * 60f / t.reload;
    }

    private static @Nullable Item ammo(ItemTurret t, CoreBuild core){
        Item best = null;
        for(Item i : t.ammoTypes.keys()) if(core.items.get(i) >= 30 && (best == null || worth(t.ammoTypes.get(i), t) > worth(t.ammoTypes.get(best), t))) best = i;
        return best;
    }

    private boolean gun(CoreBuild core){
        int air = turrets().count(t -> ((Turret)t.block).targetAir), ground = turrets().count(t -> ((Turret)t.block).targetGround);
        ItemTurret pick = null;
        float score = 0;
        for(Block b : content.blocks()){
            if(!(b instanceof ItemTurret t) || t.size > 3 || (air <= ground ? !t.targetAir : !t.targetGround)) continue;
            Item a = ammo(t, core);
            if(a == null) continue;
            float price = 0;
            boolean can = true;
            for(ItemStack s : t.requirements){
                if(core.items.get(s.item) < s.amount * state.rules.buildCostMultiplier + 40) can = false;
                price += s.amount * Math.max(0.3f, s.item.cost);
            }
            float v = worth(t.ammoTypes.get(a), t) * t.range / 8f / Math.max(20f, price);
            if(can && v > score){
                score = v;
                pick = t;
            }
        }
        if(pick == null) return false;
        Tile at = spot(pick, core);
        return at != null && order("turret " + pick.name, "build " + pick.name + " " + at.x + "," + at.y);
    }

    /** Where the way of the enemy comes close to the core. */
    private static Tile gate(CoreBuild core){
        Tile from = null;
        for(Tile t : spawner.getSpawns()) if(from == null || t.dst2(core) < from.dst2(core)) from = t;
        CoreBuild foe = state.teams.closestEnemyCore(core.x, core.y, core.team);
        if(from == null && foe != null) from = foe.tile;
        if(from == null) return core.tile;
        float near = (core.block.size / 2f + 9) * tilesize;
        try{
            var field = pathfinder.getField(from.build == null ? state.rules.waveTeam : from.build.team, Pathfinder.costGround, Pathfinder.fieldCore);
            Tile t = from;
            for(int i = 0; i < 3000 && !t.within(core, near); i++){
                Tile n = pathfinder.getTargetTile(t, field);
                if(n == null || n == t) break;
                t = n;
            }
            if(t.within(core, near + 8)) return t;
        }catch(Throwable ignored){
        }
        float a = core.angleTo(from.worldx(), from.worldy());
        return world.tileWorld(core.x + Angles.trnsx(a, near), core.y + Angles.trnsy(a, near));
    }

    private static @Nullable Tile spot(Block b, CoreBuild core){
        Tile g = gate(core);
        if(g == null) g = core.tile;
        for(int r = 1; r < 14; r++){
            int start = Mathf.random(7);
            for(int k = 0; k < 8 * r; k++){
                float a = (k + start) * 360f / (8 * r);
                int x = Math.round(g.x + Angles.trnsx(a, r)), y = Math.round(g.y + Angles.trnsy(a, r));
                Tile t = world.tile(x, y);
                if(t == null || t.within(core, (core.block.size / 2f + 2.5f + b.size / 2f) * tilesize)) continue;
                if(Plan.whyNot(b, x, y, 0, null) == null) return t;
            }
        }
        return null;
    }
}
