package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** No enemies. The vault and ore are the initial terrain. All new drills and
 * delivery lines have to be paid for, built and bring actual ore to stock. */
public final class CoreHubCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            warehouse(false);
            warehouse(true);
            joins();
            space();
        });
    }

    private static CoreBuild prepare(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        Lode.reset();
        var c=us.core();
        c.items.set(Items.lead,200);
        return c;
    }

    private static Lode quote(CoreBuild c){
        var u=new Lode.Use(Items.lead,Items.lead);
        u.most=3;
        return Lode.best(u,(Drill)Blocks.pneumaticDrill,c,new Seq<>(),true,null,new Lode.Purse(){
            public float have(Item i){return c.items.get(i);}
            public float comes(Item i){return 0;}
        });
    }

    private static void warehouse(boolean loss){
        var core=prepare();
        world.tile(40,44).setBlock(Blocks.vault,us,0);
        Building target=world.build(40,44);
        for(int x=38;x<=42;x++) for(int y=52;y<=55;y++) world.tile(x,y).setOverlay(Blocks.oreLead);
        var pick=quote(core);
        expect(pick!=null && pick.to==target && pick.validDestination(core),"linked destination");
        expect(CoreHub.receiver(core,40,46,3)==target && CoreHub.receiver(core,40,46,1)==null,
            "direction into shared inventory");
        if(loss){
            target.tile.setAir();
            expect(!pick.validDestination(core),"expired quote");
            Lode.reset();
            pick=quote(core);
            expect(pick!=null && pick.to==null && pick.validDestination(core),"new direct quote");
            target=core;
        }
        var m=Plan.mine(Items.lead,(Drill)Blocks.pneumaticDrill,Blocks.conveyor,
            pick.drills,pick.x,pick.y,pick.reach(),target.tileX(),target.tileY());
        Building dest=target;
        var last=m.route.plans.find(p->p.block==Blocks.conveyor &&
            CoreHub.receiver(core,p.x,p.y,p.rotation)==dest);
        expect(last!=null,"exact destination");
        var order=m.route.plans.copy();
        order.addAll(m.belt);
        order.addAll(m.drills);
        int copper=core.items.get(Items.copper);
        String refused=Plan.order(order,false,"cmd","hub-check");
        expect(refused==null,"mine order "+refused);
        var pilot=Seat.player.unit();
        for(int i=0;i<2400;i++){
            Plan.guard(pilot);
            pilot.updateBuilding(true);
            Pilot.tick();
            logic.update();
        }
        expect(Pilot.queueEmpty() && core.items.get(Items.copper)<copper,"actual construction");
        var end=last.tile().build;
        expect(end!=null && end.front()==target && CoreHub.store(core,end.front()),"live terminal");
        int before=core.items.get(Items.lead);
        for(int i=0;i<3600;i++) logic.update();
        int receipts=core.items.get(Items.lead)-before;
        System.out.printf("hub %s quote=%.1f actual=%d lead/min%n",loss?"rerouted":"shared",pick.made,receipts);
        expect(receipts>0 && receipts<=Track.speed(Blocks.conveyor)*60+1,"paid ore reaches the core");
    }

    private static void joins(){
        var c=prepare();
        for(int x=43;x<=50;x++){
            world.tile(x,40).setBlock(x==45?Blocks.conveyor:Blocks.titaniumConveyor,us,2);
            Deed.take(world.build(x,40),"cmd");
        }
        var b=world.build(50,40);
        expect(CoreHub.canJoin(b,Items.lead,50,39,1) && !CoreHub.canJoin(b,Items.lead,50,39,0),
            "side connection faces the belt");
        float rate=CoreHub.capacity(c,b,Items.lead);
        expect(rate>0 && rate<=EconBooks.carries(Blocks.conveyor),"slow segment downstream");
        Deed.giveBack(world.build(45,40));
        expect(!CoreHub.canJoin(b,Items.lead,50,39,1),"player-owned bottleneck");
    }

    private static void space(){
        var c=prepare();
        var plan=Auto.board.supply;
        c.items.set(Items.copper,2400);
        expect(!plan.keepIntakes(c,Items.copper),"ample edges");
        for(Point2 e:Edges.getEdges(c.block.size)){
            int x=c.tileX()+e.x,y=c.tileY()+e.y;
            if(y!=43) world.tile(x,y).setBlock(Blocks.copperWall,us,0);
        }
        world.tile(38,44).setBlock(Blocks.router,us,0);
        world.tile(39,44).setBlock(Blocks.unloader,us,0);
        expect(plan.keepIntakes(c,Items.copper),"remaining approaches for future products");
        for(var p:CoreHub.intakes(c,Items.silicon,null))
            expect(p.y()==43 && p.x()>=40 && p.direction()==3,"usable, directed approaches only");
        plan.get(Items.silicon).offered=80;
        plan.get(Items.graphite).blueprint=true;
        expect(!plan.keepIntakes(c,Items.copper),"release spare mouth");
        c.items.set(Items.plastanium,0);
        plan.get(Items.plastanium).target=6000;
        plan.goals.add(new SupplyPlan.Goal(Items.plastanium,6000,1,"future"));
        expect(plan.keepIntakes(c,Items.copper),"reserve the actual planned product");
        world.tile(40,44).setBlock(Blocks.copperWall,us,0);
        world.tile(41,44).setBlock(Blocks.copperWall,us,0);
        world.tile(42,44).setBlock(Blocks.copperWall,us,0);
        world.tile(37,43).setBlock(Blocks.copperWall,us,0);
        world.tile(43,43).setBlock(Blocks.copperWall,us,0);
        expect(CoreHub.intakes(c,Items.lead,null).isEmpty(),"sealed pocket");
    }
}
