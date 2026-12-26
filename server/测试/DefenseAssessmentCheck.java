package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;
import static claudectl.DefenseDirector.Task.*;

public class DefenseAssessmentCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            var core=us.core();
            Auto.board.clear();
            Auto.board.managed=true;
            world.tile(48,40).setBlock(Blocks.scrapWall, mindustry.game.Team.derelict,0);
            Ctl.Batch batch=new Ctl.Batch("build conveyor 48,40; build duo 50,40");
            Cmd.run(batch,batch.lines[0]);
            expect(batch.clearing && batch.index==batch.lines.length && !batch.failed && Pilot.queueEmpty() &&
                Auto.board.clearance.pending(),"deferred placement is not a receipt or a failed site");
            Auto.board.clearance.reset();
            world.tile(31,39).setBlock(Blocks.spectre,us,0);
            var gun=(TurretBuild)world.build(31,39);
            gun.handleStack(Items.thorium,12,Seat.player.unit());
            for(int i=0;i<3;i++) logic.update();
            var left=new Neck();
            left.x=left.px=18;
            left.y=left.py=39;
            var sea=new Neck();
            sea.kinds=Mobility.ship.bit;
            // Enough navigable distance for a full window alongside the land route.
            for(int x=6;x<=57;x++) sea.water.add(x+27*world.width());
            var wave=new DefenseAssessment.Wave(core,Seq.with(left,sea),1);
            wave.kinds.clear();
            wave.kinds.add(UnitTypes.dagger,UnitTypes.risso);
            expect(Firepower.dps(gun,UnitTypes.dagger)>0,"working weapon");
            expect(wave.share(gun,left,false)==0.5f && wave.share(gun,sea,false)==0.5f,"no double spending across shores");
            expect(!DefenseAssessment.Wave.reaches(gun,sea,core,UnitTypes.dagger),"foot route cannot borrow a naval approach");
            sea.water.clear();
            sea.water.add(77+77*world.width());
            wave.shares.clear();
            expect(wave.share(gun,left,false)==1 && wave.share(gun,sea,false)==0,"no fire from the other shore");
            gun.enabled=false;
            expect(Firepower.dps(gun,UnitTypes.dagger)==0,"disabled gun");
            world.tile(45,32).setBlock(Blocks.meltdown,us,0);
            var beam=(TurretBuild)world.build(45,32);
            beam.power.status=1;
            expect(Firepower.shot(beam)==null,"dry laser");
            beam.liquids.add(Liquids.water,10);
            float power=Firepower.dps(beam,UnitTypes.dagger);
            expect(power>0 && Float.isFinite(power),"cooled laser");
            var guard=new Guard();
            expect(guard.coverage(core,UnitTypes.dagger,core.tile)>0,"laser covers home");
            beam.power.status=0;
            expect(Firepower.dps(beam,UnitTypes.dagger)==0 && guard.coverage(core,UnitTypes.dagger,core.tile)==0,"offline laser");
            expect(DefenseDirector.options(true,true,true,3,true,false).first()==patch,"exposed corner");
            expect(DefenseDirector.options(false,true,true,3,true,false).first()==recover,"coolant before extra thickness");
            expect(DefenseDirector.options(false,true,false,3,true,false).first()==feed,"supply before expanding");
            expect(DefenseDirector.options(false,true,false,0,true,false).first()==bank,"uncovered water");
        });
    }
}
