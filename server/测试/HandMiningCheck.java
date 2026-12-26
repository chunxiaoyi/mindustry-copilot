package claudectl;

import mindustry.content.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Finite storage, real exposed tiles, no build orders or drills. */
public final class HandMiningCheck{
    public static void main(String[] args){
        start(() -> {
            yard();
            var core = us.core();
            var unit = Seat.player.unit();
            var danger = new Menders.Threats();
            var mining = new HandMining();
            state.rules.infiniteResources = false;
            core.items.clear();
            mining.update(unit,core,danger);
            expect(mining.helpers()==0 && mining.choose(unit,core,null)==null,"no ore");
            var far = world.tile(0,0);
            far.setOverlay(Blocks.oreCopper);
            state.tick += 100;
            mining.update(unit,core,danger);
            expect(mining.choose(unit,core,null)==null,"outside both ranges");
            var cu = world.tile(44,40);
            var second = world.tile(47,40);
            var pb = world.tile(40,47);
            cu.setOverlay(Blocks.oreCopper);
            second.setOverlay(Blocks.oreCopper);
            state.tick += 100;
            mining.update(unit,core,danger);
            expect(mining.helpers()>1 && mining.copper.tile==cu,"parallel mining with no construction");
            for(int i=0;i<5;i++) expect(mining.choose(unit,core,null)==mining.copper,"independent timers");
            cu.setBlock(Blocks.copperWall,us);
            mining.update(unit,core,danger);
            expect(mining.copper.tile==second,"blocked nearest ore");
            pb.setOverlay(Blocks.oreLead);
            state.tick += 100;
            mining.update(unit,core,danger);
            for(int i=0;i<6;i++) mining.choose(unit,core,null);
            expect(mining.copper.assigned==3 && mining.lead.assigned==3,"balanced assignment");
            core.items.set(Items.copper,core.storageCapacity);
            mining.update(unit,core,danger);
            expect(mining.choose(unit,core,mining.copper)==mining.lead,"full copper");
            state.rules.coreIncinerates = true;
            core.items.set(Items.lead,core.storageCapacity);
            mining.update(unit,core,danger);
            expect(mining.helpers()==0 && mining.choose(unit,core,null)==null,"no incineration");
            core.items.clear();
            state.rules.infiniteResources = true;
            mining.update(unit,core,danger);
            expect(mining.helpers()==0 && mining.choose(unit,core,null)==null,"free supplies");
            state.rules.infiniteResources = false;
            mining.update(unit,core,danger);
            expect(mining.helpers()>0,"resumed");
            mining.reset();
            expect(mining.choose(unit,core,null)==null && mining.helpers()==0,"reset on map load");
        });
    }
}
