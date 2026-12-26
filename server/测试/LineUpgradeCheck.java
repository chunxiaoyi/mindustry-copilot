package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.production.Drill.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Existing watered mine, power and a loaded slow belt in a closed yard.
 * The Alpha pays for every extra belt. No direct item injections into belts. */
public final class LineUpgradeCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            for(String mode:new String[]{"relief","stock","poor","foreign","shared","junction",
                "dry","manual","takeover","budget","danger","live"}) trial(mode);
        });
    }

    private static void trial(String mode){
        yard();
        var core=us.core();
        var unit=Seat.player.unit();
        var board=Auto.board;
        board.clear();
        board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        core.items.set(Items.lead,100);
        for(int x=51;x<=54;x++) for(int y=39;y<=42;y++) world.tile(x,y).setOverlay(Blocks.oreLead);
        world.tile(52,40).setBlock(Blocks.blastDrill,us,0);
        var drill=(DrillBuild)world.build(52,40);
        Deed.take(drill,"cmd");
        world.tile(55,40).setBlock(Blocks.powerSource,us,0);
        if(!mode.equals("dry")){
            world.tile(52,43).setBlock(Blocks.liquidSource,us,0);
            world.build(52,43).configureAny(Liquids.water);
        }
        var old=new Seq<ConveyorBuild>();
        for(int x=43;x<=50;x++){
            world.tile(x,40).setBlock(Blocks.conveyor,us,2);
            var belt=(ConveyorBuild)world.build(x,40);
            Deed.take(belt,"cmd");
            old.add(belt);
        }
        for(int t=0;t<1200;t++) logic.update();
        int start=core.items.get(Items.lead);
        for(int t=0;t<3600;t++) logic.update();
        int before=core.items.get(Items.lead)-start;
        expect(before>0,mode+" baseline");
        switch(mode){
            case "stock" -> core.items.set(Items.lead,core.storageCapacity-10);
            case "poor" -> core.items.set(Items.titanium,151);
            case "foreign" -> Deed.giveBack(old.get(4));
            case "shared" -> world.tile(47,41).setBlock(Blocks.conveyor,us,3);
            case "junction" -> world.tile(47,41).setBlock(Blocks.junction,us,0);
            case "manual" -> Role.handed=false;
        }
        var lines=new LineUpgrade();
        board.outlook(true,null,0);
        int ti=core.items.get(Items.titanium);
        boolean started=lines.begin(core);
        boolean success=mode.equals("relief") || mode.equals("live");
        if(!success && !mode.equals("takeover") && !mode.equals("budget") && !mode.equals("danger")){
            expect(!started && unit.plans.isEmpty(),mode+" must not invest");
            return;
        }
        expect(started,mode+" start, baseline="+before+" drill="+DrillFlow.capacity(drill)+
            " backlog="+drill.items.total()+" head="+old.peek().len+" free="+Book.free(Items.titanium));
        expect(unit.plans.size>0,"real downstream build order");
        int last=0,gap=0,amount=core.items.get(Items.lead);
        boolean disturbed=false,joined=false,released=false;
        for(int t=0;t<3600;t++){
            Deed.tick();
            Plan.guard(unit);
            if(t%30==0){
                board.outlook(true,null,0);
                if(!disturbed && !joined && unit.plans.isEmpty()){
                    expect(drill.proximity.count(b->b instanceof ConveyorBuild)==1,"mine opened before verification");
                    if(mode.equals("takeover")) Deed.giveBack(old.peek());
                    if(mode.equals("budget")) core.items.set(Items.titanium,0);
                    if(mode.equals("danger")) board.outlook(false,null,0);
                    disturbed=true;
                }
                if(lines.resume(core)) joined|=!unit.plans.first().breaking;
            }
            unit.updateBuilding(true);
            Pilot.tick();
            double tick=state.tick;
            logic.update();
            if(state.tick==tick) state.tick++;
            if(mode.equals("live") && joined && !released){
                for(Building b:drill.proximity) if(b.block==Blocks.titaniumConveyor && b.items.total()>0){
                    expect(lines.pending(),"intervened before acceptance");
                    Deed.giveBack(b);
                    released=true;
                }
            }
            if(t==1200) expect(!lines.pending(),mode+" should resolve before the verification timeout");
            for(var c:old) expect(c.isValid() && c.block==Blocks.conveyor && c.rotation==2,"untouched original");
            gap=Math.max(gap,t-last);
            if(core.items.get(Items.lead)>amount) last=t;
            amount=core.items.get(Items.lead);
        }
        expect(!lines.pending() && gap<60,mode+" stalled "+gap+" ticks");
        expect(released==mode.equals("live"),mode+" loaded lane takeover");
        expect(disturbed && joined==success,mode+" feeder stage");
        expect(drill.proximity.count(b->b instanceof ConveyorBuild)==(success?2:1),mode+" outlets");
        if(success){
            expect(us.data().buildings.count(b->b.block==Blocks.titaniumConveyor)==old.size,"no detour");
            for(var b:us.data().buildings) if(b.block==Blocks.titaniumConveyor)
                expect(Math.abs(b.tile.y-40)==1 && b.rotation==2 &&
                    Deed.holds(b)==(!released || b.tile.x!=50),"parallel bypass and ownership");
        }
        if(!success) expect(!us.data().buildings.contains(b->b.block==Blocks.titaniumConveyor),
            mode+" disconnected empty spur not reclaimed");
        start=core.items.get(Items.lead);
        for(int t=0;t<3600;t++) logic.update();
        int after=core.items.get(Items.lead)-start;
        System.out.println(mode+" lead/min="+before+" -> "+after+" longest gap="+gap+" ticks");
        expect(success?after>before*1.2f:after>=before-2,mode+" actual supply");
        board.outlook(true,null,0);
        if(success) expect(core.items.get(Items.titanium)<ti && !lines.begin(core),"paid, no duplicate");
    }
}
