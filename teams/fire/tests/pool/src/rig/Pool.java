package rig;

import arc.*;
import arc.files.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import claudectl.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.maps.Map;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * The fire algorithms on real maps. do=snap|crash|watch|fire maps=(file list or a list with @) and see each mode below.
 * snap: loads a map, makes the side with the most buildings ours, lets it run and keeps the result in snap/, so that later runs start there at once.
 */
public class Pool{
    static ObjectMap<String, String> arg = new ObjectMap<>();
    static int n(String k, int d){ return arg.containsKey(k) ? Integer.parseInt(arg.get(k)) : d; }
    static Team us, forced;
    static int lost; static boolean counting; static float cost;
    static Lifeline life; static Douse douse; static Hold hold; static Firewatch watch; static Algo crew;
    static final String home = "/home/user/w/pool/";

    public static void main(String[] a) throws Exception{
        for(String s : a) arg.put(s.substring(0, s.indexOf('=')), s.substring(s.indexOf('=') + 1));
        Rig.boot("/tmp/pool-" + ProcessHandle.current().pid());
        Events.on(BlockDestroyEvent.class, e -> { if(counting && e.tile.team() == us){ lost++; for(ItemStack s : e.tile.block().requirements) cost += s.amount * s.item.cost; if(n("v", 0) > 1) System.out.println("    t" + (int)state.tick + " lost " + e.tile.block().name + " " + e.tile.x + "," + e.tile.y); } });
        life = new Lifeline(); douse = new Douse(); hold = new Hold(); watch = new Firewatch(); crew = Peek.crew();
        Seq<String> files = new Seq<>();
        for(String s : arg.get("maps", "").split(",")) if(s.startsWith("@")) for(String l : new Fi(s.substring(1)).readString().split("\n")){ if(!l.isBlank()) files.add(l.trim()); } else if(!s.isEmpty()) files.add(s);
        int from = n("from", 0), step = n("step", 1);
        long end = System.nanoTime() + n("wall", 100000) * 1_000_000_000L;
        for(int i = from; i < files.size; i += step){
            if(System.nanoTime() > end){ System.out.println("STOPPED before " + i); break; }
            String f = files.get(i);
            try{
                switch(arg.get("do", "snap")){
                    case "snap" -> snap(f);
                    case "crash" -> crash(f);
                    case "watch" -> guard(f);
                    case "fire" -> fire(f);
                    case "why" -> { back(f); me(); String[] q = arg.get("at").split("x"); int x = Integer.parseInt(q[0]), y = Integer.parseInt(q[1]); System.out.println(why(x, y) + "\n" + look(x, y, n("look", 28), null)); }
                }
            }catch(Throwable t){
                System.out.println(name(f) + "\tFAILED " + t);
                if(n("v", 0) > 0) t.printStackTrace(System.out);
            }
            System.out.flush();
        }
        System.exit(0);
    }

    /** by name, because the set of classes with the old algorithms doesn't have it */
    static String why(int x, int y) throws Exception{ return (String)Class.forName("claudectl.Why").getMethod("why", int.class, int.class).invoke(null, x, y); }

    static String name(String f){
        String s = f.substring(f.lastIndexOf('/') + 1).replace(".msav", "");
        return f.contains("/hidden/") ? "hidden-" + s : f.contains("/pool/maps/") ? "c-" + s : s;
    }
    /** a plus after the name: the core has enough of everything, whatever the save says */
    static Fi kept(String f){ return new Fi(home + "snap/" + name(f).replace("+", "") + ".msav"); }

    // ---- loading ----

    static void load(String f) throws Exception{
        //the enemy base on that map is bigger than tonight's
        forced = f.equals("base") ? Team.sharded : null;
        if(f.equals("base")){ base(); return; }
        Fi file = new Fi(f);
        boolean save = f.contains("sector-") || f.endsWith("/17.msav");
        if(save) SaveIO.load(file);
        else{
            Map map = MapIO.createMap(file, true);
            world.loadMap(map, map.applyRules(Gamemode.survival));
            if(state.map != map) throw new RuntimeException("didn't load");
            state.rules = map.applyRules(Gamemode.survival);
            Events.fire(new RulesLoadEvent(state.rules));
        }
        tame();
        if(save) state.set(GameState_playing()); else{ logic.play(); tame(); }
    }
    static mindustry.core.GameState.State GameState_playing(){ return mindustry.core.GameState.State.playing; }

