package arena;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.maps.Map;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.power.*;

import java.util.*;

import static mindustry.Vars.*;

/** 一场对战：摆场景、出兵、计分。 */
public class Battle{
    public final Scenario s; public final long seed; public final Policy policy; public final String variant;
    public Seq<TurretBuild> turrets = new Seq<>();
    public ObjectMap<Building, Item> feed = new ObjectMap<>();
    public ObjectMap<Building, Item> stock = new ObjectMap<>(); public ObjectMap<Building, Seq<Item>> multi = new ObjectMap<>();
    public ObjectMap<Building, Liquid> cool = new ObjectMap<>();
    public ObjectIntMap<String> used = new ObjectIntMap<>();
    public Building core, power;
    public int tick;
    public Rand rand;
    float coreDmg; float startHp, turretStartHp; int startBuilds;
    ObjectMap<Building, Float> hp0 = new ObjectMap<>();
    int spawned, killed; float spawnedHp;
    IntSet leaked = new IntSet(); float leakedHp;
    IntSet enemyIds = new IntSet();
    int nextWave = 0; Seq<Pending> pend = new Seq<>();
    double enemySeconds, enemyHpSeconds;
    int coreDeadAt = -1, clearAt = -1, lastSpawnTick = 0;
    public int genWave = 0, reached = 0;
    float feedEvery = 20;
    public boolean feedOn = true;
    public static StringBuilder trace = null;

    static class Pending{ float time; Scenario.Wave w; int amount; UnitType type; float shield; StatusEffect effect; }
    static class Gen{ Seq<SpawnGroup> groups; int from, to; float every, start; float mult; int next; }
    Seq<Gen> gens = new Seq<>();
    static int tileDirty = 0;

    static{
        Events.on(TileChangeEvent.class, e -> tileDirty = 2);
    }

    public Battle(Scenario s, long seed, String variant, Policy policy){
        this.s = s; this.seed = seed; this.policy = policy; this.variant = variant;
    }

    static int in(String v){ return Math.round(Float.parseFloat(v)); }

