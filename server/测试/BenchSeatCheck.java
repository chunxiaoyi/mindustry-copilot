package claudectl;

import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Local placement does not consume a network quota. Deliveries keep their own cooldown. */
public class BenchSeatCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            var actions=new Seat.LocalActions();
            for(int i=0;i<10000;i++) expect(actions.allow(6000,1),"local block interaction");
            var lead=new Seat.SimulationRate();
            var helper=new Seat.SimulationRate();
            state.tick=0;
            expect(lead.allow(1000,2) && lead.allow(1000,2),"initial allowance");
            expect(!lead.allow(1000,2) && helper.allow(1000,2),"same tick capped per player");
            state.tick=60;
            expect(!lead.allow(1000,2),"strict window boundary");
            state.tick=61;
            expect(lead.allow(1000,2) && lead.occurences==1,"one simulated second");
            state.tick=0;
            expect(lead.allow(1000,1) && !lead.allow(1000,1),"new game");
            lead.reset();
            expect(lead.allow(1000,1) && !lead.allow(1000,1),"explicit reset");
        });
    }
}
