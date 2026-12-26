package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import static mindustry.Vars.*;

/** Headless v160.9. Use a private java.io.tmpdir. All positions are synthetic. */
public class GuardUpgradeCheck{
    public static void main(String[] args){
        platform=new Platform(){};
        net=new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("guard"));
                headless=true;
                loadLocales=false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic=new Logic();
                netServer=new NetServer();
                Time.setDeltaProvider(()->1f);
            }
            public void update(){
                check();
                System.out.println("Guard upgrade checks passed");
                System.exit(0);
            }
        },0f,t->{t.printStackTrace();System.exit(1);});
    }

    static void expect(boolean ok,String what){
        if(!ok) throw new AssertionError(what);
    }

    static void check(){
        Team us=Team.sharded;
        logic.reset();
        state.rules=new Rules();
        state.rules.defaultTeam=us;
        state.rules.waves=state.rules.canGameOver=false;
        state.rules.schematicsAllowed=false;
        world.loadGenerator(96,96,tiles->{
            for(int x=0;x<96;x++) for(int y=0;y<96;y++)
                tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(48,48).setBlock(Blocks.coreNucleus,us,0);
        });
        logic.play();
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        Unit unit=UnitTypes.alpha.spawn(us,core.x,core.y);
        Seat.player.unit(unit);
        for(var i:content.items()) core.items.set(i,4000);
        state.wave=10;
        expect(!new LocalIndustry().starter(core,null),"past opening without schematics");
        Deed.init();
        var guard=new Guard();
        Tile at=world.tile(56,48);
        expect(guard.put((ItemTurret)Blocks.duo,Seq.with(at),0),"starter order");
        var first=unit.plans.first();
        expect("guard".equals(Plan.owner(first)),"personal receipt");
        float dps=guard.coverage(core,UnitTypes.dagger,core.tile);
        expect(dps>0,"pending firepower");
        Pilot.waiting.add(first.copy());
        Pilot.held.add(first.copy());
        expect(guard.coverage(core,UnitTypes.dagger,core.tile)==dps,"one receipt across three queues");
        Pilot.waiting.clear();
        Pilot.held.clear();
        finish(unit);
        var old=(ItemTurretBuild)at.build;
        expect(old!=null && Deed.holds(old,"guard"),"tracked engine construction");
        old.handleStack(Items.copper,8,unit);
        logic.update();
        expect(old.hasAmmo(),"starter has ammo");
        Board board=Auto.board;
        board.managed=true;
        Role.now=Role.ALONE;
        board.outlook(true,null,0);
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"no takeover unless handed the arena");
        Role.handed=true;
        Deed.take(old,"cmd");
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"no touching a different job at the same position");
        Deed.take(old,"guard");
        state.tick+=2000;
        Tile port=world.tile(57,48);
        port.setBlock(Blocks.conveyor,us,2);
        board.outlook(true,null,0);
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"leave fed guns");
        port.setBlock(Blocks.conduit,us,2);
        state.tick+=2000;
        board.outlook(true,null,0);
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"leave coolant connections");
        port.setAir();
        state.tick+=2000;
        board.outlook(true,null,0);
        guard.modernize(core,board);
        expect(unit.plans.size==1 && !unit.plans.first().breaking,"first build the successor");
        var plan=unit.plans.first();
        expect(plan.block.size>old.block.size && old.isValid(),"a larger gun precedes retirement");
        guard.modernize(core,board);
        expect(unit.plans.size==1,"no repeated order while building");
        finish(unit);
        var next=(ItemTurretBuild)world.build(plan.x,plan.y);
        expect(next!=null && Deed.holds(next,"guard"),"new guard built");
        expect(!next.hasAmmo(),"unloaded successor");
        board.outlook(true,null,0);
        guard.modernize(core,board);
        expect(unit.plans.isEmpty() && old.isValid(),"no early retirement");
        ItemTurret gun=(ItemTurret)next.block;
        var shell=Guard.shell(gun,core);
        next.handleStack(shell,next.acceptStack(shell,100,unit),unit);
        logic.update();
        expect(next.hasAmmo(),"live successor");
        expect(next.range()>=old.range()+next.dst(old),"whole firing arc retained");
        next.enabled=false;
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"disabled successor cannot release the old gun");
        next.enabled=true;
        state.enemies=1;
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"no changeover during attack");
        state.enemies=0;
        core.items.set(shell,0);
        guard.modernize(core,board);
        expect(unit.plans.isEmpty(),"no retirement with no reserve ammo");
        core.items.set(shell,4000);
        guard.modernize(core,board);
        expect(unit.plans.size==1 && unit.plans.first().breaking && unit.plans.first().tile()==at,
            "retire only the independent gun");
        finish(unit);
        expect(at.build==null && next.isValid() && next.hasAmmo(),"armed after retirement");
        System.out.println("duo -> "+gun.name+" with "+shell.name);
    }

    private static void finish(Unit unit){
        for(int i=0;i<3600 && !unit.plans.isEmpty();i++){
            Deed.tick();
            unit.updateBuilding(true);
            logic.update();
        }
        expect(unit.plans.isEmpty(),"construction timed out");
    }
}
