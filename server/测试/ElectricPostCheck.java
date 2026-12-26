package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Synthetic supply on a real grid. The builder pays for the entire post. */
public class ElectricPostCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            Pilot.reset();
            Auto.board.clear();
            Auto.board.managed=true;
            var core=us.core();
            var target=world.tile(70,40);
            var crew=Seat.player.unit();
            var post=new ElectricPost();
            var guns=new Seq<TurretBuild>();
            expect(post.plan(core,target,guns)==null,"no source");
            var n=world.tile(50,47);
            var source=world.tile(49,47);
            source.setBlock(Blocks.powerSource,us,0);
            n.setBlock(Blocks.powerNodeLarge,us,0);
            source.build.placed();
            n.build.placed();
            for(int i=0;i<450;i++){
                logic.update();
                state.tick++;
                post.observe(core);
                if(i==10) expect(post.plan(core,target,guns)==null,"transient surplus");
            }
            var plans=post.plan(core,target,guns);
            expect(plans!=null && plans.size==3 && plans.get(0).block.size==2 && plans.get(1).block==Blocks.battery,"wall and buffer required");
            var gun=plans.peek();
            expect(gun.block==Blocks.lancer && gun.x<plans.first().x && gun.x>plans.get(1).x,"buffer behind weapon");
            int before=core.items.get(Items.silicon);
            expect(Plan.order(plans,false,"cmd","shore-power")==null,"accepted");
            for(int i=0;i<2500;i++){
                Pilot.tick();
                crew.updateBuilding(true);
                logic.update();
                state.tick++;
            }
            expect(core.items.get(Items.silicon)<before && Pilot.queueEmpty(),"paid for post");
            var t=(TurretBuild)gun.tile().build;
            expect(t!=null && t.power.graph==source.build.power.graph && Firepower.ground(t),"active gun on old grid");
            expect(t.power.graph.getBatteryStored()>0,"buffer charged");
            guns.add(t);
            expect(post.plan(core,target,guns)==null,"no duplicate");
            source.remove();
            for(int i=0;i<120;i++){ logic.update(); state.tick++; post.observe(core); }
            expect(post.plan(core,world.tile(70,41),new Seq<>())==null,"battery is not a generator");
        });
    }
}
