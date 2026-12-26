package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Isolated v160.9 surveys. A selected order can wait for salvage, a
 * reservation by itself never grants permission to remove anything. */
public final class WallRuinCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            battery();
            coolant();
            corner();
            breach();
            claims();
        });
    }

    private static void setup(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        GunRow.reset();
        GunRow.gaps();
    }

    private static Building place(int x,int y,Block b,Team team){
        world.tile(x,y).setBlock(b,team,0);
        Building made=world.build(x,y);
        if(team==us) Deed.take(made,"cmd");
        return made;
    }

    private static void battery(){
        setup();
        var salvage=Auto.board.clearance;
        var row=new GunRow(51,40,1,2,4);
        row.side=-1;
        ItemTurret gun=(ItemTurret)Blocks.salvo;
        var wreck=place(53,41,Blocks.copperWall,Team.derelict);
        var gate=place(51,41,Blocks.copperWall,Team.derelict);
        var future=place(52,42,Blocks.copperWall,Team.derelict);
        expect(row.buildable(gun) && !salvage.pending(),"survey the full row without requesting salvage");
        expect(Plan.whyNot(gun,52,40,0,null)!=null,"construction still sees the wreck under a corner");
        GunRow.all.add(row);
        var selected=row.grow(gun,1);
        expect(selected.contains(p->p.block==gun && p.x==52 && p.y==40) && row.item!=null,
            "first gun has an actual route "+selected);
        expect(!salvage.pending() && GunRow.defer(selected),"only a selected order may request clearance");
        expect(salvage.needed(wreck) && salvage.needed(gate) && !salvage.needed(future),
            "the unused pitch has no demolition order");
        expect(row.item==null && Seat.player.unit().plans.isEmpty(),"no remembered feed and no partial order");
        wreck.tile.setAir();
        gate.tile.setAir();
        var retry=row.grow(gun,1);
        expect(retry.any() && row.item!=null && !GunRow.defer(retry) && world.build(52,42)==future,
            "retry the same gun with a fresh route, leaving the next pitch alone");
    }

    private static void coolant(){
        setup();
        var row=new GunRow(51,40,1,2,4);
        row.side=-1;
        world.tile(54,39).setFloor(Blocks.water.asFloor());
        var pipe=place(54,40,Blocks.conduit,Team.derelict);
        var router=place(54,41,Blocks.liquidRouter,Team.derelict);
        var planned=row.water(-1);
        expect(planned!=null && planned.size==5 && !Auto.board.clearance.pending(),
            "adjacent pipe wrecks can both be planned over");
        var live=place(55,40,Blocks.conduit,us);
        live.liquids.add(Liquids.oil,2);
        expect(row.water(-1)==null && !Auto.board.clearance.pending(),"never join a live oil line");
        live.tile.setAir();
        expect(GunRow.defer(planned) && Auto.board.clearance.needed(pipe) && Auto.board.clearance.needed(router),
            "clear only the selected water route");
    }

    private static void corner(){
        setup();
        var approach=new Neck();
        approach.x=62;
        approach.y=40;
        approach.kinds=Mobility.foot.bit;
        Neck.found().add(approach);
        for(int y:new int[]{38,40}) place(50,y,Blocks.salvo,us);
        for(int y:new int[]{39,41}) place(53,y,Blocks.titaniumWallLarge,us);
        place(53,43,Blocks.titaniumWall,us);
        place(49,44,Blocks.titaniumWallLarge,us);
        place(51,44,Blocks.titaniumWall,us);
        var row=new GunRow(49,38,1,2,6);
        row.side=-1;
        row.item=Items.thorium;
        GunRow.all.add(row);
        var wreck=place(51,42,Blocks.copperWallLarge,Team.derelict);
        var beside=place(49,42,Blocks.copperWall,Team.derelict);
        var salvage=Auto.board.clearance;
        expect(GunRow.cap(Blocks.titaniumWallLarge,51,42,new Seq<>(),false) &&
            row.length==6 && !salvage.pending(),"preview the unused end without shortening it");
        var offered=WallContinuity.propose(us.core());
        expect(offered!=null && offered.urgent() && offered.planCount()==1 && row.length==6 && !salvage.pending(),
            "an unapproved corner may neither request removal nor change the reserved end");
        Pilot.waiting.add(new BuildPlan(49,42,1,Blocks.conveyor));
        try{
            expect(offered.commit().isEmpty() && row.length==6 && !salvage.pending(),
                "a new claim anywhere on the unused end cancels the offer before demolition");
        }finally{
            Pilot.waiting.clear();
        }
        var retry=WallContinuity.propose(us.core());
        expect(retry!=null && retry.commit().isEmpty() && row.length==6 &&
            salvage.needed(wreck) && !salvage.needed(beside),"wait only for the chosen corner");
        wreck.tile.setAir();
        var repair=WallContinuity.repair(us.core());
        expect(repair.contains(p->p.x==51 && p.y==42 && p.block.size==2) && row.length==4 &&
            world.build(49,42)==beside,"commit the shorter row only when the wall fits "+repair);
    }

    private static void breach(){
        setup();
        var approach=new Neck();
        approach.x=62;
        approach.y=40;
        approach.kinds=Mobility.foot.bit;
        Neck.found().add(approach);
        place(50,40,Blocks.salvo,us);
        for(int x:new int[]{52,54}) for(int y:new int[]{38,42}) place(x,y,Blocks.titaniumWallLarge,us);
        var wreck=place(54,40,Blocks.copperWallLarge,Team.derelict);
        var offer=WallContinuity.propose(us.core());
        var newer=place(52,40,Blocks.copperWall,Team.derelict);
        expect(offer!=null && offer.commit().isEmpty() && !Auto.board.clearance.pending(),
            "approval before the wreck appeared cannot request a new demolition");
        newer.tile.setAir();
        var first=WallContinuity.repair(us.core());
        expect(first.size==1 && first.first().x==52 && first.first().y==40 && !Auto.board.clearance.pending(),
            "a blocked second layer cannot stall immediate breach repair");
        place(52,40,first.first().block,us);
        expect(WallContinuity.repair(us.core()).isEmpty() && Auto.board.clearance.needed(wreck),
            "revisit the second layer once the breach is closed");
    }

    private static void claims(){
        setup();
        var row=new GunRow(51,40,1,2,4);
        row.side=-1;
        var gun=(ItemTurret)Blocks.salvo;
        var blocked=place(52,40,Blocks.copperWall,Team.derelict);
        Pilot.waiting.add(new BuildPlan(52,40,0,Blocks.router));
        try{
            expect(!row.buildable(gun) && !Auto.board.clearance.pending(),"honour a queued plan");
        }finally{
            Pilot.waiting.clear();
        }
        blocked.tile.setAir();
        place(52,40,Blocks.spectre,Team.derelict);
        expect(!row.buildable(gun),"valuable recoverable guns stay protected");
        world.tile(52,40).setAir();
        place(52,40,Blocks.copperWall,us);
        expect(!row.buildable(gun) && !Auto.board.clearance.pending(),"friendly wall is not a wreck");
    }
}
