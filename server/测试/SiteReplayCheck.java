package claudectl;

import arc.files.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.world.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Optional copies of early, relay and uncleared-site snapshots. */
public final class SiteReplayCheck{
    public static void main(String[] args){
        start(()->{
            expect(args.length==3,"three site snapshots required");
            for(int index=0;index<args.length;index++){
                logic.reset();
                mindustry.io.SaveIO.load(new Fi(args[index]));
                state.set(GameState.State.playing);
                seat();
                state.rules.canGameOver=false;
                for(int i=0;i<4;i++) logic.update();
                var core=us.core();
                Neck.reset();
                Neck.all(core);
                if(index==1){
                    expect(world.tile(255,195).block()==Blocks.powerNode,"reported exposed relay");
                    continue;
                }
                if(index==0){
                    String why=Plan.whyNot(Blocks.powerNode,255,195,0,null,"cmd");
                    expect(why!=null && why.contains("exposed") &&
                        Plan.whyNot(Blocks.powerNode,249,195,0,null,"cmd")==null,"inside relay allowed");
                }
                var main=new MainLine(new Solo());
                var board=Auto.board;
                board.clear();
                board.managed=true;
                main.survey(core,board);
                if(index==0){
                    var u=Seat.player.unit();
                    u.set(236*tilesize,209*tilesize);
                    expect(main.prepare(core,false),"dispatch to active industrial district");
                    int fragments=0;
                    for(BuildPlan p:u.plans) if(p.breaking && (p.x==236 || p.x==237) && p.y==209) fragments++;
                    expect(fragments==2,"adjacent wrecks together");
                    for(int i=0;i<600 && u.plans.size>0;i++){
                        Plan.guard(u);
                        u.updateBuilding(true);
                        logic.update();
                    }
                    expect(world.build(236,209)==null && world.build(237,209)==null,"both belt fragments gone");
                    u.set(core.x,core.y);
                }
                var plan=Seq.with(new BuildPlan(201,188,0,Blocks.graphitePress));
                expect(board.clearance.request(plan,core),"priority request for blocked footprint");
                state.tick+=241;
                main.survey(core,board);
                expect(main.prepare(core,false),"clear before building");
                var u=Seat.player.unit();
                for(int i=0;i<600 && u.plans.size>0;i++){
                    Plan.guard(u);
                    u.updateBuilding(true);
                    logic.update();
                }
                expect(world.build(201,188)==null && Build.validPlace(Blocks.graphitePress,us,201,188,0),
                    "unblocked press site");
                System.out.println("Cleared and checked footprint at wave "+state.wave);
            }
        });
    }
}
