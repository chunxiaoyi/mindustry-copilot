package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Only the initial mine, grid and delivery belt are placed. The Alpha pays
 * for and performs all subsequent work with schematics disabled. */
public class DrillUpgradeCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            for(String mode:new String[]{"wet","dry","water-only","short","takeover","foreign","blocked","no-grid","laser","pair"})
                trial(mode);
        });
    }

    static Building put(Block b,int x,int y){
        world.tile(x,y).setBlock(b,us,0);
        return world.build(x,y);
    }

    static void trial(String mode){
        DefenseCheck.yard();
        Book.reset();
        var core=us.core();
        core.items.set(Items.copper,1000);
        state.rules.schematicsAllowed=false;
        state.wave=10;
        Role.now=Role.ALONE;
        Role.handed=true;
        var board=Auto.board;
        board.clear();
        board.managed=true;
        var unit=Seat.player.unit();
        boolean pair=mode.equals("pair");
        for(int x=55;x<=58;x++) for(int y=49;y<=52;y++) world.tile(x,y).setOverlay(Blocks.oreCopper);
        for(int x=53;x<=54;x++) world.tile(x,50).setBlock(Blocks.titaniumConveyor,us,2);
        var belt=world.build(54,50);
        var old=put(Blocks.pneumaticDrill,55,50);
        if(!mode.equals("foreign")) Deed.take(old,"cmd");
        if(pair){
            old.tile.setAir();
            old=put(Blocks.pneumaticDrill,55,49);
            Deed.take(old,"cmd");
            Deed.take(put(Blocks.pneumaticDrill,55,51),"cmd");
            for(int x=53;x<=54;x++) world.tile(x,51).setBlock(Blocks.titaniumConveyor,us,2);
            world.tile(54,51).build.rotation=3;
            world.tile(53,51).setAir();
        }
        if(!mode.equals("no-grid") && !mode.equals("water-only")){
            put(Blocks.powerSource,60,50);
            put(Blocks.powerNode,60,51);
            put(Blocks.combustionGenerator,61,50);
        }
        if(mode.equals("laser")) core.items.set(Items.thorium,0);
        if(mode.equals("blocked")) put(Blocks.router,57,50);
        if(mode.equals("wet")) world.tile(57,53).setFloor(Blocks.water.asFloor());
        if(mode.equals("water-only")){
            world.tile(55,52).setOverlay(Blocks.air);
            world.tile(55,52).setFloor(Blocks.water.asFloor());
        }
        for(int i=0;i<3600;i++) logic.update();
        int before=core.items.get(Items.copper);
        for(int i=0;i<3600;i++) logic.update();
        int dry=core.items.get(Items.copper)-before;
        expect(dry>0,"starter mine delivers");
        var change=new DrillUpgrade();
        board.outlook(true,null,0);
        boolean started=change.begin(core);
        if(mode.equals("foreign") || mode.equals("blocked") || mode.equals("no-grid")){
            expect(!started && unit.plans.isEmpty() && old.isValid(),mode+" must prevent demolition");
            return;
        }
        expect(started,mode+" should start");
        expect(unit.plans.first().breaking!=mode.equals("water-only"),"water alone never removes a drill");
        expect(!Plan.clearing(old),"not a salvage order");
        if(mode.equals("takeover")) Deed.giveBack(old);
        int breaks=0;
        boolean cut=false;
        for(int tick=0;tick<3600;tick++){
            Deed.tick();
            Plan.guard(unit);
            if(!unit.plans.isEmpty() && unit.plans.first().breaking && !unit.plans.first().initialized) breaks++;
            unit.updateBuilding(true);
            logic.update();
            if(mode.equals("short") && !cut && world.build(55,50)==null){
                cut=true;
                core.items.set(Items.silicon,0);
            }
            change.resume(core);
        }
        expect(unit.plans.isEmpty() && belt.isValid() && belt.rotation==2,"keep the output intact");
        var now=world.build(55,50);
        if(mode.equals("short")){
            expect(cut && now!=old && now!=null && now.block==Blocks.pneumaticDrill,"restore on lost funding");
        }else if(mode.equals("takeover") || mode.equals("water-only")){
            expect(now==old && old.isValid(),"keep the existing drill");
        }else{
            expect(now!=null && now.block==(mode.equals("laser")?Blocks.laserDrill:Blocks.blastDrill) &&
                now.power.status>=.99f && Deed.holds(now),"powered replacement "+mode);
            if(pair) expect(now==world.build(55,51) && breaks==2,"remove precisely two owned drills");
        }
        before=core.items.get(Items.copper);
        for(int i=0;i<3600;i++) logic.update();
        int made=core.items.get(Items.copper)-before;
        if(mode.equals("wet") || mode.equals("water-only")) expect(now.optionalEfficiency>.99f,"water actually arrives");
        System.out.printf("%s %s copper %d -> %d/min%n",mode,now.block.name,dry,made);
        expect(mode.equals("takeover") || mode.equals("short") ? made>=dry-2 : made>dry,"receipts "+mode);
    }
}
