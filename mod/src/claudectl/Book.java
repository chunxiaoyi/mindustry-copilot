package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * The one account book: what things are worth right now, what is there, what is set aside and what is promised to whom.
 * All prices come from the recipes of the running game and from what lies in the core, none is written down here.
 * One unit of money is about one sand; copper is a little more, everything made from other things is worth what goes into it.
 */
public class Book{
    /** minutes ahead that count when something is judged */
    public static final float horizon = 10f;
    /** share of what lies above the floor that one goal may use up */
    static float share = 0.6f;

    private static float[] base;
    private static final ObjectSet<Item> raws = new ObjectSet<>();
    private static float powerBase;
    /** what goals still want of each item, and how badly (0 to 100) */
    static float[] wish = new float[0], push = new float[0];
    /** promised to offers that were accepted and not paid yet, and set aside for what somebody is waiting to build */
    static final ItemSeq promised = new ItemSeq(), kept = new ItemSeq();
    static final ItemSeq commissioning=new ItemSeq();
    private static int[] floor = new int[0];
    private static double floorAt = -10000;
    static float powerNeed, powerMade, powerStored, powerRoom;
    static final Seq<Grid> grids = new Seq<>();

    // ---- what a thing is worth by itself ----

    /** What it takes to get one of these, by the easiest way the game knows. */
    public static float base(Item i){
        if(base == null || base.length != content.items().size) work();
        return base[i.id];
    }

    /** Whether it is dug rather than made. */
    static boolean rawItem(Item i){
        base(i);
        return raws.contains(i);
    }

