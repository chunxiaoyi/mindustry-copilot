package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** No natural coal, no incoming deliveries and no private design in this fixture.
 * The external library must provide both modules. Power is supplied on purpose. */
public final class OilFeedstockCheck{
    public static void main(String[] args){
        start(()->{
            ServerSide.shelf();
            Deed.init();
            yard();
            var core=us.core();
            var b=Auto.board;
            b.clear();
            b.managed=true;
            Role.now=Role.ALONE;
            Role.handed=true;
            for(int x=14;x<=19;x++) for(int y=27;y<=37;y++) world.tile(x,y).setFloor(Blocks.tar.asFloor());
            for(int x=5;x<=50;x++) for(int y=36;y<=59;y++) world.tile(x,y).setFloor(Blocks.sand.asFloor());
            // An existing solar grid. Require the planner to connect to it.
            for(int x=20;x<=32;x+=3) for(int y=15;y<=21;y+=3) world.tile(x,y).setBlock(Blocks.largeSolarPanel,us,0);
            world.tile(30,23).setBlock(Blocks.powerNodeLarge,us,0);
            core.items.set(Items.silicon,500);
            core.items.set(Items.coal,0);
            core.items.set(Items.sand,0);
            state.tick=5700;
            var econ=new Econ();
            var solo=new Solo();
            Seat.player.itemDepositRate=new Seat.SimulationRate();
            for(int t=0;t<9000 && b.get(Econ.build)==null;t++){
                double tick=state.tick;
                logic.update();
                if(state.tick==tick) state.tick++;
                if(t%30==0) solo.industry.outlook(b,core,solo);
                if(t%2==0) econ.run(b);
                var reader=Econ.reader;
                if(reader!=null) try{reader.join(30000);}catch(InterruptedException ex){throw new AssertionError(ex);}
            }
            expect(!indexer.hasOre(Items.coal) && !state.rules.infiniteResources,"no free coal or materials");
            var order=b.get(Econ.build);
            if(order==null){
                System.out.println("aim "+econ.aim()+" spare "+econ.spare+" "+econ.line()+" "+b.shortOf+" "+b.target+" "+core.items.get(Items.silicon)+" "+b.canExpand()+" "+b.managed+" "+b.supply.goals);
                for(var s:econ.looked) if(s.item==Items.silicon) System.out.println(s.fail+" "+s.gain()+" "+s.allowed()+" "+s.what);
            }
            expect(order!=null && econ.doing instanceof EconStep.Make && econ.doing.item==Items.silicon,"no silicon blueprint");
            var plans=order.plans.copy();
            expect(plans.contains(p->p.block==Blocks.coalCentrifuge) &&
                plans.contains(p->p.block==Blocks.mechanicalPump),"no oil module");
            int before=core.items.get(Items.copper);
            var error=Plan.order(plans,false,"econ",Econ.build);
            expect(error==null,"unsafe order "+error);
            int built=0;
            double ordered=state.tick;
            while(built<18000 && !Pilot.queueEmpty()){
                Pilot.tick();
                Seat.player.unit().updateBuilding(true);
                step();
                b.works.tick(core);
                built++;
            }
            expect(Pilot.queueEmpty() && core.items.get(Items.copper)<before &&
                !plans.contains(p->p.tile().block()!=p.block),"incomplete paid build");
            int baseline=core.items.get(Items.silicon),first=-1;
            long ticket=b.works.built(Econ.build);
            var ledger=b.works.ledger.byId(ticket);
            if(b.works.enabled()) expect(ledger!=null && ledger.item==Items.silicon && ledger.started>=ordered &&
                ledger.built>=ledger.started && ledger.first<0 && ledger.met<0,"paid ticket before delivery");
            b.supply.built(econ.doing,core,ordered,econ.speed(),ticket);
            var proof=b.supply.get(Items.silicon);
            expect(proof.verified<0,"construction is not delivery");
            for(int t=1;t<=3600;t++){
                step();
                b.supply.observe(core);
                if(first<0 && core.items.get(Items.silicon)>baseline) first=t;
                if(first<0 || t-first<600) expect(proof.verified<0,"premature verification");
            }
            expect(proof.verified>=ordered+built+first+600,"missing repeated core receipts");
            if(ledger!=null && SupplyPlan.feedback){
                System.out.println("ticket "+ticket+" first="+ledger.first+" sustained="+ledger.met+
                    " observed="+ledger.actual+"/min due="+ledger.deadline);
                expect(ledger.first==ordered+built+first && ledger.met>=ledger.first+1200 &&
                    ledger.actual+.01f>=ledger.promised,"missing sustained receipts "+ledger.reason);
            }
            int start=core.items.get(Items.silicon);
            for(int t=0;t<3600;t++) logic.update();
            int gain=core.items.get(Items.silicon)-start;
            System.out.println("oil to silicon build="+built+" first after build="+first+
                " forecast="+econ.doing.gain()+" actual="+gain+"/min");
            expect(first>0 && gain>=60 && core.items.get(Items.coal)==0,"no sustained independent delivery");
        });
    }
    static void step(){
        double tick=state.tick;
        logic.update();
        if(state.tick==tick) state.tick++;
    }
}
