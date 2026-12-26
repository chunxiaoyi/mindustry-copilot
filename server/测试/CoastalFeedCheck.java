package claudectl;

import arc.files.Fi;
import arc.math.geom.Geometry;
import arc.struct.Seq;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.game.SpawnGroup;
import mindustry.gen.Building;
import mindustry.world.blocks.defense.Wall;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** v160.9 synthetic lanes plus optional 08.1-01 private save copy. */
public final class CoastalFeedCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            for(int d=0;d<4;d++) for(int side:new int[]{1,-1}) shore(d,side);
            if(args.length==1) replay(args[0]);
        });
    }

    static void setup(){
        GunRow.reset();
        Deed.reset();
        Pilot.reset();
        Auto.board.clear();
        Auto.board.managed=true;
        GunRow.gaps();
    }

    static void shore(int d,int side){
        yard();
        setup();
        var core=us.core();
        int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
        int x=22,y=22,sx=dy*side,sy=-dx*side;
        var row=new GunRow(x,y,d,3,6);
        row.side=side;
        var wall=Blocks.copperWallLarge;
        state.rules.waves=true;
        state.rules.dropZoneRadius=0;
        state.rules.spawns=Seq.with(new SpawnGroup(UnitTypes.risso));
        var spawn=spawner.getSpawns();
        spawn.clear();
        for(int a=0;a<6;a++) world.tile(x+a*dx+4*sx,y+a*dy+4*sy).setFloor(Blocks.deepwater.asFloor());
        SeaLanes.survey(core);
        expect(row.feedWall(wall,new Seq<>())==null,"isolated pond");
        spawn.add(world.tile(x+4*sx,y+4*sy));
        SeaLanes.reset();
        SeaLanes.survey(core);
        expect(SeaLanes.connected(x+4*sx,y+4*sy),"connected channel");
        var line=new Seq<BuildPlan>();
        for(int i=0;i<3;i++){
            BuildPlan next=row.feedWall(wall,line);
            expect(next!=null && next.block.size==2,"coastal screen "+d+" "+side);
            line.add(next);
        }
        expect(row.feedWall(wall,line)==null,"no second layer");
        for(int a=0;a<6;a++){
            int u=x+a*dx,v=y+a*dy;
            expect(line.contains(p->Plan.overlap(p.block,p.x,p.y,Blocks.conveyor,u+sx,v+sy)),"uncovered column");
            expect(!line.contains(p->Plan.overlap(p.block,p.x,p.y,Blocks.conveyor,u,v)),"blocked ammo");
        }
        var first=line.first();
        Pilot.waiting.add(new BuildPlan(first.x,first.y,0,Blocks.router));
        var next=row.feedWall(wall,new Seq<>());
        expect(next!=null && !Plan.overlap(wall,next.x,next.y,wall,first.x,first.y),"pending supply plan");
        Pilot.waiting.clear();
        row.side=0;
        expect(row.feedWall(wall,new Seq<>())==null,"never take the second row");
    }

    static void replay(String file){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(file));
        state.set(GameState.State.playing);
        seat();
        setup();
        var c=us.core();
        Neck.all(c);
        Auto.board.clearance.survey(c);
        expect(!c.cheating() && !state.rules.infiniteResources,"normal costs");
        // The game save does not persist planner state. Restore only this
        // reported six-tile row and the two known turrets' ownership.
        var row=new GunRow(250,200,0,3,6);
        row.item=Items.metaglass;
        row.side=-1;
        row.neck=Neck.found().first();
        GunRow.all.add(row);
        var left=(TurretBuild)world.build(251,198);
        var right=(TurretBuild)world.build(254,198);
        Deed.take(left,"cmd");
        Deed.take(right,"cmd");
        var line=new Seq<Building>();
        for(int x=246;x<=254;x++) line.add(world.build(x,200));
        expect(world.build(253,200).items.has(Items.metaglass) && row.many()==2,"reported live feed");
        expect(row.wall().contains(p->Plan.overlap(p.block,p.x,p.y,Blocks.conveyor,253,201)),"screen behind the lane");
        var u=Seat.player.unit();
        u.set(247*tilesize,201*tilesize);
        u.snapInterpolation();
        state.rules.waves=state.rules.canGameOver=false;
        int built=0,ticks=0;
        for(int pass=0;pass<2;pass++){
            var offer=WallContinuity.propose(c);
            expect(offer!=null && offer.urgent(),"exposed belt");
            var plans=offer.commit();
            expect(plans.size==2 && Plan.order(plans,false,"cmd","continuity")==null,"order flank "+plans);
            built+=plans.size;
            while(u.plans.size!=0 && ticks++<1200){
                Plan.guard(u);
                u.updateBuilding(true);
                logic.update();
                for(var b:line) expect(b.isValid(),"broke a live feed");
            }
            expect(u.plans.isEmpty(),"wall completion");
        }
        for(int x=250;x<=255;x++) for(int y=201;y<=202;y++)
            expect(world.build(x,y)!=null && world.build(x,y).block instanceof Wall &&
                world.build(x,y).block.size==2,"large walls cover the lane");
        expect(world.build(256,200).block instanceof Wall && world.build(255,200)==null,"end cover beyond reserved lane");
        expect(row.feedWall(Blocks.copperWallLarge,new Seq<>())==null,"no repeat");
        int a=left.totalAmmo,b=right.totalAmmo;
        for(int i=0;i<8;i++){
            left.useAmmo();
            right.useAmmo();
        }
        int lowA=left.totalAmmo,lowB=right.totalAmmo;
        expect(lowA<a && lowB<b,"consume metaglass");
        for(int i=0;i<600;i++) logic.update();
        expect(left.totalAmmo>lowA && right.totalAmmo>lowB && left.isValid() && right.isValid(),"both magazines refill");
        System.out.printf("coastal walls %d, ticks %d, ammo %d/%d -> %d/%d -> %d/%d%n",
            built,ticks,a,b,lowA,lowB,left.totalAmmo,right.totalAmmo);
    }
}
