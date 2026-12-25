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
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/**
 * The simple way to play alone, the one that better ones have to beat: drills on what the core lacks, turrets where the
 * enemy comes in, ammunition by a branch of the nearest mining belt and by hand until that stands.
 */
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
            boolean field = what.startsWith("mine ") && misses.get(what, 0) < 4 || what.equals("feed");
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
        if(feed(core)) return;
        int copper = drills(content.item("copper")), lead = drills(content.item("lead")), guns = turrets().size;
        if(copper < 6 && dig("copper", 6) || lead < 3 && dig("lead", 3)) return;
        //copper pays for drills, belts, turrets and ammunition alike: it comes before lead until twenty drills dig it
        if(guns >= 2 + state.wave / 2 && copper < 20 && dig("copper", 6)) return;
        if(guns < Math.min(40, 3 + state.wave) && gun(core)) return;
        int cu = core.items.get(content.item("copper")), pb = core.items.get(content.item("lead"));
        if(copper < 120 && cu < core.storageCapacity / 2 && (cu <= pb || copper < 2 * lead) && dig("copper", 6)) return;
        //lead buys little early on, its drills cost the copper that turrets and shells are made of
        if(lead < 30 && pb < Math.min(1000, core.storageCapacity / 2) && pb < 2 * cu + 200 && dig("lead", 6)) return;
        if(drills(content.item("titanium")) < 10 && dig("titanium", 5)) return;
        //what lies in the core shoots at nobody
        if(guns < 40 || guns < 120 && cu > 1000) gun(core);
    }

    /** The first line, and what comes after it when that is only the order again. */
    private static String first(String s){
        s = s.trim();
        String[] l = s.split("\n");
        s = l[0].trim() + (l[0].startsWith("✗") && l.length > 1 ? " " + l[1].trim() : "");
        return s.length() > 220 ? s.substring(0, 220) + "…" : s;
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

    /** Turrets that no belt leads to get a branch of a belt that carries ammunition anyway. */
    private boolean feed(CoreBuild core){
        if(state.tick < notBefore.get("feed", -1e9) || turrets().size < 3) return false;
        Flow flow = new Grid().flow();
        Seq<ItemTurret.ItemTurretBuild> dry = turrets().select(t -> {
            Flow.Node n = flow.at(t.tile.x, t.tile.y);
            return n == null || Flow.gets(n) == 0;
        });
        if(dry.size < 3){
            notBefore.put("feed", state.tick + 600);
            return false;
        }
        //the ones that stand together with most others, a box around them says which
        ItemTurret.ItemTurretBuild mid = dry.max(t -> dry.count(o -> o.within(t, 6 * tilesize)));
        Seq<ItemTurret.ItemTurretBuild> near = dry.select(o -> o.within(mid, 6 * tilesize));
        int x0 = near.min(t -> t.tile.x).tile.x, x1 = near.max(t -> t.tile.x).tile.x, y0 = near.min(t -> t.tile.y).tile.y, y1 = near.max(t -> t.tile.y).tile.y;
        Building best = null;
        Item with = null;
        float score = Float.POSITIVE_INFINITY;
        for(Building b : player.team().data().buildings){
            if(!(b instanceof Conveyor.ConveyorBuild) || misses.get("branch " + b.pos(), 0) > 0) continue;
            Flow.Node n = flow.at(b.tile.x, b.tile.y);
            if(n == null || Long.bitCount(n.items) != 1) continue;
            Item i = null;
            for(Item o : content.items()) if(n.items == Flow.bit(o)) i = o;
            Item shell = i;
            if(i == null || !near.contains(t -> ((ItemTurret)t.block).ammoTypes.containsKey(shell))) continue;
            float d = b.dst(mid) / tilesize;
            if(d < score && d < 60){
                score = d;
                best = b;
                with = i;
            }
        }
        if(best == null){
            notBefore.put("feed", state.tick + 1200);
            return false;
        }
        //each place is tried once, when it doesn't work the next one along the belt gets its turn
        misses.put("branch " + best.pos(), 1);
        return order("feed", "ammo " + x0 + "," + y0 + " " + x1 + "," + y1 + " item=" + with.name + " from=" + best.tile.x + "," + best.tile.y);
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
        //one by one as long as it is tight, several at once from a full core
        int many = Mathf.clamp(core.items.get(content.item("copper")) / 400, 1, 5);
        Seq<Tile> at = new Seq<>();
        for(int k = 0; k < many; k++){
            Tile t = spot(pick, core, at);
            if(t != null) at.add(t);
        }
        ItemTurret what = pick;
        return at.any() && order("turret " + pick.name, at.toString("\n", t -> "build " + what.name + " " + t.x + "," + t.y));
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

    private static @Nullable Tile spot(Block b, CoreBuild core, Seq<Tile> taken){
        Tile g = gate(core);
        if(g == null) g = core.tile;
        for(int r = 1; r < 14; r++){
            int start = Mathf.random(7);
            for(int k = 0; k < 8 * r; k++){
                float a = (k + start) * 360f / (8 * r);
                int x = Math.round(g.x + Angles.trnsx(a, r)), y = Math.round(g.y + Angles.trnsy(a, r));
                Tile t = world.tile(x, y);
                if(t == null || taken.contains(o -> Math.max(Math.abs(o.x - x), Math.abs(o.y - y)) < b.size) || t.within(core, (core.block.size / 2f + 2.5f + b.size / 2f) * tilesize)) continue;
                if(Plan.whyNot(b, x, y, 0, null) == null) return t;
            }
        }
        return null;
    }
}
