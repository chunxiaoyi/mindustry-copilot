package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * What a building is worth to be sped up, and what it hurts to lose it. Everything is counted in floor time, one tile kept
 * busy for one tick: a drill's item costs the ticks its ore tile needs, a factory's item costs what went into it plus the
 * ticks its floor was taken, power costs the floor of the generator that makes it. So nothing here is a hand-made table,
 * a patched or modded game brings its own numbers.
 */
class AuraWorth{
    /** floor time per item, per unit of liquid, and per unit of power; 0 when nothing here makes it */
    final float[] item = new float[content.items().size], liquid = new float[content.liquids().size];
    float power;
    /** minutes a typical factory needs to make goods worth its own price; puts things that don't make goods on the same scale */
    float payback = 10f;

    /**
     * What an item or unit of liquid lets this base make, never less than its price. First row: one more of it, which only helps
     * who is short of it. Second row: one that is there already, which is missed by everybody who uses it. Liquids after items.
     */
    private final float[][] use = new float[2][item.length + liquid.length], rate = new float[2][item.length + liquid.length], sum = new float[2][item.length + liquid.length];
    /** what a unit of power lets a grid make */
    private final ObjectFloatMap<PowerGraph> stake = new ObjectFloatMap<>();

    private static boolean here(Block b){
        return b.isVisible() && b.isPlaceable() && b.environmentBuildable();
    }

    private final Seq<Block> all = content.blocks().select(AuraWorth::here);
    private final ObjectSet<Item> ores = new ObjectSet<>();
    private final ObjectSet<Liquid> pools = new ObjectSet<>();
    private int row, round;

    /** All at once, for tests. */
    AuraWorth(){
        this(false);
        while(!price()) ;
    }

    /** @param later the prices come in slices, by calling {@link #price()} until it says that it is done */
    AuraWorth(boolean later){
        float inf = Float.POSITIVE_INFINITY;
        java.util.Arrays.fill(item, inf);
        java.util.Arrays.fill(liquid, inf);
        power = inf;
        //what the ground here lacks still has the price it has elsewhere
        for(Block b : content.blocks()) if(b instanceof Floor f && f.itemDrop != null && b.environmentBuildable()) ores.add(f.itemDrop);
    }

    /** One slice of the price list. @return whether it is complete */
    boolean price(){
        if(row < world.height()){
            //only what this map has: a floor of cryofluid exists in the game, but nowhere to put a pump on it
            for(int end = Math.min(world.height(), row + Math.max(1, 20000 / Math.max(1, world.width()))); row < end; row++) for(int x = 0; x < world.width(); x++){
                Tile t = world.rawTile(x, row);
                if(t.floor().liquidDrop != null) pools.add(t.floor().liquidDrop);
                Item i = t.drop();
                if(i != null) ores.add(i);
            }
            return false;
        }
        //every recipe leans on others, so go round until the numbers have settled
        if(round < 12){
            recipes(round++);
            return false;
        }
        if(round == 12){
            round++;
            for(int i = 0; i < item.length; i++) if(!Float.isFinite(item[i])) item[i] = 0;
            for(int i = 0; i < liquid.length; i++) if(!Float.isFinite(liquid[i])) liquid[i] = 0;
            if(!Float.isFinite(power)) power = 0;
            FloatSeq back = new FloatSeq();
            for(Block b : all) if(b instanceof GenericCrafter g && makes(g) > 0) back.add(price(b) / makes(g));
            if(back.size > 0){
                back.sort();
                payback = Math.max(0.1f, back.get(back.size / 2));
            }
        }
        return true;
    }

