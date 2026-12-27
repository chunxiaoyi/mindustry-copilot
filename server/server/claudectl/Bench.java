package claudectl;

import arc.*;
import arc.files.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.Item;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.io.*;
import mindustry.core.GameState.*;
import mindustry.maps.Map;
import mindustry.net.*;
import mindustry.server.*;
import mindustry.world.blocks.defense.turrets.*;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.*;
import java.util.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/**
 * The arena: one match after the other on a dedicated server, nobody needed, a line in the book for each. Writes only into its
 * own folder: `bench` (private: the list, what is running, the diaries) and `web` (for everybody: numbers, no names, no addresses).
 */
public class Bench{
    /** One line of the list: map|save <name> [mode] <minutes> <algorithms> [win=waves] [swarm=count] */
    static class Entry{
        boolean save;
        String name, with, text;
        Gamemode mode = Gamemode.survival;
        int minutes = 40, win, swarm;
        final MatchAudit audit = new MatchAudit();

        static Entry parse(String line){
            String[] w = line.trim().split("\\s+");
            Entry e = new Entry();
            e.text = line.trim().replaceAll("\\s+", " ");
            int i = 0;
            e.save = w[i].equals("save");
            if(!e.save && !w[i].equals("map")) throw new IllegalArgumentException("starts with map or save: " + line);
            e.name = w[++i].replace('_', ' ');
            if(!e.save) e.mode = Gamemode.valueOf(w[++i]);
            e.minutes = Integer.parseInt(w[++i]);
            e.with = w[++i];
            for(i++; i < w.length; i++){
                if(w[i].startsWith("win=")) e.win = Integer.parseInt(w[i].substring(4));
                else if(w[i].startsWith("seed=")) e.audit.seed = Integer.parseInt(w[i].substring(5));
                else if(w[i].startsWith("sha=")) e.audit.expected = w[i].substring(4);
                else if(w[i].startsWith("task=")) e.audit.task = w[i].substring(5);
                else if(w[i].startsWith("mapid=")) e.audit.mapId = w[i].substring(6);
                else if(w[i].startsWith("source=")) e.audit.source = w[i].substring(7);
                else if(w[i].startsWith("test=")) e.audit.test = Boolean.parseBoolean(w[i].substring(5));
                else if(w[i].startsWith("swarm=")){
                    e.swarm = Swarm.parse(w[i].substring(6));
                    if(e.swarm == -1) throw new IllegalArgumentException("swarm must be it or a positive integer");
                }
            }
            return e;
        }
    }

    static final int stopAfter = 5, keepRows = 500, keepLogs = 40, logBytes = 40_000;
    static final long hour = 3600_000L;

    static boolean on;
    static @Nullable String halted;
    static @Nullable Entry now;
    private static final Properties book = new Properties();
    private static Fi dir, web;
    private static String version = "?";

    // the match that is running
    static int errors;
    private static int id, seed, waveSeen, built, lost, razed, killed, died, fpsLow, fpsSum, fpsN, memory;
    private static double tick0;
    private static float coreLow;
    private static long began, second, written, pauseUntil;
    private static boolean touched, visited, over;
    /** Names of people who came by: never written down. */
    private static final Set<String> guests = new HashSet<>();
    private static long spent;
    private static int frameCount;
    private static final int[] frames = new int[1001];
    private static final Seq<String> trouble = new Seq<>(), events = new Seq<>();
    private static final Seq<Object[]> waiting = new Seq<>();
    private static volatile long beat = Time.millis();

    // ---- set-up ----

