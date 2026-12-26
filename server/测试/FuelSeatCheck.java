package claudectl;

import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import static claudectl.DepotCheck.*;

/** Losing a pilot mid-survey must never authorize a liquid route. */
public final class FuelSeatCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            var pump=new BuildPlan(25,40,0,Blocks.mechanicalPump);
            var seat=Seat.player;
            var first=seat.unit();
            expect(OilSteam.isolated(pump),"clear site");
            seat.unit(null);
            expect(!OilSteam.isolated(pump) && new OilSteam().station(us.core())==null,"pilot absent");
            Seat.player=null;
            expect(!OilSteam.isolated(pump),"seat absent");
            Seat.player=seat;
            var next=UnitTypes.gamma.spawn(us,first.x,first.y);
            seat.unit(next);
            next.plans.addLast(new BuildPlan(26,40,0,Blocks.conduit));
            expect(!OilSteam.isolated(pump),"ignored replacement queue");
            next.plans.clear();
            expect(OilSteam.isolated(pump),"recheck after respawn");
        });
    }
}
