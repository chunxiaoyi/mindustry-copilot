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

/** v160.9. Pass a private java.io.tmpdir, claudectl.localFuel and both save paths.
 * Install the candidate in memory without advancing the campaign or charging materials. */
public class OilSupplyCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("oil"));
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
                System.out.println("Oil supply checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok, String what){
        if(!ok) throw new AssertionError(what);
    }

    static void check(String[] args){
        if(args.length!=2) throw new IllegalArgumentException("Give pre-build and post-build saves");
        load(args[1]);
        expect(us.data().buildings.contains(b->b.block==Blocks.waterExtractor),"recorded extractor");
        // A working fuel schematic is not a unit-production blueprint.
        load(args[0]);
        var base=us.core();
        var solo=new Solo();
        expect(new OilSteam().station(base)!=null,"first station independent of aircraft");
        base.items.set(Items.graphite,250);
        base.items.set(Items.lead,250);
        state.wave=5;
        base.items.set(Items.titanium,250);
        base.items.set(Items.silicon,250);
        expect(!solo.starter(base,null) && new OilSteam().station(base)!=null,"fuel still affordable after opening");
        expect(solo.hangar(base)==null,"no loose factory on a fuel blueprint after opening");
        base.items.set(Items.titanium,0);
        expect(solo.hangar(base)==null,"losing stock cannot reopen loose construction");
        BuildPlan source=null;
        for(String mode:new String[]{"shore","queued","dry"}){
            boolean shore=mode.equals("shore");
            load(args[0]);
            var core=us.core();
            if(mode.equals("queued")){
                var order=new BuildPlan(source.x+1,source.y,0,Blocks.liquidRouter);
                Seat.player.unit().plans.add(order);
                var alternate=new OilSteam().station(core);
                expect(alternate!=null && !alternate.contains(p->p.block.hasLiquids && OilSteam.touches(p,order)),
                    "neighbouring liquid order");
                continue;
            }
            if(!shore) for(Tile t:world.tiles)
                if(t.floor().liquidDrop==Liquids.water && t.build==null && t.within(core,52*tilesize))
                    t.setFloor(Blocks.stone.asFloor());
            var plans=new OilSteam().station(core);
            expect(plans!=null,"no fuel blueprint");
            expect(plans.contains(p->p.block==Blocks.waterExtractor)!=shore,"source");
            int pipes=plans.count(p->p.block==Blocks.conduit);
            if(shore) source=plans.find(p->p.block==Blocks.mechanicalPump && p.tile().floor().liquidDrop==Liquids.water);
            if(shore) expect(pipes>0 && pipes<=10 && plans.count(p->p.block==Blocks.mechanicalPump)==2,"short intake");
            expect(!plans.contains(p->p.block==Blocks.airFactory),"standalone supply");
            var turbine=plans.find(p->p.block==Blocks.steamGenerator);
            expect(LocalIndustry.factory(turbine.x,turbine.y,plans,core),"a later grid consumer fits");
            for(BuildPlan p:plans) world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
            for(BuildPlan p:plans) if(p.config!=null) world.build(p.x,p.y).configured(Seat.player.unit(),p.config);
            Building gen=plans.find(p->p.block==Blocks.steamGenerator).tile().build;
            Building plant=plans.find(p->p.block==Blocks.airFactory).tile().build;
            Building cent=plans.find(p->p.block==Blocks.coalCentrifuge).tile().build;
            int first=0,before=us.data().countType(UnitTypes.mono);
            float produced=0,water=0;
            // Incoming liquid = storage delta + recipe consumption over the minute.
            for(int i=1;i<=7200;i++){
                logic.update();
                if(first==0 && gen.getPowerProduction()>0) first=i;
                if(i==3600){
                    water=-gen.liquids.get(Liquids.water);
                    // Test under factory load, without testing ore logistics here.
                    plant.items.add(Items.silicon,plant.getMaximumAccepted(Items.silicon));
                    plant.items.add(Items.lead,plant.getMaximumAccepted(Items.lead));
                }
                if(i>3600){
                    produced+=gen.getPowerProduction();
                    water+=gen.efficiency*Print.drinks(gen.block,Liquids.water)/60f;
                }
            }
            water+=gen.liquids.get(Liquids.water);
            System.out.printf("shore=%b pipes=%d first=%d water=%.2f/s steam=%.2f/s grid=%.2f/s factory=%.2f%n",
                shore,pipes,first,water/60,produced/60,gen.power.graph.getPowerBalance()*60f,plant.power.status);
            expect(cent.liquids.get(Liquids.water)==0 && gen.liquids.get(Liquids.oil)==0,"mixed feed");
            expect(first>0 && first<=3600 && produced/60>320 && gen.power.graph==plant.power.graph &&
                gen.power.graph.getPowerBalance()>0 && water/60>=5.9f && plant.power.status>=0.99f,"sustained power");
            expect(us.data().countType(UnitTypes.mono)>before,"air factory actually produces a mono");
        }
    }

    static void load(String path){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
    }
}