    private void recipes(int round){
        float inf = Float.POSITIVE_INFINITY;
        for(Block b : all){
            float area = b.size * b.size;
            float run = area + (b.consPower != null && !b.consPower.buffered ? b.consPower.usage * power : 0f);
            if(Float.isNaN(run)) run = inf;
            if(b instanceof Drill d){
                for(Item i : ores) if(i.hardness <= d.tier) item[i.id] = Math.min(item[i.id], d.getDrillTime(i) * (round == 0 ? area : run) / area);
            }else if(b instanceof GenericCrafter g){
                float c = run * g.craftTime + eats(g, g.craftTime);
                if(g.outputItems != null){
                    int n = 0;
                    for(ItemStack s : g.outputItems) n += s.amount;
                    for(ItemStack s : g.outputItems) item[s.item.id] = Math.min(item[s.item.id], c / Math.max(1, n));
                }else if(g.outputLiquids != null){
                    float n = 0;
                    for(LiquidStack s : g.outputLiquids) n += s.amount * g.craftTime;
                    for(LiquidStack s : g.outputLiquids) liquid[s.liquid.id] = Math.min(liquid[s.liquid.id], c / n);
                }
            }else if(b instanceof Fracker f) liquid[f.result.id] = Math.min(liquid[f.result.id], (run + eats(f, f.itemUseTime) / f.itemUseTime) / f.pumpAmount);
            else if(b instanceof SolidPump s) liquid[s.result.id] = Math.min(liquid[s.result.id], run / s.pumpAmount);
            else if(b instanceof Pump p) for(Liquid l : pools) liquid[l.id] = Math.min(liquid[l.id], (round == 0 ? area : run) / area / p.pumpAmount);
            else if(b instanceof PowerGenerator g && g.powerProduction > 0){
                //reactors are cheap per unit but nobody starts with one, and what they risk is not in the price
                if(hot(b)) continue;
                float t = b instanceof ConsumeGenerator c ? c.itemDuration : 60f;
                power = Math.min(power, (area + eats(g, t) / t) / g.powerProduction);
            }
        }
    }

    // ---- what this base leans on ----

    /** a machine that turns something into something else */
    static boolean link(Building b){
        return b.block.canOverdrive && (b.block instanceof GenericCrafter || b.block instanceof Separator || b.block instanceof PowerGenerator || b.block instanceof Drill || b.block instanceof SolidPump || b.block instanceof UnitFactory || b.block instanceof Reconstructor);
    }

    /** Another round begins, the prices stay. */
    void fresh(){
        stake.clear();
        for(int m = 0; m < 2; m++){
            java.util.Arrays.fill(use[m], 0f);
            java.util.Arrays.fill(rate[m], 0f);
            java.util.Arrays.fill(sum[m], 0f);
        }
        work = typical = 0f;
        machines = 0;
    }

    /** Adds what one machine makes of its power. Once for all links, before {@link #lean}. */
    void stake(Building b){
        if(b.power == null || b.block.consPower == null || b.block.consPower.buffered || b.block instanceof PowerGenerator) return;
        stake.increment(b.power.graph, 0f, Math.max(0f, makes(b, 1) - eats(b)) * busy(b) * b.timeScale());
    }

    /**
     * Passes the worth of what a machine makes on to each thing it can't do without: with one of them missing all of it is gone,
     * so a mixer that feeds a reactor counts for the reactor. After all links {@link #settle}, and that a few times over, as long
     * as chains are.
     */
    void lean(Building b){
        if(!b.enabled) return;
        float run = busy(b) * b.timeScale(), more = Math.max(0f, makes(b, 0) - eats(b)), there = Math.max(0f, makes(b, 1) - eats(b)), every = every(b);
        work += there * run;
        machines++;
        for(Consume k : b.block.consumers){
            float part = 1f;
            if(k.optional || k.booster){
                //water makes a drill faster, that much of the ore is owed to it
                if(!(b instanceof Drill.DrillBuild d) || !(k instanceof ConsumeLiquid) || d.optionalEfficiency <= 0f) continue;
                part = 1f - 1f / Mathf.sqr(((Drill)b.block).liquidBoostIntensity);
            }
            if(k instanceof ConsumeItems i) for(ItemStack s : i.items) owe(s.item.id, s.amount / every, item[s.item.id], b.items.get(s.item) < s.amount ? more * part : 0f, there * part, b.timeScale(), run);
            else if(k instanceof ConsumeItemFilter f){
                boolean none = !content.items().contains(i -> f.filter.get(i) && b.items.has(i));
                for(Item i : content.items()) if(f.filter.get(i) && (none ? item[i.id] > 0f : b.items.has(i))){
                    owe(i.id, 1f / every, item[i.id], none ? more * part : 0f, there * part, b.timeScale(), run);
                    break;
                }
            }else if(k instanceof ConsumeLiquid l) owe(b, l.liquid, l.amount, more * part, there * part, run);
            else if(k instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) owe(b, s.liquid, s.amount, more * part, there * part, run);
        }
    }

