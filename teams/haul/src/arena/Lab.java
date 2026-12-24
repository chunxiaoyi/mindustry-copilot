package arena;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.math.geom.*;
import arc.mock.*;
import arc.struct.*;
import arc.util.*;
import claudectl.*;
import mindustry.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/** One headless run of the real game for each line of "key=value …": a base with guns and machines, and somebody who carries, or nobody. */
public class Lab{
    static Seq<String> jobs = new Seq<>();
    static int shard = 0, shards = 1;

    public static void main(String[] a) throws Exception{
        for(int i = 0; i < a.length; i++){
            if(a[i].equals("-shard")){
                String[] kv = a[++i].split("/");
                shard = Integer.parseInt(kv[0]);
                shards = Integer.parseInt(kv[1]);
            }else if(a[i].startsWith("@")) for(String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(a[i].substring(1)))){
                if(!l.isBlank() && !l.startsWith("#")) jobs.add(l);
            }else jobs.add(a[i]);
        }
        Seq<String> all = new Seq<>();
        //k=a|b|c runs the line once for each
        for(String l : jobs) all.addAll(spread(l));
        jobs = new Seq<>();
        for(int i = 0; i < all.size; i++) if(i % shards == shard) jobs.add(all.get(i));
        Log.level = Log.LogLevel.err;
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){ loop(); }
        }, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    static Seq<String> spread(String l){
        int bar = l.indexOf('|');
        if(bar < 0) return Seq.with(l);
        int s = l.lastIndexOf('=', bar) + 1, e = l.indexOf(' ', bar);
        if(e < 0) e = l.length();
        Seq<String> r = new Seq<>();
        for(String v : l.substring(s, e).split("\\|")) r.addAll(spread(l.substring(0, s) + v + l.substring(e)));
        return r;
    }

    static void boot(){
        Fi dir = new Fi("/tmp/haul-data-" + ProcessHandle.current().pid());
        Core.settings.setDataDirectory(dir);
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
        Runtime.getRuntime().addShutdownHook(new Thread(() -> dir.deleteDirectory()));
    }

    static void loop(){
        if(jobs.isEmpty()){
            System.out.flush();
            System.exit(0);
        }
        String l = jobs.remove(0);
        if(l.equals("facts=1")){ Facts.print(); return; }
        try{
            if(l.contains("raid=")){ System.out.println(new Raid(l).go()); System.out.flush(); return; }
            Run r = new Run(l);
            if(r.o.containsKey("arm")){ System.out.println(r.arm()); System.out.flush(); return; }
            System.out.println(r.o.containsKey("save") ? r.real() : r.go());
            System.out.flush();
        }catch(Throwable t){
            System.err.println("FAILED " + l);
            t.printStackTrace();
        }
    }

    static class Run{
        final String line;
        final ObjectMap<String, String> o = new ObjectMap<>();
        final Rand rand;
        Team me = Team.sharded;
        CoreBuild core;
        int tick;
        final Seq<Building> guns = new Seq<>(), machines = new Seq<>();
        final Seq<Unit> dummies = new Seq<>();
        Building power;
        Haul.Look look;
        Seq<LogicBuild> procs = new Seq<>();
        Haul.Made made;
        Hand hand;

        Run(String line){
            this.line = line;
            for(String p : line.trim().split("\\s+")){
                int e = p.indexOf('=');
                o.put(p.substring(0, e), p.substring(e + 1));
            }
            rand = new Rand(i("seed", 1) * 7919L + 13);
            Haul.x1 = i("x1", 1);
            Haul.x2 = i("x2", 1);
            Haul.x3 = i("x3", 1);
            Haul.x4 = i("x4", 6);
        }

        int i(String k, int d){ return o.containsKey(k) ? Integer.parseInt(o.get(k)) : d; }
        float f(String k, float d){ return o.containsKey(k) ? Float.parseFloat(o.get(k)) : d; }
        String s(String k, String d){ return o.get(k, d); }

        // ---- scene ----

        void setup() throws Exception{
            logic.reset();
            Mathf.rand.setSeed(i("seed", 1) * 104729L + 7);
            Rules r = new Rules();
            r.waves = false;
            r.canGameOver = false;
            r.defaultTeam = me;
            r.waveTeam = Team.crux;
            r.unitCap = 200;
            r.loadout = ItemStack.list();
            r.fog = false;
            String map = s("map", "");
            if(map.isEmpty()){
                int size = i("size", 200);
                state.rules = r;
                world.loadGenerator(size, size, t -> {
                    for(int x = 0; x < size; x++) for(int y = 0; y < size; y++) t.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
                    t.get(size / 2, size / 2).setBlock(content.block(s("core", "core-foundation")), me, 0);
                });
                state.rules = r;
            }else if(map.endsWith(".save")){
                throw new RuntimeException("saves: see Real");
            }else{
                mindustry.maps.Map m = mindustry.io.MapIO.createMap(Core.files.absolute(map), true);
                Rules mr = m.applyRules(Gamemode.survival);
                mr.waves = false;
                mr.canGameOver = false;
                mr.fog = false;
                mr.winWave = 0;
                mr.attackMode = false;
                mr.loadout = ItemStack.list();
                world.loadMap(m, mr);
                state.rules = mr;
                me = mr.defaultTeam;
            }
            logic.play();
            state.rules.canGameOver = false;
            state.rules.disableUnitCap = true;
            if(o.containsKey("burn")) state.rules.coreIncinerates = i("burn", 0) == 1;
            core = me.core();
            if(core == null) throw new RuntimeException("no core on " + map);
            //what stands there already is not part of the test
            for(Building b : me.data().buildings.copy()) if(!(b instanceof CoreBuild)) b.tile.remove();
            if(i("enemy", 0) == 0) for(var t : state.teams.present.copy()) if(t.team != me) for(Building b : t.buildings.copy()) b.tile.remove();
            for(var it : content.items()) core.items.set(it, (int)(core.storageCapacity * f("stock", 0.8f)));

            int reach = i("reach", Math.min(60, Math.min(world.width(), world.height()) / 2 - 6));
            Seq<Block> gunTypes = s("guns", "duo,hail,ripple,cyclone,salvo,swarmer,fuse,spectre").isEmpty() ? new Seq<>() : Seq.with(s("guns", "duo,hail,ripple,cyclone,salvo,swarmer,fuse,spectre").split(",")).map(n -> content.block(n));
            int groups = i("groups", 4);
            for(int g = 0; g < groups && gunTypes.any(); g++){
                Block b = gunTypes.random(rand);
                Vec2 at = spot(b.size + 6, reach * 0.4f, reach);
                if(at == null) continue;
                int n = i("each", 4);
                Seq<Building> here = new Seq<>();
                for(int k = 0; k < n * 8 && here.size < n; k++){
                    int x = (int)at.x + rand.random(-8, 8), y = (int)at.y + rand.random(-8, 8);
                    if(fits(b, x, y)) here.add(put(b, x, y));
                }
                if(here.isEmpty()) continue;
                guns.addAll(here);
                Unit d = target(here);
                dummies.add(d);
            }
            Seq<Block> kinds = content.blocks().select(b -> b instanceof GenericCrafter && b.requirements.length > 0 && b.nonOptionalConsumers.length > 0 && Structs.contains(b.nonOptionalConsumers, c -> c instanceof ConsumeItems) && b.environmentBuildable());
            if(o.containsKey("machines")) kinds = Seq.with(s("machines", "").split(",")).map(n -> content.block(n)).removeAll(b -> b == null) ;
            for(int k = 0; k < i("plants", 12) && kinds.any(); k++){
                Block b = kinds.random(rand);
                Vec2 at = spot(b.size, core.block.size, reach * 0.8f);
                if(at != null) machines.add(put(b, (int)at.x, (int)at.y));
            }
            for(int k = 0; k < i("domes", 1); k++){
                Vec2 at = spot(3, core.block.size, reach * 0.8f);
                if(at != null) machines.add(put(Blocks.overdriveDome, (int)at.x, (int)at.y));
            }
            Seq<Building> need = new Seq<>();
            for(Building b : me.data().buildings) if(b.power != null && b.block.consumesPower) need.add(b);
            if(need.any()){
                Vec2 at = spot(1, core.block.size, reach);
                power = put(Blocks.powerSource, (int)at.x, (int)at.y);
                for(Building b : need){
                    power.power.links.addUnique(b.pos());
                    b.power.links.addUnique(power.pos());
                    power.power.graph.addGraph(b.power.graph);
                }
            }
            for(Building b : guns) fill(b);

            look = new Haul.Look(me);
            UnitType type = content.unit(s("unit", "flare"));
            for(int k = 0; k < i("units", 6); k++){
                Unit u = type.create(me);
                u.set(core.x + rand.range(60f), core.y + rand.range(60f));
                u.add();
            }
            if(s("who", "none").contains("hand")) hand = new Hand(this);
        }

        void fill(Building b){
            if(b instanceof ItemTurret.ItemTurretBuild t){
                Item best = null;
                for(var e : ((ItemTurret)b.block).ammoTypes) if(best == null || e.value.damage > ((ItemTurret)b.block).ammoTypes.get(best).damage) best = e.key;
                int n = 0;
                while(t.acceptItem(null, best) && n++ < 500) t.handleItem(null, best);
            }
        }

        Unit target(Seq<Building> here){
            Turret b = (Turret)here.first().block;
            UnitType t = b.targetGround ? UnitTypes.dagger : UnitTypes.flare;
            Unit u = t.create(Team.crux);
            float r = Math.min(b.range * 0.6f, 120);
            u.set(here.first().x + r * 0.7f, here.first().y + r * 0.7f);
            u.controller(new AIController());
            u.add();
            return u;
        }

        boolean fits(Block b, int x, int y){
            int off = (b.size - 1) / 2;
            for(int dx = 0; dx < b.size; dx++) for(int dy = 0; dy < b.size; dy++){
                Tile t = world.tile(x + dx - off, y + dy - off);
                if(t == null || t.block() != Blocks.air || t.build != null || t.floor().isDeep() || !t.floor().placeableOn) return false;
            }
            return true;
        }

        Vec2 spot(int size, float from, float to){
            for(int k = 0; k < 4000; k++){
                float a = rand.random(360f), d = rand.random(from, to);
                int x = Mathf.round(core.tile.x + Angles.trnsx(a, d)), y = Mathf.round(core.tile.y + Angles.trnsy(a, d));
                if(Math.abs(x - core.tile.x) < core.block.size + 2 && Math.abs(y - core.tile.y) < core.block.size + 2) continue;
                boolean ok = true;
                for(int dx = -size / 2; dx <= size / 2 && ok; dx++) for(int dy = -size / 2; dy <= size / 2 && ok; dy++) ok = fits(Blocks.copperWall, x + dx, y + dy);
                if(ok) return new Vec2(x, y);
            }
            return null;
        }

        Building put(Block b, int x, int y){
            world.tile(x, y).setBlock(b, me, 0);
            return world.build(x, y);
        }

        String arm() throws Exception{
            setup();
            Seq<UnitType> types = Seq.with(s("arm", "zenith").split(",")).map(n -> content.unit(n));
            Seq<Unit> l = new Seq<>();
            for(UnitType t : types) for(int k = 0; k < i("n", 8); k++){
                Unit u = t.create(me);
                u.set(core.x + 60 + rand.range(50f), core.y + 60 + rand.range(50f));
                u.add();
                l.add(u);
            }
            LogicBuild p = (LogicBuild)put(content.block(s("proc", "micro-processor")), core.tile.x + 7, core.tile.y);
            StringBuilder out = new StringBuilder(line);
            for(boolean load : new boolean[]{true, false}){
                Haul.Made m = Blast.arm(p, core, types, content.item(s("item", "blast-compound")), load, core.x, core.y, 25);
                p.configureAny(m.config());
                if(i("dump", 0) == 1) System.err.println(m.code);
                int t = 0;
                for(; t < 3600; t++){
                    asyncCore.begin(); logic.update(); asyncCore.end();
                    if(!l.contains(u -> load ? u.stack.amount < u.type.itemCapacity : u.stack.amount > 0) && !l.contains(u -> u.controller() instanceof LogicAI)) break;
                }
                out.append(load ? " loaded " : " emptied ").append(l.count(u -> load ? u.stack.amount == u.type.itemCapacity : u.stack.amount == 0)).append("/").append(l.size).append(" in ").append(Strings.autoFixed(t / 60f, 1)).append("s lines ").append(m.lines);
            }
            return out.toString();
        }

        // ---- somebody's real base, as they saved it ----

        final IntMap<Object> owner = new IntMap<>();
        int stolen, flagged, orders;
        final ObjectSet<String> stories = new ObjectSet<>();

        /** nobody else's unit may ever end up with us */
        void manners(){
            for(Unit u : me.data().units){
                Object was = owner.get(u.id);
                Object now = u.controller() instanceof LogicAI l ? l.controller : u.controller() instanceof CommandAI a && a.hasCommand() ? "order" : "free";
                if(now.equals("order")) arrived.put(u.id, tick);
                if(now instanceof Building b && Haul.ours(b)){
                    if(arrived.containsKey(u.id)){
                        int ago = (tick - arrived.remove(u.id, 0)) / 60;
                        if(ago < 60 || i("blind", 0) == 0){
                            stolen++;
                            stories.add(u.type.name + " from where a friend sent it, " + ago + " s after it got there, " + (int)(u.dst(core) / 8) + " tiles from the core");
                        }
                    }
                    if(was instanceof Building w && !Haul.ours(w)){
                        stolen++;
                        stories.add(u.type.name + " from " + w.tile.x + "," + w.tile.y + " t" + tick);
                    }
                    if("order".equals(was)){
                        orders++;
                        stories.add(u.type.name + " with an order t" + tick);
                    }
                    if(u.flag != 0 && was != now){
                        flagged++;
                        stories.add(u.type.name + " flag " + u.flag + " t" + tick);
                    }
                    if(!Haul.carrier(u.type)) stories.add("wrong kind " + u.type.name);
                }
                owner.put(u.id, now);
            }
        }

        String real() throws Exception{
            logic.reset();
            mindustry.io.SaveIO.load(new Fi(s("save", "")));
            me = state.rules.defaultTeam;
            if(i("cap", 0) == 0) state.rules.disableUnitCap = true;
            state.rules.sector = null;
            state.rules.canGameOver = false;
            if(i("waves", 0) == 0){
                state.rules.waves = false;
                state.rules.waveTimer = false;
            }
            state.set(mindustry.core.GameState.State.playing);
            core = me.core();
            StringBuilder out = new StringBuilder(line + " map " + state.map.name() + " " + world.width() + "x" + world.height() + " cores " + me.data().cores.size + " buildings " + me.data().buildings.size);
            ObjectIntMap<String> n = new ObjectIntMap<>();
            for(int k = 0; k < 90; k++) logic.update();
            for(Unit u : me.data().units) n.increment(u.type.name + (u.controller() instanceof LogicAI ? "(proc)" : u.flag != 0 ? "(flag)" : ""));
            out.append(" units ").append(n);
            for(int k = 0; k < i("units", 0); k++){
                Unit u = content.unit(s("unit", "flare")).create(me);
                u.set(core.x + 30 + k, core.y + 30);
                u.add();
            }
            if(o.containsKey("stock")) for(var it : content.items()) core.items.set(it, Math.max(core.items.get(it), (int)(core.storageCapacity * f("stock", 0.5f))));
            look = new Haul.Look(me);
            int secs = i("secs", 180), warm = i("warm", 60);
            Haul.Look own = new Haul.Look(me);
            double starve = 0, all = 0;
            for(tick = 0; tick < secs * 60; tick++){
                if(tick % 60 == 0){
                    think();
                    own.tick();
                    if(tick >= warm * 60) for(Building b : me.data().buildings){
                        if(b instanceof ItemTurret.ItemTurretBuild t){
                            gunSec++;
                            if(!t.hasAmmo()) gunEmpty++;
                        }else if(Haul.eats(b) && Haul.ready(b)){
                            all++;
                            for(var q : Haul.needs(b)) if(b.items.get(q.item) < q.amount){ starve++; break; }
                        }
                    }
                }
                //a person who sends some of them somewhere now and then
                if(i("person", 0) == 1 && tick % 600 == 300){
                    Unit u = me.data().units.select(q -> Haul.carrier(q.type) && q.controller() instanceof CommandAI).random();
                    if(u != null){
                        ((CommandAI)u.controller()).commandPosition(new Vec2(core.x + Mathf.range(200), core.y + Mathf.range(200)));
                        parked.addUnique(u);
                    }
                }
                asyncCore.begin();
                logic.update();
                asyncCore.end();
                manners();
                if(i("deaths", 0) == 1) for(Unit u : me.data().units){
                    float was = hurt.get(u.id, u.health);
                    if(u.health < was - 3) System.err.println("t=" + tick / 60 + " hit " + u.id + " " + (int)was + "->" + (int)u.health + " at " + u.tileX() + "," + u.tileY() + " by " + Groups.bullet.copy(new Seq<>()).select(z -> z.team != me && z.within(u, 120)).toString(",", z -> z.type.getClass().getSimpleName() + "/" + (z.owner instanceof Building b ? b.block.name + (int)(b.dst(u) / 8) + (b.team) : z.owner instanceof Unit q ? q.type.name : "?")) + " status " + u.hasEffect(StatusEffects.burning) + " fires " + mindustry.entities.Fires.has(u.tileX(), u.tileY()));
                    if(Math.abs(u.health - was) > 3 || !hurt.containsKey(u.id)) hurt.put(u.id, u.health);
                }
                if(tick >= warm * 60) track();
            }
            if(man != null) for(var p : man.posts) out.append("\n    post ").append(p.x).append(',').append(p.y).append(" ").append(p.block.name).append(" slots ").append(p.slots).append(" serves ").append(p.made == null ? 0 : p.made.wants.size).append(p.made == null ? "" : " " + p.made.wants.toString("; ", w -> w + " t" + Strings.autoFixed(w.tier, 1)));
            float m = Math.max(1, secs - warm) / 60f;
            return out + "\n    => guns empty " + pct(gunEmpty, gunSec) + " machines short " + pct((long)starve, (long)all) + " of " + (int)(all / Math.max(1, secs - warm)) + " ready | uploads " + uploads + " | min " + (int)(delivered / m) + " items in " + (int)(trips / m) + " drops, back " + (int)(returned / m) + "; free/core/customer/fly " + share(phase) + " | STOLEN " + stolen + " ORDERED " + orders + " FLAGGED " + flagged + " " + stories.toSeq().toString("; ") + (man != null && man.state != null ? " | " + man.state : "");
        }

        // ---- a run ----

        final ObjectSet<String> served = new ObjectSet<>();
        int uploads;
        Haul.Manager man;

        void think(){
            if(!s("who", "none").contains("haul")){
                look.tick();
                return;
            }
            if(man == null){
                man = new Haul.Manager(me, new Haul.Manager.Out(){
                    @Override public void write(LogicBuild p, byte[] config){
                        if(theirs.contains(p)) overwrote++;
                        uploads++;
                        p.configureAny(config);
                        if(p.executor.instructions.length == 0) throw new RuntimeException("did not compile");
                    }

                    @Override public void ask(String key, Seq<mindustry.entities.units.BuildPlan> plans, float urgency, String why){
                        for(var p : plans) if(world.build(p.x, p.y) == null) world.tile(p.x, p.y).setBlock(p.block, me, 0);
                        for(var p : plans) if(world.build(p.x, p.y) instanceof LogicBuild l && !procs.contains(l)) procs.add(l);
                    }

                    @Override public void done(String key){}

                    @Override public boolean personal(Unit u){
                        return i("blind", 0) == 0 && (parked.contains(u) || sent.contains(u.id));
                    }

                    @Override public void log(String saw, String did){
                        if(i("log", 0) == 1) System.err.println("t=" + tick / 60 + " " + saw + " => " + did);
                    }
                });
                if(o.containsKey("posts")) man.maxPosts = i("posts", 3);
            }
            man.tick();
            for(var p : man.posts) if(p.made != null) made = p.made;
            if(i("dump", 0) == 1 && made != null && uploads == 1) System.err.println(made.code);
        }

        final Seq<LogicBuild> theirs = new Seq<>();
        int overwrote;

        /** what a friend may do to the first processor of ours */
        void trick(String how){
            if(man == null || man.posts.isEmpty() || man.posts.first().at == null) return;
            LogicBuild p = man.posts.first().at;
            String code = p.code;
            byte[] config = p.config();
            switch(how){
                case "edit" -> p.updateCode("set human 1\nend\n");
                case "line" -> p.updateCode(code + "\nprint \"mine now\"\n");
                case "link" -> p.links.add(new LogicBlock.LogicLink(guns.first().tile.x, guns.first().tile.y, "gun99", true));
                case "rebuild" -> {
                    Tile t = p.tile;
                    Block b = p.block;
                    t.setBlock(Blocks.air);
                    t.setBlock(b, me, 0);
                    t.build.configureAny(config);
                    p = (LogicBuild)t.build;
                }
                case "copy" -> {
                    Vec2 at = spot(p.block.size, core.block.size + 3, 20);
                    LogicBuild q = (LogicBuild)put(p.block, (int)at.x, (int)at.y);
                    q.updateCode(code);
                    p = q;
                }
            }
            theirs.add(p);
        }

        final Seq<Unit> parked = new Seq<>();
        final IntSet sent = new IntSet();
        final IntIntMap arrived = new IntIntMap();
        int sends;

        /** somebody else moves one of the free ones about, now near, now far */
        void friend(){
            Seq<Unit> l = me.data().units.select(u -> Haul.carrier(u.type) && u.controller() instanceof CommandAI);
            if(l.isEmpty()) return;
            Unit u = l.random(rand);
            float a = rand.random(360f), d = rand.random(8f, 60f) * 8;
            ((CommandAI)u.controller()).commandPosition(new Vec2(Mathf.clamp(core.x + Angles.trnsx(a, d), 0, world.unitWidth()), Mathf.clamp(core.y + Angles.trnsy(a, d), 0, world.unitHeight())));
            u.lastCommanded = "friend";
            sent.add(u.id);
            sends++;
        }
        final IntFloatMap hurt = new IntFloatMap();

        /** the enemy gun whose reach ends the nearest: tiles beyond its range */
        String edge(Unit u){
            float best = 9999;
            String s = "";
            for(var d : state.teams.present) if(d.team != me) for(Building b : d.buildings) if(b instanceof Turret.TurretBuild t && ((Turret)b.block).targetAir && t.hasAmmo()){
                float x = (u.dst(b) - t.range()) / 8;
                if(x < best){
                    best = x;
                    s = b.block.name + " " + b.team + " " + b.tile.x + "," + b.tile.y + " " + (int)x + " fire there " + (man == null ? "" : (int)new Blast.Fire(me, u.type).at(u.x, u.y));
                }
            }
            return s;
        }

        final ObjectMap<Building, int[]> before = new ObjectMap<>();
        long moved, gunSec, gunEmpty, workSec, workOut;
        ObjectIntMap<String> byItem = new ObjectIntMap<>();
        final ObjectMap<Building, float[]> each = new ObjectMap<>();

        String go() throws Exception{
            setup();
            arc.Events.on(mindustry.game.EventType.BlockDestroyEvent.class, e -> { if(e.tile.build != null && e.tile.build.team == me && i("each1", 0) == 1) System.err.println("t=" + tick / 60 + " lost " + e.tile.block().name + " at " + e.tile.x + "," + e.tile.y + " " + edge(UnitTypes.flare.create(me))); });
            if(i("deaths", 0) == 1) arc.Events.on(mindustry.game.EventType.UnitDestroyEvent.class, e -> { if(e.unit.team == me) System.err.println("t=" + tick / 60 + " " + e.unit.type.name + " of " + e.unit.team + " died at " + e.unit.tileX() + "," + e.unit.tileY() + " core " + core.tile.x + "," + core.tile.y + " by " + Groups.bullet.count(z -> z.team != e.unit.team && z.within(e.unit, 80)) + " bullets, guns near " + Groups.build.count(z -> z.team != e.unit.team && z instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild t && t.hasAmmo() && t.within(e.unit, t.range())) + " over the edge " + edge(e.unit) + " health " + e.unit.health + " enemies " + Groups.unit.count(u -> u.team != me) + " their buildings " + state.teams.present.sum(t -> t.team == me ? 0 : t.buildings.size) + " " + state.teams.present.toString(",", t -> t.team + ":" + t.buildings.size)); });
            if(i("hawk", 0) > 0) for(int k = 0; k < i("hawk", 0); k++){
                Vec2 at = spot(1, core.block.size, 20);
                LogicBuild l = (LogicBuild)put(Blocks.microProcessor, (int)at.x, (int)at.y);
                l.updateCode("ubind @flare\nucontrol move " + (core.tile.x + 30) + " " + core.tile.y + " 0 0 0\nwait 1");
            }
            if(o.containsKey("print")){
                mindustry.game.Schematic sc = Schematics.read(new Fi(s("print", "")));
                Vec2 at = spot(6, core.block.size, 25);
                for(var t : sc.tiles){
                    world.tile((int)at.x + t.x, (int)at.y + t.y).setBlock(t.block, me, t.rotation);
                    Building b = world.build((int)at.x + t.x, (int)at.y + t.y);
                    if(t.config != null) b.configureAny(t.config);
                    if(b.block == Blocks.overdriveDome) System.err.println("dome of the blueprint at " + b.tile.x + "," + b.tile.y);
                }
            }
            ObjectIntMap<String> holders = new ObjectIntMap<>();
            int secs = i("secs", 180), warm = i("warm", 30);
            int on = i("on", 20), off = i("off", 20);
            for(tick = 0; tick < secs * 60; tick++){
                for(Unit u : dummies){
                    u.health = u.maxHealth;
                    u.vel.setZero();
                    //targets come and go, so guns fire in bursts
                    boolean show = off == 0 || tick / 60 % (on + off) < on;
                    if(show && !u.isAdded()) u.add();
                    else if(!show && u.isAdded()) u.remove();
                }
                for(Building b : machines){
                    if(b instanceof GenericCrafter.GenericCrafterBuild && ((GenericCrafter)b.block).outputItems != null) for(var s : ((GenericCrafter)b.block).outputItems) if(b.items.get(s.item) > 0 && !Structs.contains(b.block.nonOptionalConsumers, c -> c instanceof ConsumeItems q && Structs.contains(q.items, z -> z.item == s.item))) b.items.set(s.item, 0);
                    if(b.liquids != null){
                        for(var l : content.liquids()) if(b.block.consumesLiquid(l)) b.liquids.set(l, b.block.liquidCapacity);
                        if(b.block instanceof GenericCrafter g && g.outputLiquids != null) for(var l : g.outputLiquids) b.liquids.set(l.liquid, 0);
                    }
                }
                for(var it : content.items()) if(core.items.get(it) < core.storageCapacity * f("stock", 0.8f)) core.items.set(it, (int)(core.storageCapacity * f("stock", 0.8f)));
                if(tick % 60 == 0){
                    think();
                    if(tick >= warm * 60) count();
                }
                //nothing of the test's own furniture may be shot away: it once lost its power that way
                if(power != null) power.health = power.maxHealth;
                for(Building b : machines) b.health = b.maxHealth;
                if(tick == 40 * 60 && o.containsKey("trick")) trick(s("trick", ""));
                if(tick == 600 && i("ways", 0) == 1){
                    Blast.Fire f = new Blast.Fire(me, UnitTypes.flare);
                    var fl = f.flood(core.x, core.y, UnitTypes.flare.speed);
                    for(Haul.Want w : look.wants(core, null, 10)) System.err.println("  " + w.b.block.name + " d " + (int)(w.b.dst(core) / 8) + " straight " + (int)f.line(core.x, core.y, w.b.x, w.b.y, 2.7f) + " around " + (int)fl.fire(w.b.x, w.b.y) + " at it " + (int)f.at(w.b.x, w.b.y));
                }
                for(LogicBuild b : procs) if(b.liquids != null) b.liquids.set(Liquids.cryofluid, b.block.liquidCapacity);
                if(hand != null) hand.tick();
                if(i("friend", 0) > 0 && tick % (60 * i("friend", 0)) == 30) friend();
                if(tick >= warm * 60) track();
                asyncCore.begin();
                logic.update();
                asyncCore.end();
                manners();
                if(tick % 60 == 0) for(Unit u : me.data().units) if(Haul.carrier(u.type)) holders.increment(u.controller() instanceof LogicAI l ? Haul.ours(l.controller) ? "ours" : "other@" + l.controller.tile.x + "," + l.controller.tile.y : "free");
                if(i("trace", 0) > 0 && tick % (60 * i("trace", 0)) == 0) System.err.println(frame());
            }
            return result() + (i("hawk", 0) > 0 || o.containsKey("print") || i("who2", 0) > 0 ? " seconds held " + holders : "") + (o.containsKey("trick") ? " THEIRS overwritten " + overwrote + " times, they still have their code " + theirs.first().code.length() + " chars, strays " + man.strays.size + " posts " + man.posts.toString(",", q -> q.x + ":" + q.y) + " theirs at " + theirs.first().tile.x + ":" + theirs.first().tile.y : "") + (sends > 0 ? " sent by a friend " + sends + " times" : "") + (stolen + flagged + orders > 0 ? " BAD MANNERS " + stories.toSeq() : "");
        }

        final IntMap<int[]> last = new IntMap<>();
        final IntMap<Item> lastItem = new IntMap<>();
        long delivered, returned, busy, idleT, flying, trips;
        int[] phase = new int[4];

        void track(){
            for(Unit u : me.data().units){
                if(!Haul.carrier(u.type)) continue;
                int[] l = last.get(u.id, () -> new int[1]);
                int n = u.stack.amount;
                if(n < l[0]){
                    if(u.within(core, core.block.size * 4 + 50)) returned += l[0] - n;
                    else{
                        delivered += l[0] - n;
                        trips++;
                    }
                }
                l[0] = n;
                boolean ours = u.controller() instanceof LogicAI;
                if(!ours) phase[0]++;
                else if(u.vel.len() < 0.4f) phase[n > 0 ? 2 : 1]++;
                else phase[3]++;
            }
        }

        void count(){
            for(Building b : guns){
                if(!b.isValid()) continue;
                boolean firing = i("off", 20) == 0 || tick / 60 % (i("on", 20) + i("off", 20)) < i("on", 20);
                if(!firing) continue;
                ItemTurret.ItemTurretBuild t = (ItemTurret.ItemTurretBuild)b;
                gunSec++;
                float[] e = each.get(b, () -> new float[2]);
                e[0]++;
                if(!t.hasAmmo()){
                    gunEmpty++;
                    e[1]++;
                }
            }
            for(Building b : machines){
                if(!b.isValid()) continue;
                workSec++;
                float[] e = each.get(b, () -> new float[2]);
                e[0]++;
                boolean out = false;
                for(Consume c : b.block.nonOptionalConsumers) if(c instanceof ConsumeItems && c.efficiency(b) <= 0) out = true;
                if(out){
                    workOut++;
                    e[1]++;
                }
            }
        }

        String frame(){
            StringBuilder s = new StringBuilder("t=" + tick / 60 + " state " + (man == null ? null : man.state) + " cache " + me.data().unitCache(content.unit(s("unit", "flare"))) + " types " + me.data().units.toString(",", q -> q.type.name) + " logic " + state.rules.logicUnitControl + " core " + me.core());
            for(Unit u : me.data().units) if(!u.spawnedByCore) s.append(" [").append((int)(u.x / 8)).append(',').append((int)(u.y / 8)).append(u.controller() instanceof LogicAI ? " L " : " - ").append(u.stack.amount > 0 ? u.stack.amount + u.item().name : "").append(Haul.free(u) || u.controller() instanceof LogicAI ? "" : " NOT FREE flag " + u.flag + " valid " + u.isValid() + (u.controller() instanceof CommandAI c ? " pos " + c.targetPos + " attack " + c.attackTarget + " queue " + c.commandQueue + " cmd " + c.command : u.controller() + "")).append(']');
            for(LogicBuild p : procs) s.append("\n   ").append(vars(p));
            return s.toString();
        }

        String vars(LogicBuild p){
            StringBuilder s = new StringBuilder();
            for(var v : p.executor.vars) if(v.name.matches("(u|P|J|D|b|q|i|p)\\d+|pick|best|rest|U|n")) s.append(v.name).append('=').append(v.isobj ? v.objval instanceof Building b ? b.block.name : v.objval : Strings.autoFixed((float)v.numval, 1)).append(' ');
            return s.toString();
        }

        String result(){
            StringBuilder worst = new StringBuilder();
            if(i("each1", 0) == 1) for(var e : each) worst.append("\n    ").append(e.key.block.name).append(" d=").append((int)(e.key.dst(core) / 8)).append(" ready ").append(Haul.ready(e.key)).append(" power ").append(e.key.power == null ? "-" : e.key.power.status + (e.key.power.links.size > 0 ? " linked " + (world.build(e.key.power.links.first()) == null ? "to nothing" : world.build(e.key.power.links.first()).block.name) : " no link")).append(" enabled ").append(e.key.enabled).append(" out ").append(pct((long)e.value[1], (long)e.value[0]));
            if(i("each1", 0) == 1) worst.append("\n  power source ").append(power == null ? "none" : power.block.name + " " + power.tile.x + "," + power.tile.y + " valid " + power.isValid() + " health " + power.health + " links " + power.power.links.size);
            return line + " => guns empty " + pct(gunEmpty, gunSec) + " machines out " + pct(workOut, workSec) + (made == null ? "" : " lines " + made.lines + " wants " + made.wants.size + " posts " + man.posts.size + " uploads " + uploads + " risky " + man.risky + " fallen " + man.fallen + (hand == null ? "" : " hand died " + hand.deaths) + " | min " + delivered * 60 / Math.max(1, i("secs", 180) - i("warm", 30)) + " items in " + trips * 60 / Math.max(1, i("secs", 180) - i("warm", 30)) + " drops, back " + returned * 60 / Math.max(1, i("secs", 180) - i("warm", 30)) + "; free/wait at core/wait at customer/fly " + share(phase)) + (man != null && man.state != null ? " STATE " + man.state : "") + worst;
        }

        static String share(int[] p){
            int t = Math.max(1, p[0] + p[1] + p[2] + p[3]);
            return p[0] * 100 / t + "/" + p[1] * 100 / t + "/" + p[2] * 100 / t + "/" + p[3] * 100 / t + "%";
        }

        static String pct(long a, long b){
            return b == 0 ? "-" : Strings.autoFixed(100f * a / b, 1) + "%";
        }
    }

    /** The client's own unit, as the mod flies it today: one errand at a time, 220 px reach, half a second between puts. */
    static class Hand{
        final Run r;
        Unit u;
        Building to;
        Item item;
        int amount, wait, deaths;
        boolean loaded;

        Hand(Run r){
            this.r = r;
            UnitType t = ((mindustry.world.blocks.storage.CoreBlock)r.core.block).unitType;
            u = t.create(r.me);
            u.set(r.core.x, r.core.y);
            u.controller(new AIController());
            u.add();
        }

        void tick(){
            if(wait-- > 0) return;
            if(!u.isValid()){
                //shot down: the core makes a new one
                deaths++;
                u = u.type.create(r.me);
                u.set(r.core.x, r.core.y);
                u.controller(new AIController());
                u.add();
                loaded = false;
                to = null;
                wait = 120;
                return;
            }
            if(to != null && !to.isValid()) to = null;
            if(to == null){
                float best = 0.45f;
                for(var w : r.man != null ? r.man.unsafe : r.look.wants(r.core, r.served, 9999)){
                    int room = w.b.acceptStack(w.item, 999, u), have = w.b.items == null ? 0 : w.b.items.get(w.item);
                    if(w.b instanceof ItemTurret.ItemTurretBuild t){
                        have = t.totalAmmo;
                        room = have * 2 > ((ItemTurret)t.block).maxAmmo ? 0 : Math.max(room, 1);
                    }
                    if(room <= 0) continue;
                    float share = room / (float)(room + have);
                    if(share > best){
                        best = share;
                        to = w.b;
                        item = w.item;
                        amount = Math.min(room, u.type.itemCapacity);
                    }
                }
                if(to != null) r.served.add(to.tile.x + "," + to.tile.y + ":" + item.name);
                loaded = false;
                if(to == null){
                    wait = 10;
                    return;
                }
            }
            Building goal = loaded ? to : r.core;
            if(!u.within(goal, itemTransferRange * 0.9f)){
                Vec2 v = new Vec2(goal.x - u.x, goal.y - u.y);
                u.movePref(v.limit(u.speed()));
                return;
            }
            if(!loaded){
                r.core.items.remove(item, amount);
                u.stack.set(item, amount);
                loaded = true;
                wait = 15;
            }else{
                int n = to.acceptStack(item, u.stack.amount, u);
                if(n > 0) to.handleStack(item, n, u);
                u.clearItem();
                to = null;
                wait = 30;
            }
        }
    }
}
