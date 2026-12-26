package claudectl;

import arc.*;
import arc.backend.headless.HeadlessApplication;
import arc.files.Fi;
import arc.math.Mathf;
import arc.math.geom.*;
import arc.mock.MockGraphics;
import arc.struct.*;
import arc.util.*;
import mindustry.Vars;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.*;
import static mindustry.Vars.*;

/** One big building job on a built-in map with some megas about: HandsTest <map> <none|body|call|both> <megas> <of them run by a processor> <kind of block> <how many> <job first after> */
public final class HandsTest implements ApplicationListener{
    static String[] a;
    Hands hands;
    Seq<BuildPlan> job = new Seq<>();
    IntSeq megas = new IntSeq(), logic = new IntSeq();
    int t, done = -1, maxHelpers, switches, lastUnit = -1, errors;
    float spent;
    ObjectIntMap<String> after = new ObjectIntMap<>();

    public static void main(String[] args){
        a = args;
        Log.level = Log.LogLevel.err;
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new HandsTest(), 0f, x -> { x.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    @Override public void init(){
        var old = Log.logger;
        Log.logger = (l, s) -> { if(l == Log.LogLevel.err && ++errors <= 3) old.log(l, s); };
        Core.settings.setDataDirectory(new Fi(System.getProperty("user.home")).child("data"));
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init(); UI.loadColors(); Fonts.loadContentIconsHeadless();
        content.createBaseContent(); mods.loadScripts(); content.createModContent(); content.init(); mods.loadModPatches(); bases.load();
        logic(); netServer = new NetServer();
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        Seat.sit0(); Ctl.init();
        Time.setDeltaProvider(() -> 1f);
        var map = maps.all().find(m -> m.plainName().equalsIgnoreCase(a[0]));
        Vars.logic.reset();
        Mathf.rand.setSeed(7);
        world.loadMap(map, map.applyRules(Gamemode.survival));
        state.rules = map.applyRules(Gamemode.survival);
        state.rules.waves = false; state.rules.waveTimer = false;
        Events.fire(new RulesLoadEvent(state.rules));
        Vars.logic.play();
        Seat.sit();
        for(Algo x : Auto.algos) x.on = x.name.equals("crew") || x.name.equals("hands") && !a[1].equals("none");
        hands = (Hands)Auto.algos.find(x -> x instanceof Hands);
        hands.body = a[1].equals("body") || a[1].equals("both");
        if(a.length > 6) hands.most = Integer.parseInt(a[6]);
        hands.call = a[1].equals("call") || a[1].equals("both");
        Role.handed = Auto.on = true;
    }

    static void logic(){ Vars.logic = new Logic(); }

    void prepare(){
        var core = Seat.player.team().core();
        for(Item i : content.items()) if(core.acceptItem(core, i) || true) core.items.set(i, core.storageCapacity);
        int n = Integer.parseInt(a[2]), l = Integer.parseInt(a[3]);
        Building cpu = null;
        if(l > 0) for(Tile x : world.tiles) if(x.within(core, 20 * 8) && Build.validPlace(Blocks.microProcessor, core.team, x.x, x.y, 0)){ x.setNet(Blocks.microProcessor, core.team, 0); cpu = x.build; break; }
        for(int i = 0; i < n; i++){
            Unit u = UnitTypes.mega.spawn(core.team, core.x + Mathf.cosDeg(i * 60) * 60, core.y + Mathf.sinDeg(i * 60) * 60);
            megas.add(u.id);
            if(i < l) logic.add(u.id);
        }
        this.cpu = cpu;
        Block b = content.block(a[4]);
        int want = Integer.parseInt(a[5]);
        Seq<Tile> l2 = new Seq<>();
        for(Tile x : world.tiles) if(x.dst(core) > 35 * 8 && x.dst(core) < 75 * 8) l2.add(x);
        l2.sort(x -> x.dst(core));
        //beside one another, as a plant would be
        Tile first = null;
        for(Tile x : l2){
            if(job.size >= want) break;
            if(first != null && x.dst(first) > 22 * 8) continue;
            if(!Build.validPlace(b, core.team, x.x, x.y, 0) || job.contains(p -> Math.abs(p.x - x.x) < b.size && Math.abs(p.y - x.y) < b.size)) continue;
            if(first == null) first = x;
            job.add(new BuildPlan(x.x, x.y, 0, b));
        }
    }

    Building cpu;
    /** what a running processor does: takes the unit whenever it is free */
    void processors(){
        for(int i = 0; i < logic.size; i++){
            Unit u = Groups.unit.getByID(logic.get(i));
            if(u == null || u.isPlayer()) continue;
            if(u.controller() instanceof LogicAI ai){ ai.controlTimer = LogicAI.logicControlTimeout; }
            else if(!u.isPlayer()){ LogicAI ai = new LogicAI(); ai.controller = cpu; u.controller(ai); }
        }
    }

    @Override public void update(){
        if(Seat.player.dead() == false) Seat.player.unit().lastUpdated(0L);
        if(t == 30) prepare();
        if(t > 30) processors();
        if(t >= 60 && done < 0) { var n = Auto.board.post("test", "job", Board.Kind.BUILD, job.first().x, job.first().y, 60, 120, "a big job"); if(n.plans.isEmpty()) n.plans.addAll(job); }
        Auto.on = true;
        asyncCore.begin(); Vars.logic.update(); asyncCore.end();
        t++;
        if(t < 60) return;
        if(!Seat.player.dead()){ int id = Seat.player.unit().id; if(id != lastUnit){ if(lastUnit != -1) switches++; lastUnit = id; } }
        maxHelpers = Math.max(maxHelpers, Herd.held("hands").size);
        if(done < 0 && !job.contains(p -> world.build(p.x, p.y) == null || world.build(p.x, p.y).block != p.block)) done = t;
        if(done > 0 && t > done + 60 * 40 || t > 60 * 60 * 15){
            int lost = 0, cpuBack = 0;
            for(int i = 0; i < megas.size; i++){
                Unit u = Groups.unit.getByID(megas.get(i));
                if(u == null){ lost++; continue; }
                if(logic.contains(u.id)){ if(u.controller() instanceof LogicAI) cpuBack++; continue; }
                after.increment(u.isPlayer() ? "player" : u.controller() instanceof CommandAI c ? c.currentCommand().name : u.controller().getClass().getSimpleName());
            }
            System.out.println("RESULT " + String.join(" ", a) + " pieces=" + job.size + " seconds=" + (done < 0 ? "never" : Strings.autoFixed((done - 60) / 60f, 1)) + " helpers=" + maxHelpers + " switches=" + switches + " in=" + (Seat.player.dead() ? "-" : Seat.player.unit().type.name) + " after=" + after + " lost=" + lost + " cpuBack=" + cpuBack + "/" + logic.size + " errors=" + errors + " fail=" + hands.failures);
            Runtime.getRuntime().halt(0);
        }
    }
}