    /** what an average machine here makes in a minute */
    private float typical, work;
    private int machines;

    private void owe(Building b, Liquid l, float r, float more, float there, float run){
        //the last tenth of a tank comes and goes, below that it waits for more
        float dry = Mathf.clamp(1f - b.liquids.get(l) / b.block.liquidCapacity * 10f);
        owe(item.length + l.id, r, liquid[l.id], more * dry, there, b.timeScale(), run);
    }

    private void owe(int id, float r, float price, float more, float there, float could, float run){
        if(r <= 0f) return;
        rate[0][id] += r * could;
        sum[0][id] += (r * price + more) * could;
        rate[1][id] += r * run;
        sum[1][id] += (r * price + there) * run;
    }

    void settle(){
        typical = machines == 0 ? 0f : work / machines * 3600f;
        work = 0f;
        machines = 0;
        for(int m = 0; m < 2; m++){
            for(int i = 0; i < use[m].length; i++){
                float p = i < item.length ? item[i] : liquid[i - item.length];
                use[m][i] = rate[m][i] <= 0f ? p : Math.max(p, sum[m][i] / rate[m][i]);
            }
            java.util.Arrays.fill(rate[m], 0f);
            java.util.Arrays.fill(sum[m], 0f);
        }
    }

    /** All of it at once, for tests; the live round spreads it out. */
    void lean(Seq<Building> all){
        for(Building b : all) if(link(b)) stake(b);
        for(int i = 0; i < 5; i++){
            for(Building b : all) if(link(b)) lean(b);
            settle();
        }
    }

    /** ticks between two rounds of a machine */
    private static float every(Building b){
        Block k = b.block;
        if(k instanceof GenericCrafter g) return g.craftTime;
        if(k instanceof Separator g) return g.craftTime;
        if(k instanceof ConsumeGenerator g) return g.itemDuration;
        if(k instanceof NuclearReactor g) return g.itemDuration;
        if(k instanceof ImpactReactor g) return g.itemDuration;
        if(k instanceof Reconstructor g) return g.constructTime;
        if(k instanceof Fracker g) return g.itemUseTime;
        return 60f;
    }

    /** floor time a tick that goes into it at plain speed, power not included */
    private float eats(Building b){
        if(b instanceof UnitFactory.UnitFactoryBuild) return makes(b, 1);
        float t = every(b);
        return eats(b.block, t) / t;
    }

    /** Worth of a unit of power on this grid. What is there already is missed as soon as others lean on it, more of it only when it is short. */
    private float watt(Building b, boolean there){
        if(b.power == null || b.power.graph == null) return 0f;
        float need = b.power.graph.getLastPowerNeeded(), make = b.power.graph.getLastPowerProduced();
        if(need <= 0.0001f) return 0f;
        return Math.max(power, stake.get(b.power.graph, 0f) / need) * (there ? Mathf.clamp(need / Math.max(make, 0.0001f)) : tight(b));
    }

