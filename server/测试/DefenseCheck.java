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
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;

/** Run on the assembled server jar and v160.9 with a private java.io.tmpdir. No network or player saves. */
public class DefenseCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("defense"));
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
                check();
                System.out.println("Defense checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok, String what){
        if(!ok) throw new AssertionError(what);
    }

    static Building put(Block block, int x, int y){
        world.tile(x, y).setBlock(block, us, 0);
        return world.build(x, y);
    }

    /** Seed a single planned seal without forcing a particular min-cut on this empty synthetic map. */
    static void breach(){
        try{
            var map = Seal.class.getDeclaredField("map");
            var w = Seal.class.getDeclaredField("w");
            var tiles = Seal.class.getDeclaredField("tiles");
            map.setAccessible(true);
            w.setAccessible(true);
            tiles.setAccessible(true);
            map.set(null, world.tiles);
            w.setInt(null, world.width());
            IntSet reserved = (IntSet)tiles.get(null);
            reserved.add(29 + 30 * world.width());
            reserved.add(11 + 10 * world.width());
            expect(GunRow.holds(29, 30), "seal still reserved for the wall");
            var history = us.data().plans;
            history.addLast(new Teams.BlockPlan(29, 30, (short)0, Blocks.copperWallLarge, null));
            history.addLast(new Teams.BlockPlan(11, 10, (short)0, Blocks.copperWallLarge, null));
            Seq<BuildPlan> missing = GunRow.gaps();
            expect(missing.size == 1 && missing.first().x == 29, "restore a reserved wall, protect the factory exit");
            Pilot.waiting.add(missing.first());
            expect(GunRow.gaps().isEmpty(), "no duplicate repair while queued");
            Pilot.waiting.clear();
            history.clear();
            Seal.reset();
        }catch(ReflectiveOperationException ex){
            throw new AssertionError(ex);
        }
    }

    static void check(){
        logic.reset();
        Rules rules = new Rules();
        rules.defaultTeam = us;
        rules.canGameOver = false;
        rules.waves = false;
        state.rules = rules;
        world.loadGenerator(48, 48, tiles -> {
            for(int x = 0; x < 48; x++) for(int y = 0; y < 48; y++)
                tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            tiles.get(12, 20).setBlock(Blocks.coreShard, us, 0);
        });
        logic.play();
        Seat.player = Player.create();
        Seat.player.name = "test";
        Seat.player.team(us);
        var core = us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us, core.x, core.y));
        core.items.clear();
        core.items.add(Items.copper, 2000);
        core.items.add(Items.metaglass, 500);
        core.items.add(Items.lead, 1000);
        expect(Solo.ammo((ItemTurret)Blocks.scatter, core) == Items.metaglass, "glass before lead");
        core.items.set(Items.metaglass, 0);
        expect(Solo.ammo((ItemTurret)Blocks.scatter, core) == Items.lead, "no glass left");
        put(Blocks.airFactory, 10, 10);
        expect(GunRow.holds(12, 10) && !GunRow.holds(10, 12), "one exit reserved");
        breach();
        Seq<BuildPlan> jobs = Seq.with(new BuildPlan(2, 3, 0, Blocks.salvo), new BuildPlan(4, 5, 0, Blocks.copperWall));
        GunRow.funded(jobs, 12);
        expect(jobs.size == 1 && jobs.first().block == Blocks.copperWall, "do not wait for graphite to repair a wall");
        core.items.set(Items.copper, 6);
        jobs.add(new BuildPlan(6, 5, 0, Blocks.copperWall));
        GunRow.funded(jobs, 12);
        expect(jobs.size == 1, "do not spend the same six copper twice");
        core.items.set(Items.copper, 2000);

        GunRow row = new GunRow(16, 20, 0, 2, 6);
        row.item = Items.silicon;
        Building tap = put(Blocks.unloader, 14, 20);
        tap.configured(Seat.player.unit(), row.item);
        var plans = Seq.with(new BuildPlan(14, 20, 0, Blocks.unloader, row.item));
        row.rememberSource(plans, true);
        put(Blocks.conveyor, 15, 20);
        put(Blocks.conveyor, 16, 20);
        put(Blocks.underflowGate, 17, 20);
        var gun = (ItemTurret.ItemTurretBuild)put(Blocks.salvo, 16, 21);
        expect(!row.reserveAmmo(core), "no permission for another player's tap");
        Deed.take(tap, "cmd");
        tap.configured(Seat.player.unit(), Items.graphite);
        expect(!row.reserveAmmo(core) && tap.config() == Items.graphite, "preserve a manual config change");
        tap.configured(Seat.player.unit(), Items.silicon);
        core.items.set(Items.silicon, 400);
        expect(!row.reserveAmmo(core), "healthy stock stays put");
        core.items.set(Items.silicon, 0);
        put(Blocks.duo, 18, 20);
        expect(!row.reserveAmmo(core), "shared output");
        world.tile(18, 20).setAir();
        world.build(15, 20).handleItem(tap, Items.silicon);
        expect(!row.reserveAmmo(core), "wait until the last silicon has passed");
        for(int i = 0; i < 90; i++) logic.update();
        expect(gun.hasAmmo(), "last silicon arrived");
        gun.ammo.clear();
        gun.totalAmmo = 0;
        expect(row.reserveAmmo(core) && tap.config() == Items.copper && row.item == Items.copper, "switch a dedicated exhausted line");
        for(int i = 0; i < 240; i++) logic.update();
        expect(gun.hasAmmo(), "copper actually arrived");
    }
}
