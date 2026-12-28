package industry;

import java.io.IOException;
import java.util.*;
import mindustry.type.Item;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.consumers.ConsumeItems;
import industry.FactoryLibrary.Module;
import industry.FactoryLibrary.Part;
import industry.FactoryLibrary.Port;

import static mindustry.content.Blocks.*;
import static mindustry.content.Items.*;
import static mindustry.content.Items.sand;

/** Reviewed two-smelter crop, supplied by an entire four-furnace module.
 * Only its five raw inputs leave the footprint. The vault stays independent
 * of every core and is guarded along with all six unfiltered unloaders. */
final class AlloyColumn {
    static Module connect(String id,List<Part> parts,RecipeFlow<Item> recipes,
                          List<Module> catalog,String spec) throws IOException {
        var fields=spec.split(":");
        if (fields.length!=3 || parts.size()!=9) throw new IOException("incomplete alloy column");
        var seen=new HashSet<Integer>();
        for (var p:parts) {
            int y=p.y(), x=p.x();
            if (p.config()!=null || !seen.add(3*y+x) ||
                    !(p.block()==vault && y==0 || p.block()==unloader && (y==3 || y==7) ||
                            p.block()==surgeSmelter && (y==4 || y==8)))
                throw new IOException("unverified alloy column");
        }
        var source=catalog.stream().filter(m->m.id().equals(fields[1])).findFirst()
                .orElseThrow(()->new IOException("missing silicon module"));
        int span=Integer.parseInt(fields[2]);
        if (!source.whole() || source.output()!=silicon || source.outletX()!=6 || source.outletY()!=2 ||
                source.parts().size()!=13 || source.ports().size()!=2 || span!=8 && span!=1)
            throw new IOException("unverified silicon feed");
        int x0=-span-source.outletX(), y0=1-source.outletY();
        for (var p:source.parts()) {
            parts.add(new Part(p.block(),p.x()+x0,p.y()+y0,p.dir(),p.config()));
            if (p.block() instanceof GenericCrafter c) {
                if (c!=siliconSmelter) throw new IOException("unexpected feeder machine");
                recipes.add(silicon,c.outputItem.amount*60d/c.craftTime);
                ConsumeItems food=c.findConsumer(t->t instanceof ConsumeItems);
                for (var stack:food.items) recipes.consumes(silicon,stack.item,stack.amount*60d/c.craftTime);
            }
        }
        for (int x=-span;x<0;x++) parts.add(new Part(titaniumConveyor,x,1,0,null));
        // The return must not brush an unloader, even at startup or on starvation.
        for (int y:new int[]{5,9}) parts.add(new Part(titaniumConveyor,3,y,0,null));
        for (int y=5;y<=9;y++) parts.add(new Part(titaniumConveyor,4,y,1,null));
        parts.add(new Part(powerNode,-2,7,0,null));
        var flow=recipes.solve();
        var needs=flow.external();
        if (flow.product()!=surgeAlloy || !needs.keySet().equals(Set.of(copper,lead,titanium,coal,sand)))
            throw new IOException("invalid alloy supply");
        var ports=new ArrayList<Port>();
        for (var p:source.ports()) ports.add(new Port(p.item(),p.x()+x0,p.y()+y0,p.dir(),needs.get(p.item())));
        ports.add(new Port(copper,0,-1,1,needs.get(copper)));
        ports.add(new Port(titanium,2,-1,1,needs.get(titanium)));
        ports.add(new Port(lead,3,1,2,needs.get(lead)));
        return new Module(id,surgeAlloy,flow.rate(),List.copyOf(parts),List.copyOf(ports),
                4,10,true,false,true,true,null,0,null,null,null,source);
    }
}
