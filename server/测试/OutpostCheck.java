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

/** Run on v160.9 with private temporary settings and local read-only copies of the two feedback saves. */
public class OutpostCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("outpost"));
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
                System.out.println("Outpost checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void check(String[] args){
        if(args.length==0) throw new IllegalArgumentException("pass local copies of cooperation 05 saves 07 and/or 09");
        for(String file:args){
            logic.reset();
            mindustry.io.SaveIO.load(new Fi(file));
            state.set(GameState.State.playing);
            Seat.player=Player.create();
            Seat.player.team(us);
            var core=us.core();
            Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
            GunRow.reset();
            Pilot.reset();
            Leaks.reset();
            Neck.all(core);
            // The engine restores turret ammunition on the first updates.
            for(int j=0;j<3;j++) logic.update();
            var raid=FrontSupport.damagedPost(core,Solo.turrets());
            System.out.println("wave="+state.wave+" priority="+raid);
            expect(raid!=null && raid.mine().within(world.tile(284,280),6*tilesize),"choose the damaged eastern cluster");
            expect(raid.target().x>raid.mine().x && raid.target().floor().isLiquid,"target the water on the hit side");
            var support=new FrontSupport();
            var solo=new Solo();
            Leaks.now=1;
            expect(!new FrontSupport().watch(solo,core),"do not abandon an active breach");
            Leaks.reset();
            expect(support.watch(solo,core),"watch ordered a supplied pair");
            Seq<BuildPlan> batch=new Seq<>();
            for(var p:Seat.player.unit().plans) batch.add(p);
            for(var delayed:Pilot.last) batch.addAll(delayed.join);
            Seat.player.unit().plans.clear();
            expect(batch.count(p->p.block==Blocks.salvo)==2,"exactly two salvos");
            expect(batch.contains(p->p.block instanceof Drill),"dedicated local drill");
            expect(batch.contains(p->p.block instanceof mindustry.world.blocks.defense.Wall),"covered frontage");
            state.rules.waves=state.rules.canGameOver=false;
            for(Unit u:Groups.unit) if(u.team!=us) u.remove();
            Seq<ItemTurret.ItemTurretBuild> pair=new Seq<>();
            for(var p:batch){
                expect(!p.breaking,"do not dismantle");
                for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++) for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                    expect(world.build(x,y)==null,"leave existing buildings in place");
                world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
                if(p.block==Blocks.salvo) pair.add((ItemTurret.ItemTurretBuild)world.build(p.x,p.y));
            }
            for(var p:batch) if(p.config!=null) world.build(p.x,p.y).configured(Seat.player.unit(),p.config);
            for(int j=0;j<1800;j++) logic.update();
            for(var g:pair){
                System.out.println(g+" ammo="+g.totalAmmo);
                expect(g.within(raid.target(),g.range()) && g.within(raid.mine(),g.range()),"protect both mine and approach");
                expect(g.hasAmmo(),"local production must reach each gun");
            }
            var next=FrontSupport.damagedPost(core,Solo.turrets());
            expect(next==null || !next.mine().within(raid.mine(),12*tilesize),"no duplicate post");
        }
    }

    static void expect(boolean ok,String why){
        if(!ok) throw new AssertionError(why);
    }
}