    /** no waves, no end, no gifts; everything else as the map wants it */
    static void tame(){
        Rules r = state.rules;
        r.sector = null;
        r.waves = r.waveTimer = r.attackMode = r.canGameOver = r.pvp = false;
        r.winWave = 0;
        r.infiniteResources = r.instantBuild = false;
        r.weather.clear();
        r.objectives.clear();
        r.fog = r.staticFog = false;
        for(Team t : Team.all){
            Rules.TeamRule q = r.teams.get(t);
            q.cheat = q.fillItems = q.infiniteResources = q.buildAi = q.rtsAi = q.prebuildAi = false;
        }
        us = forced;
        if(us == null) for(Team t : Team.all) if(t != Team.derelict && t.core() != null && (us == null || t.data().buildings.size > us.data().buildings.size)) us = t;
        if(us == null) throw new RuntimeException("no core");
        r.defaultTeam = us;
        r.waveTeam = us == Team.crux ? Team.sharded : Team.crux;
        for(Unit u : Groups.unit.copy(new Seq<>())) if(u.team != us) u.remove();
        for(Bullet b : Groups.bullet.copy(new Seq<>())) b.remove();
    }

    /** the others stand there and do nothing: this is about fires, not about their guns */
    static void still(){
        for(Unit u : Groups.unit.copy(new Seq<>())) if(u.team != us) u.remove();
        stopAll(b -> b.team != us);
    }

    static void stock(){
        CoreBuild core = us.core();
        for(Item i : content.items()) if(!i.isHidden() && i.isOnPlanet(state.rules.planet) && i.flammability < 0.2f && core.items.get(i) < 4000) core.items.set(i, Math.min(core.storageCapacity * 2 / 3, 4000));
    }

    /** tonight's base on its map */
    static void base() throws Exception{
        String map = "/home/user/w/maps/maps/serpulo/littoralShipyard.msav";
        Map m = MapIO.createMap(new Fi(map), true);
        world.loadMap(m, m.applyRules(Gamemode.survival));
        state.rules = m.applyRules(Gamemode.survival);
        Seq<String[]> rows = new Seq<>();
        for(String l : new Fi(home + "tsv/base.tsv").readString("UTF-8").split("\n")) if(!l.startsWith("#") && !l.isBlank()) rows.add(l.split("\t", 5));
        rows.sort(r -> content.block(r[0]) instanceof CoreBlock ? 0 : 1);
        int bad = 0;
        for(String[] r : rows){
            Block b = content.block(r[0]);
            Tile t = world.tile(Integer.parseInt(r[1]), Integer.parseInt(r[2]));
            if(b == null || t == null){ bad++; continue; }
            t.setBlock(b, Team.sharded, Integer.parseInt(r[3]));
        }
        int off = 0;
        for(String[] r : rows){
            Building b = world.build(Integer.parseInt(r[1]), Integer.parseInt(r[2]));
            String c = r[4].trim();
            if(b == null || !b.block.name.equals(r[0])){ off++; continue; }
            if(c.equals("null")) continue;
            Object v = null;
            if(c.startsWith("{\"rel")){
                String[] p = c.replaceAll("[^0-9,-]", "").split(",");
                Point2[] l = new Point2[p.length / 2];
                for(int i = 0; i < l.length; i++) l[i] = new Point2(Integer.parseInt(p[i * 2]), Integer.parseInt(p[i * 2 + 1]));
                v = c.startsWith("{\"rels") ? l : l[0];
            }else if(c.startsWith("\"")){
                String s = c.substring(1, c.length() - 1);
                v = content.item(s) != null ? content.item(s) : content.liquid(s) != null ? content.liquid(s) : content.unit(s) != null ? content.unit(s) : content.block(s) != null ? content.block(s) : null;
            }
            if(v != null) b.configured(null, v);
        }
        state.rules.loadout = new Seq<>();
        tame(); logic.play(); tame();
        fill();
        if(n("v", 0) > 0) System.out.println("base: " + rows.size + " rows, " + bad + " unknown, " + off + " overbuilt, ours " + us + " " + us.data().buildings.size);
    }

