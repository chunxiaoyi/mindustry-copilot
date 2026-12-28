package industry;

import java.io.IOException;
import java.util.*;
import industry.FactoryLibrary.Module;
import industry.FactoryLibrary.Part;
import mindustry.content.Items;
import mindustry.content.Liquids;
import mindustry.ctype.UnlockableContent;
import mindustry.world.Block;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import static mindustry.content.Blocks.*;
import static java.util.Map.entry;

/** Reviewed whole pump-fed graphite plant. Item recipes run per craft,
 * continuous liquids per tick. Oil and coal never leave this module. */
final class Aquatic {
    private final RecipeFlow<UnlockableContent> flow=new RecipeFlow<>();
    private final Map<Block,Integer> remaining=new HashMap<>(Map.ofEntries(
            entry(rotaryPump,2),entry(cultivator,5),entry(sporePress,1),entry(coalCentrifuge,3),
            entry(multiPress,1),entry(itemBridge,5),entry(bridgeConduit,2),entry(overflowGate,1),
            entry(liquidJunction,2),entry(powerNode,2),entry(message,1)));

    void add(Block b) throws IOException {
        if (remaining.merge(b,-1,Integer::sum)<0) throw new IOException("unexpected aquatic part "+b);
        if (!(b instanceof GenericCrafter c)) return;
        UnlockableContent out;
        if (b==sporePress && c.outputItems==null && c.outputLiquids!=null && c.outputLiquids.length==1) {
            out=c.outputLiquid.liquid;
            flow.add(out,60d*c.outputLiquid.amount);
        } else if (c.outputLiquids==null && c.outputItems!=null && c.outputItems.length==1) {
            out=c.outputItem.item;
            flow.add(out,60d*c.outputItem.amount/c.craftTime);
        } else throw new IOException("unexpected aquatic recipe");
        for (var use:c.consumers) {
            if (use instanceof ConsumeItems food) {
                for (var s:food.items) flow.consumes(out,s.item,60d*s.amount/c.craftTime);
            } else if (use instanceof ConsumeLiquid liquid) flow.consumes(out,liquid.liquid,60d*liquid.amount);
            else if (!(use instanceof ConsumePower)) throw new IOException("unsupported aquatic input");
        }
    }

    Module read(String id,List<Part> parts,int width,int height,int x,int y) throws IOException {
        if (remaining.values().stream().anyMatch(n->n!=0) ||
                parts.stream().mapToInt(p->p.block().size*p.block().size).sum()!=width*height ||
                parts.stream().filter(p->p.block()==itemBridge && p.config()!=null).count()!=3 ||
                parts.stream().filter(p->p.block()==bridgeConduit && p.config()!=null).count()!=1)
            throw new IOException("incomplete aquatic layout");
        if (x!=width-1 || y!=height || parts.stream().noneMatch(p->p.block()==multiPress &&
                p.x()+multiPress.size==width && p.y()+multiPress.size==height))
            throw new IOException("aquatic outlet");
        var plan=flow.solve();
        if (plan.product()!=Items.graphite || !plan.external().keySet().equals(Set.of(Liquids.water)) ||
                !plan.duty().keySet().equals(Set.of(Items.graphite,Items.coal,Liquids.oil,Items.sporePod)))
            throw new IOException("aquatic supply");
        double water=plan.external().get(Liquids.water);
        var pump=(Pump)rotaryPump;
        if (water>2*pump.size*pump.size*pump.pumpAmount*60d+1e-5)
            throw new IOException("insufficient aquatic pumps");
        return new Module(id,Items.graphite,plan.rate(),List.copyOf(parts),List.of(),x,y,true,true,true,false,
                null,water,null,null,null,null);
    }

    // Each pump serves two dedicated cultivators. The second also supplies
    // the press. Their remaining 12 and 6 water/s feed the shared cultivator.
    // Require both complete intakes. A surplus on one cannot cover the other.
    static double load(Module m,FactorySurvey.Origin pos) {
        if (!m.aquatic()) return 0;
        for (var p:m.parts()) {
            if (p.block()==rotaryPump) {
                for (int x=0;x<rotaryPump.size;x++) for (int y=0;y<rotaryPump.size;y++) {
                    var t=pos.tile(p.x()+x,p.y()+y,1);
                    if (t==null || t.floor().liquidDrop!=Liquids.water || !(t.floor().liquidMultiplier>=1)) return 0;
                }
            } else if (p.block()==cultivator) {
                var t=pos.tile(p.x(),p.y(),cultivator.size);
                if (t==null || !(LocalStore.efficiency((AttributeCrafter)cultivator,t)>=1)) return 0;
            }
        }
        return 1;
    }
}