    public void setup(){
        logic.reset();
        Mathf.rand.setSeed(seed * 7919 + 17);
        rand = new Rand(seed * 104729 + 3);
        Rules r = new Rules();
        r.waves = true; r.waveTimer = false; r.canGameOver = false; r.waveTeam = Team.crux; r.defaultTeam = Team.sharded;
        r.dropZoneRadius = 0f; r.enemyCoreBuildRadius = 0; r.unitCap = 9999; r.disableUnitCap = true; r.fire = true; r.fog = false;
        r.loadout = ItemStack.list(); r.ghostBlocks = false; r.derelictRepair = false;
        if(s.map != null){
            Map m;
            try{ m = mindustry.io.MapIO.createMap(Core.files.absolute(s.map), true); }catch(Exception e){ throw new RuntimeException(e); }
            r = m.applyRules(Gamemode.survival); Rules mr = r; //血量倍数、弹药规则这些照图自己的
            r.waves = true; r.waveTimer = false; r.canGameOver = false; r.fog = false; r.disableUnitCap = true; r.unitCap = 9999; r.ghostBlocks = false; r.waitEnemies = false; r.winWave = 0; r.attackMode = false;
            if(s.mapWaves == null) r.spawns = new Seq<>();
            world.loadMap(m, r); r = state.rules; r.canGameOver = false; r.waveTimer = false; r.fog = false; r.objectives.clear(); r.disableWorldProcessors = true;
        }else{
            Block floor = content.block(s.floor), wall = content.block(s.wall);
            state.rules = r;
            world.loadGenerator(s.width, s.height, tiles -> {
                for(int x = 0; x < s.width; x++) for(int y = 0; y < s.height; y++) tiles.set(x, y, new Tile(x, y, floor, Blocks.air, Blocks.air));
                for(String[] t : s.cmds){
                    if(t[0].equals("rock") || t[0].equals("ground")) for(int x = in(t[1]); x <= in(t[3]); x++) for(int y = in(t[2]); y <= in(t[4]); y++){
                        Tile tl = tiles.get(x, y); if(tl == null) continue;
                        if(t[0].equals("rock")) tl.setBlock(wall); else tl.setFloor(content.block(t[5]).asFloor());
                    }
                }
                if(s.spawnX >= 0) tiles.get(s.spawnX, s.spawnY).setOverlay(Blocks.spawn);
                for(String[] t : s.cmds) if(t[0].equals("core")) tiles.get(in(t[2]), in(t[3])).setBlock(content.block(t[1].startsWith("core") ? t[1] : "core-" + t[1]), Team.sharded, 0);
            });
        }
        state.rules = r;
        for(String[] t : s.cmds) if(t[0].equals("core")){
            if(s.map != null) place(content.block(t[1].startsWith("core") ? t[1] : "core-" + t[1]), in(t[2]), in(t[3]), 0);
            core = world.build(in(t[2]), in(t[3]));
        }
        if(core == null) core = Team.sharded.core();
        logic.play();
        state.rules.canGameOver = false;
        for(String[] t : s.cmds) build(t);
        if(s.auto != null) auto(kv(s.auto, 1));
        if(s.mapWaves != null){ var kv = kv(s.mapWaves, 1); mw = in(kv.get("from", "20")); mwEnd = mw + in(kv.get("count", "4")); mwEvery = in(kv.get("every", "30")) * 60; lastSpawnTick = 60 + (mwEnd - mw - 1) * mwEvery; }
        //供电：一个电源连上所有要电的
        Seq<Building> need = new Seq<>();
        Team.sharded.data().buildings.each(b -> { if(b.block.consumesPower && b.power != null) need.add(b); });
        if(need.any()){
            for(Building b : need) link(b);
        }
        for(String[] g : s.gens){
            Gen q = new Gen(); ObjectMap<String, String> kv = kv(g, 1);
            long gs = Long.parseLong(kv.get("seed", "" + seed));
            q.groups = Waves.generate(Float.parseFloat(kv.get("difficulty", "0.6")), new Rand(gs * 31 + 5), false, kv.get("air", "false").equals("true"), kv.get("naval", "false").equals("true"));
            q.from = in(kv.get("from", "20")); q.to = in(kv.get("to", "24")); q.every = Float.parseFloat(kv.get("every", "30")) * 60; q.start = Float.parseFloat(kv.get("start", "2")) * 60; q.mult = Float.parseFloat(kv.get("mult", "1"));
            q.next = q.from; gens.add(q);
        }
        for(var w : s.waves){ Pending p = new Pending(); p.w = w; p.time = w.time * 60; p.amount = w.amount; p.type = content.unit(w.unit); p.shield = w.shield; if(w.effect != null) p.effect = content.getByName(mindustry.ctype.ContentType.status, w.effect); if(p.type == null) throw new RuntimeException("no unit " + w.unit); pend.add(p); lastSpawnTick = Math.max(lastSpawnTick, (int)p.time); }
        for(var g : gens) lastSpawnTick = Math.max(lastSpawnTick, (int)(g.start + (g.to - g.from) * g.every));
        feedAll(true); used.clear();
        for(int i = 0; i < 3; i++){ pathNow(); step(false); Threads.sleep(40); } //寻路线程先把路算好
        policy.start(turrets, this);
        Team.sharded.data().buildings.each(b -> { startHp += b.health; startBuilds++; hp0.put(b, b.health); if(b instanceof TurretBuild) turretStartHp += b.health; });
        tick = 0;
    }

    public void link(Building b){
        if(power == null){ //核心旁边找一格空地放电源
            Tile best = null; for(Tile t : world.tiles) if(t.block() == Blocks.air && t.build == null && !t.within(core, 40) && (best == null || t.dst2(core) < best.dst2(core))) best = t;
            power = place(Blocks.powerSource, best.x, best.y, 0);
        }
        power.power.links.addUnique(b.pos()); b.power.links.addUnique(power.pos());
        power.power.graph.addGraph(b.power.graph);
    }

    public static ObjectMap<String, String> kv(String[] t, int from){
        ObjectMap<String, String> m = new ObjectMap<>();
        for(int i = from; i < t.length; i++){ int e = t[i].indexOf('='); if(e > 0) m.put(t[i].substring(0, e), t[i].substring(e + 1)); }
        return m;
    }

