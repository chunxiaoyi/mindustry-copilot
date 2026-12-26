package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.game.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolated land valuation and production/defence handoff. */
public class TerritoryCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            DefenseSafetyCheck.reset();
            var land=Auto.board.territory;
            int w=world.width();
            int[] mask=new int[w*world.height()];
            int center=20*w+20;
            int first=land.plots(mask)[center];
            expect(first>0,"opening survey values a contiguous field");
            for(int y=15;y<=25;y++) world.tile(22,y).setBlock(Blocks.stoneWall);
            expect(land.plots(mask)[center]<first,"a natural obstruction fragments the site");
            for(int y=15;y<=25;y++) world.tile(22,y).setBlock(Blocks.scrapWall,Team.derelict,0);
            expect(land.plots(mask)[center]==first,"clearable buildings don't fragment a plant");
            expect(TerritoryPlan.affordable(1,1600,4000,1.4f,1.2f,false,false),"ready without a wave lock");
            expect(!TerritoryPlan.affordable(1,1600,4000,1.4f,1.2f,true,false),"breach first");
            expect(!TerritoryPlan.affordable(1,1600,4000,1.4f,.1f,false,false),"do not spend air reserve");
            int prior=land.wallCost(90,false);
            land.wantSite(11,7);
            expect(land.advance() && !land.advance(),"one survey for a request");
            expect(land.plots(mask)[center]>first && land.wallCost(90,false)<prior,"a wanted field justifies a longer line");
            int second=20*w+62;
            Bits before=new Bits(w*world.height()),after=new Bits(w*world.height());
            before.set(center); before.set(second);
            land.boundary(before,after);
            expect(land.waiting(20,20) && Auto.board.reserved(Blocks.kiln,20,20),"unsecured expansion held");
            expect(!Auto.board.reserved(Blocks.lancer,20,20),"can commission its guards first");
            Neck a=new Neck(),b=new Neck();
            a.x=21; a.y=20; b.x=64; b.y=20;
            var gates=Seq.with(a,b);
            land.confirm(gates);
            expect(land.commissioning(),"an empty gate cannot approve a factory");
            var armed=new ObjectSet<Neck>();
            armed.add(a);
            land.release(gates,armed);
            expect(!land.waiting(20,20) && land.waiting(62,20),"check each approach independently");
            land.boundary(after,before);
            expect(!land.commissioning(),"lost ground is no longer under commissioning");
            expect(land.wallCost(45,true)<land.wallCost(45,false),"retain an equivalent established line");
            land.reset();
            expect(!land.landNeeded() && !land.commissioning(),"no stale requests");
        });
    }
}
