package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/**
 * What an item is worth right now, one table for everybody who has to choose: what to dig next, whose machine gets its load
 * first, which machine goes dark when there isn't enough power. Whoever plans the base writes the prices; without a planner
 * an item is worth the more the less there is of it.
 */
final class Worth{
    private static final ObjectFloatMap<Item> price = new ObjectFloatMap<>();
    private static double at = -1e9;

    static void put(ObjectFloatMap<Item> p){
        price.clear();
        price.putAll(p);
        at = state.tick;
    }

    static float of(Item i){
        if(state.tick >= at && state.tick - at < 60 * 60 * 3 && price.containsKey(i)) return price.get(i, 0f);
        var core = player.team().core();
        if(core == null) return 0.01f * i.cost;
        float full = core.items.get(i) / (float)Math.max(1, core.storageCapacity);
        return Math.max(0.02f, 1f - full) * (0.5f + i.cost) / (core.items.get(i) + 200f);
    }

    /** What a machine adds in a minute at full speed: what it makes less what it eats. */
    static float adds(Building b){
        if(b.block instanceof GenericCrafter g){
            float v = 0;
            if(g.outputItems != null) for(ItemStack s : g.outputItems) v += of(s.item) * s.amount;
            for(Consume c : g.consumers) if(!c.optional && c instanceof ConsumeItems i) for(ItemStack s : i.items) v -= 0.5f * of(s.item) * s.amount;
            return Math.max(v, 0f) * 3600f / g.craftTime;
        }
        if(b instanceof Drill.DrillBuild d && d.dominantItem != null) return of(d.dominantItem) * 3600f / ((Drill)d.block).getDrillTime(d.dominantItem) * d.dominantItems;
        return 0;
    }

    /** power it draws a second */
    static float draws(Building b){
        return b.block.consPower == null || b.block.consPower.buffered ? 0 : b.block.consPower.requestedPower(b) * 60f;
    }

    /**
     * Who goes dark first, lowest first. Unit factories before anything that makes something, then what speeds machines up, then
     * the machines by what they add for their power. What shoots, heals or keeps the power plants going never does.
     */
    static float rank(Building b){
        if(b.block instanceof UnitFactory || b.block instanceof Reconstructor) return 0;
        if(b.block instanceof OverdriveProjector) return 1;
        if(!(b.block instanceof GenericCrafter || b instanceof Drill.DrillBuild) || b.block == Blocks.coalCentrifuge || b.block == Blocks.pyratiteMixer) return Float.MAX_VALUE;
        if(b instanceof Drill.DrillBuild d && d.dominantItem != null && d.dominantItem.flammability > 0.2f) return Float.MAX_VALUE;
        return 2f + 1000f * adds(b) / Math.max(1f, draws(b));
    }
}