    public Building place(Block b, int x, int y, int rot){
        if(b == null) throw new RuntimeException("no block");
        world.tile(x, y).setBlock(b, Team.sharded, rot);
        return world.build(x, y);
    }

    int mw = -1, mwEnd, mwEvery; public int placed;
    /** 在核心和出兵点之间随便摆一片炮：同一个种子摆法一样 */
    void auto(ObjectMap<String, String> kv){
        core = Team.sharded.core(); if(core == null) throw new RuntimeException("图里没有我方核心");
        float tx = world.unitWidth() / 2f, ty = world.unitHeight() / 2f; Seq<Tile> sp = spawner.getSpawns(); if(sp.any()){ Tile z = sp.min(q -> q.dst2(core)); tx = z.worldx(); ty = z.worldy(); }
        //沿地面路线往外走一段，找到敌人真正会来的方向
        float ang = Angles.angle(core.x, core.y, tx, ty); if(sp.any()){ var f = pathfinder.getField(Team.crux, mindustry.ai.Pathfinder.costGround, mindustry.ai.Pathfinder.fieldCore); Tile z = sp.min(q -> q.dst2(core)); for(int i = 0; i < 4000 && z != null && !z.within(core, 8 * 20); i++){ Tile nx = pathfinder.getTargetTile(z, f); if(nx == null || nx == z) break; z = nx; } if(z != null && z.within(core, 8 * 24)) ang = core.angleTo(z); }
        String[] mix = kv.get("mix", "cyclone*5,salvo*5,spectre*2,ripple*3,scatter*3,lancer*4").split(","); float dist = Float.parseFloat(kv.get("dist", "15")) * 8;
        Rand q = new Rand(seed * 31 + 7); Seq<Block> want = new Seq<>(); for(String m : mix){ String[] a = m.split("\\*"); for(int i = 0; i < in(a[1]); i++) want.add(content.block(a[0])); }
        //plant=n：核心旁边放 n 座硅炉和 n 台火力发电机。只会打设施的飞机（星辉、天垠）看不到目标就停在出生点，仗打不起来
        for(int i = 0; i < in(kv.get("plant", "0")) * 2; i++){ Block b = content.block(i % 2 == 0 ? "silicon-smelter" : "combustion-generator"); for(int tr = 0; tr < 400; tr++){ float d = 7 * 8 + q.random(5f) * 8 + tr * 0.1f, a = q.random(360f); int x = World.toTile(core.x + Angles.trnsx(a, d)), y = World.toTile(core.y + Angles.trnsy(a, d)); if(!mindustry.world.Build.validPlace(b, Team.sharded, x, y, 0, false)) continue; stock.put(place(b, x, y, 0), content.item("coal")); break; } }
        ObjectMap<String, String> am = ObjectMap.of("cyclone", kv.get("cyclone", "metaglass"), "salvo", kv.get("salvo", "graphite"), "spectre", kv.get("spectre", "graphite"), "ripple", kv.get("ripple", "graphite"), "scatter", "metaglass", "fuse", "titanium", "swarmer", "pyratite", "duo", "graphite", "hail", "graphite", "foreshadow", "surge-alloy");
        for(Block b : want) for(int tr = 0; tr < 400; tr++){
            float a = ang + q.range(35f + tr * 0.2f), d = dist + q.range(5f + tr * 0.03f) * 8; int x = World.toTile(core.x + Angles.trnsx(a, d)), y = World.toTile(core.y + Angles.trnsy(a, d));
            if(!mindustry.world.Build.validPlace(b, Team.sharded, x, y, 0, false)) continue;
            boolean gap = true; int o = (b.size - 1) / 2; for(int dx = -1; dx <= b.size; dx++) for(int dy = -1; dy <= b.size; dy++){ Tile z = world.tile(x + dx - o, y + dy - o); if(z == null || z.build != null) gap = false; } if(!gap) continue;
            Building bu = place(b, x, y, 0); if(am.containsKey(b.name) && b instanceof ItemTurret) feed.put(bu, content.item(am.get(b.name))); if(bu instanceof TurretBuild tb) turrets.add(tb); placed++; break;
        }
    }

