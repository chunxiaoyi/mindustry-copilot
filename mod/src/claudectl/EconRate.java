package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** What something eats and makes: items per minute, liquids and power per second, all of it read from the content. Eating is negative. */
public class EconRate{
    final float[] item = new float[content.items().size], liquid = new float[content.liquids().size];
    /** what comes from something that burns or splits any of several items, by the bits of those items */
    final ObjectFloatMap<Long> either = new ObjectFloatMap<>();
    float power;

    void clear(){
        java.util.Arrays.fill(item, 0f);
        java.util.Arrays.fill(liquid, 0f);
        either.clear();
        power = 0;
    }

    void add(EconRate o, float times){
        for(int i = 0; i < item.length; i++) item[i] += o.item[i] * times;
        for(int i = 0; i < liquid.length; i++) liquid[i] += o.liquid[i] * times;
        for(var e : o.either) either.increment(e.key, 0f, e.value * times);
        power += o.power * times;
    }

    /** A machine at full speed. @param scale overdrive, @param dig what a drill stands on, @param ores on how many tiles, @param wet with its liquid booster */
    static EconRate of(Block k, float scale, @Nullable Item dig, int ores, boolean wet){
        EconRate r = new EconRate();
        r.plus(k, scale, dig, ores, wet);
        return r;
    }

    void plus(Block k, float scale, @Nullable Item dig, int ores, boolean wet){
        float t = Budget.period(k) / scale;
        for(Consume c : k.consumers){
            if(c instanceof ConsumePower w){
                if(!w.buffered) power -= w.usage * 60f;
                continue;
            }
            if(c.optional || c.booster){
                if(wet && c.booster && c instanceof ConsumeLiquid l) liquid[l.liquid.id] -= l.amount * 60f * scale;
                continue;
            }
            if(c instanceof ConsumeItems i && t > 0) for(ItemStack s : i.items) item[s.item.id] -= s.amount * 3600f / t;
            else if(c instanceof ConsumeItemFilter f && t > 0 && !(c instanceof ConsumeItemExplode)){
                long any = 0;
                for(Item i : EconFlow.items()) if(f.filter.get(i)) any |= EconFlow.bit(i);
                either.increment(any, 0f, -3600f / t);
            }else if(c instanceof ConsumeLiquid l) liquid[l.liquid.id] -= l.amount * 60f * scale;
            else if(c instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) liquid[s.liquid.id] -= s.amount * 60f * scale;
        }
        if(k instanceof GenericCrafter g){
            if(g.outputItems != null) for(ItemStack s : g.outputItems) item[s.item.id] += s.amount * 3600f / t;
            if(g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) liquid[s.liquid.id] += s.amount * 60f * scale;
        }else if(k instanceof Separator s){
            int sum = 0;
            for(ItemStack i : s.results) sum += i.amount;
            for(ItemStack i : s.results) item[i.item.id] += i.amount * 3600f / t / sum;
        }else if(k instanceof PowerGenerator g){
            power += g.powerProduction * 60f;
            if(k instanceof ConsumeGenerator c && c.outputLiquid != null) liquid[c.outputLiquid.liquid.id] += c.outputLiquid.amount * 60f * scale;
        }else if(k instanceof SolidPump s) liquid[s.result.id] += s.pumpAmount * 60f * scale;
        else if(k instanceof Drill d && dig != null) item[dig.id] += digs(d, dig, ores, wet) * scale;
    }

    /** items per minute */
    static float digs(Drill d, Item i, int ores, boolean wet){
        return DrillFlow.capacity(d,i,ores,wet?1:0,1);
    }

    /** A building that stands, at full speed with the overdrive and water it has now. */
    static EconRate of(Building b){
        float scale = b.timeScale();
        if(b instanceof Drill.DrillBuild d) return of(b.block, scale, d.dominantItem, d.dominantItems, wet(d));
        EconRate r = of(b.block, scale, null, 0, false);
        if(b instanceof PowerGenerator.GeneratorBuild g && !(b.block instanceof ConsumeGenerator || b.block instanceof NuclearReactor || b.block instanceof ImpactReactor)) r.power = g.getPowerProduction() * 60f;
        if(b instanceof Pump.PumpBuild p && !(b.block instanceof SolidPump) && p.liquidDrop != null) r.liquid[p.liquidDrop.id] += p.amount * ((Pump)b.block).pumpAmount * 60f * scale;
        if(b instanceof UnitFactory.UnitFactoryBuild u && u.currentPlan >= 0){
            var plan = ((UnitFactory)b.block).plans.get(u.currentPlan);
            for(ItemStack s : plan.requirements) r.item[s.item.id] -= s.amount * state.rules.unitCost(b.team) * 3600f / plan.time * scale * state.rules.unitBuildSpeed(b.team);
        }
        return r;
    }

    /** Asks the booster itself: a drill that is full counts as dry in optionalEfficiency. */
    static boolean wet(Drill.DrillBuild d){
        for(Consume c : d.block.optionalConsumers) if(c.booster && c instanceof ConsumeLiquid) return c.efficiency(d) > 0.3f;
        return false;
    }

    /** ticks one plain builder would need, before its own speed counts */
    static float effort(Seq<BuildPlan> plans){
        float t = 0;
        for(BuildPlan p : plans) if(!p.breaking && p.block != null) t += p.block.buildTime * state.rules.buildCostMultiplier;
        return t;
    }

    /** Overdrive that a projector gives without anything but power. */
    static float boost(Seq<BuildPlan> plans, BuildPlan p){
        float best = 1f;
        if(!p.block.canOverdrive) return best;
        for(BuildPlan o : plans) if(o.block instanceof OverdriveProjector k && !arc.util.Structs.contains(k.consumers, c -> c instanceof ConsumeItems && !c.optional) && k.speedBoost > best
            && Mathf.dst(o.drawx(), o.drawy(), p.drawx(), p.drawy()) < k.range + p.block.size * tilesize / 2f) best = k.speedBoost;
        return best;
    }
}
