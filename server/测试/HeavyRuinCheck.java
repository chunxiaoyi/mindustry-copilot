package claudectl;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.storage.CoreBlock;

import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

public final class HeavyRuinCheck{
    public static void main(String[] args){
        start(HeavyRuinCheck::check);
    }

    static void check(){
        Deed.init();
        survey();
        rejectUnowned();
        for(Block b:new Block[]{Blocks.meltdown,Blocks.spectre,Blocks.foreshadow}) restore(b);
    }

    static void survey(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        int types=0,held=0,free=0,cells=0;
        Tile center=world.tile(23,24);
        for(Block b:content.blocks()) if(b.hasBuilding()){
            types++;
            center.setBlock(b,Team.derelict,0);
            Building wreck=center.build;
            expect(wreck!=null && wreck.block==b && wreck.team==Team.derelict,"failed to place "+b);
            boolean keep=b==Blocks.meltdown || b==Blocks.spectre || b==Blocks.foreshadow;
            expect(SiteClearance.repairable(wreck)==keep,"repair list "+b);
            expect(FrontSupport.recoverable(wreck,us.core())==keep,"restore filter "+b);
            if(keep) held++;
            // A core, construction marker or privileged world object is not
            // an ordinary breakable ruin, even when it belongs to derelict.
            boolean open=!keep && !(b instanceof ConstructBlock) && !(b instanceof CoreBlock) && !b.privileged;
            if(open) free++;
            Grid grid=Grid.survey();
            for(int x=Plan.lo(b,center.x);x<=Plan.hi(b,center.x);x++)
                for(int y=Plan.lo(b,center.y);y<=Plan.hi(b,center.y);y++){
                    Tile t=world.tile(x,y);
                    expect(t.build==wreck && SiteClearance.space(t)==open,"space "+b);
                    expect(grid.free(x,y)==open,"grid "+b);
                    expect((Plan.survey(Blocks.conveyor,x,y,0,null)==null)==open,"belt survey "+b);
                    cells++;
                }
            center.setAir();
        }
        System.out.printf("types=%d cells=%d free=%d reserved=%d special=%d%n",types,cells,free,held,types-free-held);
        expect(held==3 && free>0,"three reserved guns");
    }

    static void rejectUnowned(){
        yard();
        state.rules.derelictRepair=true;
        Tile t=world.tile(50,40);
        Block b=Blocks.spectre;
        Unit local=Seat.player.unit();
        Unit ally=UnitTypes.alpha.spawn(us,us.core().x,us.core().y);
        t.setBlock(b,Team.derelict,0);
        local.addBuild(new BuildPlan(t.x,t.y,0,b),false);
        Build.beginPlace(local,b,us,t.x,t.y,0,null);
        expect(t.team()==us && !Deed.holds(t.build),"claimed a manual repair");
        local.plans.clear();

        // A teammate wins a race for the same building while our order is queued.
        t.build.changeTeam(Team.derelict);
        var q=new BuildPlan(t.x,t.y,0,b);
        Plan.own(q,"cmd");
        local.addBuild(q,false);
        ally.addBuild(new BuildPlan(t.x,t.y,0,b),false);
        Build.beginPlace(ally,b,us,t.x,t.y,0,null);
        expect(t.team()==us && !Deed.holds(t.build),"claimed a teammate's repair");
        local.plans.clear();
    }

    static void restore(Block b){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        // A powered fixture, no scripted team changes after placement.
        world.tile(44,32).setBlock(Blocks.powerSource,us,0);
        world.tile(45,32).setBlock(Blocks.battery,us,0);
        Building source=world.build(44,32);
        source.placed();
        for(int i=0;i<30;i++) logic.update();
        Tile t=world.tile(50,40);
        t.setBlock(b,Team.derelict,0);
        t.build.health=t.build.maxHealth/4;
        state.rules.derelictRepair=false;
        expect(!FrontSupport.recoverable(t.build,us.core()),"disabled capture "+b);
        state.rules.derelictRepair=true;
        var p=new BuildPlan(t.x,t.y,0,b);
        Pilot.waiting.add(p);
        expect(!FrontSupport.recoverable(t.build,us.core()),"existing claim "+b);
        Pilot.waiting.remove(p,true);
        expect(p.isDerelictRepair() && FrontSupport.recoverable(t.build,us.core()),"eligible "+b);
        // Run the normal handed command synchronously in this offline test.
        var solo=new Solo(){
            @Override boolean order(String key,String line){
                Cmd.run(new Ctl.Batch(line),line);
                return true;
            }
        };
        expect(new FrontSupport().restore(solo,us.core()),"no order "+b);
        Unit u=Seat.player.unit();
        boolean found=false;
        for(BuildPlan q:u.plans) if(q.block==b && q.isDerelictRepair()) found=true;
        expect(found,"missing same-type repair "+b);
        int ticks=0;
        while(!Pilot.queueEmpty() && ticks<1800){
            Pilot.tick();
            u.updateBuilding(true);
            logic.update();
            ticks++;
        }
        expect(Pilot.queueEmpty() && t.block()==b && t.team()==us && t.build.isValid(),"did not capture "+b);
        expect(!p.isDerelictRepair() && !SiteClearance.repairable(t.build) && !SiteClearance.space(t) &&
            !FrontSupport.recoverable(t.build,us.core()),"friendly gun treated as a ruin "+b);
        expect(b.consPower==null || t.build.power.graph==source.power.graph,"unpowered "+b);
        expect(Deed.holds(t.build,"cmd"),"own repair not registered "+b);
        System.out.printf("%s captured in %d ticks, health %.2f, deed=%b%n",b,ticks,t.build.healthf(),Deed.holds(t.build));
        t.build.changeTeam(Team.derelict);
        t.build.changeTeam(us);
        expect(!Deed.holds(t.build),"a team change revived the old deed "+b);
    }
}