    void build(String[] t){
        switch(t[0]){
            case "build" -> one(t, in(t[2]), in(t[3])); //build 块 x y [rot=] [ammo=] [coolant=]
            case "row" -> { for(int i = 0; i < in(t[6]); i++) one(t, in(t[2]) + in(t[4]) * i, in(t[3]) + in(t[5]) * i); } //row 块 x y dx dy 个数
            case "core", "rock", "ground" -> {}
            default -> throw new RuntimeException("场景里不认识：" + String.join(" ", t));
        }
    }

    void one(String[] t, int x, int y){
        var kv = kv(t, 1);
        Block b = content.block(t[1]);
        if(b == null) throw new RuntimeException("no block " + t[1]);
        Building bu = place(b, x, y, in(kv.get("rot", "0")));
        if(kv.containsKey("ammo")){ Item it = content.item(kv.get("ammo")); if(it == null) throw new RuntimeException("no item " + kv.get("ammo")); feed.put(bu, it); }
        if(kv.containsKey("items")) for(String q : kv.get("items").split("\\+")) multi.get(bu, Seq::new).add(content.item(q));
        if(kv.containsKey("coolant") && !kv.get("coolant").equals("none")) cool.put(bu, content.liquid(kv.get("coolant")));
        if(bu instanceof TurretBuild tb && !kv.get("mine", "yes").equals("no")) turrets.add(tb);
    }

    void feedAll(boolean first){
        for(var e : feed){
            Building b = e.key; if(!b.isValid()) continue;
            int n = 0;
            while(b.acceptItem(null, e.value) && n < 200){ b.handleItem(null, e.value); n++; }
            if(n > 0) used.increment(e.value.name, n);
        }
        for(var e : multi) if(e.key.isValid() && e.key.items != null) for(Item it : e.value) if(e.key.items.get(it) < 5) e.key.items.set(it, 10);
        for(var e : stock) if(e.key.isValid() && e.key.items != null && !e.key.items.has(e.value)) e.key.items.set(e.value, Math.max(1, e.key.getMaximumAccepted(e.value) / 2)); //里面有东西，敌方飞机才当它在用
    }

    void spawn(UnitType type, int amount, float shield, StatusEffect effect, int ax, int ay){
        float cx = (ax >= 0 ? ax : s.spawnX) * 8f, cy = (ay >= 0 ? ay : s.spawnY) * 8f;
        for(int i = 0; i < amount; i++){
            float d = Mathf.sqrt(i) * type.hitSize * 0.95f + rand.random(4f), a = i * 137.5f + rand.random(20f);
            float x = cx + Angles.trnsx(a, d), y = cy + Angles.trnsy(a, d) * (type.flying ? 1.6f : 1f);
            x = Mathf.clamp(x, 16, world.unitWidth() - 16); y = Mathf.clamp(y, 16, world.unitHeight() - 16);
            Unit u = type.create(Team.crux);
            u.set(x, y); u.rotation = 180; if(shield > 0) u.shield = shield; if(effect != null) u.apply(effect, 1e9f);
            u.add(); enemyIds.add(u.id); spawned++; spawnedHp += u.maxHealth + shield;
        }
    }

    static java.lang.reflect.Field lastRefresh;
    static void pathNow(){
        try{
            if(lastRefresh == null){ lastRefresh = mindustry.ai.Pathfinder.class.getDeclaredField("lastRefreshTime"); lastRefresh.setAccessible(true); }
            lastRefresh.setLong(pathfinder, 0L);
        }catch(Exception e){ throw new RuntimeException(e); }
    }
    static void step2wait(){ Threads.sleep(20); }

    void step(boolean count){
        asyncCore.begin();
        if(count) policy.tick();
        logic.update();
        asyncCore.end();
    }

