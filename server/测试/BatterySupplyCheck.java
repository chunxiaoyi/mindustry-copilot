package claudectl;
import mindustry.world.blocks.production.Drill;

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
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;

/** Headless v160.9. Use local read-only copies of cooperation 06 saves 03 and 04. */
public class BatterySupplyCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("battery"));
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
                System.out.println("Battery supply checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok,String why){
        if(!ok) throw new AssertionError(why);
    }

    static class Record extends Solo{
        String command;
        boolean order(String key,String text){ command=text; return true; }
    }

    static void check(String[] args){
        noSource();
        for(String f:args){
            load(f);
            var core=us.core();
            expect(GunRow.established(core),"stock shortage must not reset the development stage");
            var repairs=Seq.with(new BuildPlan(10,10,0,Blocks.duo),new BuildPlan(11,10,0,Blocks.conveyor));
            GunRow.funded(repairs,4);
            expect(repairs.size==1 && repairs.first().block==Blocks.conveyor,"restore feed, skip obsolete gun");
            var solo=new Record();
            solo.force=(ItemTurret)Blocks.duo;
            solo.gun(core);
            expect(solo.command==null || !solo.command.contains("duo"),"forced cheap gun cannot bypass policy");
            load(f);
            core=us.core();
            var flow=new Grid().flow();
            float budget=GunRow.rate(flow,world.build(224,186),Items.metaglass,null);
            System.out.println("wave "+state.wave+" glass supply budget "+budget);
            if(state.wave>15){
                expect(budget==0,"a residual belt without a working source is not production");
                continue;
            }
            expect(budget>0,"trace the bridge-router chain to the stocked unloader");
            var targets=Solo.turrets().select(b->Flow.gets(flow.at(b.tile.x,b.tile.y))==0);
            var feed=new Record();
            expect(feed.feedGroup(core,flow,targets) && feed.command.contains("item=metaglass"),"choose glass for the mixed sector");
            System.out.println(feed.command);
            Cmd.Args request=new Cmd.Args(feed.command.substring(5),false);
            var guns=Serve.targets(request,"ammo",b->b instanceof Turret);
            guns.removeAll(p->!(p.block instanceof ItemTurret) || Flow.gets(flow.at(p.x,p.y))!=0);
            var lines=Shells.turrets(new Grid(),guns,Items.metaglass,Cmd.pos(request.opts.get("from")),false);
            Seq<BuildPlan> order=new Seq<>();
            for(var line:lines) order.addAll(line.plans);
            var pointed=(ItemTurret.ItemTurretBuild)world.build(229,176);
            test(order,Seq.with(pointed));
            load(f);
            GunRow row=new GunRow(240,205,2,3,12);
            GunRow.all.add(row);
            expect(row.many()==2,"existing emergency row");
            var plans=row.feed(us.core());
            expect(row.item==Items.metaglass,"restore the row from a compatible branch");
            test(plans,Solo.turrets().select(b->b.block==Blocks.cyclone && b.tile.y==203));
        }
    }

    static void noSource(){
        logic.reset();
        state.rules=new Rules();
        state.rules.defaultTeam=us;
        state.rules.waves=state.rules.canGameOver=false;
        state.rules.bannedBlocks.add(Blocks.unloader);
        world.loadGenerator(60,60,tiles->{
            for(int x=0;x<60;x++) for(int y=0;y<60;y++) tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(8,8).setBlock(Blocks.coreShard,us,0);
        });
        logic.play();
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        GunRow.reset();
        Pilot.reset();
        GunRow.ahead();
        expect(!GunRow.established(core),"opening guns still available");
        state.wave=14;
        for(int x:new int[]{10,15}) world.tile(x,18).setBlock(Blocks.salvo,us,0);
        for(var item:content.items()) core.items.set(item,2000);
        GunRow row=new GunRow(33,30,0,3,6);
        GunRow.all.add(row);
        expect(GunRow.established(core),"established line");
        expect(row.grow((ItemTurret)Blocks.cyclone,2).isEmpty() && !GunRow.all.contains(row,true),
            "decline a battery with no possible route and release the site");
        row.item=Items.metaglass;
        GunRow.all.add(row);
        expect(row.grow((ItemTurret)Blocks.cyclone,2).isEmpty(),"do not extend a severed lane");
    }

    static void load(String f){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(f));
        state.set(GameState.State.playing);
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        GunRow.reset();
        Pilot.reset();
        Leaks.reset();
        Neck.all(core);
        GunRow.ahead();
        for(int j=0;j<3;j++) logic.update();
    }

    static void test(Seq<BuildPlan> plans,Seq<ItemTurret.ItemTurretBuild> guns){
        expect(guns.any() && plans.any() && GunRow.mine(()->Plant.fits(plans)) && Flow.jam(plans,new Seq<>())==null,"clean legal branch");
        for(var t:guns){t.ammo.clear(); t.totalAmmo=0;}
        for(var p:plans) world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
        for(var p:plans) if(p.config!=null) world.build(p.x,p.y).configured(Seat.player.unit(),p.config);
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        for(int j=0;j<2400;j++) logic.update();
        for(var t:guns){
            System.out.println(t+" loaded "+t.totalAmmo);
            expect(t.hasAmmo() && t.peekAmmo()==((ItemTurret)t.block).ammoTypes.get(Items.metaglass),"live glass feed");
        }
    }
}