    private static void work(){
        int n = content.items().size;
        float[] b = new float[n];
        java.util.Arrays.fill(b, Float.POSITIVE_INFINITY);
        ObjectSet<Item> raw = raws;
        raw.clear();
        Seq<Block> blocks = content.blocks().select(k -> k.environmentBuildable() && k.isPlaceable() && !state.rules.isBanned(k));
        //ore and sand; what only walls give counts when no recipe of this planet makes it
        for(Block k : content.blocks()) if(k instanceof Floor && !(k instanceof OreBlock o && o.wallOre) && k.itemDrop != null) raw.add(k.itemDrop);
        for(Block k : content.blocks()) if((!(k instanceof Floor) || k instanceof OreBlock o && o.wallOre) && k.itemDrop != null && !blocks.contains(g -> g instanceof GenericCrafter c && c.outputItems != null && Structs.contains(c.outputItems, s -> s.item == k.itemDrop))) raw.add(k.itemDrop);
        for(Item i : raw) b[i.id] = 1f + 0.4f * i.hardness;
        float pw = 0.2f;
        for(int round = 0; round < 12; round++){
            //the cheapest fuel-burning generator tells what power costs; sun and heat are free but rare
            float best = Float.POSITIVE_INFINITY;
            for(Block k : blocks) if(k instanceof ConsumeGenerator g && g.powerProduction > 0 && g.itemDuration > 0){
                float eat = 0;
                for(Consume c : g.consumers){
                    if(c.optional) continue;
                    if(c instanceof ConsumeItems ci) for(ItemStack s : ci.items) eat += s.amount * b[s.item.id];
                    else if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode)){
                        float m = Float.POSITIVE_INFINITY;
                        for(Item i : content.items()) if(f.filter.get(i)) m = Math.min(m, b[i.id] / Math.max(0.1f, f.itemEfficiencyMultiplier(i)));
                        eat += m;
                    }
                }
                if(eat > 0) best = Math.min(best, eat * 3600f / g.itemDuration / (g.powerProduction * 60f));
            }
            if(best < Float.POSITIVE_INFINITY) pw = best;
            for(Block k : blocks){
                if(k instanceof GenericCrafter g && g.outputItems != null){
                    float eat = 0, power = 0;
                    for(Consume c : g.consumers){
                        if(c instanceof ConsumePower w){
                            power += w.usage * 60f;
                            continue;
                        }
                        if(c.optional || c.booster) continue;
                        if(c instanceof ConsumeItems ci) for(ItemStack s : ci.items) eat += s.amount * b[s.item.id];
                        else if(c instanceof ConsumeLiquid l) eat += l.amount * g.craftTime * 0.02f;
                        else if(c instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) eat += s.amount * g.craftTime * 0.02f;
                    }
                    float min = g.craftTime / 3600f;
                    eat += power * pw * min + g.size * g.size * min * 2f;
                    float out = 0;
                    for(ItemStack s : g.outputItems) out += s.amount;
                    for(ItemStack s : g.outputItems) if(!raw.contains(s.item)) b[s.item.id] = Math.min(b[s.item.id], eat / out);
                }else if(k instanceof Separator s){
                    float eat = 0, sum = 0;
                    for(Consume c : s.consumers) if(!c.optional && c instanceof ConsumeItems ci) for(ItemStack q : ci.items) eat += q.amount * b[q.item.id];
                    for(ItemStack r : s.results) sum += r.amount;
                    for(ItemStack r : s.results) if(!raw.contains(r.item)) b[r.item.id] = Math.min(b[r.item.id], (eat + 1f) * 1.5f);
                }
            }
        }
        float top = 1f;
        for(float v : b) if(v < Float.POSITIVE_INFINITY) top = Math.max(top, v);
        for(int i = 0; i < n; i++) if(b[i] == Float.POSITIVE_INFINITY) b[i] = top;
        base = b;
        powerBase = pw;
    }

    // ---- what it is worth here and now ----

    private static @Nullable CoreBuild core(){
        return player.team().core();
    }

    /** How full the core is of it above the floor, 0 to 1. */
    static float full(Item i){
        CoreBuild c = core();
        if(c == null) return 0f;
        if(state.rules.infiniteResources) return 1f;
        return Mathf.clamp((c.items.get(i) - floor(i)) / (float)Math.max(1, c.storageCapacity));
    }

    /** One of these now: four times its base when the core is empty, a quarter when it is full, more while a goal wants it. */
    public static float price(Item i){
        float m = (float)Math.pow(4, 1 - 2 * Math.sqrt(full(i)));
        return base(i) * m * (1f + push(i) / 25f);
    }

    static float push(Item i){
        return i.id < push.length ? push[i.id] : 0f;
    }

    /** What so many more per minute bring until the horizon. What wouldn't fit into the core is worth nothing. */
    public static float flow(Item i, float perMinute){
        CoreBuild c = core();
        float n = perMinute * horizon;
        if(c != null && n > 0 && !state.rules.infiniteResources) n = Math.min(n, Math.max(0, c.storageCapacity - c.items.get(i)) + Math.max(0, Ctl.digest.spentPerMinute(i) - Ctl.digest.perMinute(i)) * horizon);
        return n * price(i);
    }

    public static float value(@Nullable ItemSeq l){
        float v = 0;
        if(l != null) for(ItemStack s : l.toSeq()) v += s.amount * price(s.item);
        return v;
    }

    /** Putting this block up again: the material and the time of a builder. */
    public static float value(Block b){
        float v = b.buildTime / 60f;
        for(ItemStack s : b.requirements) v += s.amount * state.rules.buildCostMultiplier * price(s.item);
        return v;
    }

    /** What is lost with this building: itself, what it holds, and what it would have made until it stands again. */
    public static float value(Building b){
        float v = value(b.block);
        if(b.items != null && !(b instanceof CoreBuild)) for(Item i : content.items()) v += b.items.get(i) * price(i);
        if(b.block instanceof GenericCrafter g && g.outputItems != null && b.efficiency > 0) for(ItemStack s : g.outputItems) v += s.amount * 3600f / g.craftTime * price(s.item);
        if(b instanceof CoreBuild) v += 1_000_000f;
        return v;
    }

    /** Losing one of these units. */
    public static float value(UnitType u){
        ItemStack[] r = u.getTotalRequirements();
        float v = u.health / 20f;
        if(r != null) for(ItemStack s : r) v += s.amount * price(s.item);
        return v;
    }

    /** So much more (or less) power per second until the horizon; dear while the grid is short, cheap while there is plenty. */
    public static float power(float perSecond){
        if(base == null) work();
        float spare = powerMade <= 0 ? 0 : (powerMade - powerNeed) / powerMade, lack = powerShort();
        float m = lack > 0.02f ? 1.5f + 2.5f * Math.min(1f, lack * 4f) : Mathf.clamp(1.5f - 3f * spare, 0.1f, 1.5f);
        return perSecond * powerBase * horizon * m;
    }

    // ---- what may be spent ----

    /** Stays in the core for repairs and ammunition; only what is urgent may go below. */
    public static int floor(Item i){
        if(floorAt < 0 || state.tick - floorAt > 600 || state.tick < floorAt || floor.length != content.items().size) floors();
        return floor[i.id];
    }

    private static void floors(){
        floorAt = state.tick;
        int n = content.items().size;
        float[] f = new float[n];
        CoreBuild c = core();
        floor = new int[n];
        if(c == null || state.rules.infiniteResources) return;
        for(Building b : player.team().data().buildings){
            //a twentieth of the base can be put up again
            if(!(b instanceof CoreBuild)) for(ItemStack s : b.block.requirements) f[s.item.id] += s.amount * state.rules.buildCostMultiplier * 0.05f;
            //and every gun can be filled twice with what it shoots now
            if(b instanceof ItemTurret.ItemTurretBuild t){
                ItemTurret k = (ItemTurret)t.block;
                Item shot = AmmoDemand.serving(t);
                if(shot != null) f[shot.id] += 2f * k.maxAmmo / Math.max(1f, k.ammoTypes.get(shot).ammoMultiplier);
            }
        }
        for(int i = 0; i < n; i++) floor[i] = Math.min(Mathf.ceil(f[i]), c.storageCapacity / 4);
    }

    // Same inputs as the work-order check. A passive observer never refreshes
    // the floor cache (its refresh time affects subsequent investment bids).
    static WorldProjection.Balance balance(CoreBuild c,Item i,int held,int reserve){
        return new WorldProjection.Balance(c.items.get(i),reserve,kept.get(i),
            commissioning.get(i),promised.get(i),held);
    }

    static int observedFloor(Item i){
        return floorAt>=0 && state.tick>=floorAt && state.tick-floorAt<=600 &&
            floor.length==content.items().size ? floor[i.id] : -1;
    }

    /** What is there for new things: above the floor, not promised to somebody else and not set aside. */
    public static int free(Item i){
        return Math.max(0,forProduction(i)-commissioning.get(i));
    }

    static int forProduction(Item i){
        return Math.max(0, left(i) - floor(i) - kept.get(i) - Auto.board.works.held(i,null));
    }

    /** What is there once everything that was promised is paid; what is urgent may go down to nothing. */
    static int left(Item i){
        CoreBuild c = core();
        if(c == null) return 0;
        if(state.rules.infiniteResources) return Integer.MAX_VALUE / 4;
        return Math.max(0, c.items.get(i) - promised.get(i));
    }

    /** Whether so much of it can be there within the horizon, going by what came in lately. */
    static boolean comes(Item i, int amount){
        CoreBuild c = core();
        if(c == null) return false;
        if(state.rules.infiniteResources) return true;
        int floor = floor(i);
        return amount + floor <= c.storageCapacity && c.items.get(i) - floor + (Ctl.digest.perMinute(i) - (Ctl.digest.drains(i) ? Ctl.digest.spentPerMinute(i) : 0)) * horizon >= amount;
    }

    // ---- power ----

    /** One power grid with what is still to be had from it. */
    static class Grid{
        PowerGraph graph;
        float need, made, stored, room;
        /** taken by offers in this round: power per second, and energy out of the batteries */
        float drawn, emptied;

        /** Whether so much more can be drawn for so long, from what is made to spare and what really lies in the batteries. */
        boolean bears(float perSecond, float seconds){
            float spare = made - need - drawn;
            if(perSecond <= spare) return true;
            //a minute of what runs now stays in the batteries
            float lack = perSecond - Math.max(0f, spare);
            return lack * seconds <= stored - emptied - need * 60f;
        }

        void draw(float perSecond, float seconds){
            float spare = Math.max(0f, made - need - drawn);
            if(perSecond > spare) emptied += (perSecond - spare) * seconds;
            drawn += perSecond;
        }
    }

    static void lookAtPower(){
        grids.clear();
        powerNeed = powerMade = powerStored = powerRoom = 0;
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        float frame = Time.delta;
        Time.delta = 1f;
        try{
            for(Building b : player.team().data().buildings){
                if(b.power == null || b.power.graph == null || !seen.add(b.power.graph)) continue;
                Grid g = new Grid();
                g.graph = b.power.graph;
                g.need = g.graph.getPowerNeeded() * 60f;
                g.made = g.graph.getPowerProduced() * 60f;
                g.stored = g.graph.getBatteryStored();
                g.room = g.graph.getTotalBatteryCapacity();
                if(g.need <= 0 && g.made <= 0 && g.room <= 0) continue;
                grids.add(g);
                powerNeed += g.need;
                powerMade += g.made;
                powerStored += g.stored;
                powerRoom += g.room;
            }
        }finally{
            Time.delta = frame;
        }
    }

    /**
     * The grid something at this place hangs on: the one named, the one of what stands there already, dark or not, and for
     * something new the nearest one that can be reached with two nodes. A grid further off is no help.
     */
    static @Nullable Grid grid(@Nullable Building at, int x, int y){
        Building here = at != null ? at : world.build(x, y);
        if(here != null && here.power != null) return grids.find(g -> g.graph == here.power.graph);
        float near = 0;
        for(Block b : content.blocks()) if(b instanceof PowerNode n && Plan.available(b) == null) near = Math.max(near, n.laserRange);
        near = near * 2 * 8f;
        near *= near;
        Grid best = null;
        for(Building b : player.team().data().buildings){
            if(b.power == null || b.power.graph == null || !b.block.connectedPower) continue;
            float d = b.dst2(x * 8f, y * 8f);
            if(d >= near) continue;
            Grid g = grids.find(q -> q.graph == b.power.graph);
            if(g == null) continue;
            near = d;
            best = g;
        }
        return best;
    }

    /** The grid that is worst off weighs most: one with plenty is no help to another one that is dark. */
    static float powerShort(){
        float lack = 0, need = 0;
        for(Grid g : grids){
            lack += Math.max(0f, g.need - g.made);
            need += g.need;
        }
        return need <= 0 ? 0f : lack / need;
    }

    static void reset(){
        AmmoDemand.reset();
        base = null;
        promised.clear();
        commissioning.clear();
        kept.clear();
        grids.clear();
        floorAt = -10000;
        wish = new float[content.items().size];
        push = new float[content.items().size];
    }

    static String text(){
        StringBuilder s = new StringBuilder();
        CoreBuild c = core();
        if(c == null) return "no core\n";
        for(Item i : content.items()){
            if(c.items.get(i) == 0 && push(i) == 0) continue;
            s.append("  ").append(i.name).append(": ").append(c.items.get(i)).append(", kept ").append(floor(i)).append(", promised ").append(promised.get(i)).append(kept.get(i) > 0 ? ", set aside " + kept.get(i) : "").append(", +").append(Ctl.digest.perMinute(i)).append(" −").append(Ctl.digest.spentPerMinute(i)).append("/min, worth ").append(Strings.autoFixed(price(i), 2)).append(push(i) > 0 ? ", wanted" : "").append('\n');
        }
        s.append("  power: makes ").append((int)powerMade).append("/s, needs ").append((int)powerNeed).append("/s").append('\n');
        return s.toString();
    }
}