    /** floor time that goes into one round of this block, power not included */
    private float eats(Block b, float ticks){
        float c = 0;
        for(Consume k : b.consumers){
            if(k.optional || k.booster) continue;
            if(k instanceof ConsumeItems i) for(ItemStack s : i.items) c += s.amount * item[s.item.id];
            else if(k instanceof ConsumeItemFilter f){
                float best = Float.POSITIVE_INFINITY;
                for(Item i : content.items()) if(f.filter.get(i)) best = Math.min(best, item[i.id]);
                c += best;
            }else if(k instanceof ConsumeLiquid l) c += l.amount * ticks * liquid[l.liquid.id];
            else if(k instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) c += s.amount * ticks * liquid[s.liquid.id];
        }
        return c;
    }

    /** what it costs to put it up */
    float price(Block b){
        float c = 0;
        for(ItemStack s : b.requirements) c += s.amount * item[s.item.id];
        return c;
    }

    float price(ItemStack[] l){
        float c = 0;
        if(l != null) for(ItemStack s : l) c += s.amount * item[s.item.id];
        return c;
    }

    /** goods per minute of a factory that never waits */
    float makes(GenericCrafter g){
        float c = price(g.outputItems) / g.craftTime;
        if(g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) c += s.amount * liquid[s.liquid.id];
        return c * 3600f;
    }

    /** More speed makes these burn through their coolant faster than somebody may have planned for, and then they blow up or go out. */
    static boolean hot(Block b){
        return b instanceof NuclearReactor || b instanceof ImpactReactor || b instanceof VariableReactor;
    }

    /** 1 while an item is wanted, less once the core is more than half full of it; never nothing, it may be used up on the way */
    static float wanted(Item i){
        var core = player.team().core();
        if(core == null || i == null) return 1f;
        return Mathf.clamp(2f * (1f - core.items.get(i) / (float)Math.max(1, core.getMaximumAccepted(i))), 0.1f, 1f);
    }

    static final boolean reconstructorDuty=Boolean.parseBoolean(System.getProperty("claudectl.reconstructorDuty","true"));

    /** share of the time it works; speeding up a machine that waits for input or can't get rid of its goods gives nothing */
    static float busy(Building b){
        // Watch deliberately excludes an empty reconstructor from fault
        // alerts. That is not evidence of productive work for an overdrive.
        if(reconstructorDuty && b instanceof Reconstructor.ReconstructorBuild r && r.payload==null) return 0f;
        //a pump never says that it waits, but one that stays full pumps more than anybody drinks
        if(b instanceof Pump.PumpBuild && b.liquids != null) return b.efficiency <= 0.01f ? 0f : Mathf.clamp((1f - b.liquids.currentAmount() / b.block.liquidCapacity) * 4f, 0.1f, 1f);
        float s = Watch.share(b);
        //the server never tells a client what these really do, so its own guess counts half
        if(s >= 0) return net.client() && !b.block.sync ? 1f - s / 2f : 1f - s;
        return b.enabled && b.efficiency > 0.01f && b.shouldConsume() ? 1f : 0f;
    }

    /** 0 when the grid has power to spare, 1 when it is short, so that power only counts where somebody misses it */
    static float tight(Building b){
        if(b.power == null || b.power.graph == null) return 0f;
        float need = b.power.graph.getLastPowerNeeded(), make = b.power.graph.getLastPowerProduced();
        return need <= 0.0001f ? 0f : Mathf.clamp((1.2f - make / need) / 0.2f);
    }

    /** share of the time there is something to shoot at; a turret earns nothing in between, a factory never stops */
    static final float fight = 0.1f;

    /**
     * Value per minute gained for every +100% speed, at the pace it has now. Negative for what should not be sped up.
     * @param risk how likely it is to be in a fight, 0 to 1
     */
    float speed(Building b, float risk){
        float v = output(b, risk);
        return b.block instanceof PowerGenerator || b.block instanceof BaseTurret || b.block instanceof MendProjector ? v : v * busy(b);
    }

