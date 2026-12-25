package claudectl;

import arc.*;
import arc.backend.headless.HeadlessApplication;
import arc.files.Fi;
import arc.math.Mathf;
import arc.mock.MockGraphics;
import arc.struct.ObjectMap;
import arc.util.*;
import mindustry.Vars;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.net.Net;
import mindustry.ui.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import static mindustry.Vars.*;

/** Each process plays one built-in map without opening a port, a watchdog or a results page. */
public final class WaveProbe implements ApplicationListener {
    private final String name, mode, timing;
    private final int seed;
    private final Fi library;
    private int quiet, wave, built, errors, skips, kills;
    private long start;
    private double saved;
    private String outcome;

    WaveProbe(String[] args) {
        name = args[0];
        seed = Integer.parseInt(args[1]);
        mode = args[2];
        timing = args[3];
        library = new Fi(args[4]);
    }

    public static void main(String[] args) {
        Log.level = Log.LogLevel.err;
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new WaveProbe(args), 0f, t -> {
            t.printStackTrace();
            System.err.flush();
            Runtime.getRuntime().halt(1);
        });
    }

    @Override public void init() {
        var logger = Log.logger;
        Log.logger = (level, text) -> {
            if (level == Log.LogLevel.err && ++errors <= 3) logger.log(level, text);
        };
        Core.settings.setDataDirectory(new Fi(System.getProperty("user.home")).child("data"));
        loadLocales = false;
        headless = true;
        Vars.loadSettings();
        Vars.init();
        UI.loadColors();
        Fonts.loadContentIconsHeadless();
        content.createBaseContent();
        mods.loadScripts();
        content.createModContent();
        content.init();
        mods.loadModPatches();
        bases.load();
        logic = new Logic();
        netServer = new NetServer();
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        Seat.sit0();
        Ctl.init();
        Auto.add(new Solo());
        var sheets = new ObjectMap<String, mindustry.game.Schematic>();
        try {
            for (Fi f : library.list(".msch")) {
                var s = mindustry.game.Schematics.read(f);
                sheets.put(s.name(), s);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Shelf.load(library.child("blueprints.json"), sheets::get);
        if (!Shelf.trouble.isEmpty() || Shelf.prints.isEmpty()) throw new IllegalStateException(Shelf.trouble);
        Time.setDeltaProvider(() -> 1f);
        var map = maps.all().find(m -> m.plainName().equalsIgnoreCase(name));
        if (map == null) throw new IllegalArgumentException("missing map " + name);
        logic.reset();
        Mathf.rand.setSeed(seed);
        world.loadMap(map, map.applyRules(Gamemode.survival));
        state.rules = map.applyRules(Gamemode.survival);
        state.rules.winWave = 30;
        Events.fire(new RulesLoadEvent(state.rules));
        logic.play();
        Seat.sit();
        Mathf.rand.setSeed(seed);
        for (Algo a : Auto.algos) a.on = (mode.equals("all") || a.name.equals(mode)) && !Unfit.names.contains(a.name);
        Role.handed = Auto.on = true;
        Events.on(BlockBuildEndEvent.class, e -> {
            if (e.team == Seat.player.team() && !e.breaking) built++;
        });
        Events.on(UnitDestroyEvent.class, e -> {
            if (e.unit.team == state.rules.waveTeam) kills++;
        });
        Events.on(GameOverEvent.class, e -> outcome = e.winner == Seat.player.team() ? "win" : "loss");
        start = System.nanoTime();
        System.out.println("START " + name + " seed=" + seed + " mode=" + mode + " timing=" + timing);
    }

    @Override public void update() {
        asyncCore.begin();
        logic.update();
        asyncCore.end();
        var team = Seat.player.team();
        var core = team.core();
        if (state.wave != wave) {
            wave = state.wave;
            quiet = 0;
            if (core != null) System.out.printf("WAVE %d tick=%d built=%d copper=%d guns=%d loaded=%d%n",
                    wave, (long)state.tick, built, core.items.get(mindustry.content.Items.copper),
                    team.data().buildings.count(b -> b instanceof ItemTurretBuild),
                    team.data().buildings.count(b -> b instanceof ItemTurretBuild t && t.totalAmmo > 0));
        }
        if (core == null) outcome = "loss";
        if (outcome == null && state.tick >= 40*3600) outcome = "time";
        if (errors != 0 || outcome != null) {
            System.out.printf(java.util.Locale.ROOT,
                    "RESULT %s %d %s %s %s wave=%d tick=%d built=%d kills=%d enemies=%d skips=%d saved=%.1fs wall=%.2fs errors=%d%n",
                    name, seed, mode, timing, outcome, wave, (long)state.tick, built, kills, state.enemies, skips, saved/60,
                    (System.nanoTime()-start)/1e9, errors);
            System.out.flush();
            Runtime.getRuntime().halt(errors == 0 && built > 0 ? 0 : 1);
        }
        // Leave the opening untouched. Never increment the wave counter or delete enemies.
        if (timing.equals("normal") || wave <= 1 || wave > state.rules.winWave) return;
        boolean clear = timing.equals("clear");
        if (clear && (state.enemies != 0 || spawner.isSpawning())) quiet = 0;
        else if (++quiet == (clear ? 600 : 1800) && state.wavetime > 1f) {
            System.out.printf("ADVANCE tick=%d wave=%d enemies=%d remaining=%.0f%n",
                    (long)state.tick, wave, state.enemies, state.wavetime);
            saved += state.wavetime - 1f;
            state.wavetime = 1f;
            skips++;
        }
    }
}