    /** the print has no stocks: a factory at work has half of what it takes and a quarter of what it makes, batteries are charged */
    static void fill(){
        for(Building b : us.data().buildings){
            if(b instanceof CoreBuild) continue;
            if(b.items != null && !(b.block instanceof mindustry.world.blocks.distribution.Conveyor)) for(Item i : content.items()) if(b.block.consumesItem(i) && !(b.block instanceof mindustry.world.blocks.power.PowerGenerator && i.explosiveness > 0.3f)) b.items.set(i, Math.max(1, b.block.itemCapacity / 2));
            if(b.block instanceof mindustry.world.blocks.production.GenericCrafter c && b.items != null && c.outputItems != null) for(ItemStack i : c.outputItems) b.items.set(i.item, b.block.itemCapacity / 4);
            if(b.liquids != null) for(Liquid q : content.liquids()) if(b.block.consumesLiquid(q)) b.liquids.set(q, b.block.liquidCapacity / 2);
            if(b.power != null && b.block.consPower != null && b.block.consPower.buffered) b.power.status = 1f;
        }
    }

    static void run(int secs, double wall){
        long t = System.nanoTime();
        for(int i = 0; i < secs * 60 && (System.nanoTime() - t) / 1e9 < wall; i++) Rig.tick();
    }

    static Seq<Building> hot(){
        Seq<Building> l = us.data().buildings.select(b -> Peek.heat(b) >= 1f && !Peek.carrier(b));
        if(l.isEmpty()) l = us.data().buildings.select(b -> Peek.heat(b) >= 1f);
        return l.sort(b -> b.pos());
    }
    static String kinds(Seq<Building> l){
        ObjectIntMap<String> n = new ObjectIntMap<>();
        for(Building b : l) n.increment(b.block.name);
        Seq<String> k = n.keys().toSeq(); k.sort(s -> -n.get(s)); k.truncate(4);
        return k.map(s -> n.get(s) + " " + s).toString(", ");
    }

    static void snap(String f) throws Exception{
        if(kept(f).exists() && n("again", 0) == 0) return;
        long t = System.nanoTime();
        load(f);
        still();
        double took = (System.nanoTime() - t) / 1e9;
        //a real save shows what people really have
        boolean save = f.contains("sector-");
        if(!save) stock();
        int before = us.data().buildings.size;
        counting = n("v", 0) > 1;
        run(n("warm", 180), n("each", 40));
        counting = false;
        if(!save) stock();
        Seq<Building> hot = hot();
        int water = 0; for(Tile q : world.tiles) if(q.floor().liquidDrop == Liquids.water) water++;
        kept(f).parent().mkdirs();
        SaveIO.write(kept(f));
        System.out.println(name(f) + "\t" + world.width() + "x" + world.height() + "\t" + state.rules.planet + "\tours " + us + "\tbuildings " + before + "->" + us.data().buildings.size + "\twater " + String.format("%.1f", 100f * water / world.width() / world.height()) + "%\tfire " + (Peek.possible() ? "yes" : "no") + "\thot " + hot.size + " (" + kinds(hot) + ")\tticks " + (int)state.tick + "\tload " + String.format("%.1f", took) + "s all " + String.format("%.1f", (System.nanoTime() - t) / 1e9) + "s");
    }

    static void back(String f){
        SaveIO.load(kept(f));
        us = state.rules.defaultTeam;
        state.set(mindustry.core.GameState.State.playing);
        Seq<Fire> old = new Seq<>();
        Groups.all.each(e -> { if(e instanceof Fire q) old.add(q); });
        for(Fire q : old) q.remove();
        Vars_player(null);
        still();
        open();
        if(f.endsWith("+")) stock();
        counting = false; lost = 0; cost = 0;
    }
    static void Vars_player(Player p){ mindustry.Vars.player = p; }

    static void me(){
        CoreBuild core = us.core();
        Me.join(((CoreBlock)core.block).unitType, core.x, core.y, us);
    }
    static void polys(int k, UnitType type){
        CoreBuild core = us.core();
        for(int i = 0; i < k; i++){
            Unit u = type.create(us);
            u.set(core.x + Mathf.range(30f), core.y + Mathf.range(30f)); u.add();
            ((CommandAI)u.controller()).command(UnitCommand.rebuildCommand);
        }
    }

    // ---- 1: no exceptions, no freezes ----

