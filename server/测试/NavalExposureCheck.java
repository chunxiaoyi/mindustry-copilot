package claudectl;

import arc.math.Mathf;
import arc.struct.Seq;
import mindustry.content.*;
import mindustry.type.UnitType;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;

import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Ordered synthetic v160.9 approaches, all lengths measured in world units. */
public final class NavalExposureCheck{
    public static void main(String[] args){
        start(NavalExposureCheck::check);
    }

    static Tile water(int x,int y){
        Tile t=world.tile(x,y);
        t.setFloor(Blocks.deepwater.asFloor());
        return t;
    }

    static Seq<Tile> line(int start,int end,int y){
        Seq<Tile> tiles=new Seq<>();
        for(int x=start;x<=end;x++) tiles.add(water(x,y));
        return tiles;
    }

    static Neck route(Seq<Tile> track){
        Neck n=new Neck();
        n.kinds=Mobility.ship.bit;
        n.shippingLane(track);
        return n;
    }

    static DefenseAssessment.Wave battle(Neck n){
        var w=new DefenseAssessment.Wave(us.core(),Seq.with(n),1);
        w.kinds.clear();
        w.kinds.add(UnitTypes.risso,UnitTypes.bryde);
        return w;
    }

    static void near(float actual,float expected,String message){
        expect(Math.abs(actual-expected)<0.0001f,message+" "+actual+" vs "+expected);
    }

    static float ratio(TurretBuild gun,Neck n,UnitType u){
        return battle(n).against(gun,n,u,Firepower.shot(gun));
    }

    static float damage(Neck route){
        Neck.found().clear();
        Neck.found().add(route);
        var assessment=new Solo().defense;
        var wave=assessment.battle(us.core(),1);
        wave.kinds.clear();
        wave.kinds.add(UnitTypes.risso);
        return assessment.taken(route,UnitTypes.risso,us.core(),1);
    }

    static void check(){
        yard();
        world.tile(31,39).setBlock(Blocks.spectre,us,0);
        var gun=(TurretBuild)world.build(31,39);
        gun.handleStack(Items.thorium,12,Seat.player.unit());
        for(int i=0;i<3;i++) logic.update();
        var shot=Firepower.shot(gun);
        expect(shot!=null,"loaded");
        int rim=31;
        while(Firepower.reaches(gun,(rim+1)*tilesize,27*tilesize,0)) rim++;
        Neck edge=route(line(rim,rim+8,27));
        expect(edge.reaches(gun),"observation still detects contact");
        near(edge.firingLengths(gun)[0],tilesize,"one reachable cell");
        for(var u:new UnitType[]{UnitTypes.risso,UnitTypes.bryde}){
            float speed=u.speed*60;
            float nominal=Mathf.clamp((((Turret)gun.block).range+shot.rangeChange)*1.2f/speed,2,15);
            near(ratio(gun,edge,u),tilesize/speed/nominal,"exposure is applied once");
        }
        Neck diagonal=route(Seq.with(water(29,25),water(30,26),water(31,27)));
        near(diagonal.firingLengths(gun)[0],(float)(1+2*Math.sqrt(2))*tilesize,"diagonal distance");
        Neck broken=route(Seq.with(water(28,27),water(29,27),water(36,27),water(37,27)));
        near(broken.firingLengths(gun)[0],2*tilesize,"do not bridge gaps");

        var longRun=line(6,57,27);
        var tail=line(43,57,27);
        var merged=route(longRun);
        float sustained=damage(merged);
        expect(sustained>0,"loaded battery contributes damage");
        near(damage(edge)/sustained,ratio(gun,edge,UnitTypes.risso),"same cap in the final damage budget");
        float full=ratio(gun,merged,UnitTypes.risso);
        float part=ratio(gun,route(tail),UnitTypes.risso);
        near(full,1,"sustained crossing");
        expect(part>0 && part<full && merged.joins(tail),"shared ending");
        merged.shippingLane(tail);
        near(ratio(gun,merged,UnitTypes.risso),(full+part)/2,"preserve each approach");
        var same=route(tail);
        same.shippingLane(tail);
        near(ratio(gun,same,UnitTypes.risso),part,"shared water not counted twice");

        Neck land=new Neck();
        land.x=land.px=20;
        land.y=land.py=39;
        var mixed=new DefenseAssessment.Wave(us.core(),Seq.with(land,edge),1);
        mixed.kinds.clear();
        mixed.kinds.add(UnitTypes.dagger,UnitTypes.risso);
        float coast=mixed.against(gun,edge,UnitTypes.risso,shot);
        float ground=mixed.against(gun,land,UnitTypes.dagger,shot);
        expect(coast>0 && coast<0.1f && ground>0.9f,"a glimpse cannot occupy half a gun");
        near(coast+ground,1,"one gun, one time budget");
        System.out.printf("naval exposure edge=%.4f full=%.4f mixed=%.4f+%.4f%n",
            ratio(gun,edge,UnitTypes.risso),full,coast,ground);
        gun.ammo.clear();
        gun.totalAmmo=0;
        expect(edge.reaches(gun) && ratio(gun,edge,UnitTypes.risso)==0,"empty gun contributes nothing");
    }
}
