package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.ItemBridge.*;
import mindustry.world.blocks.power.*;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Isolated core + one powered phase lane. Count actual shared inventory. */
public final class BridgeIntakeCheck{
    static final class Layout{
        final Building sink,source;
        final ItemBridgeBuild dock,old;
        final Econ e;
        Layout(boolean warehouse){
            yard();
            Auto.board.clear();
            Auto.board.managed=true;
            us.core().items.set(Items.graphite,0);
            if(warehouse) world.tile(44,40).setBlock(Blocks.vault,us,0);
            sink=warehouse ? world.build(44,40) : us.core();
            Deed.take(sink,"fixture");
            int x=warehouse ? 46 : 43;
            dock=phase(x,40);
            old=phase(x+10,40);
            old.configured(Seat.player.unit(),new Point2(-10,0));
            Deed.take(old,"fixture");
            Deed.take(dock,"fixture");
            world.tile(x+11,40).setBlock(Blocks.itemSource,us,0);
            world.build(x+11,40).configured(Seat.player.unit(),Items.graphite);
            world.tile(x+5,37).setBlock(Blocks.powerSource,us,0);
            source=world.build(x+5,37);
            source.placed();
            for(int i=0;i<240;i++) tick();
            for(Building b:CoreHub.stores(us.core())) for(Point2 edge:Edges.getEdges(b.block.size)){
                Tile t=world.tile(b.tileX()+edge.x,b.tileY()+edge.y);
                if(t.block()==Blocks.air) t.setBlock(Blocks.copperWall,us,0);
            }
            for(int i=0;i<3;i++) for(int j=0;j<3;j++) world.tile(x+6+i,48+j).setOverlay(Blocks.oreCoal);
            for(int i=0;i<60;i++) tick();
            expect(us.core().items.get(Items.graphite)>30 && dock.incoming.size==1,
                "old lane offline "+old.link+" "+old.warmup+" "+source.power.links+" "+dock.incoming);
            e=new Econ(){
                @Override PowerGraph main(){return source.power.graph;}
            };
            e.income=new float[content.items().size];
            e.spare=EconSite.spare(e.main());
            e.books.flow=new EconFlow(null,null);
            e.ground=new EconGround(e.books.flow,e.stores());
            while(!e.ground.step(Long.MAX_VALUE));
        }
        BridgeIntake find(Item item){
            return BridgeIntake.find(e,item,(Conveyor)Blocks.titaniumConveyor);
        }
    }
    static void tick(){
        double before=state.tick;
        logic.update();
        if(state.tick==before) state.tick++;
    }
    static ItemBridgeBuild phase(int x,int y){
        world.tile(x,y).setBlock(Blocks.phaseConveyor,us,0);
        return (ItemBridgeBuild)world.build(x,y);
    }
    public static void main(String[] args){
        start(()->{
            Deed.init();
            if(!CoreHub.on){
                var y=new Layout(true);
                expect(y.find(Items.graphite)==null,"disabled intake");
                var m=search(y);
                expect(m.fail!=null && m.terminal==null,"disabled fallback");
                return;
            }
            run(false);
            run(true);
            refusals();
            ordinary();
        });
    }

    static EconPrint print(){
        var p=new EconPrint(new Schematic(new Seq<>(),new StringMap(),4,2));
        p.w=4;
        p.h=2;
        var drill=new BuildPlan(0,0,0,Blocks.mechanicalDrill);
        p.plans.add(drill);
        p.plans.add(new BuildPlan(2,0,0,Blocks.graphitePress));
        p.digging.put(drill,Items.coal);
        float rate=EconRate.digs((mindustry.world.blocks.production.Drill)drill.block,Items.coal,4,false)/2;
        p.rate.item[Items.graphite.id]=rate;
        var out=new EconPrint.Port(new BuildPlan(4,0,0,Blocks.conveyor),Items.graphite,null,rate);
        out.share=1;
        p.out.add(out);
        return p;
    }

    static EconStep.Make search(Layout y){
        var make=new EconStep.Make(y.e,print(),Items.graphite);
        for(int i=0;!make.search(Long.MAX_VALUE);i++) expect(i<40,"search loop");
        return make;
    }

    static void ordinary(){
        var y=new Layout(false);
        world.tile(40,43).setAir();
        y.e.ground=new EconGround(new EconFlow(null,null),y.e.stores());
        while(!y.e.ground.step(Long.MAX_VALUE));
        expect(y.e.mouths(Items.graphite).goals.size>0,"ordinary inlet not open");
        var make=search(y);
        expect(make.fail==null && make.terminal==null && make.mouths.any(),"spent phase fabric with an open inlet "+make.fail);
    }

