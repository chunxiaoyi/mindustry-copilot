package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolated v160.9 fixtures. Placement at a set coordinate below imitates
 * a change of ownership / other work, never a successfully paid delivery. */
public final class WorkOrdersCheck{
    static final Board b=Auto.board;
    static final WorkOrders jobs=b.works;
    static CoreBuild c;
    static final String key=Econ.build;
    public static void main(String[] args){
        start(()->{
            yard();
            b.clear();
            b.managed=true;
            Role.handed=true;
            Role.now=Role.ALONE;
            c=us.core();
            state.tick=120;
            b.outlook(true,null,0);
            b.supply.begin(b,c);
            clearing();
            warehouse();
            deadlines();
            b.clear();
            expect(jobs.get(key)==null && jobs.pending().isEmpty(),"world reset");
        });
    }
    static String book(String owner,String id,Seq<BuildPlan> plans){
        return jobs.reserve(owner,id,Items.metaglass,plans,c,30,90,35,100,state.tick+900);
    }
    static void clearing(){
        var plant=Seq.with(new BuildPlan(22,20,0,Blocks.kiln),new BuildPlan(24,20,0,Blocks.powerNodeLarge),
            new BuildPlan(21,20,2,Blocks.conveyor),new BuildPlan(40,43,3,Blocks.conveyor));
        var entry=jobs.ledger.need(Items.metaglass,12000);
        world.tile(22,20).setBlock(Blocks.copperWall,Team.derelict,0);
        var ruins=new Seq<Building>();
        String bad=b.clearance.inspect(plant,ruins);
        expect(bad==null && ruins.size==1,"inspect "+bad);
        expect(!b.reserved(22,20),"preview must not reserve");
        int free=Book.free(Items.copper);
        expect(book("econ",key,plant)==null,"commit");
        int cost=Plan.cost(plant).get(Items.copper);
        expect(free-Book.free(Items.copper)==cost && cost>0,"one material hold");
        expect(b.clearance.schedule(plant,ruins),"clear first");
        jobs.clearing(b.clearance.work);
        expect(b.clearance.eligible(ruins.first()),"own reservation blocks salvage");
        expect(Plan.whyNot(Blocks.powerNodeLarge,22,20,0,null,"power")!=null &&
            b.claimed(Blocks.powerNodeLarge,22,20,"power")!=null,"node must yield during clearance");
        expect(b.reserved(25,21) && b.reserved(40,43),"full footprint and intake");
        expect(book("other","second",Seq.with(new BuildPlan(40,43,3,Blocks.conveyor)))!=null,"last intake collision");
        var second=Seq.with(new BuildPlan(34,22,0,Blocks.siliconSmelter));
        expect(jobs.reserve("other","second",Items.silicon,second,c,70,90,10,30,1300)!=null,"double-count power");
        expect(jobs.reserve("other","second",Items.silicon,second,c,30,90,10,30,1300)==null,"parallel");
        expect(b.reserved(34,22),"parallel footprint");
        jobs.cancel("second","test",false);
        expect(!b.reserved(34,22) && b.reserved(40,43),"release only the cancelled job");
        state.tick+=120;
        world.tile(22,20).setAir();
        expect(b.clearance.work.clear(),"actually clear");
        jobs.enter(key);
        try{
            expect(b.clearance.inspect(plant,new Seq<>())==null,"recheck own footprint");
            expect(Book.free(Items.copper)==free,"no duplicate self-debit");
        }finally{jobs.leave();}
        var other=new BuildPlan(27,20,0,Blocks.powerNodeLarge);
        Pilot.held.add(other);
        var change=plant.copy();
        change.set(1,other);
        expect(book("econ",key,change)!=null && b.reserved(24,20),"failed swap keeps old hold");
        Pilot.held.clear();
        jobs.clash(Items.metaglass,"node");
        change.set(1,new BuildPlan(30,20,0,Blocks.powerNodeLarge));
        expect(book("econ",key,change)==null && !b.reserved(24,20) && b.reserved(30,20),"move connection");
        expect(entry.deadline==1020 && entry.moves==1,"retry deadline");
        var n=b.post("econ",key,Board.Kind.BUILD,22,20,35,1800,"glass");
        n.plans.addAll(change);
        jobs.posted(key);
        expect(jobs.pending().isEmpty(),"bill transferred to Board");
        b.supply.begin(b,c);
        expect(b.supply.get(Items.copper).promised==Plan.cost(change).get(Items.copper),"exactly one bill");
        jobs.assign(key,"pilot",1);
        jobs.preempt(Seq.with(new BuildPlan(5,14,0,Blocks.duo)),"defense");
        expect(jobs.get(key).phase==WorkOrders.Phase.PAUSED && b.reserved(30,20),"preempt");
        jobs.assign(key,"pilot2",1);
        expect(jobs.get(key).phase==WorkOrders.Phase.POSTED,"handoff");
        expect(entry.started<0,"posting isn't a build");
        jobs.preempt(Seq.with(new BuildPlan(30,20,0,Blocks.duo)),"defense");
        expect(!b.reserved(30,20) && b.get(key)==null,"release on emergency overlap");
    }
    static void warehouse(){
        world.tile(40,44).setBlock(Blocks.vault,us,0);
        expect(book("econ",key,Seq.with(new BuildPlan(40,46,3,Blocks.conveyor)))==null,"vault access");
        expect(jobs.get(key).receivers.contains(world.build(40,44),true),"remember intended receiver");
        world.tile(40,44).setAir();
        jobs.tick(c);
        expect(jobs.get(key)==null && !b.reserved(40,46),"lost vault releases");
        expect(book("econ",key,Seq.with(new BuildPlan(40,43,3,Blocks.conveyor)))==null,"alternate entrance");
        state.tick+=10000;
        jobs.tick(c);
        expect(jobs.pending().isEmpty() && !b.reserved(40,43),"timeout");
    }
    static void deadlines(){
        var e=jobs.ledger.find(Items.metaglass);
        expect(e!=null && e.deadline==1020,"same intent after rebooking");
        jobs.delivery(e.id,"first",1,60);
        expect(e.first<0,"cancelled project cannot deliver");
        expect(book("econ",key,Seq.with(new BuildPlan(40,43,3,Blocks.conveyor)))==null,"test clock");
        jobs.posted(key);
        // Exercise the accounting clock only. Paid construction with real
        // deliveries is exercised separately by OilFeedstockCheck.
        expect(jobs.built(key)==e.id,"ticket");
        jobs.delivery(e.id,"first",1,60);
        expect(e.met<0,"first isn't sustained");
        jobs.delivery(e.id,"sustained",100,90);
        expect(e.met>e.deadline && jobs.ledger.summary().contains("onTime=0/1"),"late counted as on time");
        var n=jobs.ledger.need(Items.silicon,12000);
        n.commit(50,state.tick+240,c.pos());
        n.built=state.tick;
        jobs.delivery(n.id,"sustained",50,0);
        expect(jobs.ledger.summary().contains("onTime=0/1"),"not due yet");
        state.tick+=250;
        expect(jobs.ledger.summary().contains("onTime=1/2"),"due count");
        var g=new SupplyPlan.Goal(Items.silicon,12000,25,"drain");
        var stock=b.supply.get(Items.silicon);
        expect(jobs.pressure(g)==0,"no repeated expansion at equilibrium");
        stock.withdrawals=3;
        stock.netLoss=100;
        expect(jobs.pressure(g)>0,"real deliveries insufficient");
        stock.commissioning=state.tick+600;
        expect(jobs.pressure(g)==0,"let commissioned line start first");
        System.out.println(jobs.ledger.summary());
    }
}