    static boolean warmed;
    /** the first calls pay for class loading and slow byte code; a real game pays that once */
    static void warmUp(){
        if(warmed) return;
        warmed = true;
        for(int k = 0; k < 3; k++){
            Rig.blank(170, 150, Blocks.darksandTaintedWater, 7 + k);
            us = Team.sharded;
            Building core = Rig.put(Blocks.coreFoundation, 114, 69, 0);
            Rig.play();
            for(var i : content.items()) core.items.set(i, i.flammability > 0.2f ? 0 : 4000);
            Plant.build(60, 60);
            Me.join(UnitTypes.beta, core.x, core.y);
            Peek.set(life, douse, hold, watch, crew);
            for(int i = 0; i < 60 * 60; i++) step(true);
            for(int i = 0; i < 40; i++) Fires.create(world.tile(60 + Mathf.random(17), 60 + Mathf.random(17)));
            for(int i = 0; i < 30 * 60; i++) step(true);
        }
        Peek.slow.clear();
    }

    static void step(boolean ours){
        Rig.tick();
        if(!ours) return;
        Peek.tick();
        Me.tick();
    }

    static void crash(String f) throws Exception{
        warmUp();
        back(f);
        Mathf.rand.setSeed(n("seed", 5));
        me();
        if(n("live", 0) == 0) stopAll(b -> !(b instanceof CoreBuild));
        Peek.sample1();
        Peek.set(life, douse, hold, watch, crew);
        long wall = System.nanoTime();
        Peek.clock();
        int t1 = 0, t2 = 0;
        //the algorithms run at every tick of theirs, but on the biggest maps the game itself is too slow for a full minute
        for(; t1 < 3600 && (System.nanoTime() - wall) / 1e9 < n("each", 12); t1++) step(true);
        String quiet = Peek.times(); long avg1 = Peek.sum / Math.max(1, Peek.runs), worst1 = Peek.worst;
        Seq<String> slow = Peek.slow.copy();
        Peek.clock();
        Seq<Building> all = us.data().buildings.copy().sort(b -> b.pos());
        int lit = 0;
        for(int i = 0; i < 30 && all.any(); i++){ Fires.create(all.random().tile); }
        lit = Main.fires();
        wall = System.nanoTime();
        for(; t2 < 3600 && (System.nanoTime() - wall) / 1e9 < n("each", 12); t2++) step(true);
        long avg2 = Peek.sum / Math.max(1, Peek.runs), worst2 = Peek.worst;
        slow.addAll(Peek.slow);
        System.out.println(name(f) + "\t" + world.width() + "x" + world.height() + "\tb " + all.size + "\tidle avg/worst us " + avg1 / 1000 + "/" + worst1 / 1000 + "\tfire avg/worst us " + avg2 / 1000 + "/" + worst2 / 1000 + "\tticks " + t1 + "+" + t2 + "\tlit " + lit + "\terrors " + Peek.thrown.size + "\t[avg/worst/first us] idle: " + quiet + " | fire: " + Peek.times());
        for(var e : Peek.thrown) System.out.println("   THROWN " + e.value + "x " + e.key);
        Peek.thrown.clear();
        for(String s : slow) System.out.println("   SLOW " + s);
        Peek.clock();
    }

    // ---- 2: what the watch asks for while nothing burns ----

    static class Ask{
        String key, block; int x, y, size; double at, up = -1; float cost; boolean wet, dry; String checks = "", what; Seq<mindustry.entities.units.BuildPlan> plans;
    }

    /** what is wrong with a place, by rules that a person would go by */
    static String judge(Seq<mindustry.entities.units.BuildPlan> plans){
        StringBuilder s = new StringBuilder();
        for(var p : plans){
            int lo = -(p.block.size - 1) / 2, hi = p.block.size / 2; boolean ore = false, core = false, end = false, side = false;
            for(int x = p.x + lo; x <= p.x + hi; x++) for(int y = p.y + lo; y <= p.y + hi; y++){
                Tile t = world.tile(x, y);
                if(t != null && t.overlay().itemDrop != null && t.floor().liquidDrop == null) ore = true;
            }
            for(Point2 e : Edges.getEdges(p.block.size)){
                Building b = world.build(p.x + e.x, p.y + e.y);
                if(b == null || b.team != us) continue;
                if(b instanceof CoreBuild) core = true;
                boolean belt = b.block instanceof mindustry.world.blocks.distribution.Conveyor || b.block instanceof mindustry.world.blocks.distribution.Duct;
                if(belt && b.front() == null){ int fx = b.tile.x + Geometry.d4x(b.rotation), fy = b.tile.y + Geometry.d4y(b.rotation); if(fx >= p.x + lo && fx <= p.x + hi && fy >= p.y + lo && fy <= p.y + hi) end = true; }
                if(b.block instanceof mindustry.world.blocks.production.Drill || b.block instanceof mindustry.world.blocks.production.GenericCrafter) side = true;
            }
            if(ore) s.append(p.block.name).append(" on ore; ");
            if(core) s.append(p.block.name).append(" at the core; ");
            if(end) s.append(p.block.name).append(" at a belt's end; ");
        }
        return s.toString();
    }