    static void init(){
        dir = Vars().child("bench");
        web = dataDirectory.sibling("web");
        dir.child("logs").mkdirs();
        web.mkdirs();
        rights(web, "rwxr-xr-x");
        version = version();
        if(dir.child("state").exists()) try(Reader r = dir.child("state").reader()){
            book.load(r);
        }catch(Exception e){
            Log.err("[bench] state", e);
        }
        page();

        var said = Log.logger;
        Log.logger = (level, text) -> {
            said.log(level, text);
            if(level == Log.LogLevel.err && now != null){
                errors++;
                if(trouble.size < 12) trouble.add(clean(text.length() > 900 ? text.substring(0, 900) : text));
            }
        };
        var before = ServerControl.instance.gameOverListener;
        ServerControl.instance.gameOverListener = e -> {
            if(now == null) before.get(e);
            else{
                now.audit.winner = e.winner.id;
                end(e.winner == player.team() ? "win" : "loss", "");
            }
        };
        Events.on(WaveEvent.class, e -> { if(now != null) now.audit.wave(); });
        Events.on(UnitSpawnEvent.class, e -> {
            if(now != null && now.audit.requested() && e.unit.team == state.rules.waveTeam) now.audit.spawned++;
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(now != null && e.team == player.team() && !e.breaking){
                built++;
                if(e.unit != null) SeatAudit.built(e.unit.getPlayer());
            }
        });
        Events.on(BlockDestroyEvent.class, e -> {
            if(now == null || e.tile.build == null) return;
            if(e.tile.team() == player.team()) lost++;
            else if(e.tile.team() != Team.derelict) razed++;
        });
        Events.on(UnitDestroyEvent.class, e -> {
            if(now == null) return;
            if(e.unit.team == player.team()) died++;
            else killed++;
        });
        Events.on(BlockBuildBeginEvent.class, e -> hand(e.unit == null ? null : e.unit.getPlayer()));
        Events.on(ConfigEvent.class, e -> hand(e.player));
        Events.on(TapEvent.class, e -> hand(e.player));
        Events.on(BuildRotateEvent.class, e -> hand(e.unit == null ? null : e.unit.getPlayer()));
        Events.on(DepositEvent.class, e -> hand(e.player));
        Events.on(WithdrawEvent.class, e -> hand(e.player));
        Events.on(PickupEvent.class, e -> hand(e.carrier == null ? null : e.carrier.getPlayer()));
        Events.on(UnitControlEvent.class, e -> hand(e.player));
        Events.on(BuildingCommandEvent.class, e -> hand(e.player));
        Events.on(PlayerConnect.class, e -> visitor(e.player));
        Events.on(PlayerJoin.class, e -> visitor(e.player));
        Core.app.addListener(new ApplicationListener(){
            @Override
            public void dispose(){
                //the server is closed on purpose: that is nobody's fault
                if(now != null) end("stop", "server closed");
            }
        });
        Core.app.addListener(new ApplicationListener(){
            @Override
            public void update(){
                beat = Time.millis();
                for(int i = waiting.size - 1; i >= 0; i--) if(((Ctl.Batch)waiting.get(i)[0]).done.getCount() == 0) ((Runnable)waiting.remove(i)[1]).run();
                frame();
            }
        });
        watchdog();

        on = "true".equals(book.getProperty("on"));
        halted = book.getProperty("halted");
        fell();
        if(on) pauseUntil = Time.millis() + 3000;
    }

    private static Fi Vars(){
        return dataDirectory.child("claude-control");
    }

    /** A match that was running when the server went away without a goodbye. */
    private static void fell(){
        String was = book.getProperty("running");
        if(was == null || was.isEmpty()) return;
        String[] r = was.split("\t");
        String why = book.getProperty("stuck") != null ? "stood still for two minutes" : cause();
        book.remove("stuck");
        book.remove("running");
        long t = Time.millis();
        StringBuilder times = new StringBuilder(t + "");
        int n = 1;
        for(String s : book.getProperty("fell", "").split(",")) if(!s.isEmpty() && t - Long.parseLong(s) < hour){
            times.append(',').append(s);
            n++;
        }
        book.setProperty("fell", times.toString());
        String key = "crash:" + r[1];
        int same = Integer.parseInt(book.getProperty(key, "0")) + 1;
        book.setProperty(key, same + "");
        try{
            Entry e = Entry.parse(r[1]);
            row(Integer.parseInt(r[0]), e, Integer.parseInt(r[2]), "crash", Float.parseFloat(r[4]), Integer.parseInt(r[5]), why + (same >= 2 ? ", twice in a row: left out from now on" : ""));
        }catch(Exception x){
            Log.err("[bench] the match that broke off can't be read: " + was, x);
        }
        if(n >= stopAfter){
            on = false;
            halted = "the server fell over " + n + " times within an hour, last: " + why;
            book.setProperty("on", "false");
            book.setProperty("halted", halted);
        }
        store();
    }

    private static String cause(){
        try{
            Fi f = new Fi(OS.getAppDataDirectoryString(appName)).child("crashes");
            Fi last = !f.exists() ? null : f.seq().max(Fi::lastModified);
            if(last != null && Time.timeSinceMillis(last.lastModified()) < 120_000){
                for(String l : last.readString().split("\n")) if(l.matches("^[a-z]+(\\.\\w+)+.*(Exception|Error).*")) return clean(l.length() > 160 ? l.substring(0, 160) : l);
            }
            if(f.exists()) prune(f, 5);
        }catch(Throwable t){
            Log.err("[bench] cause", t);
        }
        return "killed or out of memory";
    }

    /** Ends the process when the game stands still: a loop without an end can't be left in any other way. */
    private static void watchdog(){
        Thread game = Thread.currentThread();
        Thread t = new Thread(() -> {
            while(true){
                Threads.sleep(5000);
                if(Time.timeSinceMillis(beat) < 120_000) continue;
                StringBuilder s = new StringBuilder("stood still for two minutes, here:\n");
                for(StackTraceElement e : game.getStackTrace()) s.append("  ").append(e).append('\n');
                System.out.println(s);
                try{
                    dir.child("logs").child("stuck.txt").writeString(s.toString());
                    book.setProperty("stuck", "yes");
                    store();
                }catch(Throwable ignored){
                }
                Runtime.getRuntime().halt(3);
            }
        }, "bench watchdog");
        t.setDaemon(true);
        t.start();
    }

