package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.world.blocks.production.GenericCrafter;

import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** A projected candidate is never an ownership or construction permit. */
public final class LegacySurveyCheck{
    public static void main(String[] args){
        start(()->{
            prepare();
            patches();
            depot();
            plant(false);
            plant(true);
        });
    }

    static void prepare(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        Pilot.reset();
        Gives.forget();
    }

    static void patches(){
        for(int x=18;x<=20;x++) for(int y=18;y<=20;y++) world.tile(x,y).setOverlay(Blocks.oreCopper);
        var site=world.tile(19,19);
        site.setBlock(Blocks.fuse,Team.derelict,0);
        expect(Spot.patch(Items.copper,40,40)!=null,"recognise covered ore");
        Auto.board.managed=false;
        expect(Spot.patch(Items.copper,40,40)==null,"manual search sees the real obstacle");
        Auto.board.managed=true;
        for(var b:new mindustry.world.Block[]{Blocks.foreshadow,Blocks.spectre,Blocks.meltdown}){
            site.setBlock(b,Team.derelict,0);
            expect(Spot.patch(Items.copper,40,40)==null,"keep "+b);
            site.setAir();
        }
        site.setBlock(Blocks.fuse,us,0);
        expect(Spot.patch(Items.copper,40,40)==null,"leave allied gun alone");
        site.setAir();
        site.setFloor(Blocks.deepwater.asFloor());
        site.setOverlay(Blocks.oreCopper);
        site.setBlock(Blocks.scrapWall,Team.derelict,0);
        expect(Spot.patch(Items.copper,40,40)==null,"demolition does not drain deep water");
    }

    static void depot(){
        var c=us.core();
        var slot=Depot.ring(c,0).first();
        var t=world.tile(slot.x(),slot.y());
        t.setBlock(Blocks.conveyor,Team.derelict,0);
        expect(slot.fit(c)==4 && !slot.clear(),"vault footprint is reclaimable but not yet empty");
        Pilot.held.add(new BuildPlan(t.x,t.y,0,Blocks.router));
        expect(slot.fit(c)==0,"player reservation remains in force");
        Pilot.held.clear();
        t.setBlock(Blocks.conveyor,us,0);
        expect(slot.fit(c)==3 && !slot.clear() && !new CoreExpansion().begin(c),"real belt requires separate proof");
    }

    static Seq<BuildPlan> candidate(boolean two){
        return two ? new Brew((GenericCrafter)Blocks.siliconSmelter,null,56,40,8,40,40).plans :
            new Onsite((GenericCrafter)Blocks.graphitePress,null,56,40,8,40,40,0.45f).plans;
    }

    static void plant(boolean two){
        prepare();
        for(int x=53;x<=60;x++) for(int y=37;y<=43;y++) world.tile(x,y).setOverlay(Blocks.oreCoal);
        for(int x=52;x<=63;x++) for(int y=47;y<=55;y++) world.tile(x,y).setFloor(Blocks.sand.asFloor());
        var before=candidate(two);
        var factory=before.find(p->p.block instanceof GenericCrafter);
        var t=world.tile(factory.x,factory.y);
        t.setBlock(Blocks.salvo,Team.derelict,0);
        Gives.forget();
        var after=candidate(two);
        expect(before.size==after.size && after.contains(p->p.x==factory.x && p.y==factory.y && p.block==factory.block),
            "same factory location over removable ruin "+factory.block);
        expect(Plan.order(after,false,"cmd",null)!=null && Seat.player.unit().plans.isEmpty() &&
            Auto.board.clearance.needed(t.build),"no partial build before removal "+factory.block);
    }
}