    static String look(int cx, int cy, int r, ObjectMap<Integer, Character> mark){
        StringBuilder s = new StringBuilder();
        for(int y = cy + r; y >= cy - r; y--){
            s.append("      ");
            for(int x = cx - r; x <= cx + r; x++){
                Tile t = world.tile(x, y);
                char c;
                if(t == null) c = ' ';
                else if(mark != null && mark.containsKey(x + y * world.width())) c = mark.get(x + y * world.width());
                else if(t.build != null){
                    Block b = t.build.block;
                    c = b instanceof mindustry.world.blocks.distribution.Conveyor || b instanceof mindustry.world.blocks.distribution.Duct || b instanceof mindustry.world.blocks.liquid.Conduit ? ">^<v".charAt(t.build.rotation) : b instanceof CoreBlock ? '@' : Peek.heat(t.build) >= 1f ? 'F' : b instanceof mindustry.world.blocks.liquid.LiquidRouter || b.name.contains("conduit") ? 'l' : Character.toLowerCase(b.name.charAt(0));
                }else if(!t.block().isAir() && !t.block().alwaysReplace) c = '#';
                else if(t.floor().liquidDrop != null) c = t.floor().liquidDrop == Liquids.water ? t.floor().isDeep() ? '≈' : '~' : '%';
                else c = t.overlay().itemDrop != null ? '*' : '.';
                s.append(c);
            }
            s.append('\n');
        }
        return s.toString();
    }

    static Fi watched(String f){ return new Fi(home + "snap/" + name(f) + ".watch.msav"); }