    /** 走一个 tick，返回 false 表示打完了。 */
    public boolean advance(){
        for(int i = 0; i < pend.size; i++){
            Pending p = pend.get(i);
            if(p.time <= tick){ spawn(p.type, p.amount, p.shield, p.effect, p.w == null ? -1 : p.w.x, p.w == null ? -1 : p.w.y); pend.remove(i--); }
        }
        for(Gen g : gens){
            if((g.next <= g.to || s.endless) && tick >= g.start + (g.next - g.from) * g.every){
                for(SpawnGroup sg : g.groups){
                    int n = sg.getSpawned(g.next); if(n <= 0) continue;
                    spawn(sg.type, Math.max(1, Math.round(n * g.mult)), sg.getShield(g.next), sg.effect == StatusEffects.none ? null : sg.effect, -1, -1);
                }
                reached = g.next; g.next++;
            }
        }
        if(mw >= 0 && mw < mwEnd && tick >= 60 && (tick - 60) % mwEvery == 0){ int b4 = Groups.unit.count(u -> u.team == Team.crux); state.wave = mw; logic.runWave(); reached = mw; mw++; }
        if(mwEnd > 0 && tick % 6 == 0) for(Unit u : Groups.unit) if(u.team == Team.crux && enemyIds.add(u.id)){ spawned++; spawnedHp += u.maxHealth + u.shield; }
        if(feedOn && tick % 20 == 0){ feedAll(false); }
        for(var e : cool) if(e.key.isValid()) e.key.liquids.set(e.value, e.key.block.liquidCapacity);
        step(true);
        //核心打不死，但记着它挨了多少：核心一没就停的话，成绩会变成一半满分一半零分，看不出好坏
        if(core.isValid()){ coreDmg += Math.max(0, core.maxHealth - core.health); core.health = core.maxHealth; }
        if(diag) diagnose();
        if(System.getenv("WATCH") != null && tick % Integer.parseInt(System.getenv("WATCH")) == 0){ TurretBuild t = turrets.get(Integer.parseInt(System.getenv().getOrDefault("WHO", "0"))); Unit nu = null; for(Unit u : Groups.unit) if(u.team == Team.crux && (nu == null || u.dst(t) < nu.dst(t))) nu = u;
            StringBuilder v = new StringBuilder(); for(Building p : Team.sharded.data().buildings) if(p instanceof mindustry.world.blocks.logic.LogicBlock.LogicBuild lb && lb.links.contains(l -> world.build(l.x, l.y) == t)) for(var q : lb.executor.vars) if(!q.constant) v.append(q.name).append("=").append(q.isobj ? (q.objval instanceof Unit z ? z.type.name + "#" + z.id + (z.dead ? "死" : "") + "@" + (int)(z.dst(t) / 8) : q.objval == null ? "null" : "obj") : String.format("%.4g", q.numval)).append(" ");
            System.err.println(tick + " 开火=" + t.isShooting + " 逻辑=" + (int)t.logicControlTime + " 最近敌=" + (nu == null ? "无" : nu.type.name + "@" + (int)(nu.dst(t) / 8)) + " 射程=" + (int)(t.range() / 8) + " 发=" + t.totalShots + " | " + v); }
        tick++;
        //地形变了：寻路是另一个线程按真实时间算的，跑得比真实快很多倍时要停下来等它（真游戏里约 6 tick 刷新一次）
        if(tileDirty > 0 && tick % 6 == 0){ tileDirty--; pathNow(); step2wait(); }
        if(tick % 6 == 0){
            int alive = 0; float ehp = 0;
            for(Unit u : Groups.unit){
                if(u.team != Team.crux || u.dead) continue;
                alive++; ehp += u.health + u.shield;
                if(core.isValid() && u.within(core, s.leakRadius * 8f) && leaked.add(u.id)) leakedHp += u.maxHealth;
            }
            enemySeconds += alive * 0.1; enemyHpSeconds += ehp * 0.1;
            if(coreDeadAt < 0 && (!core.isValid() || coreDmg >= core.maxHealth)){ coreDeadAt = tick; if(!core.isValid() || s.endless) return false; }
            if(alive == 0 && tick > lastSpawnTick + 6 && !s.endless && pend.isEmpty()){ clearAt = tick; return false; }
        }
        return tick < s.limit * 60;
    }

