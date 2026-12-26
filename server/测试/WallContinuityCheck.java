package claudectl;

import arc.files.Fi;
import arc.math.geom.Geometry;
import arc.struct.Seq;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Building;
import mindustry.world.Build;
import mindustry.world.blocks.defense.Wall;
import mindustry.world.blocks.defense.turrets.Turret;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** v160.9. Pass a local copy of collaboration 06 report 01 to include the shore snapshot. */
public class WallContinuityCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            for(int d=0;d<4;d++) straight(d);
            offers();
            protectedTiles();
            if(args.length==1) replay(args[0]);
        });
    }

    static void setup(int d){
        yard();
        GunRow.reset();
        Auto.board.clear();
        var gate=new Neck();
        gate.kinds=Mobility.foot.bit;
        gate.x=50+12*Geometry.d4x(d);
        gate.y=40+12*Geometry.d4y(d);
        Neck.found().add(gate);
        world.tile(50,40).setBlock(Blocks.salvo,us,0);
        Deed.take(world.build(50,40),"cmd");
    }

    static void straight(int d){
        setup(d);
        int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
        for(int depth:new int[]{2,4}) for(int a:new int[]{-2,2})
            world.tile(50+dx*depth+a*dy,40+dy*depth+a*dx).setBlock(Blocks.titaniumWallLarge,us,0);
        var proposal=WallContinuity.propose(us.core());
        expect(proposal!=null && proposal.urgent() && proposal.planCount()==2,
            "a direct breach gets urgent priority");
        var line=proposal.commit();
        expect(proposal.commit().isEmpty(),"never commit twice");
        expect(line.size==2 && line.first().x==50+2*dx && line.first().y==40+2*dy,
            "land opening comes before second layer, dir="+d+" "+line);
        for(BuildPlan p:line){
            expect(p.block instanceof Wall && p.block.size==2 && Build.validPlace(p.block,us,p.x,p.y,0),"large wall fits");
            world.tile(p.x,p.y).setBlock(p.block,us,0);
        }
        expect(WallContinuity.repair(us.core()).isEmpty(),"stop at adjacent thickness");
    }

    static void offers(){
        setup(0);
        for(int y:new int[]{38,42}) for(int x:new int[]{52,54})
            world.tile(x,y).setBlock(Blocks.titaniumWallLarge,us,0);
        var first=WallContinuity.propose(us.core());
        expect(first!=null && first.urgent(),"open breach before the first layer");
        world.tile(52,40).setBlock(Blocks.titaniumWallLarge,us,0);
        expect(first.commit().isEmpty(),"do not silently redirect an old decision");
        var second=WallContinuity.propose(us.core());
        expect(second!=null && !second.urgent() && second.planCount()==1,"ordinary thickness is not a breach");
        Pilot.waiting.add(new BuildPlan(54,40,0,Blocks.router));
        try{
            expect(second.commit().isEmpty(),"reject a claim added after the proposal");
        }finally{
            Pilot.waiting.clear();
        }
        var third=WallContinuity.propose(us.core());
        Neck.reset();
        expect(third!=null && third.commit().isEmpty(),"reject a frontage that no longer faces the enemy");
    }

    static void protectedTiles(){
        setup(0);
        for(int y:new int[]{38,42}) world.tile(52,y).setBlock(Blocks.titaniumWallLarge,us,0);
        var c=us.core();
        world.tile(52,40).setOverlay(Blocks.oreThorium);
        expect(avoids(52,40),"leave the ore and adjoining occupied tiles alone");
        world.tile(52,40).setOverlay(Blocks.air);
        world.tile(52,40).setBlock(Blocks.titaniumConveyor,us,1);
        expect(avoids(52,40) && avoids(52,41),"never cover a belt or its output");
        world.tile(52,40).setAir();
        Pilot.waiting.add(new BuildPlan(52,40,0,Blocks.router));
        expect(avoids(52,40),"do not steal a queued tile");
        Pilot.waiting.clear();
        Neck.reset();
        expect(WallContinuity.repair(c).isEmpty(),"no threat");
    }

    static boolean avoids(int x,int y){
        return !WallContinuity.repair(us.core()).contains(p->Plan.overlap(p.block,p.x,p.y,Blocks.router,x,y));
    }

    static void replay(String path){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        seat();
        GunRow.reset();
        var c=us.core();
        Neck.all(c);
        GunRow.gaps();
        // A save has neither the session's deeds nor GunRow's reservation. Restore both from the report.
        for(Building b:us.data().buildings) if(b instanceof Turret.TurretBuild) Deed.take(b,"cmd");
        var row=new GunRow(252,197,1,2,6);
        row.item=Items.thorium;
        row.side=-1;
        GunRow.all.add(row);
        var left=world.build(252,199);
        var top=world.build(253,199);
        expect(row.many()==2 && GunRow.holds(254,201),"reserved vacant end of the row");
        Pilot.waiting.add(new BuildPlan(252,201,1,Blocks.conveyor));
        expect(!GunRow.cap(Blocks.titaniumWallLarge,254,201,new Seq<>(),false) && row.length==6,
            "respect a pending belt extension anywhere in the last segment");
        Pilot.waiting.clear();
        var seam=WallContinuity.propose(c);
        expect(seam!=null && seam.urgent() && seam.planCount()==1 && row.length==6 &&
            GunRow.holds(254,201),"a proposed seam keeps its reservation until approved");
        var walls=seam.commit();
        expect(walls.size==1 && walls.first().x==254 && walls.first().y==201 && walls.first().block.size==2,
            "close the diagonal at the north-east corner "+walls);
        expect(row.length==4 && !GunRow.holds(254,201),"release only the last vacant segment");
        var u=Seat.player.unit();
        // Exercise the actual construction queue at the site, not travel time.
        u.set(250*tilesize,200*tilesize);
        u.snapInterpolation();
        var cost=walls.first().block.requirements[0];
        int stock=c.items.get(cost.item);
        state.rules.waves=state.rules.canGameOver=false;
        expect(Plan.order(walls,false,"cmd","continuity")==null,"queue repair");
        for(int t=0;t<600 && u.plans.size>0;t++){
            Plan.guard(u);
            u.updateBuilding(true);
            logic.update();
        }
        expect(world.tile(254,201).block() instanceof Wall && world.build(254,201)==world.build(255,202),"large wall stands");
        expect(left==world.build(252,199) && top==world.build(253,199) && row.many()==2,"inlet and guns intact");
        expect(WallContinuity.repair(c).isEmpty(),"no further order");
        System.out.println("actual shore wall @254,201, net inventory change "+cost.item.name+" "+(c.items.get(cost.item)-stock));
    }
}