    // ---- the list ----

    static final String first = """
        # One match a line, played from top to bottom and round again:
        #   map <name, _ for a space> <survival|attack> <minutes at most> <what plays> [win=<wave>] [swarm=it|1..8]
        #   save <name> <minutes at most> <what plays>        (a file in saves/, without .msav)
        # What plays: all · none · all-army-mine (all but these) · solo+fix (only these). haul stays off until it has passed the review.
        map Labyrinth survival 40 all win=30
        map Labyrinth survival 40 solo win=30
        map Glacier attack 45 all
        map Glacier attack 45 solo
        map Islands survival 40 all win=30
        map Islands survival 40 solo win=30
        map Fork survival 40 all win=30
        map Fork survival 40 solo win=30
        map Maze survival 40 all win=30
        map Maze survival 40 solo win=30
        """;

    private static Seq<Entry> list(){
        Fi f = dir.child("list.txt");
        if(!f.exists()) f.writeString(first);
        Seq<Entry> l = new Seq<>();
        for(String s : f.readString().split("\n")){
            s = s.trim();
            if(s.isEmpty() || s.startsWith("#")) continue;
            try{
                l.add(Entry.parse(s));
            }catch(Exception e){
                Log.err("[bench] this line of the list is left out: @ (@)", s, e.toString());
            }
        }
        return l;
    }

    private static void next(){
        Seq<Entry> l = list();
        int at = Integer.parseInt(book.getProperty("next", "0")), round = Integer.parseInt(book.getProperty("round", "1"));
        for(int tries = 0; tries < l.size; tries++, at++){
            if(at >= l.size){
                at = 0;
                round++;
            }
            Entry e = l.get(at);
            if(Integer.parseInt(book.getProperty("crash:" + e.text, "0")) >= 2) continue;
            book.setProperty("next", (at + 1) + "");
            book.setProperty("round", round + "");
            begin(e, e.audit.seed > 0 ? e.audit.seed : 1000 + round);
            return;
        }
        halt("nothing in the list can be played");
    }

    private static void halt(String why){
        on = false;
        halted = why;
        book.setProperty("on", "false");
        book.setProperty("halted", why);
        store();
        now();
        Log.err("[bench] stopped: @", why);
    }

    // ---- one match ----

    private static void begin(Entry e, int s){
        if(Booth.on) System.clearProperty("watch.task");
        seed = s;
        id = Integer.parseInt(book.getProperty("id", "0")) + 1;
        book.setProperty("id", id + "");
        book.setProperty("running", String.join("\t", id + "", e.text, seed + "", Time.millis() + "", "0", "0"));
        store();
        waveSeen = built = lost = razed = killed = died = errors = fpsSum = fpsN = memory = 0;
        fpsLow = 999;
        coreLow = 1f;
        touched = visited = over = false;
        for(Player p : mindustry.gen.Groups.player) visitor(p);
        began = second = written = Time.millis();
        Arrays.fill(frames, 0);
        spent = frameCount = 0;
        trouble.clear();
        events.clear();
        Auto.forget();
        Ctl.log.clear();
        flown = 0;
        at = null;
        fired.clear();
        try{
            boolean open = net.server();
            Seat.leave();
            WorldReloader r = new WorldReloader();
            r.begin();
            //the same seed lays out the same ore for everything that plays this map in this round
            Mathf.rand.setSeed(seed);
            if(e.save){
                Fi f = saveDirectory.child(e.name + "." + saveExtension);
                SaveIO.load(f);
                state.rules.sector = null;
                state.set(State.playing);
            }else{
                Map m = e.audit.requested() ? maps.all().find(x -> x.file.nameWithoutExtension().equals(e.name)) : null;
                if(m == null) m = maps.all().find(x -> x.plainName().replace('_', ' ').equalsIgnoreCase(e.name));
                //a map somebody made may have any name, its file is called what the list says
                if(m == null) m = maps.all().find(x -> x.file.nameWithoutExtension().replace('_', ' ').equalsIgnoreCase(e.name));
                if(m == null) throw new IllegalArgumentException("no map called " + e.name);
                e.audit.verify(m);
                ServerControl.instance.lastMode = e.mode;
                world.loadMap(m, m.applyRules(e.mode));
                state.rules = m.applyRules(e.mode);
                if(e.win > 0) state.rules.winWave = e.win;
                Events.fire(new RulesLoadEvent(state.rules));
                logic.play();
                if(e.audit.requested() && (state.rules.attackMode != (e.mode == Gamemode.attack)
                    || state.rules.winWave != e.win)) throw new IllegalStateException("effective rules mismatch");
            }
            r.end();
            if(!open) netServer.openServer();
            Seat.wanted = true;
            Seat.sit();
            SeatAudit.start();
            Swarm.begin(e.swarm);
            Mathf.rand.setSeed(seed);
            now = e;
            tick0 = state.tick;
            play(e.with);
            Swarm.sync();
            e.audit.start(dir);
            Log.info("[bench] match @: @, seed @", id, e.text, seed);
            note("start " + e.text + " seed " + seed + " version " + version);
            now();
        }catch(Throwable t){
            Log.err("[bench] " + e.text, t);
            now = e;
            trouble.add(clean(t.toString()));
            end("error", "did not start: " + clean(t.toString()));
            book.setProperty("crash:" + e.text, (Integer.parseInt(book.getProperty("crash:" + e.text, "0")) + 1) + "");
        }
    }

