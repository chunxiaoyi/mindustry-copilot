package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.mock.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.input.*;
import mindustry.mod.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.*;

import static mindustry.Vars.*;

/** The real game without a window, stepped as fast as it goes, with one player at the keyboard: this mod. */
public class Rig{
    static Seq<String> jobs = new Seq<>();
    static Cons<ObjectMap<String, String>> exam;
    interface Cons<T>{ void get(T t) throws Throwable; }

    static void main(String[] a, Cons<ObjectMap<String, String>> run) throws Exception{
        exam = run;
        int shard = 0, shards = 1;
        Seq<String> all = new Seq<>();
        for(int i = 0; i < a.length; i++){
            if(a[i].equals("-shard")){
                String[] kv = a[++i].split("/");
                shard = Integer.parseInt(kv[0]);
                shards = Integer.parseInt(kv[1]);
            }else if(a[i].startsWith("@")){
                for(String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(a[i].substring(1)))) if(!l.isBlank() && !l.startsWith("#")) all.addAll(spread(l));
            }else all.addAll(spread(a[i]));
        }
        for(int i = 0; i < all.size; i++) if(i % shards == shard) jobs.add(all.get(i));
        Log.level = Log.LogLevel.err; Log.logger = (l, t) -> System.out.println(t);
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){ loop(); }
        }, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    /** a=1|2 runs the line once for each */
    static Seq<String> spread(String l){
        int bar = l.indexOf('|');
        if(bar < 0) return Seq.with(l);
        int s = l.lastIndexOf('=', bar) + 1, e = l.indexOf(' ', bar);
        if(e < 0) e = l.length();
        Seq<String> r = new Seq<>();
        for(String v : l.substring(s, e).split("\\|")) r.addAll(spread(l.substring(0, s) + v + l.substring(e)));
        return r;
    }

    static sun.misc.Unsafe unsafe;

    static Fi data;

    static void boot(){
        data = new Fi("/tmp/steward-data-" + ProcessHandle.current().pid());
        Core.settings.setDataDirectory(data);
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
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        try{
            var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = (sun.misc.Unsafe)f.get(null);
            control = (Control)unsafe.allocateInstance(Control.class);
            DesktopInput in = (DesktopInput)unsafe.allocateInstance(DesktopInput.class);
            control.input = in;
            control.sound = (mindustry.audio.SoundControl)unsafe.allocateInstance(mindustry.audio.SoundControl.class);
            for(String n : new String[]{"lastPlans"}){
                var lf = InputHandler.class.getDeclaredField(n);
                lf.setAccessible(true);
                lf.set(in, lf.getType() == arc.struct.Queue.class ? new arc.struct.Queue<>() : new Seq<>());
            }
        }catch(Throwable t){ throw new RuntimeException(t); }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> data.deleteDirectory()));
        events();
    }

    static void loop(){
        if(jobs.isEmpty()){
            System.out.flush();
            System.exit(0);
        }
        String l = jobs.remove(0);
        try{
            ObjectMap<String, String> o = new OrderedMap<>();
            for(String p : l.trim().split("\\s+")){
                int e = p.indexOf('=');
                o.put(p.substring(0, e), p.substring(e + 1));
            }
            exam.get(o);
        }catch(Throwable t){
            System.out.println("FAILED " + l + " " + t);
            t.printStackTrace();
        }
        System.out.flush();
    }

    /** the same as in Ctl.init, without the parts for a window */
    static void events(){
        Deed.init();
        Events.on(BlockDestroyEvent.class, e -> { if(e.tile.build != null && player != null && e.tile.build.team == player.team()) Watch.lost(e.tile.build); });
        Events.on(BlockBuildEndEvent.class, e -> { if(player != null && e.team == player.team()){ if(e.breaking) Ctl.digest.removed++; else{ Ctl.digest.built.increment(e.tile.block().name); } } });
    }

    static final Seq<String> said = new Seq<>();

    static int i(ObjectMap<String, String> o, String k, int d){ return o.containsKey(k) ? Integer.parseInt(o.get(k)) : d; }
    static float f(ObjectMap<String, String> o, String k, float d){ return o.containsKey(k) ? Float.parseFloat(o.get(k)) : d; }

    /** Loads a map (a file, or flat ground with some ore when there is none) without waves, with nothing of ours but the core. */
    static void open(ObjectMap<String, String> o) throws Exception{
        logic.reset();
        Mathf.rand.setSeed(i(o, "seed", 1) * 104729L + 7);
        Team me = Team.sharded;
        String map = o.get("map", "");
        mindustry.maps.Map m = mindustry.io.MapIO.createMap(Core.files.absolute(map), true);
        Rules r = m.applyRules(o.get("mode", "survival").equals("attack") ? Gamemode.attack : Gamemode.survival);
        if(!o.get("waves", "0").equals("1")){
            r.waves = false;
            r.waveTimer = false;
        }
        r.canGameOver = false;
        r.fog = r.staticFog = false;
        r.winWave = 0;
        r.attackMode = false;
        world.loadMap(m, r);
        state.rules = r;
        me = r.defaultTeam;
        logic.play();
        state.rules.canGameOver = false;
        if(me.core() == null) throw new RuntimeException("no core on " + map);
        if(o.get("clear", "1").equals("1")) for(Building b : me.data().buildings.copy()) if(!(b instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild)) b.tile.remove();
        if(o.containsKey("core")){
            Tile t = me.core().tile;
            Block k = content.block(o.get("core"));
            t.setBlock(k, me, 0);
        }
        me.core().items.clear();
        player = Player.create();
        player.name = "Claude";
        player.color.set(Color());
        player.team(me);
        player.add();
        mindustry.world.blocks.storage.CoreBlock.playerSpawn(me.core().tile, player);
        Ctl.digest.reset();
        Pilot.reset();
        Watch.reset();
        Auto.algos.clear();
        Deed.reset(); Goal.open.clear(); Auto.reset(); Gate.reset(); Role.reset(); Pilot.waiting.clear();
        Herd.reset();
        Book.reset();
        said.clear();
        Auto.on = true;
    }

    private static arc.graphics.Color Color(){ return arc.graphics.Color.sky; }

    static double saved;

    static void step(){
        saved = state.tick;
        Pilot.tick();
        asyncCore.begin();
        logic.update();
        asyncCore.end();
        state.tick = saved + 1;
        Ctl.digest.sample();
        Watch.tick();
        Herd.tick();
        Auto.tick();
    }

    static void run(float seconds){
        for(int i = 0; i < seconds * 60; i++) step();
    }
}