    /** The same for a machine that never waits. */
    float output(Building b, float risk){
        Block k = b.block;
        if(!k.canOverdrive) return 0f;
        if(k instanceof BaseTurret || k instanceof MendProjector) return price(k) / payback * fight * risk;
        //one that has been running faster for a while has the coolant for it
        if(hot(k) && b.timeScale() < 1.01f) return -((PowerGenerator)k).powerProduction * power * 3600f;
        float v = makes(b, b.timeScale() > 1.01f ? 1 : 0);
        if(v <= 0f) return 0f;
        float draw = k.consPower != null && !k.consPower.buffered && !(k instanceof PowerGenerator) ? k.consPower.usage * power * tight(b) : 0f;
        return (v - draw) * 3600f;
    }

    /** What a machine makes in a tick at its plain speed. @param m 0 to price it as more than there is, 1 as what is there already */
    private float makes(Building b, int m){
        Block k = b.block;
        if(k instanceof PowerGenerator g) return b instanceof PowerGenerator.GeneratorBuild x ? x.productionEfficiency * g.powerProduction * watt(b, m == 1) : 0f;
        if(b instanceof Drill.DrillBuild d && k instanceof Drill t)
            return d.dominantItem == null ? 0f : d.dominantItems / t.getDrillTime(d.dominantItem) * Mathf.lerp(1f, t.liquidBoostIntensity * t.liquidBoostIntensity, d.optionalEfficiency) * use(d.dominantItem, m);
        if(k instanceof GenericCrafter g){
            float v = use(g.outputItems, m) / g.craftTime;
            if(g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) v += s.amount * use(s.liquid, m);
            return v;
        }
        if(k instanceof Separator s){
            int n = 0;
            for(ItemStack r : s.results) n += r.amount;
            return use(s.results, m) / Math.max(1, n) / s.craftTime;
        }
        if(b instanceof SolidPump.SolidPumpBuild p && k instanceof SolidPump s) return s.pumpAmount * p.validTiles * use(s.result, m);
        if(b instanceof Pump.PumpBuild p && k instanceof Pump s) return p.liquidDrop == null ? 0f : s.pumpAmount * p.amount * use(p.liquidDrop, m);
        if(b instanceof UnitFactory.UnitFactoryBuild u && k instanceof UnitFactory f){
            if(u.currentPlan < 0 || u.currentPlan >= f.plans.size) return 0f;
            var p = f.plans.get(u.currentPlan);
            return price(p.requirements) / p.time;
        }
        return k instanceof Reconstructor r ? eats(k, r.constructTime) / r.constructTime : 0f;
    }

    /** What a machine adds a minute at its plain speed, at plain prices, less what it eats. */
    float adds(Building b){
        return Math.max(0f, makes(b, 1) - eats(b)) * 3600f;
    }

    /** worth of one more of it here, less while the core is full of it */
    private float use(Item i, int m){
        return Math.max(use[m][i.id], item[i.id]) * wanted(i);
    }

    private float use(Liquid l, int m){
        return Math.max(use[m][item.length + l.id], liquid[l.id]);
    }

    private float use(ItemStack[] l, int m){
        float c = 0;
        if(l != null) for(ItemStack s : l) c += s.amount * use(s.item, m);
        return c;
    }

    /** What it hurts to lose this building: its price, and a minute of what stops until it stands again. A piece of a line stops about one machine. */
    float pain(Building b){
        Block k = b.block;
        float p = price(k);
        if(link(b)) p += Math.max(0f, makes(b, 1) * 3600f);
        else if(!(k instanceof Wall) && !(k instanceof BaseTurret) && (b.items != null || b.liquids != null || b.power != null)) p += typical;
        //the match is over without the core, its price in copper and lead doesn't say that
        return k instanceof CoreBlock ? p * 4f : p;
    }
}