    /** all · none · all-a-b · a+b */
    private static void play(String with){
        Seq<String> less = new Seq<>(), only = null;
        if(with.startsWith("all")){
            less.addAll(with.substring(3).split("-"));
            //calling waves early is another game, it is played only where somebody asks for it
            less.add("skip");
        }
        else only = with.equals("none") ? new Seq<>() : Seq.with(with.split("\\+"));
        for(Algo a : Auto.algos){
            a.on = only == null ? !less.contains(a.name) && !Unfit.names.contains(a.name) : only.contains(a.name) && !Unfit.names.contains(a.name);
            // A local, explicitly selected trial only. Neither "all" nor
            // a Mono on the field authorises programming a processor.
            if(a instanceof HaulAuto && only!=null && only.contains("haul") && only.contains("solo") &&
                Boolean.getBoolean("claudectl.localPlanning") && Boolean.getBoolean("claudectl.unitPlanning")) a.on=true;
            a.errors = a.failures = 0;
        }
        Auto.on = only == null || only.any();
        Auto.board.managed=Auto.algos.contains(a->a.on && a.name.equals("solo")) &&
            Auto.algos.contains(a->a.on && (a instanceof Econ || a instanceof Aura));
        Role.handed = true;
    }

    static void tick(){
        if(now == null || over) return;
        now.audit.tick();
        int missing = SeatAudit.invalid(true);
        if(missing != 0){
            lostSeat(missing);
            return;
        }
        if(!Seat.wanted || !Seat.yielded && (!Seat.seated() || player.con==null || player.con.kicked)){
            lostSeat(1);
            return;
        }
        if(!net.client()) Booth.leak(Leaks.tick());
        spent += ServerSide.cost;
        frameCount++;
        frames[Math.min(1000, (int)(ServerSide.cost / 50_000))]++;
        // A real-second sampler can overshoot a short game-time limit by many ticks at full speed.
        if(now.audit.requested() && minutes() >= now.minutes)
            end("time", state.enemies == 0 ? "" : "still there: " + left());
    }

    static void lostSeat(int number){
        if(now==null || over) return;
        String why="invalid match: Copilot "+number+" disconnected at wave "+state.wave+", tick "+(long)state.tick;
        errors++;
        end("error",why);
        halt(why);
    }

    /** tiles the builder has flown, a match where it stays on the core is no match */
    private static float flown;
    private static @Nullable arc.math.geom.Vec2 at;
    /** turrets that shot since the last wave came */
    private static final IntSet fired = new IntSet();

    private static void watch(){
        if(player.dead()) at = null;
        else{
            var u = player.unit();
            //a new unit at the core has not flown there
            if(at != null && u.dst(at) < 80f) flown += u.dst(at) / 8f;
            at = at == null ? new arc.math.geom.Vec2(u.x, u.y) : at.set(u.x, u.y);
        }
        if(state.updateId % 15 == 0) for(Building b : player.team().data().buildings) if(b instanceof Turret.TurretBuild g && g.wasShooting) fired.add(b.pos());
    }