    static void run(boolean warehouse){
        var y=new Layout(warehouse);
        expect(y.e.mouths(Items.graphite).goals.size==0,"unsealed receiver");
        expect(y.find(Items.copper)==null,"mixed intake");
        expect(y.find(Items.graphite)!=null,"no phase inlet "+y.e.spare+" / "+y.dock.power.graph.getID()+" "+y.old.power.graph.getID()+" "+y.dock.proximity+" "+y.dock.link+" "+y.old.wasMoved);
        var make=search(y);
        expect(make.fail==null && make.terminal!=null,"missed fallback "+make.fail);
        var lane=make.terminal;
        expect(lane.sink()==y.sink && lane.dock()==y.dock && lane.old()==y.old && make.needs>0 && BridgeIntake.valid(make),"invalid candidate "+make.plans);
        int first=us.core().items.get(Items.graphite);
        for(int i=0;i<1200;i++) tick();
        int single=(us.core().items.get(Items.graphite)-first)*3;
        expect(single==1800 && lane.room()==single,"single sender throughput "+single);
        int fabric=us.core().items.get(Items.phaseFabric);
        ((ItemBridge)Blocks.phaseConveyor).lastBuild=y.dock;
        String no=Plan.order(make.plans,false,"econ",null);
        expect(no==null,"rejected "+no);
        // Build costs can consume graphite in the same tick. Only inside
        // this window, use handleItem receipts rather than the net balance.
        int dry=0,longest=0,previous=state.stats.coreItemCount.get(Items.graphite);
        for(int t=0;t<3000 && !Pilot.queueEmpty();t++){
            Pilot.tick();
            Seat.player.unit().updateBuilding(true);
            tick();
            expect(y.old.link==y.dock.pos() && y.dock.link==-1,"redirected an old link");
            int now=state.stats.coreItemCount.get(Items.graphite);
            dry=now>previous?0:dry+1;
            longest=Math.max(longest,dry);
            previous=now;
        }
        expect(longest<=2,"old input stalled "+longest);
        expect(Pilot.queueEmpty() && world.build(lane.x(),lane.y()) instanceof ItemBridgeBuild,"build failed "+Seat.player.unit().plans);
        var fresh=(ItemBridgeBuild)world.build(lane.x(),lane.y());
        expect(us.core().items.get(Items.phaseFabric)<fabric && fresh.link==y.dock.pos(),"link or cost "+fresh.link);
        for(int i=0;i<900;i++) tick();
        expect(fresh.power.status>.99f && fresh.warmup>.9f && y.dock.incoming.size==2,
            "not running "+fresh.power.status+" "+fresh.warmup+" "+y.dock.incoming);
        int before=us.core().items.get(Items.graphite);
        for(int i=0;i<3600;i++) tick();
        int both=us.core().items.get(Items.graphite)-before;
        expect(both>single && Math.abs(both-single-make.rate)<3,"actual receipts "+both);
        expect(y.find(Items.graphite)==null,"third sender into a full terminal");
        // Separate saturation probe at the sender. The new factory itself
        // only produces the small increment measured above.
        var extra=world.tile(lane.x(),lane.y()+1);
        expect(extra.block()==Blocks.air,"fixture input not clear");
        extra.setBlock(Blocks.itemSource,us,0);
        extra.build.configured(Seat.player.unit(),Items.graphite);
        for(int i=0;i<180;i++) tick();
        before=us.core().items.get(Items.graphite);
        for(int i=0;i<1200;i++) tick();
        int full=(us.core().items.get(Items.graphite)-before)*3;
        expect(full==3600,"terminal saturation "+full);
        System.out.printf("intake via %s: old=%d/min, both=%d/min, delta expected=%.2f/min, max dry ticks=%d, saturated=%d/min%n",
            y.sink.block,single,both,make.rate,longest,full);
    }

    static void refusals(){
        var y=new Layout(true);
        var make=search(y);
        expect(make.terminal!=null && BridgeIntake.valid(make),"initial offer "+make.fail+" "+make.terminal+" "+y.e.spare);
        var c=us.core();
        var jobs=Auto.board.works;
        if(jobs.enabled()){
            var l=make.terminal;
            String why=jobs.select(make,c,y.e.speed(),y.e.spare);
            expect(why==null && jobs.get(Econ.build).receivers.contains(y.sink,true),"reservation "+why);
            expect(Auto.board.reserved(l.x(),l.y()) && Auto.board.reserved(y.dock.tileX(),y.dock.tileY()) &&
                y.find(Items.graphite)==null,"reserved terminal was offered twice");
            jobs.cancel(Econ.build,"fixture",false);
            expect(BridgeIntake.valid(make),"reservation not released");
        }
        c.items.set(Items.phaseFabric,0);
        expect(y.find(Items.graphite)==null && !BridgeIntake.valid(make),"no phase fabric");
        c.items.set(Items.phaseFabric,11000);
        expect(BridgeIntake.valid(make),"fabric restock");
        Deed.giveBack(y.old);
        expect(!BridgeIntake.valid(make),"touched player-owned lane");
        Deed.take(y.old,"fixture");
        expect(BridgeIntake.valid(make),"owner restored");
        var competing=new BuildPlan(y.dock.tileX(),30,0,Blocks.phaseConveyor,new Point2(0,10));
        Pilot.held.add(competing);
        expect(!BridgeIntake.valid(make),"competing delivery order");
        Pilot.held.remove(competing,true);
        expect(BridgeIntake.valid(make),"claim released");
        c.items.set(Items.graphite,c.storageCapacity);
        expect(!BridgeIntake.valid(make),"full core");
        c.items.set(Items.graphite,1000);
        expect(BridgeIntake.valid(make),"capacity restored");
        var branch=world.tile(y.dock.tileX(),41);
        branch.setBlock(Blocks.conveyor,us,1);
        expect(!BridgeIntake.valid(make),"diverted terminal");
        branch.setAir();
        tick();
        expect(BridgeIntake.valid(make),"terminal lost after temporary obstruction");
        y.sink.tile.setAir();
        expect(!BridgeIntake.valid(make),"stale warehouse");
        y=new Layout(false);
        y.source.tile.setAir();
        for(int i=0;i<120;i++) tick();
        expect(y.find(Items.graphite)==null,"no power");
    }
}
