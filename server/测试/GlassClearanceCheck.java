package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Paid fixture with real planning, building, extraction and receipt. No
 * enemies or competing production. The interfering node is an attempted
 * order, not an inserted building. No private map or blueprint is embedded. */
public final class GlassClearanceCheck{
    static void step(){
        double prev=state.tick;
        logic.update();
        if(prev==state.tick) state.tick++;
    }
    public static void main(String[] args){
        start(()->{
            ServerSide.shelf();
            Deed.init();
            yard();
            var c=us.core();
            var b=Auto.board;
            b.clear();
            b.managed=true;
            Role.now=Role.ALONE;
            Role.handed=true;
            Seat.player.itemDepositRate=new Seat.SimulationRate();
            for(int x=10;x<=28;x++) for(int y=19;y<=33;y++) world.tile(x,y).setFloor(Blocks.sand.asFloor());
            for(int x=10;x<=28;x++) for(int y=46;y<=62;y++) world.tile(x,y).setOverlay(Blocks.oreLead);
            for(int x=32;x<=50;x+=3) for(int y=16;y<=25;y+=3) world.tile(x,y).setBlock(Blocks.largeSolarPanel,us,0);
            world.tile(40,28).setBlock(Blocks.powerNodeLarge,us,0);
            for(int x=37;x<=43;x++) for(int y=37;y<=43;y++)
                if(Math.max(Math.abs(x-40),Math.abs(y-40))==3) world.tile(x,y).setBlock(Blocks.scrapWall,Team.derelict,0);
            c.items.set(Items.metaglass,0);
            state.tick=6000;
            var econ=new Econ();
            WorkLedger.Entry entry=null;
            boolean stopped=false;
            int cleared=0;
            for(int i=0;i<12000 && b.get(Econ.build)==null;i++){
                b.outlook(true,Items.metaglass,6500);
                b.works.tick(c);
                econ.run(b);
                var reader=Econ.reader;
                if(reader!=null) try{reader.join(5000);}catch(InterruptedException ex){throw new AssertionError(ex);}
                if(!stopped && b.clearance.pending()){
                    var job=b.works.get(Econ.build);
                    expect(job!=null && job.entry!=null && job.item==Items.metaglass,"not reserved before demolition");
                    entry=job.entry;
                    var kiln=job.hold.plans.find(p->p.block==Blocks.kiln);
                    expect(kiln!=null && !state.rules.infiniteResources,"actual blueprint");
                    var node=new BuildPlan(kiln.x,kiln.y,0,Blocks.powerNodeLarge);
                    String conflict=Plan.order(Seq.with(node),false,"grid","other");
                    expect(conflict!=null && conflict.contains(Econ.build) && Pilot.queueEmpty(),"node intruded "+conflict);
                    for(var r:b.clearance.work.ruins) if(Plan.clearRuin(r)) cleared++;
                    stopped=true;
                }
                Pilot.tick();
                Seat.player.unit().updateBuilding(true);
                step();
            }
            var order=b.get(Econ.build);
            if(order==null){
                System.out.println("spare="+econ.spare+" "+econ.line());
                for(var s:econ.looked) if(s.item==Items.metaglass) System.out.println(s.fail+" "+s.gain()+" "+s.what);
            }
            expect(cleared>0 && order!=null && entry!=null && b.works.get(Econ.build).entry==entry,"lost project");
            var steps=order.plans.copy();
            var proposal=econ.doing;
            var endpoint=DeliveryAudit.select(proposal,c);
            int start=c.items.get(Items.copper);
            String error=Plan.order(steps,false,"econ",Econ.build);
            expect(error==null,"cannot start "+error);
            for(int i=0;i<15000 && !Pilot.queueEmpty();i++){
                Pilot.tick();
                Seat.player.unit().updateBuilding(true);
                step();
                b.works.tick(c);
            }
            expect(c.items.get(Items.copper)<start && Pilot.queueEmpty() && !steps.contains(p->!Econ.stands(p)),"paid completion");
            b.outlook(true,Items.metaglass,6500);
            for(int t=0;t<7200;t++){
                step();
                if(entry.built<0) econ.run(b);
                b.supply.observe(c);
            }
            System.out.println("cleared="+cleared+" ordered="+steps.size+" paid="+(start-c.items.get(Items.copper))+
                " copper glass="+c.items.get(Items.metaglass)+" actual="+entry.actual+" promised="+entry.promised+" "+b.works.ledger.summary());
            expect(entry.reserved<=entry.posted && entry.posted<=entry.started && entry.started<=entry.built &&
                entry.first>entry.built && c.items.get(Items.metaglass)>0,"no confirmed delivery "+entry.reason);
            if(proposal instanceof EconStep.Attach){
                expect(entry.met>=entry.first+1200 && entry.met<=entry.deadline,"stateless gate did not meet contract");
                // An independent producer could now use the same stock.
                // A new proof no longer has a unique attribution.
                world.tile(40,37).setBlock(Blocks.conveyor,us,1);
                var audit=new DeliveryAudit(proposal,c,endpoint,SupplyPlan.quote(proposal,econ.speed()),
                    state.tick,0,b.supply.get(Items.metaglass));
                int before=c.items.get(Items.metaglass);
                for(int t=0;t<900;t++){
                    step();
                    audit.update(c);
                }
                expect(c.items.get(Items.metaglass)>before && audit.first<0,"ambiguous ingress was credited");
            }
        });
    }
}