    /** What a comparison of versions needs besides the end: health of the core, what comes in a minute, what was lost, belts that carry two things, power that is short. */
    private static String measures(CoreBlock.CoreBuild core){
        if(core == null || Solo.now == null) return "";
        var s = new StringBuilder(" · core ").append(Math.round(core.healthf() * 100)).append("% · a minute:");
        for(Item i : content.items()){
            int n = Math.round(Solo.now.income(i));
            if(n > 0) s.append(' ').append(i.name).append(' ').append(n);
        }
        s.append(" · lost guns ").append(Shelled.gunsLost).append(" others ").append(Shelled.othersLost).append(" let in ").append(Leaks.all).append(" walls ").append(player.team().data().buildings.count(b -> b.block instanceof mindustry.world.blocks.defense.Wall));
        int mixed = 0, dark = 0;
        var seen = new ObjectSet<mindustry.world.blocks.power.PowerGraph>();
        for(Building b : player.team().data().buildings){
            if(b instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild c && c.items.total() > 1){
                int k = 0;
                for(Item i : content.items()) if(c.items.has(i)) k++;
                if(k > 1) mixed++;
            }
            if(b.power != null && seen.add(b.power.graph) && b.power.graph.getLastPowerNeeded() > 0 && b.power.graph.getSatisfaction() < 0.9f) dark++;
        }
        if(Shelled.by.size > 0){
            var who = new Seq<String>();
            for(var e : Shelled.by) who.add(e.key + " " + e.value);
            who.sort((a, b) -> Shelled.by.get(b.substring(0, b.lastIndexOf(' '))) - Shelled.by.get(a.substring(0, a.lastIndexOf(' '))));
            who.truncate(5);
            s.append(" (broken by ").append(who.toString(", ")).append(')');
            Shelled.by.clear();
        }
        //shells that a belt brings are fire that lasts, shells brought by hand are not
        s.append(" · guns on a belt ").append(Solo.now.byBelt()).append(", by hand ").append(Solo.now.byHand()).append(", rounds brought by hand ").append(Pilot.brought);
        Pilot.brought = 0;
        return s.append(" · mixed belts ").append(mixed).append(" · short of power ").append(dark).toString();
    }

    /** Turrets by kind: standing, with something to shoot, and how many did shoot since the last wave came. */
    private static String guns(){
        var kinds = new OrderedMap<String, int[]>();
        for(Building b : player.team().data().buildings) if(b instanceof Turret.TurretBuild g){
            int[] n = kinds.get(b.block.name, () -> new int[3]);
            n[0]++;
            if(g.hasAmmo()) n[1]++;
            if(fired.contains(b.pos())) n[2]++;
        }
        var s = new StringBuilder();
        for(var e : kinds) s.append(s.length() == 0 ? "" : ", ").append(e.key).append(' ').append(e.value[0]).append(" (").append(e.value[1]).append(" loaded, ").append(e.value[2]).append(" shot)");
        return s.length() == 0 ? "no turrets" : s.toString();
    }

    private static void frame(){
        long t = Time.millis();
        if(now == null){
            if(on && t > pauseUntil) next();
            else if(t - written > 60_000) now();
            return;
        }
        watch();
        if(t - second < 1000) return;
        second = t;
        int fps = Core.graphics.getFramesPerSecond();
        if(t - began > 20_000){
            fpsLow = Math.min(fpsLow, fps);
            fpsSum += fps;
            fpsN++;
        }
        var core = player.team().core();
        if(core != null) coreLow = Math.min(coreLow, core.healthf());
        if(state.wave != waveSeen){
            waveSeen = state.wave;
            var items = new StringBuilder();
            if(core != null) core.items.each((i, n) -> items.append(' ').append(i.name).append(' ').append(n));
            note("wave " + waveSeen + " · enemies " + state.enemies + " · units " + player.team().data().units.size + " · buildings " + player.team().data().buildings.size + " ·" + items + " · " + guns() + " · flown " + Math.round(flown) + measures(core));
            fired.clear();
        }
        if(t - written > 60_000){
            written = t;
            memory = Math.max(memory, rss());
            book.setProperty("running", String.join("\t", id + "", now.text, seed + "", began + "", minutes() + "", state.wave + ""));
            store();
            now();
        }
        if(errors > 300) end("error", "too many errors");
        else if(!now.audit.requested() && minutes() >= now.minutes) end("time", state.enemies == 0 ? "" : "still there: " + left());
        else if(t - began > now.minutes * 60_000L * 3) end("time", "the machine is too slow for it");
        else if(core == null && !over && t - began > 20_000) end("loss", "no core");
    }

    /** the enemies that are alive, by kind, and where the first of each stands */
    private static String left(){
        var kinds = new OrderedMap<String, String>();
        var n = new ObjectIntMap<String>();
        for(Unit u : Groups.unit) if(u.team != player.team()){
            if(n.increment(u.type.name, 0, 1) == 0) kinds.put(u.type.name, " at " + u.tileX() + "," + u.tileY() + " health " + (int)(u.health + u.shield));
        }
        var s = new StringBuilder();
        for(var e : kinds) s.append(s.length() == 0 ? "" : "; ").append(n.get(e.key)).append(' ').append(e.key).append(e.value);
        return s.toString();
    }

    static int seed(){
        return seed;
    }

    static int matchId(){
        return id;
    }

    static String build(){
        return version;
    }

    private static float minutes(){
        return (float)((state.tick - tick0) / 3600.0);
    }

    static void visitor(@Nullable Player p){
        if(p == null || People.ours(p) || p.name == null) return;
        visited = true;
        if(guests.size() > 200) guests.clear();
        guests.add(p.name);
        guests.add(Strings.stripColors(p.name).trim());
    }

    static void hand(@Nullable Player p){
        if(now == null || touched || p == null || People.ours(p)) return;
        touched = true;
        note("somebody else had a hand in it");
    }