    static void guard(String f) throws Exception{
        back(f);
        if(us.data().buildings.size < n("least", 1)) return;
        Mathf.rand.setSeed(n("seed", 5));
        me();
        //goods stand still, water and power go on: the big maps are too slow for three minutes otherwise
        if(n("live", 0) == 0) stopAll(b -> !(b instanceof CoreBuild) && !b.block.outputsLiquid && !(b.block instanceof mindustry.world.blocks.liquid.LiquidRouter) && !(b.block instanceof mindustry.world.blocks.defense.turrets.LiquidTurret));
        if(n("polys", 0) > 0) polys(n("polys", 0), UnitTypes.poly);
        Peek.set(life, douse, hold, watch, crew);
        CoreBuild core = us.core();
        IntIntMap before = new IntIntMap();
        ItemModuleCopy had = new ItemModuleCopy(core);
        ObjectMap<String, Ask> asks = new OrderedMap<>();
        StringBuilder curve = new StringBuilder();
        int start = turrets(), minutes = n("mins", 3);
        counting = true;
        for(int i = 0; i < minutes * 3600; i++){
            step(true);
            if(i % 20 == 0) for(Board.Need q : Peek.needs("fireguard")) if(q.kind == Board.Kind.BUILD && !asks.containsKey(q.key)){
                Ask k = new Ask(); k.key = q.key; k.x = q.x; k.y = q.y; k.at = state.tick; k.size = q.plans.size; k.what = q.what; k.plans = q.plans.copy(); k.checks = judge(q.plans);
                for(var p : q.plans) for(ItemStack t : p.block.requirements){ float have = Math.max(had.get(t.item), 1); k.cost = Math.max(k.cost, 0); costs.increment(t.item, 0, t.amount * state.rules.buildCostMultiplier); }
                ObjectMap<Integer, Character> m = new ObjectMap<>();
                for(var p : q.plans) for(int x = p.x - (p.block.size - 1) / 2; x <= p.x + p.block.size / 2; x++) for(int y = p.y - (p.block.size - 1) / 2; y <= p.y + p.block.size / 2; y++) m.put(x + y * world.width(), p.block.size > 1 ? 'W' : p.block instanceof mindustry.world.blocks.production.Pump ? 'P' : 'o');
                k.block = q.what.split(" ")[0];
                asks.put(q.key, k);
                if(n("look", 0) > 0) System.out.println("   ask " + k.key + " " + k.what + " pieces " + k.size + " " + k.checks + " because " + Peek.last("fireguard") + "\n" + look(q.x, q.y, n("look", 0), m));
            }
            if(i % 60 == 0) for(Ask k : asks.values()){
                Building b = world.build(k.x, k.y);
                if(k.up < 0 && b != null && b.block.name.equals(k.block)) k.up = state.tick;
                if(k.up >= 0 && !k.wet && !k.dry && state.tick - k.up >= 60 * 20){ if(b != null && b.liquids != null && b.liquids.currentAmount() > 0.1f) k.wet = true; else{ k.dry = true; if(n("look", 0) > 0) for(var p : k.plans){ Building q = world.build(p.x, p.y); System.out.println("     dry " + k.key + ": " + p.block.name + "@" + p.x + "," + p.y + " r" + p.rotation + (p.config == null ? "" : " to " + p.config) + " is " + (q == null ? "gone" : q.block.name + (q.liquids == null ? "" : " " + q.liquids.current() + " " + q.liquids.currentAmount()))); } } }
            }
            if(i % 3600 == 3599) curve.append(turrets() - start).append(i == minutes * 3600 - 1 ? "" : ",");
        }
        int up = 0, wet = 0, dry = 0; StringBuilder bad = new StringBuilder();
        for(Ask k : asks.values()){ if(k.up >= 0) up++; if(k.wet) wet++; if(k.dry){ dry++; bad.append("\n   DRY ").append(k.key); } if(!k.checks.isEmpty()) bad.append("\n   CHECK ").append(k.key).append(" ").append(k.checks); }
        float share = 0; String of = "";
        for(var e : costs) if(e.value / Math.max(had.get(e.key), 1) > share){ share = e.value / Math.max(had.get(e.key), 1); of = e.key.name; }
        costs.clear();
        System.out.println(name(f) + "\tbuildings " + us.data().buildings.size + "\t" + Peek.lineOf("fireguard") + "\tasked " + asks.size + " up " + up + " wet " + wet + " dry " + dry + "\tshare of stock " + (int)(share * 100) + "% " + of + "\tnew turrets per minute " + curve + "\terrors " + Peek.errors() + bad);
        if(n("d", 0) > 0) System.out.println(Peek.diary(n("d", 0)));
        if(n("keep", 0) > 0){
            player.unit().remove();
            Vars_player(null);
            SaveIO.write(watched(f));
        }
    }
    static ObjectFloatMap<Item> costs = new ObjectFloatMap<>();
    static class ItemModuleCopy{
        final int[] n;
        ItemModuleCopy(CoreBuild c){ n = new int[content.items().size]; for(Item i : content.items()) n[i.id] = c.items.get(i); }
        int get(Item i){ return n[i.id]; }
    }
    static int turrets(){
        int k = 0;
        for(Block b : content.blocks()) if(b instanceof mindustry.world.blocks.defense.turrets.LiquidTurret t && t.extinguish) k += us.data().getBuildings(b).size;
        return k;
    }

    // ---- 3: fires, default against ours ----

