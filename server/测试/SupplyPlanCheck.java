package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.type.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolated headless checks. Inventory and order scenarios are constructed,
 * not samples from a match. */
public final class SupplyPlanCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            var c=us.core();
            var b=Auto.board;
            b.clear();
            b.managed=true;
            var plan=b.supply;
            Item[] test={Items.metaglass,Items.graphite,Items.silicon,Items.plastanium};
            for(var i:test) c.items.set(i,1800);
            c.items.set(Items.surgeAlloy,4000);
            expect(plan.begin(b,c),"first sample");
            state.tick+=1800;
            for(var i:test) c.items.remove(i,320);
            c.items.remove(Items.surgeAlloy,3000);
            expect(plan.begin(b,c),"second sample");
            for(var i:test) plan.evaluate(c,i,500,300,false,true);
            plan.evaluate(c,Items.surgeAlloy,0,60,false,false);
            expect(plan.goals.isEmpty(),"one draw does not establish a lasting drain");
            state.tick+=1800;
            for(var i:test) c.items.remove(i,320);
            // Same stock change with real delivery and concurrent consumption.
            for(int t=0;t<100;t++) c.handleItem(c,Items.silicon);
            c.items.remove(Items.silicon,100);
            expect(plan.begin(b,c),"third sample");
            for(var i:test) plan.evaluate(c,i,500,300,false,true);
            plan.evaluate(c,Items.surgeAlloy,0,60,false,false);
            plan.request(Items.silicon,1750,78,"commissioning");
            plan.finish();
            expect(plan.goals.size==4 && plan.goals.first().item()==Items.silicon,"merge and rank concurrent shortages");
            var si=plan.get(Items.silicon);
            expect(si.draw>plan.get(Items.graphite).draw && Math.abs(si.empty()-1160*60f/238)<.1f,
                "separate burn, net and ETA "+si.draw+" "+si.empty());
            plan.delay(Items.silicon,30,"no route");
            expect(plan.goals.find(g->plan.available(g,c)).item()!=Items.silicon,"blocked goal must yield");
            for(var i:test) c.items.set(i,3000);
            state.tick+=1800;
            plan.begin(b,c);
            for(var i:test) plan.evaluate(c,i,500,300,false,true);
            expect(plan.goals.isEmpty(),"replenishment clears goals");
            // The same work appears in the crew queue and its Board order.
            var p=new BuildPlan(24,24,0,Blocks.graphitePress);
            b.post("econ",Econ.build,Board.Kind.BUILD,24,24,35,500,"test").plans.add(p);
            Pilot.waiting.add(p);
            state.tick+=121;
            plan.begin(b,c);
            var cost=Plan.cost(Seq.with(p));
            for(var k:cost) expect(plan.get(k.item).promised==k.amount,"charged twice "+k.item);
            Pilot.waiting.clear();
            b.drop(Econ.build);
            state.tick+=121;
            plan.begin(b,c);
            portfolio(plan);
            ports();
            linkedWarehouse();
            b.clear();
            expect(plan.goals.isEmpty() && plan.parallel.isEmpty() && plan.stock.isEmpty(),"map reset");
        });
    }

    static void portfolio(SupplyPlan plan){
        var core=us.core();
        var e=new Econ();
        e.spare=1000;
        plan.request(Items.silicon,5000,70,"units");
        plan.request(Items.graphite,5000,50,"production");
        var a=site(e,Items.silicon,12);
        var b=site(e,Items.graphite,26);
        plan.compare(e,Seq.with(a,b),core);
        expect(plan.parallel.size==2 && plan.parallel.first().first()>a.delay,"disjoint, paid pair");
        plan.compare(e,Seq.with(a,site(e,Items.graphite,13)),core);
        expect(plan.parallel.size==1,"site charged twice");
        e.spare=130;
        plan.compare(e,Seq.with(a,b),core);
        expect(plan.parallel.size==1,"grid promised twice");
        e.spare=1000;
        core.items.set(Items.copper,110);
        plan.compare(e,Seq.with(a,b),core);
        expect(plan.parallel.size==1,"budget promised twice");
    }

    static EconStep site(Econ e,Item i,int x){
        var step=new EconStep(e,i.name,i,"quote"){
            boolean search(long until){return true;}
            void apply(EconModel m){}
            float gain(){return 150;}
        };
        step.plans.add(new BuildPlan(x,20,0,i==Items.silicon?Blocks.siliconSmelter:Blocks.graphitePress));
        step.finish();
        step.cost=new ItemSeq();
        step.cost.add(Items.copper,90);
        step.needs=100;
        return step;
    }

    static void linkedWarehouse(){
        yard();
        Auto.board.managed=true;
        var c=us.core();
        world.tile(40,44).setBlock(Blocks.vault,us,0);
        var vault=world.build(40,44);
        c.items.set(Items.lead,500);
        for(int x=38;x<=42;x++) for(int y=54;y<=59;y++) world.tile(x,y).setOverlay(Blocks.oreLead);
        Lode.reset();
        var drill=(mindustry.world.blocks.production.Drill)Blocks.pneumaticDrill;
        var pick=Lode.best(new Lode.Use(Items.lead,Items.lead),drill,c,new Seq<>(),true,null,new Lode.Purse(){
            public float have(Item i){return c.items.get(i);}
            public float comes(Item i){return 0;}
        });
        expect(pick!=null && pick.to==vault && pick.validDestination(c),"predicted warehouse lost at dispatch");
        var m=Plan.mine(Items.lead,drill,Blocks.conveyor,pick.drills,pick.x,pick.y,pick.reach(),pick.to.tileX(),pick.to.tileY());
        expect(m.route.plans.contains(p->p.block==Blocks.conveyor &&
            world.build(p.x+arc.math.geom.Geometry.d4x(p.rotation),p.y+arc.math.geom.Geometry.d4y(p.rotation))==vault),
            "planned route must enter the chosen warehouse");
        vault.tile.setAir();
        expect(!pick.validDestination(c),"stale store");
    }

    static void ports(){
        world.tile(40,43).setBlock(Blocks.conveyor,us,3);
        world.tile(43,44).setBlock(Blocks.conveyor,us,3);
        world.tile(38,44).setBlock(Blocks.router,us,0);
        var flow=EconFlow.slowly(null,0);
        while(!flow.step(Long.MAX_VALUE)){}
        var e=new Econ();
        e.ground=new EconGround(flow,e.stores());
        while(!e.ground.step(Long.MAX_VALUE)){}
        var ends=e.mouths(Items.silicon);
        expect(ends.points.contains(p->p.x==41 && p.y==43),"parallel intake excluded");
        expect(!ends.points.contains(p->p.x==38 && p.y==43),"router could spill");
        expect((e.ground.beside[43+43*e.ground.w]&EconGround.SPILL)!=0,"belt outlet must stay free");
        var g=e.ground;
        var intake=new Econ.Ends();
        intake.add(41,43,3,300);
        var outlet=new BuildPlan(41,52,3,Blocks.conveyor);
        // Complete barrier across the map, with legal landings on both sides.
        for(int x=0;x<g.w;x++) g.free[x+48*g.w]=false;
        var cut=g.entrance(Items.silicon,intake,0);
        expect(cut.step(Long.MAX_VALUE) && cut.outward(outlet,0,0)==0,"unreachable core mouth");
        var bridged=g.entrance(Items.silicon,intake,4);
        expect(bridged.step(Long.MAX_VALUE) && bridged.outward(outlet,0,0)>0,"bridge access");
        var c=us.core();
        var plan=Auto.board.supply;
        c.items.set(Items.copper,2200);
        expect(!plan.keepIntakes(c,Items.copper),"open core");
        for(var edge:mindustry.world.Edges.getEdges(c.block.size)){
            var t=world.tile(c.tileX()+edge.x,c.tileY()+edge.y);
            if(t.y<c.tileY()+3) t.setBlock(Blocks.conveyor,us,0);
        }
        expect(plan.keepIntakes(c,Items.copper),"last approaches reserved for industry");
        c.items.set(Items.copper,100);
        expect(!plan.keepIntakes(c,Items.copper),"emergency ore takes priority");
    }
}
