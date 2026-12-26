package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.world.*;
import static mindustry.Vars.*;

/** Offline, paid steam station replay. Pass -Dclaudectl.localIndustry=<catalog>
 * and the observation .msav as the only argument. Only the in-memory copy is
 * changed. Run with a private java.io.tmpdir and user.home. */
public class StationGridCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("station-grid"));
                headless = true;
                loadLocales = false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic = new Logic();
                netServer = new NetServer();
                Time.setDeltaProvider(() -> 1f);
            }

            public void update(){
                check(args);
                System.out.println("Station grid checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok, String what){
        if(!ok) throw new AssertionError(what);
    }

    static void check(String[] args){
        expect(args.length==1,"supply a local station observation");
        ServerSide.shelf();
        Deed.init();
        replay(args[0],false);
        replay(args[0],true);
    }

    static void replay(String file,boolean strong){
        logic.reset();
        Pilot.reset();
        Deed.reset();
        SeaLanes.reset();
        Auto.board.clear();
        mindustry.io.SaveIO.load(new Fi(file));
        state.set(GameState.State.playing);
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        Role.now=Role.ALONE;
        Role.handed=true;
        // The strong-grid variant also requires a site clear of ruins.
        Auto.board.managed=!strong;
        var local=new LocalIndustry();
        // Rewind just the half-built module, including its 8 panels, in RAM.
        var site=us.data().buildings.select(b->b.tile.x>=226 && b.tile.x<=239 &&
            b.tile.y>=211 && b.tile.y<=220);
        expect(site.count(b->b.block==Blocks.solarPanel)==8,"wrong observation");
        for(Building b:site) b.tile.remove();
        SeaLanes.survey(core);
        expect(SeaLanes.exposed(229,215),"the old site should be reserved for coastal defence");
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        var old=world.build(235,194);
        if(strong){
            // An artificial source on the old grid is the only subsidy. No
            // solar energy, no material grants and no scripted station plans.
            Tile t=world.tile(232,191);
            expect(t.build==null,"source needs a free test tile");
            t.setBlock(Blocks.powerSource,us,0);
            t.build.placed();
            if(!t.build.power.links.contains(old.pos())) t.build.configured(Seat.player.unit(),old.pos());
            state.rules.solarMultiplier=0;
        }
        for(int i=0;i<420;i++) logic.update();
        float spare=Power.spare(old)*60f;
        expect(!core.cheating() && !state.rules.infiniteResources,"materials must be paid");
        expect(local.expand(core),"station was not ordered");
        Unit unit=Seat.player.unit();
        int panels=0;
        var turbines=new arc.struct.Seq<BuildPlan>();
        for(BuildPlan p:unit.plans){
            if(p.block==Blocks.solarPanel) panels++;
            if(p.block==Blocks.steamGenerator) turbines.add(p);
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                    expect(!SeaLanes.exposed(x,y),"occupied a naval approach");
        }
        expect(turbines.size>=6 && (strong?panels==0:panels>=6),"wrong starter");
        float far=0,watts=0;
        int merged=0, clearances=0;
        var crew=new MainLine(new Solo());
        for(int i=1;i<=10800;i++){
            double before=state.tick;
            Pilot.tick();
            unit.updateBuilding(true);
            logic.update();
            if(state.tick==before) state.tick++;
            far=Math.max(far,unit.dst(core));
            local.supply(core);
            // In a live match Solo also services selected footprints. A
            // post-start grid connection may now require clearing a wreck.
            if(Auto.board.clearance.pending()){
                crew.survey(core,Auto.board);
                if(crew.prepare(core,false)) clearances++;
            }
            if(merged==0 && !turbines.contains(p->p.tile().block()!=Blocks.steamGenerator ||
                p.tile().build.power.graph!=old.power.graph)) merged=i;
            if(i>7200) for(BuildPlan p:turbines){
                Building g=p.tile().build;
                expect(g!=null && g.block==Blocks.steamGenerator,"missing turbine");
                watts+=g.getPowerProduction()/60f;
            }
        }
        System.out.printf("strong=%b spare=%.1f/s panels=%d joined=%d ticks steam=%.1f/s distance=%.1f tiles clearances=%d%n",
            strong,spare,panels,merged,watts,far/tilesize,clearances);
        expect(!Auto.board.clearance.pending(),"unfinished power route clearance");
        expect(merged>0 && !turbines.contains(p->p.tile().build.power.graph!=old.power.graph),"grid not joined");
        expect(far>tilesize && Pilot.queueEmpty() && watts>1500,"failed to commission new station");
    }
}