    static void note(String s){
        if(events.size < 600) events.add(Strings.fixed(minutes(), 1) + " min  " + s);
    }

    private static void end(String how, String why){
        if(over) return;
        int missing = SeatAudit.invalid(false);
        if(missing != 0 && (how.equals("win") || how.equals("loss") || how.equals("time"))){
            lostSeat(missing);
            return;
        }
        if((how.equals("win") || how.equals("loss") || how.equals("time")) &&
            (!Seat.wanted || !Seat.yielded && (!Seat.seated() || player.con==null || player.con.kicked))){
            lostSeat(1);
            return;
        }
        over = true;
        memory = Math.max(memory, rss());
        Entry e = now;
        try{
            e.audit.sample("end");
            row(id, e, seed, how, minutes(), state.wave, why);
            if(!how.equals("stop")) book.remove("crash:" + e.text);
            diary(how, why);
        }catch(Throwable t){
            Log.err("[bench] the book", t);
        }
        for(Algo a : Auto.algos) if(a.on) Auto.quit(a);
        Auto.on = false;
        now = null;
        book.remove("running");
        store();
        pauseUntil = Time.millis() + 8000;
        Log.info("[bench] match @ over: @ after @ min @", id, how, Strings.fixed(minutes(), 1), why);
        now();
    }

    // ---- the book ----

    private static float part(float share){
        long n = 0, all = 0;
        for(int f : frames) all += f;
        for(int i = 0; i < frames.length; i++) if((n += frames[i]) >= all * share) return i / 20f;
        return 0f;
    }