    static final boolean diag = System.getenv("DIAG") != null; ObjectMap<String, int[]> dg = new ObjectMap<>(); ObjectMap<TurretBuild, Integer> shots0 = new ObjectMap<>();
    /** 每种炮：有敌人够得着的 tick 数、其中没在开火、瞄着空地、瞄着射程外、归默认管、没弹 */
    void diagnose(){
        for(var t : turrets){
            if(!t.isValid()) continue; Turret b = (Turret)t.block; int[] d = dg.get(t.block.name, () -> new int[8]);
            float r = t.range(); boolean near = false; float md = 1e9f;
            for(Unit u : Groups.unit){ if(u.team != Team.crux || u.dead || (u.isGrounded() ? !b.targetGround : !b.targetAir)) continue; if(u.within(t, r + u.hitSize / 2)) near = true; md = Math.min(md, u.dst(t.targetPos) - u.hitSize / 2); }
            if(!near) continue; d[0]++; if(!t.isShooting()) d[1]++; else { if(md > 28) d[2]++; if(t.dst(t.targetPos) > r + 16) d[3]++; } if(!t.logicControlled()) d[4]++; if(!t.hasAmmo()) d[5]++;
            if(t.wasShooting) d[6]++;
        }
    }
    public String diagText(){ StringBuilder b = new StringBuilder(variant + " " + s.name + "："); for(var e : dg){ int[] d = e.value; int sh = 0; for(var t : turrets) if(t.block.name.equals(e.key)) sh += t.totalShots; b.append(String.format("\n   %-10s 有敌 %d，没开火 %.0f%%，瞄空 %.0f%%，瞄射程外 %.0f%%，默认在管 %.0f%%，没弹 %.0f%%，对准了 %.0f%%，发射 %d", e.key, d[0], 100f * d[1] / d[0], 100f * d[2] / d[0], 100f * d[3] / d[0], 100f * d[4] / d[0], 100f * d[5] / d[0], 100f * d[6] / d[0], sh)); } int pn = 0, pl = 0; for(var e : hp0) if(e.key instanceof mindustry.world.blocks.logic.LogicBlock.LogicBuild){ pn++; if(!e.key.isValid()) pl++; } if(pn > 0) b.append("\n   处理器 " + pn + " 个，被拆 " + pl); return b.toString(); }

    public String result(){
        if(diag) System.err.println(diagText());
        int alive = 0; float ehp = 0;
        for(Unit u : Groups.unit) if(u.team == Team.crux && !u.dead){ alive++; ehp += u.health + u.shield; }
        float lost = 0, tlost = 0; int gone = 0, tgone = 0;
        for(var e : hp0){
            float now = e.key.isValid() ? e.key.health : 0; float d = Math.max(0, e.value - now);
            if(e.key == core) d = Math.min(coreDmg, core.maxHealth); lost += d; if(e.key instanceof TurretBuild) tlost += d;
            if(!e.key.isValid()){ gone++; if(e.key instanceof TurretBuild) tgone++; }
        }
        StringBuilder am = new StringBuilder("{"); for(var e : used){ if(am.length() > 1) am.append(","); am.append("\"").append(e.key).append("\":").append(e.value); } am.append("}");
        return String.format(Locale.ROOT, "{\"scn\":\"%s\",\"var\":\"%s\",\"seed\":%d,\"secs\":%.1f,\"clear\":%s,\"coredead\":%s,\"wave\":%d,\"spawned\":%d,\"spawnedHp\":%.0f,\"left\":%d,\"leftHp\":%.0f,\"leaked\":%d,\"leakedHp\":%.0f,\"lostHp\":%.0f,\"lostPct\":%.2f,\"lostBuilds\":%d,\"turretsLost\":%d,\"turretLostHp\":%.0f,\"enemySec\":%.0f,\"enemyHpSec\":%.0f,\"ammo\":%s}",
            s.name, variant, seed, tick / 60f, clearAt < 0 ? "null" : String.format(Locale.ROOT, "%.1f", clearAt / 60f), coreDeadAt < 0 ? "null" : String.format(Locale.ROOT, "%.1f", coreDeadAt / 60f), reached,
            spawned, spawnedHp, alive, ehp, leaked.size, leakedHp, lost, 100 * lost / Math.max(1, startHp), gone, tgone, tlost, enemySeconds, enemyHpSeconds, am);
    }
}
