package claudectl.trial;

import arc.*;
import arc.files.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.mock.*;
import arc.struct.*;
import arc.util.*;
import arc.util.io.*;
import claudectl.trial.Scenario.*;
import mindustry.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.mod.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import java.io.*;
import java.util.*;

import static mindustry.Vars.*;

/**
 * The child process: the real game code without a window, one world at a time. Reads a Scenario from stdin, plays every option from the same start, writes a Result to stdout.
 * It ends when stdin ends, so it can't outlive the game that started it.
 */
public class Sandbox{
    static final TaskQueue tasks = new TaskQueue();
    static final Seq<ApplicationListener> listeners = new Seq<>();

    public static void main(String[] a) throws Exception{
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out));
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        System.setOut(System.err);
        ProcessHandle.current().parent().ifPresent(p -> p.onExit().thenRun(() -> Runtime.getRuntime().halt(0)));
        long t = System.nanoTime();
        boot();
        write(out, "ready " + (System.nanoTime() - t) / 1000000);
        while(true){
            Scenario s;
            try{ s = (Scenario)read(in); }catch(EOFException end){ break; }
            Result r;
            try{ r = new Sandbox(s).all(); }catch(Throwable e){ r = new Result(); r.error = trace(e); }
            write(out, r);
        }
        Runtime.getRuntime().halt(0);
    }

    static String trace(Throwable e){
        StringWriter w = new StringWriter();
        e.printStackTrace(new PrintWriter(w));
        return w.toString();
    }

    static void write(DataOutputStream out, Object o) throws IOException{
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try(ObjectOutputStream z = new ObjectOutputStream(b)){ z.writeObject(o); }
        out.writeInt(b.size());
        b.writeTo(out);
        out.flush();
    }

    static Object read(DataInputStream in) throws IOException, ClassNotFoundException{
        byte[] b = new byte[in.readInt()];
        in.readFully(b);
        return new ObjectInputStream(new ByteArrayInputStream(b)).readObject();
    }

    /** Starts the game's content and logic. Our own tiny Application, because the desktop jar has no headless one. */
    static void boot(){
        Thread main = Thread.currentThread();
        Log.level = Log.LogLevel.err;
        Core.settings = new Settings();
        Core.app = new Application(){
            @Override public Seq<ApplicationListener> getListeners(){ return listeners; }
            @Override public ApplicationType getType(){ return ApplicationType.headless; }
            @Override public String getClipboardText(){ return ""; }
            @Override public void setClipboardText(String s){ }
            @Override public void post(Runnable r){ tasks.post(r); }
            @Override public void exit(){ }
            @Override public Thread getMainThread(){ return main; }
        };
        Core.files = new MockFiles();
        Core.audio = new MockAudio();
        Core.input = new MockInput();
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        Fi dir = new Fi(System.getProperty("java.io.tmpdir")).child("claude-trial-" + ProcessHandle.current().pid());
        Runtime.getRuntime().addShutdownHook(new Thread(dir::deleteDirectory));
        Core.settings.setDataDirectory(dir);
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init();
        UI.loadColors(); Fonts.loadContentIconsHeadless();
        content.createBaseContent(); content.createModContent(); content.init(); mods.loadModPatches();
        bases.load();
        logic = new Logic(); netServer = new NetServer();
        Time.setDeltaProvider(() -> 1f);
    }

    /** A steady item supply for one building, taken from a pool that several may share. */
    static class Feed{ int x, y; Item item; String pool; }
    static class Drain{ Item item; double rate, due; int until; int owed; }
    /** A generator that gives exactly what it is told. */
    static class Source{ Building build; float gives; }
    static class Wire{ int x, y; String key; }

    final Scenario s;
    final Team us, them;
    final long stop;
    int tick;
    Building core;
    Unit hands;
    final Seq<Feed> feeds = new Seq<>();
    final Seq<Drain> drains = new Seq<>();
    final Map<String, Double> pools = new HashMap<>();
    final Map<String, Source> sources = new HashMap<>();
    /** what a processor holds off, and which one */
    final ObjectMap<Building, Building> held = new ObjectMap<>();
    final Seq<Wire> wires = new Seq<>();
    final List<Act> pouring = new ArrayList<>();
    final List<int[]> pourState = new ArrayList<>();
    final Map<Long, int[]> rounds = new HashMap<>();
    final Seq<BuildPlan> asked = new Seq<>();
    /** the step of a row we are at, and since when */
    int step, since;
    Act supply;

    Sandbox(Scenario s){
        this.s = s;
        us = team(s.team); them = team(s.foes);
        stop = System.nanoTime() + s.budgetMs * 1000000L;
    }

    static Team team(String name){
        for(Team t : Team.all) if(t.name.equals(name)) return t;
        return Team.derelict;
    }

    Result all(){
        long t = System.nanoTime();
        Result r = new Result();
        for(Option o : s.options){
            long b = System.nanoTime();
            Run run;
            if(b > stop){ run = new Run(); run.cut = true; }
            else{
                try{ run = new Sandbox(s, stop).play(o); }
                catch(Throwable e){ run = new Run(); run.error = trace(e); }
            }
            run.name = o.name();
            run.every = s.every;
            run.ms = (System.nanoTime() - b) / 1e6f;
            r.runs.add(run);
        }
        r.ms = (System.nanoTime() - t) / 1e6f;
        return r;
    }

    private Sandbox(Scenario s, long stop){
        this.s = s; this.stop = stop;
        us = team(s.team); them = team(s.foes);
    }

    // ------------------------------------------------------------------ the world

    /** Two more columns than asked for hold the power sources, out of everybody's way. */
    void build(){
        logic.reset();
        Mathf.rand.setSeed(s.seed * 7919L + 17);
        Rules rules = new Rules();
        if(s.rules != null) JsonIO.read(rules, s.rules);
        else{ rules.waves = rules.waveTimer = false; rules.fog = false; rules.defaultTeam = us; rules.waveTeam = them; }
        rules.canGameOver = false;
        rules.sector = null;
        rules.loadout = ItemStack.list();
        state.rules = rules;
        Block[] pal = new Block[s.palette.length];
        for(int i = 0; i < pal.length; i++) pal[i] = content.block(s.palette[i]);
        Block ground = content.block(s.ground);
        Seq<Building> read = new Seq<>();
        world.loadGenerator(s.width + 2, s.height, tiles -> {
            for(int y = 0; y < s.height; y++) for(int x = 0; x < s.width + 2; x++){
                int i = x + y * s.width;
                boolean in = x < s.width && s.floor.length > 0;
                tiles.set(x, y, new Tile(x, y, in ? pal[s.floor[i]] : ground, in && s.overlay[i] >= 0 ? pal[s.overlay[i]] : Blocks.air, in && s.wall.length > 0 && s.wall[i] >= 0 ? pal[s.wall[i]] : Blocks.air));
            }
            for(Put p : s.builds){
                Block b = content.block(p.block());
                Tile t = world.tile(p.x(), p.y());
                if(b == null || t == null) continue;
                t.setBlock(b, team(p.team()), p.rot());
                if(t.build == null) continue;
                if(p.state() != null){
                    t.build.readAll(new Reads(new DataInputStream(new ByteArrayInputStream(p.state()))), p.revision());
                    read.add(t.build);
                }
            }
        });
        state.rules = rules;
        if(s.fromX != 0 || s.fromY != 0) read.each(this::move);
        read.each(Building::afterReadAll);
        logic.play();
        if(s.waveTime >= 0){ state.wavetime = s.waveTime; state.wave = s.wave; }
        state.rules.canGameOver = false;
        core = us.core();
        //play() empties the cores, so the contents come after it
        for(Put p : s.builds){
            Building b = world.build(p.x(), p.y());
            if(b == null) continue;
            if(p.config() != null) b.configureAny(TypeIO.readObject(new Reads(new DataInputStream(new ByteArrayInputStream(p.config())))));
            if(p.items() != null) p.items().forEach((k, n) -> put(b, content.item(k), n));
        }
        if(core != null && s.core != null){
            core.items.clear();
            s.core.forEach((k, n) -> { Item it = content.item(k); if(it != null) core.items.set(it, n); });
        }
        for(Crew c : s.crew) spawn(c);
    }

    int move(int pos){
        int x = Point2.x(pos) - s.fromX, y = Point2.y(pos) - s.fromY;
        return pos == -1 || x < 0 || y < 0 || x >= s.width || y >= s.height ? -1 : Point2.pack(x, y);
    }

    /** Building states hold absolute positions of what they are linked with; a cut-out has its own corner. */
    void move(Building b){
        b.lastDisabler = null;
        if(b.power != null){
            IntSeq to = new IntSeq();
            for(int i = 0; i < b.power.links.size; i++){ int p = move(b.power.links.get(i)); if(p != -1) to.add(p); }
            b.power.links.clear();
            b.power.links.addAll(to);
        }
        if(b instanceof ItemBridge.ItemBridgeBuild i){
            i.link = move(i.link);
            IntSeq in = new IntSeq();
            for(int k = 0; k < i.incoming.size; k++){ int p = move(i.incoming.get(k)); if(p != -1) in.add(p); }
            i.incoming.clear();
            i.incoming.addAll(in);
        }
        if(b instanceof MassDriver.MassDriverBuild m) m.link = move(m.link);
        if(b instanceof PayloadMassDriver.PayloadDriverBuild m) m.link = move(m.link);
        if(b instanceof StackConveyor.StackConveyorBuild c) c.link = move(c.link);
        if(b instanceof LogicBlock.LogicBuild l) for(var k : l.links){ k.x -= s.fromX; k.y -= s.fromY; }
    }

    Unit spawn(Crew c){
        UnitType type = content.unit(c.type());
        if(type == null) return null;
        Team team = team(c.team());
        Unit u = type.create(team);
        u.set(c.x(), c.y());
        if(c.health() > 0) u.health = c.health();
        if(c.item() != null && c.amount() > 0) u.stack.set(content.item(c.item()), c.amount());
        u.add();
        switch(c.as() == null ? "ai" : c.as()){
            case "hands" -> { u.controller(new AIController(){ @Override public void updateUnit(){ } }); u.updateBuilding = true; hands = u; }
            case "still" -> u.controller(new AIController(){ @Override public void updateMovement(){ faceTarget(); } });
            case "march" -> u.controller(new AIController(){
                //straight ahead: the game's flow fields are worked out by a thread in real time, too late for a world that runs a hundred times faster
                @Override public void updateMovement(){
                    Building to = unit.closestEnemyCore();
                    if(to != null && !unit.within(to, unit.type.range * 0.9f + to.hitSize() / 2f)) unit.movePref(vec.set(to).sub(unit).setLength(unit.speed()));
                    faceTarget();
                }
            });
            default -> settle = !u.isFlying();
        }
        return u;
    }

    boolean settle;

    /** Walking units ask flow fields, which a thread of the game fills in real time. Give it a moment after new ones came, at most a quarter of a second. */
    void settle(){
        if(!settle || tick % 10 != 1) return;
        settle = false;
        long end = System.nanoTime() + 250000000L;
        for(Unit u : Groups.unit){
            Tile t = u.tileOn();
            if(u.isFlying() || t == null || u.controller() instanceof AIController == false) continue;
            var field = pathfinder.getField(u.team, u.type.flowfieldPathType, Pathfinder.fieldCore);
            while((field.completeWeights == null || field.completeWeights[t.array()] == 0) && System.nanoTime() < end) Threads.sleep(1);
        }
    }

    /** What a building or belt holds, put there the way the game would. */
    static void put(Building b, Item item, int n){
        if(item == null || n <= 0) return;
        if(b.block instanceof ItemTurret t && t.ammoTypes.containsKey(item)){ for(int i = 0; i < n; i++) if(b.acceptItem(b, item)) b.handleItem(b, item); }
        else if(b.block instanceof Conveyor || b.block instanceof Duct || b.block instanceof StackConveyor) b.handleStack(item, n, null);
        else if(b.items != null) b.items.add(item, n);
    }

    // ------------------------------------------------------------------ playing

    Run play(Option o){
        build();
        Run r = new Run();
        r.every = s.every;
        int n = s.horizon / s.every + 1;
        r.series = new int[s.probes.size()][n];
        List<Act> events = new ArrayList<>(s.events), acts = new ArrayList<>(o.acts());
        events.sort(Comparator.comparingInt(Act::at));
        if(!o.inRow()) acts.sort(Comparator.comparingInt(Act::at));
        int e = 0, k = 0;
        for(tick = 0; ; tick++){
            if(tick % s.every == 0) for(int i = 0; i < s.probes.size(); i++) r.series[i][tick / s.every] = read(s.probes.get(i));
            if(tick >= s.horizon) break;
            if(tick % 64 == 0 && System.nanoTime() > stop){
                r.cut = true;
                for(int i = 0; i < r.series.length; i++) r.series[i] = Arrays.copyOf(r.series[i], tick / s.every + 1);
                break;
            }
            while(e < events.size() && events.get(e).at() <= tick) start(events.get(e++));
            keepUp();
            if(o.inRow()) row(acts);
            else while(k < acts.size() && acts.get(k).at() <= tick) start(acts.get(k++));
            supply();
            settle();
            tasks.run();
            asyncCore.begin();
            logic.update();
            asyncCore.end();
            count();
        }
        return r;
    }

    Item item(Act a){ return a.name() == null ? null : content.item(a.name()); }

    void start(Act a){
        Building b = world.build(a.x(), a.y());
        Item item = item(a);
        switch(a.what()){
            case "put" -> { Block k = content.block(a.name()); Tile t = world.tile(a.x(), a.y()); if(k != null && t != null){ t.setBlock(k, us, a.rot()); config(a); } }
            case "kill" -> { if(b != null) b.tile.remove(); }
            case "fill" -> { if(b != null) put(b, item, (int)a.n()); }
            case "feed" -> {
                String pool = a.key() == null ? a.x() + "," + a.y() : a.key();
                Feed f = new Feed(); f.x = a.x(); f.y = a.y(); f.item = item; f.pool = pool;
                if(a.n() >= 0) pools.putIfAbsent(pool + "/" + (item == null ? "*" : item.name), a.n());
                feeds.add(f);
            }
            case "starve" -> feeds.removeAll(f -> f.x == a.x() && f.y == a.y() && (item == null || f.item == item));
            case "pour" -> { pouring.add(a); pourState.add(new int[]{0, tick}); }
            case "core" -> { if(core != null && item != null) core.items.set(item, Mathf.clamp(core.items.get(item) + (int)a.n(), 0, core.getMaximumAccepted(item))); }
            case "drain" -> { Drain d = new Drain(); d.item = item; d.rate = a.n() / 60.0; d.until = a.every() <= 0 ? Integer.MAX_VALUE : a.every(); d.due = 1; drains.add(d); }
            case "owe" -> { Drain d = new Drain(); d.item = item; d.owed = (int)a.n(); drains.add(d); }
            case "see" -> see(a.key());
            case "wire" -> { Wire z = new Wire(); z.x = a.x(); z.y = a.y(); z.key = a.key(); wires.add(z); }
            case "power" -> source(a.key()).gives = (float)a.n();
            case "enemy" -> { for(int i = 0; i < Math.max(1, (int)a.n()); i++) spawn(new Crew(a.name(), s.foes, a.x() * 8f, (a.y() + i * 2 - ((int)Math.max(1, a.n()) - 1)) * 8f, 0, null, 0, a.key())); }
            case "switch" -> turn(b, a.n() > 0, a.key());
            case "build" -> { Block k = content.block(a.name()); if(k != null && hands != null){ BuildPlan p = new BuildPlan(a.x(), a.y(), a.rot(), k, config(a.config())); asked.add(p); hands.addBuild(p); } }
            case "remove" -> { if(hands != null && b != null) hands.addBuild(new BuildPlan(b.tile.x, b.tile.y)); }
            case "rotate" -> { if(b != null && b.block.rotate){ b.rotation = Mathf.mod(a.rot(), 4); b.updateProximity(); b.noSleep(); } }
            case "config" -> { if(b != null && a.config() != null) b.configureAny(config(a.config())); }
            case "give" -> {
                if(b == null || hands == null) break;
                Item g = item == null ? hands.item() : item;
                int n = Math.min(a.n() <= 0 ? Integer.MAX_VALUE : (int)a.n(), hands.item() == g ? hands.stack.amount : 0);
                if(n > 0 && (n = b.acceptStack(g, n, hands)) > 0) Call.transferItemTo(hands, g, n, hands.x, hands.y, b);
            }
            case "take" -> {
                if(b == null || hands == null || item == null || b.items == null) break;
                int n = Math.min(Math.min(a.n() <= 0 ? Integer.MAX_VALUE : (int)a.n(), b.items.get(item)), hands.maxAccepted(item));
                if(n > 0){ b.removeStack(item, n); if(hands.item() != item) hands.clearItem(); hands.addItem(item, n); }
            }
            case "mine" -> dig(item, a.x(), a.y());
            case "supply" -> supply = a;
            default -> { }
        }
    }

    Object config(byte[] b){ return b == null ? null : TypeIO.readObject(new Reads(new DataInputStream(new ByteArrayInputStream(b)))); }

    void config(Act a){
        Building b = world.build(a.x(), a.y());
        if(b != null && a.config() != null) b.configureAny(config(a.config()));
    }

    /** On or off the way a processor does it: without that processor nothing happens, and what it holds off goes on again when it is gone (LogicBlock.removeFromProximity). */
    void turn(Building b, boolean on, String by){
        if(b == null) return;
        Building holder = null;
        if(by != null){
            String[] p = by.split(",");
            holder = world.build(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
            if(holder == null) return;
        }
        if(on){ b.noSleep(); held.remove(b); }
        else if(holder != null){ b.lastDisabler = holder; held.put(b, holder); }
        b.control(mindustry.logic.LAccess.enabled, on ? 1 : 0, 0, 0, 0);
    }

    Source source(String key){
        return sources.computeIfAbsent(key == null ? "" : key, k -> {
            Source src = new Source();
            src.gives = 1e6f;
            Tile t = world.tile(s.width, sources.size());
            PowerNode node = (PowerNode)Blocks.powerNode;
            t.setBlock(node, us, 0);
            PowerGenerator gen = (PowerGenerator)Blocks.solarPanel;
            Tile g = world.tile(s.width + 1, sources.size());
            g.setBlock(gen, us, 0, () -> gen.new GeneratorBuild(){ @Override public float getPowerProduction(){ return src.gives; } });
            join(t.build, g.build);
            src.build = t.build;
            return src;
        });
    }

    static void join(Building a, Building b){
        if(a.power == null || b.power == null || a.power.links.contains(b.pos())) return;
        a.power.links.addUnique(b.pos());
        b.power.links.addUnique(a.pos());
        a.power.graph.addGraph(b.power.graph);
    }

    /** Brings the world in line with what was really seen at this tick, so that a forecast made later starts from facts: "x,y,block,rotation,load;…|item=n;…". */
    void see(String seen){
        String[] half = seen.split("\\|", -1);
        ObjectIntMap<String> shown = new ObjectIntMap<>(), there = new ObjectIntMap<>();
        List<String[]> cells = new ArrayList<>();
        for(String c : half[0].split(";")) if(!c.isEmpty()) cells.add(c.split(",", -1));
        for(String[] c : cells){
            Tile t = world.tile(Integer.parseInt(c[0]), Integer.parseInt(c[1]));
            Block k = content.block(c[2]);
            int rot = Integer.parseInt(c[3]);
            if(t == null || k == null || k instanceof ConstructBlock) continue;
            if(k == Blocks.air){ if(t.build != null && !(t.build instanceof ConstructBlock.ConstructBuild)) t.build.tile.remove(); continue; }
            if(t.block() != k) t.setBlock(k, us, Math.max(rot, 0));
            else if(k.rotate && rot >= 0 && t.build.rotation != rot){ t.build.rotation = rot; t.build.updateProximity(); }
            if(k instanceof Conveyor){
                if(!c[4].isEmpty()) shown.increment(c[4], 0, 1);
                if(t.build.items.any()) there.increment(t.build.items.first().name, 0, 1);
            }
        }
        //belts are only set right when more or other things ride on them than forecast; being half a tile off is no news
        boolean off = false;
        for(Item i : content.items()) if(Math.abs(shown.get(i.name, 0) - there.get(i.name, 0)) > 1 || shown.get(i.name, 0) == 0 != (there.get(i.name, 0) == 0)) off = true;
        if(off) for(String[] c : cells){
            Tile t = world.tile(Integer.parseInt(c[0]), Integer.parseInt(c[1]));
            if(t == null || !(t.build instanceof Conveyor.ConveyorBuild b) || b.tile != t) continue;
            String has = b.items.any() ? b.items.first().name : "";
            if(has.equals(c[4])) continue;
            t.setBlock(t.block(), us, b.rotation);
            if(!c[4].isEmpty()) t.build.handleStack(content.item(c[4]), 1, null);
        }
        if(half.length > 1 && core != null) for(String c : half[1].split(";")) if(!c.isEmpty()) core.items.set(content.item(c.substring(0, c.indexOf('='))), Integer.parseInt(c.substring(c.indexOf('=') + 1)));
    }

    void wire(Building b, String key){ join(source(key).build, b); }

    /** The first tile with that ore the hand can dig, near the core; a chosen tile when it has it. */
    void dig(Item item, int x, int y){
        if(hands == null || item == null || core == null) return;
        Tile best = world.tile(x, y);
        if(best == null || !hands.validMine(best) || hands.getMineResult(best) != item){
            best = null;
            int r = (int)(hands.type.mineRange / 8);
            for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
                Tile t = world.tileWorld(hands.x + dx * 8, hands.y + dy * 8);
                if(t != null && t.block() == Blocks.air && hands.getMineResult(t) == item && hands.validMine(t) && (best == null || t.dst2(hands) < best.dst2(hands))) best = t;
            }
        }
        hands.mineTile = best;
    }

    /** Steps in a row: mine until the rest can be paid, build until it stands, everything else is done at once. */
    void row(List<Act> acts){
        while(step < acts.size()){
            Act a = acts.get(step);
            if(tick < a.at()) return;
            boolean fresh = since == 0;
            if(fresh){ since = tick + 1; start(a); }
            boolean done = switch(a.what()){
                case "mine" -> {
                    Item it = item(a);
                    if(hands != null && hands.mineTile == null && hands.stack.amount < hands.type.itemCapacity) dig(it, a.x(), a.y());
                    boolean enough = core != null && hands != null && core.items.get(it) + (hands.item() == it ? hands.stack.amount : 0) >= a.n();
                    if((enough || hands != null && hands.item() == it && hands.stack.amount >= hands.type.itemCapacity) && core != null) handIn();
                    yield enough;
                }
                case "build" -> { Tile t = world.tile(a.x(), a.y()); yield t != null && t.build != null && t.block().name.equals(a.name()); }
                case "remove" -> world.build(a.x(), a.y()) == null;
                default -> true;
            };
            if(!done) return;
            step++; since = 0;
        }
    }

    void handIn(){
        if(hands.stack.amount <= 0) return;
        int n = core.acceptStack(hands.item(), hands.stack.amount, hands);
        if(n > 0) Call.transferItemTo(hands, hands.item(), n, hands.x, hands.y, core);
    }

    /** Keeps a building supplied by hand: what the hand digs or what the core has, a handful at a time. */
    void supply(){
        if(supply == null || hands == null || !hands.isValid()) return;
        Building b = world.build(supply.x(), supply.y());
        Item it = item(supply);
        if(it == null) return;
        if(hands.mineTile == null && hands.stack.amount < hands.type.itemCapacity) dig(it, -1, -1);
        if(b == null || tick % 60 != 0) return;
        if(hands.mineTile == null && hands.stack.amount < 5 && core != null && core.items.has(it, 5)){ int n = Math.min(core.items.get(it), hands.maxAccepted(it)); core.items.remove(it, n); hands.addItem(it, n); }
        if(hands.item() == it && hands.stack.amount >= 5){
            int n = b.acceptStack(it, hands.stack.amount, hands);
            if(n > 0) Call.transferItemTo(hands, it, n, hands.x, hands.y, b);
        }
    }

    /** Feeds, consumers of the core's stock and items that arrive on belts. */
    void keepUp(){
        for(var e : held) if(!e.value.isValid() && !e.key.enabled){ e.key.enabled = true; e.key.noSleep(); }
        if(tick % 5 == 0) for(Wire z : wires){ Building b = world.build(z.x, z.y); if(b != null && b.block.consPower != null) wire(b, z.key); }
        for(Feed f : feeds){
            Building b = world.build(f.x, f.y);
            if(b == null) continue;
            if(f.item != null) top(b, f.item, f.pool, 1);
            else for(Consume c : b.block.consumers){
                if(c instanceof ConsumeItems i) for(ItemStack st : i.items) top(b, st.item, f.pool, st.amount);
                else if(c instanceof ConsumeItemFilter x){ for(Item it : content.items()) if(x.filter.get(it)){ top(b, it, f.pool, 1); break; } }
                else if(c instanceof ConsumeLiquid l && b.liquids != null) b.liquids.set(l.liquid, b.block.liquidCapacity);
            }
            if(f.item == null && b.block instanceof ItemTurret t && !t.ammoTypes.isEmpty()) top(b, t.ammoTypes.keys().next(), f.pool, 1);
        }
        for(Drain d : drains){
            if(tick < d.until){ d.due += d.rate; while(d.due >= 1 + 1e-9){ d.due -= 1; d.owed++; } }
            if(core == null) continue;
            int n = Math.min(d.owed, core.items.get(d.item));
            if(n > 0){ core.items.remove(d.item, n); d.owed -= n; }
        }
        for(int i = 0; i < pouring.size(); i++){
            Act a = pouring.get(i); int[] st = pourState.get(i);
            if(st[0] >= a.n() && a.n() >= 0 || tick < st[1]) continue;
            Building b = world.build(a.x(), a.y()); Item it = item(a);
            if(b != null && it != null && b.acceptItem(b, it)){ b.handleItem(b, it); st[0]++; st[1] = tick + Math.max(1, a.every()); }
        }
    }

    void top(Building b, Item it, String pool, int round){
        String key = pools.containsKey(pool + "/" + it.name) ? pool + "/" + it.name : pool + "/*";
        Double left = pools.get(key);
        if(left != null && left < 1) return;
        if(b.items != null && b.items.get(it) >= round * 2 + 1 && !(b.block instanceof ItemTurret) || !b.acceptItem(b, it)) return;
        b.handleItem(b, it);
        if(left != null) pools.put(key, left - 1);
    }

    /** Finished rounds: a machine's progress only falls when it finishes one. */
    void count(){
        for(Probe p : s.probes){
            if(!p.what().equals("made")) continue;
            Building b = world.build(p.x(), p.y());
            float now = b instanceof GenericCrafter.GenericCrafterBuild g ? g.progress : b == null ? 0 : b.progress();
            int[] r = rounds.computeIfAbsent((long)p.x() << 32 | p.y(), z -> new int[2]);
            float was = Float.intBitsToFloat(r[1]);
            if(b != null && now < was - 1e-4f) r[0]++;
            r[1] = Float.floatToIntBits(now);
        }
    }

    int read(Probe p){
        Building b = world.build(p.x(), p.y());
        Item it = p.name() == null ? null : content.item(p.name());
        return switch(p.what()){
            case "core" -> core == null || !core.isValid() || it == null ? 0 : core.items.get(it);
            case "carried" -> hands != null && it != null && hands.item() == it ? hands.stack.amount : 0;
            case "holds" -> b == null || it == null ? 0 : b instanceof ItemTurret.ItemTurretBuild t ? ammo(t, it) : b.items == null ? 0 : b.items.get(it);
            case "made" -> { int[] r = rounds.get((long)p.x() << 32 | p.y()); yield r == null ? 0 : r[0]; }
            case "stands" -> b != null && b.team == us && b.block.name.equals(p.name()) ? 1 : 0;
            case "health" -> b == null ? 0 : (int)b.health;
            case "enemies" -> Groups.unit.count(u -> u.team == them);
            case "coreHealth" -> core == null || !core.isValid() ? 0 : (int)core.health;
            case "owed" -> { int n = 0; for(Drain d : drains) if(d.item == it) n += d.owed; yield n; }
            case "missing" -> { float need = 0; for(BuildPlan q : asked) if(!done(q)) for(ItemStack z : q.block.requirements) if(z.item == it) need += z.amount * state.rules.buildCostMultiplier * (1f - (q.build() instanceof ConstructBlock.ConstructBuild c ? c.progress : 0f)); yield Math.max(0, Mathf.ceil(need - 0.001f) - (core == null || it == null ? 0 : core.items.get(it))); }
            case "plans" -> asked.count(q -> !done(q));
            case "carries" -> b == null || b.items == null ? 0 : b.items.total();
            default -> 0;
        };
    }

    static int ammo(ItemTurret.ItemTurretBuild t, Item it){
        var type = ((ItemTurret)t.block).ammoTypes.get(it);
        for(var e : t.ammo) if(e instanceof ItemTurret.ItemEntry x && x.item == it) return (int)(x.amount / Math.max(type.ammoMultiplier, 0.01f));
        return 0;
    }

    static boolean done(BuildPlan q){
        Building b = world.build(q.x, q.y);
        return b != null && b.block == q.block;
    }
}
