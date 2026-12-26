package claudectl;

import arc.struct.*;
import mindustry.type.Item;
import mindustry.world.blocks.storage.Unloader;

/** Throughput at the boundary of a core-attached blueprint, per minute.
 * The core can supply stock as well as current income. EconModel owns the
 * inventory check, this pass measures only the physical connections. */
final class CorePorts{
    private static final class Tap{
        long items;
        float room;
    }

    static float load(EconFlow f,EconPrint p,Item product){
        float nominal=p.rate.item[product.id];
        if(!(nominal>0)) return 0;
        long out=EconFlow.bit(product);
        var taps=new ObjectMap<EconFlow.Node,Tap>();
        var exits=new ObjectSet<EconFlow.Node>();
        for(var node:f.nodes){
            if(EconBooks.core(node)){
                for(int i=0;i<node.from.size;i++){
                    var source=node.from.get(i);
                    if(source.fresh && (node.fromItems.get(i)&out)!=0) exits.add(source);
                }
            }
            if(!node.fresh) continue;
            if(node.block instanceof Unloader && EconFlow.unloads(node)==product &&
                f.near(node).contains(EconBooks::core) &&
                f.near(node).contains(n->n.fresh && (n.holds&out)!=0)) exits.add(node);
            for(int i=0;i<node.from.size;i++){
                var source=node.from.get(i);
                if(!source.fresh || !(source.block instanceof Unloader) || !f.near(source).contains(EconBooks::core)) continue;
                // One unloader may feed several neighbours and may change
                // filters over time. Its timer still ticks only once.
                Tap t=taps.get(source,Tap::new);
                t.items|=node.fromItems.get(i);
                t.room+=EconBooks.carries(node.block);
            }
        }
        float away=0;
        for(var n:exits) away+=EconBooks.carries(n.block);
        if(!(away>0)) return 0;
        long[] masks=new long[taps.size];
        float[] capacity=new float[taps.size];
        int k=0;
        for(var entry:taps){
            masks[k]=entry.value.items;
            capacity[k++]=Math.min(entry.value.room,EconBooks.carries(entry.key.block));
        }
        return Math.min(away/nominal,shared(p.rate.item,masks,capacity));
    }

    /** Every subset of ingredients must fit through the union of its taps.
     * Checking just singletons and the total misses a pair sharing one tap
     * while an unrelated third ingredient has excess capacity. */
    static float shared(float[] net,long[] masks,float[] capacity){
        long inputs=0;
        for(int i=0;i<net.length;i++) if(net[i]<-.1f){
            if(i>=Long.SIZE) return 0;
            inputs|=1L<<i;
        }
        float run=1;
        // Avoid exponential work for modded recipes. A proportional split
        // is feasible, though less flexible than the exact allocation.
        if(Long.bitCount(inputs)>10){
            for(long pending=inputs;pending!=0;pending&=pending-1){
                long bit=Long.lowestOneBit(pending);
                float part=0;
                for(int i=0;i<masks.length;i++) if((masks[i]&bit)!=0)
                    part+=capacity[i]/demand(net,masks[i]&inputs);
                run=Math.min(run,part);
            }
            return run;
        }
        for(long subset=inputs;subset!=0;subset=(subset-1)&inputs){
            float available=0;
            for(int i=0;i<masks.length;i++) if((masks[i]&subset)!=0) available+=capacity[i];
            if(!(available>0)) return 0;
            run=Math.min(run,available/demand(net,subset));
        }
        return run;
    }

    private static float demand(float[] net,long mask){
        float sum=0;
        for(;mask!=0;mask&=mask-1) sum-=net[Long.numberOfTrailingZeros(mask)];
        return sum;
    }
}
