package claudectl;

import arc.util.Time;
import mindustry.content.*;
import mindustry.world.blocks.units.Reconstructor.ReconstructorBuild;
import mindustry.world.blocks.payloads.UnitPayload;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolate the observer from other consumers on an empty test grid. */
public class AuraDutyCheck{
    static void sample(ReconstructorBuild r,String stage){
        Watch.reset();
        float start=r.progress;
        for(int i=0;i<720;i++){
            logic.update();
            Time.delta=1;
            Watch.tick();
        }
        float expected=switch(stage){
            case "empty" -> AuraWorth.reconstructorDuty?0:1;
            case "no-materials" -> 0;
            default -> 1;
        };
        expect(AuraWorth.busy(r)==expected,"overdrive work "+stage);
        expect((r.progress>start)==stage.equals("processing"),"real progress "+stage);
        if(stage.equals("empty")) expect(Watch.share(r)==0,"unexpected fault alert");
        System.out.println(stage+" samples="+Watch.round+" rest="+Watch.share(r)+" busy="+AuraWorth.busy(r)+
            " delta="+(r.progress-start)+" payload="+(r.payload!=null)+" power="+r.power.status);
    }
    public static void main(String[] args){
        start(()->{
            yard();
            world.tile(29,40).setBlock(Blocks.multiplicativeReconstructor,us,0);
            var r=(ReconstructorBuild)world.build(29,40);
            world.tile(32,40).setBlock(Blocks.powerSource,us,0);
            world.build(32,40).placed();
            sample(r,"empty");
            r.payload=new UnitPayload(UnitTypes.poly.create(us));
            r.payVector.setZero();
            sample(r,"no-materials");
            for(var item:content.items()) r.items.set(item,Math.min(500,Math.max(0,r.getMaximumAccepted(item))));
            sample(r,"processing");
            r.payload=null;
            if(AuraWorth.reconstructorDuty) expect(AuraWorth.busy(r)==0,"stale busy after last payload");
        });
    }
}
