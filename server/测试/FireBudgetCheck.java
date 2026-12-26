package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** v160.9, one live gun shared between simultaneous contacts. */
public final class FireBudgetCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            var c=us.core();
            world.tile(31,39).setBlock(Blocks.spectre,us,0);
            var gun=(TurretBuild)world.build(31,39);
            gun.handleStack(Items.thorium,12,Seat.player.unit());
            for(int i=0;i<3;i++) logic.update();
            var a=new Neck();
            a.x=a.px=20;
            a.y=a.py=39;
            var b=new Neck();
            b.kinds=Mobility.ship.bit;
            // A full sea crossing, not a single tile grazed at the edge.
            for(int x=6;x<=57;x++) b.water.add(x+27*world.width());
            var wave=new DefenseAssessment.Wave(c,Seq.with(a,b),1);
            wave.kinds.clear();
            wave.kinds.add(UnitTypes.dagger,UnitTypes.risso,UnitTypes.flare);
            expect(wave.share(gun,a,false)==1f/3 && wave.share(gun,b,false)==1f/3 &&
                wave.share(gun,null,true)==1f/3,"three simultaneous contacts share one gun");
            var guard=new Guard();
            float solo=guard.coverage(c,UnitTypes.dagger,c.tile);
            expect(solo>0 && guard.coverage(c,UnitTypes.dagger,c.tile,Seq.with(c.tile))==solo/2,
                "share the core gun with an aircraft in the same wave");
            expect(guard.coverage(c,UnitTypes.dagger,c.tile,Seq.with(world.tile(79,79)))==solo,
                "no charge for an unreachable target");
            int air=Mobility.air.bit, foot=Mobility.foot.bit, ship=Mobility.ship.bit, all=air|foot|ship;
            expect(AuraDanger.share(new int[]{all},all,air)==1f/3 &&
                AuraDanger.share(new int[]{all},all,Mobility.surface)==1f/3,"shared time per approach");
            expect(AuraDanger.share(new int[]{foot,air,ship},all,Mobility.surface)==1 &&
                AuraDanger.share(new int[]{foot,air},all,air)==1,"separate waves keep full output");
            expect(AuraDanger.share(new int[]{foot|air},foot,Mobility.surface)==1,
                "surface-only gun keeps full output");
            gun.enabled=false;
            expect(guard.coverage(c,UnitTypes.dagger,c.tile)==0,"disabled turret");
            gun.enabled=true;
            gun.tile.setAir();
            expect(Firepower.shot(gun)==null && guard.coverage(c,UnitTypes.dagger,c.tile)==0,"removed");
        });
    }
}