    /** mode=none|ours|watch, seeds=5 first=0 secs=90 lit=4 polys=0 near=0 (tiles around the fire that keep running, 0 = the whole map) */
    static void fire(String f) throws Exception{
        String mode = arg.get("mode", "ours");
        IntSeq outs = new IntSeq(), losses = new IntSeq(), costl = new IntSeq();
        int first = n("first", 0), secs = n("secs", 90);
        StringBuilder each = new StringBuilder();
        double wall = System.nanoTime();
        String info = "";
        for(int s = first; s < first + n("seeds", 5); s++){
            //the same building burns in all modes: chosen from the state before anybody did anything
            back(f);
            Seq<Building> hot = hot();
            if(hot.isEmpty()){ System.out.println(name(f) + "\t" + mode + "\tnothing hot"); return; }
            Mathf.rand.setSeed(100 + s);
            Building b = hot.random();
            int at = b.pos(); String what = b.block.name;
            info = world.width() + "x" + world.height() + "\tb " + us.data().buildings.size + "\thot " + hot.size;
            if(mode.equals("watch")) back2(f);
            if(n("near", 0) > 0) freeze(at, n("near", 0));
            Mathf.rand.setSeed(100 + s);
            if(!mode.equals("none")){
                me();
                if(mode.equals("watch")) Peek.set(life, douse, hold, watch, crew);
                else Peek.set(life, douse, hold, crew);
            }
            polys(n("polys", 0), UnitTypes.poly);
            for(int i = 0; i < 300; i++) step(!mode.equals("none"));
            Mathf.rand.setSeed(100 + s);
            int from = Peek.entries();
            counting = true;
            b = world.build(at);
            if(b != null){
                Seq<Tile> l = new Seq<>();
                b.tile.getLinkedTiles(l::add);
                if(n("kill", 0) == 1){ b.kill(); }
                else{ l.shuffle(); for(int i = 0; i < Math.min(l.size, n("lit", 4)); i++) Fires.create(l.get(i)); }
            }
            int out = -1; StringBuilder line = new StringBuilder(); int most = 0;
            for(int i = 0; i < secs * 60; i++){
                step(!mode.equals("none"));
                if(n("trace", 0) > 0 && i % (60 * n("trace", 0)) == 0 && !mode.equals("none") && !player.dead()){
                    Unit u = player.unit(); var p = u.buildPlan(); Building k = p == null ? null : world.build(p.x, p.y);
                    System.out.println("    t" + (int)state.tick + " me " + u.tileX() + "," + u.tileY() + " plans " + u.plans.size + (p == null ? "" : " first " + p.block + "@" + p.x + "," + p.y + " stuck " + p.stuck + " progress " + p.progress + " there " + (k == null ? "-" : k.block + " " + k.team) + " valid " + mindustry.world.Build.validPlace(p.block, us, p.x, p.y, p.rotation) + " burns " + Fires.has(p.x, p.y)));
                }
                if(i % 60 == 0){
                    int q = Main.fires(); most = Math.max(most, q);
                    if(q > 0) out = -1; else if(out < 0) out = i / 60;
                    if(i % 600 == 0) line.append(" ").append(i / 60).append("s:").append(q).append("/").append(lost);
                }
            }
            outs.add(out < 0 ? secs + 1 : out); losses.add(lost); costl.add((int)cost);
            each.append(lost).append(s == first + n("seeds", 5) - 1 ? "" : ",");
            if(n("v", 0) > 0) System.out.println("  seed " + s + " " + what + "@" + Point2.x(at) + "," + Point2.y(at) + " out " + out + " lost " + lost + " most " + most + line);
            if(n("d", 0) > 0 && !mode.equals("none")) System.out.println(Peek.diary(Math.min(n("d", 0), Peek.entries() - from)));
            if(n("look", 0) > 0) System.out.println(look(Point2.x(at), Point2.y(at), n("look", 0), null));
        }
        System.out.println(name(f) + "\t" + mode + "\t" + info + "\tlost " + each + "\tmedian " + mid(losses) + " worst " + losses.peek() + "\tout " + mid(outs) + " worst " + outs.peek() + "\tcost " + mid(costl) + "\terrors " + (mode.equals("none") ? 0 : Peek.errors()) + "\twall " + (int)((System.nanoTime() - wall) / 1e9));
    }
    static int mid(IntSeq l){ l.sort(); return l.get(l.size / 2); }
    static void back2(String f){
        SaveIO.load(watched(f));
        us = state.rules.defaultTeam;
        state.set(mindustry.core.GameState.State.playing);
        counting = false; lost = 0; cost = 0;
        Vars_player(null);
        still();
        open();
    }
    /** campaign maps open up bit by bit, and the base that is ours here lies outside of the first bit */
    static void open(){ state.rules.limitMapArea = false; }
    /** far away nothing changes that matters to a fire here, and the game steps a lot faster */
    static void freeze(int at, int r){
        Building core = us.core();
        //a reactor whose coolant stands still would blow up and tell nothing about fires
        stopAll(b -> b != core && (b.block instanceof mindustry.world.blocks.power.NuclearReactor || b.block instanceof mindustry.world.blocks.power.VariableReactor || Math.max(Math.abs(b.tile.x - Point2.x(at)), Math.abs(b.tile.y - Point2.y(at))) > r));
    }
    /** they stand, burn and count, but do nothing any more */
    static void stopAll(arc.func.Boolf<Building> which){
        for(int i = Groups.build.size() - 1; i >= 0; i--){ Building b = Groups.build.index(i); if(which.get(b)) Groups.build.removeIndex(b, i); }
    }
}
