package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.type.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;

/** Choose the objective separately from site search and permission to
 * retire a building. A quote is not an order to demolish its predecessor. */
final class ProductionStrategy{
    private ProductionStrategy(){}

    /** Consider existing productive lines even when no material has run
     * out. The expensive blueprint search will verify actual gain later. */
    static @Nullable Item opportunity(Econ e,CoreBuild core,ObjectFloatMap<Item> deferred){
        Item selected=null;
        float best=0;
        for(var line:e.books.lines){
            Item item=line.item;
            int stock=core.items.get(item);
            if(stock>=core.storageCapacity/2 || deferred.get(item,0f)>state.tick ||
                !EconUpgrade.starter(line)) continue;
            float old=line.brings();
            if(old<=0) continue;
            for(var design:Econ.prints.values()){
                if(!design.read || design.trouble!=null || !design.dry() ||
                    !design.out.contains(port->port.item==item)) continue;
                float out=ProductionLoad.output(design,item,EconBooks.carries(EconStep.belt(9999)));
                if(!ProductionLedger.improves(old,out)) continue;
                float useful=Math.min(core.storageCapacity-stock,(out-old)*10f);
                if(useful>best){ best=useful; selected=item; }
            }
        }
        return selected;
    }

    /** Compare equal-deadline alternatives, including the first funded
     * upgrade of a multi-step plan. Subsequent steps are always replanned. */
    static @Nullable Econ.Plot choose(Seq<Econ.Plot> eligible,Item product,float idle,boolean canUpgrade){
        Econ.Plot fastest=eligible.min(p->p.time);
        if(!canUpgrade || fastest==null || fastest.time>=Econ.never*.5f) return fastest;
        float limit=Math.min(fastest.time*1.1f,idle*(1f-Econ.worth)), gain=0;
        Econ.Plot winner=fastest;
        for(Econ.Plot p:eligible){
            if(p.time>limit || p.steps.isEmpty() || !(p.steps.first() instanceof EconStep.Make make) ||
                make.item!=product || make.upgrade==null) continue;
            float extra=EconUpgrade.extra(make.upgrade,600f);
            if(extra>gain || extra==gain && p.time<winner.time){ winner=p; gain=extra; }
        }
        return winner;
    }
}