    private static void row(int id, Entry e, int seed, String how, float minutes, int wave, String why){
        boolean lived = now != null;
        var o = new StringBuilder("{");
        put(o, "id", id);
        put(o, "at", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX").format(new Date()));
        put(o, "version", version);
        put(o, "map", e.name);
        put(o, "mode", e.save ? "save" : e.mode.name());
        put(o, "plays", e.with);
        put(o, "seed", seed);
        put(o, "result", how);
        put(o, "minutes", Math.round(minutes * 10) / 10f);
        put(o, "wave", wave);
        if(e.audit.requested()) put(o,"audit",new StringBuilder(e.audit.facts().toJson(arc.util.serialization.JsonWriter.OutputType.json)));
        if(lived){
            put(o,"visited",visited);
            put(o,"seatHistory",new StringBuilder(SeatAudit.end()));
            put(o,"benchBooth",Booth.on);
            if(Booth.on) put(o,"watchRun",Booth.runId());
            put(o,"winWave",state.rules.winWave);
            put(o,"infiniteResources",state.rules.infiniteResources);
            put(o,"localPlanning",Boolean.getBoolean("claudectl.localPlanning"));
            put(o,"moduleRounds",Auto.algos.select(a -> a.on).toString(" ", a -> a.name + "=" + a.rounds));
            put(o,"autoActive",Auto.on && Auto.halted == null);
            put(o,"enabled",Auto.algos.select(a -> a.on).toString("+", a -> a.name));
            put(o,"pilotConnected",Seat.seated() && player.con!=null && !player.con.kicked && Seat.wanted);
            put(o,"pilotFlown",Math.round(flown));
            put(o,"simulationClock",player!=null && player.itemDepositRate instanceof Seat.SimulationRate);
            put(o,"localActions",player!=null && player.con!=null && player.getInfo().rate instanceof Seat.LocalActions);
            put(o, "copilots", Swarm.initial);
            put(o, "swarmAuto", Swarm.automatic);
            put(o, "swarmPeak", Swarm.peak);
            put(o, "capacityLimited", Swarm.capacityLimited);
            put(o, "playerLimit", netServer.admins.getPlayerLimit());
            put(o, "swarmChanged", Swarm.changed);
            put(o, "helperBuilt", Swarm.built);
            put(o, "helperFlownMin", Swarm.minFlown());
            put(o, "helperDeaths", Swarm.deaths);
            put(o, "built", built);
            put(o, "lost", lost);
            put(o, "razed", razed);
            put(o, "killed", killed);
            put(o, "died", died);
            put(o, "coreLow", Math.round(coreLow * 100));
            put(o, "msMean", frameCount == 0 ? 0 : Math.round(spent / 10_000.0 / frameCount) / 100f);
            put(o, "ms99", part(0.99f));
            put(o, "msMax", part(1f));
            put(o, "fpsMean", fpsN == 0 ? 0 : fpsSum / fpsN);
            put(o, "fpsLow", fpsLow == 999 ? 0 : fpsLow);
            put(o, "memMB", memory);
            put(o, "errors", errors);
            put(o, "touched", touched);
        }
        if(!why.isEmpty()) put(o, "note", clean(why));
        o.setCharAt(o.length() - 1, '}');

        Seq<String> l = rows();
        l.add(o.toString());
        if(l.size > keepRows) l.removeRange(0, l.size - keepRows - 1);
        publish("results.jsonl", l.toString("\n") + "\n");
    }

    private static Seq<String> rows(){
        Fi f = web.child("results.jsonl");
        Seq<String> l = new Seq<>();
        if(f.exists()) for(String s : f.readString().split("\n")) if(!s.isBlank()) l.add(s);
        return l;
    }

    private static void put(StringBuilder o, String k, Object v){
        o.append('"').append(k).append("\":");
        if(v instanceof String s) o.append('"').append(s.replace("\\", "\\\\").replace("\"", "'").replaceAll("[\\x00-\\x1f]", " ")).append('"');
        else o.append(v);
        o.append(',');
    }

    /** What happened in this match. If somebody else was there it stays in the private folder; never an address, a name or a player's id. */
    private static void diary(String how, String why){
        var s = new StringBuilder();
        if(Swarm.count() > 1 || Swarm.changed) s.append("helpers ").append(Swarm.report()).append('\n');
        for(String l : events) s.append(l).append('\n');
        s.append("\n== end: ").append(how).append(' ').append(why).append("\n\n== the algorithms\n");
        for(Algo a : Auto.algos) if(a.on || a.failures > 0) s.append(a.name).append(": ").append(a.rounds).append(" rounds, ").append(a.failures).append(" errors, worst ").append(Strings.fixed(a.worst / 1e6f, 1)).append(" ms").append(a.line() == null ? "" : " · " + a.line()).append('\n');
        s.append("\n== the last of the match log\n");
        for(int i = Math.max(0, Ctl.log.size - 120); i < Ctl.log.size; i++) s.append(Ctl.log.get(i)).append('\n');
        s.append("\n== why they did it\n").append(Auto.diary(400));
        if(trouble.any()) s.append("\n== errors\n").append(trouble.toString("\n"));
        String all = clean(s.toString());
        if(all.length() > logBytes) all = all.substring(0, logBytes / 2) + "\n…\n" + all.substring(all.length() - logBytes / 2);
        dir.child("logs").child(id + ".txt").writeString(all);
        prune(dir.child("logs"), keepLogs);
        if(!touched && !visited) publish("log-" + id + ".txt", all);
        for(Fi f : web.list()) if(f.name().matches("log-\\d+\\.txt") && Integer.parseInt(f.name().replaceAll("\\D", "")) <= id - keepLogs) f.delete();
    }

    private static void prune(Fi d, int keep){
        Seq<Fi> l = d.seq().sort(f -> -f.lastModified());
        for(int i = keep; i < l.size; i++) l.get(i).delete();
    }

    static String clean(String s){
        for(String g : guests) if(g.length() > 1) s = s.replace(g, "<guest>");
        return s.replaceAll("\\x1b\\[[0-9;]*[A-Za-z]", "").replaceAll("\\d{1,3}(\\.\\d{1,3}){3}", "<ip>").replaceAll("([0-9a-fA-F]{0,4}:){4,}[0-9a-fA-F]{0,4}", "<ip>").replaceAll("[A-Za-z0-9+/]{16,}={1,2}", "<id>");
    }

    /** What is going on right now, once a minute. */
    private static void now(){
        written = Time.millis();
        var o = new StringBuilder("{");
        put(o, "at", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX").format(new Date()));
        put(o, "version", version);
        put(o, "on", on);
        put(o, "round", Integer.parseInt(book.getProperty("round", "1")));
        put(o, "memMB", rss());
        if(halted != null) put(o, "halted", clean(halted));
        if(now != null){
            put(o, "id", id);
            put(o, "match", now.text);
            put(o, "minutes", Math.round(minutes() * 10) / 10f);
            put(o, "wave", state.wave);
            put(o, "enemies", state.enemies);
            put(o, "units", player.team().data().units.size);
            put(o, "buildings", player.team().data().buildings.size);
            put(o, "flown", Math.round(flown));
            put(o, "copilots", Swarm.count());
            put(o, "swarmAuto", Swarm.automatic);
            put(o, "swarmChanged", Swarm.changed);
            put(o, "helperBuilt", Swarm.built);
            put(o, "core", player.team().core() == null ? 0 : Math.round(player.team().core().healthf() * 100));
            put(o, "fps", Core.graphics.getFramesPerSecond());
            put(o, "errors", errors);
        }
        o.setCharAt(o.length() - 1, '}');
        publish("now.json", o + "\n");
    }

    private static void publish(String name, String text){
        try{
            Fi tmp = web.child("." + name + ".new");
            tmp.writeString(text, false, "UTF-8");
            rights(tmp, "rw-r--r--");
            Files.move(tmp.file().toPath(), web.child(name).file().toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }catch(Throwable t){
            Log.err("[bench] can't write " + name, t);
        }
    }

    private static void rights(Fi f, String r){
        try{
            Files.setPosixFilePermissions(f.file().toPath(), PosixFilePermissions.fromString(r));
        }catch(Throwable ignored){
        }
    }

    private static void page(){
        try(InputStream in = Bench.class.getResourceAsStream("/bench.html")){
            if(in != null) publish("index.html", new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }catch(IOException e){
            Log.err("[bench] page", e);
        }
    }

    private static void store(){
        try{
            Fi tmp = dir.child("state.new");
            try(Writer w = tmp.writer(false)){
                book.store(w, null);
            }
            Files.move(tmp.file().toPath(), dir.child("state").file().toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }catch(Throwable t){
            Log.err("[bench] state", t);
        }
    }

    private static int rss(){
        try(BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))){
            for(String l; (l = r.readLine()) != null; ) if(l.startsWith("VmRSS:")) return Integer.parseInt(l.replaceAll("\\D", "")) / 1024;
        }catch(Exception ignored){
        }
        return (int)(Core.app.getJavaHeap() / 1024 / 1024);
    }

    private static String version(){
        try(InputStream in = Bench.class.getResourceAsStream("/build.txt")){
            if(in != null) return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        }catch(IOException ignored){
        }
        return "dev";
    }

    // ---- from the console ----

    static void whenDone(Ctl.Batch b, Runnable r){
        waiting.add(new Object[]{b, r});
    }

    static String command(String w){
        //go 7: the seventh of the list, now
        if(w.startsWith("go ")){
            int n = Strings.parseInt(w.substring(3).trim(), 0);
            if(n < 1 || n > list().size) return "the list has " + list().size + " matches";
            if(now != null) end("stop", "on to number " + n);
            book.setProperty("next", (n - 1) + "");
            book.remove("crash:" + list().get(n - 1).text);
            store();
            pauseUntil = Time.millis() + 1500;
            return "number " + n + " in a moment";
        }
        switch(w){
            case "on" -> {
                if(now == null && state.isGame()) SaveIO.save(saveDirectory.child("before-bench." + saveExtension));
                on = true;
                halted = null;
                book.setProperty("on", "true");
                book.remove("halted");
                book.remove("fell");
                for(String k : book.stringPropertyNames()) if(k.startsWith("crash:")) book.remove(k);
                store();
                pauseUntil = 0;
                return "the arena is open: " + list().size + " matches in the list, round and round";
            }
            case "off" -> {
                on = false;
                book.setProperty("on", "false");
                store();
                if(now != null) end("stop", "arena closed");
                now();
                return "the arena is closed, the map stays as it is, algorithms off";
            }
            case "skip" -> {
                if(now == null) return "no match is running";
                end("stop", "skipped");
                return "next one in a few seconds";
            }
            default -> {
                return (on ? "arena open" : "arena closed" + (halted == null ? "" : ", stopped by itself: " + halted)) + " · version " + version
                    + (now == null ? "" : "\nmatch " + id + ": " + now.text + " · " + Strings.fixed(minutes(), 1) + " min, wave " + state.wave + ", errors " + errors)
                    + "\nlist: " + dir.child("list.txt").path() + " (" + list().size + " matches, next is " + (Integer.parseInt(book.getProperty("next", "0")) + 1) + ")";
            }
        }
    }

    static String health(){
        return "health ok version " + version + " on " + on + " match " + (now == null ? 0 : id) + " errors " + errors + " flown " + Math.round(flown);
    }

    static String table(int n){
        Seq<String> l = rows();
        var s = new StringBuilder("id  map mode plays seed | result min wave | built lost razed killed died core% | ms mean/99/max fps mean/low MB err | note\n");
        for(int i = Math.max(0, l.size - n); i < l.size; i++){
            var v = new arc.util.serialization.JsonReader().parse(l.get(i));
            s.append(v.getInt("id")).append("  ").append(v.getString("map").replace(' ', '_')).append(' ').append(v.getString("mode")).append(' ').append(v.getString("plays")).append(' ').append(v.getInt("seed"))
                .append(" | ").append(v.getString("result")).append(' ').append(v.getFloat("minutes")).append(' ').append(v.getInt("wave"));
            if(v.has("built")) s.append(" | ").append(v.getInt("built")).append(' ').append(v.getInt("lost")).append(' ').append(v.getInt("razed")).append(' ').append(v.getInt("killed")).append(' ').append(v.getInt("died")).append(' ').append(v.getInt("coreLow"))
                .append(" | ").append(v.getFloat("msMean", 0f)).append('/').append(v.getFloat("ms99")).append('/').append(v.getFloat("msMax")).append(' ').append(v.getInt("fpsMean")).append('/').append(v.getInt("fpsLow")).append(' ').append(v.getInt("memMB")).append(' ').append(v.getInt("errors")).append(v.getBoolean("touched", false) ? " touched" : "");
            s.append(" | ").append(v.getString("note", "")).append('\n');
        }
        return s + "version " + version;
    }
}
