package bench;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.Schematic.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import java.util.*;

import static mindustry.Vars.*;

/** 在平地上放一张蓝图，接上口子，按真游戏逻辑一 tick 一 tick 跑。坐标都是蓝图坐标（左下 0,0）。 */
public class Sim{
    public static class P implements Cloneable{ //一个外接口
        public int tx, ty, bx, by; public boolean out, outLiquid; public Item[] items; public float[] w; public Liquid liquid; public float rate = 11f; public String kind = "";
        public P copy(){ try{ return (P)clone(); }catch(Exception e){ throw new RuntimeException(e); } }
    }
    public static class Setup{
        public String floor = "stone", ore, coreType, pump = "deep-water"; public int cx, cy; public List<P> ports = new ArrayList<>(); public boolean ext = true, kick = false; public String planet = "serpulo";
        public List<String> units = new ArrayList<>(); public boolean refuseRaw = true; public Set<Item> kickI = new HashSet<>();
        public Setup copy(){ Setup s = new Setup(); s.floor = floor; s.ore = ore; s.coreType = coreType; s.pump = pump; s.cx = cx; s.cy = cy; s.ext = ext; s.kick = kick; s.planet = planet; s.units = units; s.refuseRaw = refuseRaw; s.kickI = kickI; for(P p : ports) s.ports.add(p.copy()); return s; }
    }

    static final int M = 16; int rx = 4;
    public final Schematic s; public final Setup st; public final Set<Item> raw; public final Set<Liquid> rawL;
    public int ox, oy, W, H, tick;
    public List<Building> builds = new ArrayList<>(); public LinkedHashMap<String, Integer> invalid = new LinkedHashMap<>(); public List<String> invalidAt = new ArrayList<>();
    public Building[][] grid; public CoreBuild core; public boolean schemCore;
    public List<Port.PortBuild> ports = new ArrayList<>();
    public double[] coreNet = new double[64]; int[] base; public Set<Item> coreOff = new HashSet<>();
    public List<Building> graphReps = new ArrayList<>(), sources = new ArrayList<>(); public int graphs, extGraphs;
    public double pNeed, pMade; public TreeMap<String, Integer> units = new TreeMap<>(); Set<Integer> keep = new HashSet<>();
    public boolean powerOff;

    public Sim(Schematic s, Setup st, Set<Item> raw, Set<Liquid> rawL){ this.s = s; this.st = st; this.raw = raw; this.rawL = rawL; setup(); }

    static Block coreBlock(String n){ return switch(n){ case "shard" -> Blocks.coreShard; case "foundation" -> Blocks.coreFoundation; case "nucleus" -> Blocks.coreNucleus; case "bastion" -> Blocks.coreBastion; case "citadel" -> Blocks.coreCitadel; case "acropolis" -> Blocks.coreAcropolis; default -> content.block(n); }; }

    void setup(){
        logic.reset(); state.teams = new LazyTeams(); W = s.width + 2 * M; H = s.height + 2 * M; ox = M; oy = M;
        Rules r = new Rules(); r.waves = false; r.waveTimer = false; r.canGameOver = false; r.defaultTeam = Team.sharded; r.waveTeam = Team.crux; Compat.set(r, "disableUnitCap", true); r.unitCap = 9999; r.fire = true; r.fog = false; r.loadout = ItemStack.list(); r.ghostBlocks = false; r.infiniteResources = false; r.coreIncinerates = true; r.reactorExplosions = true;
        Planet pn = st.planet.equals("erekir") ? Planets.erekir : st.planet.equals("mix") ? Planets.sun : Planets.serpulo; Compat.set(r, "planet", pn); r.env = st.planet.equals("mix") ? Planets.serpulo.defaultEnv | Planets.erekir.defaultEnv : pn.defaultEnv;
        state.rules = r;
        Floor f = content.block(st.floor).asFloor(); Block ore = st.ore == null ? Blocks.air : content.block(st.ore);
        world.loadGenerator(W, H, t -> { for(int x = 0; x < W; x++) for(int y = 0; y < H; y++) t.set(x, y, new Tile(x, y, f, ore, Blocks.air)); });
        state.rules = r;
        for(Stile t : s.tiles){
            Block fl = null;
            if(t.block instanceof Pump && !(t.block instanceof SolidPump)) fl = content.block(st.pump); else if(t.block instanceof ThermalGenerator tg) fl = tg.attribute == Attribute.steam ? Blocks.yellowStoneVent : Blocks.magmarock; else if(t.block instanceof AttributeCrafter ac && ac.attribute == Attribute.steam) fl = Blocks.yellowStoneVent;
            if(fl != null){ int o = (t.block.size - 1) / 2; for(int x = 0; x < t.block.size; x++) for(int y = 0; y < t.block.size; y++){ Tile q = world.tile(ox + t.x - o + x, oy + t.y - o + y); if(q != null){ q.setFloor(fl.asFloor()); q.setOverlay(Blocks.air); } } }
        }
        logic.play(); state.rules.canGameOver = false;
        schemCore = s.tiles.contains(t -> t.block instanceof CoreBlock);
        if(!schemCore){
            if(st.coreType == null) world.tile(3, 3).setBlock(st.planet.equals("erekir") ? Blocks.coreBastion : Blocks.coreShard, Team.sharded, 0);
            else{ Block c = coreBlock(st.coreType); int o = (c.size - 1) / 2; world.tile(ox + st.cx + o, oy + st.cy + o).setBlock(c, Team.sharded, 0); }
        }
        grid = new Building[s.width][s.height];
        Seq<Stile> order = s.tiles.copy(); order.sort(java.util.Comparator.comparingInt((Stile a) -> a.block instanceof CoreBlock ? -99999 : -a.block.schematicPriority));
        for(Stile t : order){
            int x = ox + t.x, y = oy + t.y; Tile tile = world.tile(x, y);
            boolean sb = t.block.getClass().getName().contains(".sandbox."); if(!(t.block instanceof CoreBlock) && (sb || !Build.validPlace(t.block, Team.sharded, x, y, t.rotation, System.getProperty("bench.old") == null))){ invalid.merge(t.block.name, 1, Integer::sum); invalidAt.add(t.block.name + "@" + t.x + "," + t.y); if(!t.block.isVisible() || tile == null) continue; continue; }
            tile.setBlock(t.block, Team.sharded, t.rotation);
            if(tile.build != null){ if(t.config != null) tile.build.configureAny(t.config); builds.add(tile.build); int o = (t.block.size - 1) / 2; for(int a = 0; a < t.block.size; a++) for(int b = 0; b < t.block.size; b++){ int gx = t.x - o + a, gy = t.y - o + b; if(gx >= 0 && gy >= 0 && gx < s.width && gy < s.height) grid[gx][gy] = tile.build; } }
        }
        core = Team.sharded.core();
        base = new int[content.items().size];
        for(P p : st.ports) addPort(p);
        for(String u : st.units){ String[] k = u.split(":"); for(int i = 0; i < Integer.parseInt(k[1]); i++){ Unit q = content.unit(k[0]).spawn(Team.sharded, core.x + 20 + i * 4, core.y + 20); keep.add(q.id); } }
        step(); //电网先成形
        linkPower();
        resetCount();
    }

    public Port.PortBuild addPort(P p){
        Tile t = world.tile(ox + p.tx, oy + p.ty); if(t == null) return null;
        if(p.kind.startsWith("ext") && (p.out || p.outLiquid)){ //末端桥够不着外面：玩家会在外面再放一座桥接出去
            Building e = at(p.bx, p.by); if(e == null || t.build != null) return null; int dx = Integer.signum(p.tx - (e.tileX() - ox)), dy = Integer.signum(p.ty - (e.tileY() - oy)); t.setBlock(e.block, Team.sharded, e.rotation); if(e instanceof ItemBridge.ItemBridgeBuild ib) ib.configureAny(t.pos());
            P q = p.copy(); q.kind = "end"; q.tx = p.tx + dx; q.ty = p.ty + dy; return addPort(q); }
        if(p.kind.startsWith("ext") && (p.items != null || p.liquid != null)){
            Building e = at(p.bx, p.by); if(e == null || t.build != null) return null; int dx = Integer.signum(p.tx - (e.tileX() - ox)), dy = Integer.signum(p.ty - (e.tileY() - oy)); t.setBlock(e.block, Team.sharded, e.rotation); Building nb = t.build; if(nb instanceof ItemBridge.ItemBridgeBuild ib) ib.configureAny(e.pos());
            P q = p.copy(); q.kind = "end"; q.tx = p.tx + dx; q.ty = p.ty + dy; Port.PortBuild b = addPort(q); if(b != null && b.feeds.size() > 0) b.feeds.get(b.feeds.size() - 1).target = nb; return b; }
        if(!(t.build instanceof Port.PortBuild)){ if(t.build != null) return null; t.setBlock(Port.block, Team.sharded, 0); ports.add((Port.PortBuild)t.build); }
        Port.PortBuild b = (Port.PortBuild)t.build;
        if(p.out && p.kind.startsWith("driver")){ Building d = at(p.bx, p.by); if(d instanceof MassDriver.MassDriverBuild md){ Tile q = world.tile(rx, H - 6); rx += 5; if(q != null){ q.setBlock(d.block, Team.sharded, 0); md.link = q.build.pos(); b.drain = q.build; Tile w = world.tile(q.x + 2, q.y); w.setBlock(Blocks.powerSource, Team.sharded, 0); w.build.power.links.addUnique(q.build.pos()); q.build.power.links.addUnique(w.build.pos()); w.build.power.graph.addGraph(q.build.power.graph); } } } else if(p.out){ b.out = true; if(st.refuseRaw) b.refuse.addAll(raw); }
        if(p.outLiquid){ b.outLiquid = true; b.refuseL.addAll(rawL); }
        if(p.items != null || p.liquid != null){
            Port.Feed f = new Port.Feed(); f.target = at(p.bx, p.by); f.items = p.items; f.w = p.w; f.liquid = p.liquid; f.rate = (f.target instanceof StackConveyor.StackConveyorBuild ? 40f : p.rate) / 60f; f.direct = f.target instanceof MassDriver.MassDriverBuild; if(f.direct) f.rate = 72f / 60f; f.stock = p.kind.startsWith("stock"); f.loose = p.kind.startsWith("direct"); b.feeds.add(f);
        }
        return b;
    }
    public Building at(int x, int y){ return x < 0 || y < 0 || x >= s.width || y >= s.height ? world.build(ox + x, oy + y) : grid[x][y]; }

    void linkPower(){
        graphReps.clear(); Set<PowerGraph> seen = new HashSet<>(); int k = 0;
        for(Building b : builds){
            if(b.power == null || b.power.graph == null || !seen.add(b.power.graph)) continue;
            PowerGraph g = b.power.graph; if(g.consumers.size + g.producers.size + g.batteries.size == 0) continue;
            graphReps.add(b); graphs++;
            boolean cons = g.consumers.contains(c -> c.block.consPower != null && !c.block.consPower.buffered), prod = g.producers.size > 0;
            if(!cons || !st.ext && prod) continue;
            Tile t = world.tile(1 + (k * 2) % (W - 2), H - 2 - 2 * ((k * 2) / (W - 2))); k++; if(t.build != null) continue;
            t.setBlock(Blocks.powerSource, Team.sharded, 0); Building p = t.build; sources.add(p); extGraphs++;
            p.power.links.addUnique(b.pos()); b.power.links.addUnique(p.pos()); p.power.graph.addGraph(b.power.graph);
        }
    }

    public void resetCount(){
        Arrays.fill(coreNet, 0); pNeed = pMade = 0; units.clear();
        for(var p : ports){ Arrays.fill(p.in, 0); Arrays.fill(p.got, 0); Arrays.fill(p.lin, 0); Arrays.fill(p.lgot, 0); }
        tick = 0;
    }

    public static long deadline = Long.MAX_VALUE;
    /** 每 tick 清点全部队伍很慢，没有单位时半秒清一次就够。 */
    static class LazyTeams extends Teams{ int k; public LazyTeams(){} @Override public void updateTeamStats(){ if(k++ % 30 == 0 || Groups.unit.size() > 0) super.updateTeamStats(); } }
    int age; public Set<Item> magic = new HashSet<>(); public Set<Liquid> magicL = new HashSet<>();
    void feedMagic(){ for(Building b : builds){ if(b.items != null && !(b.block instanceof StorageBlock)) for(Item i : magic) if(b.block.consumesItem(i)) b.items.set(i, b.block.itemCapacity); if(b.liquids != null) for(Liquid l : magicL) if(b.block.consumesLiquid(l)) b.liquids.add(l, Math.max(0, b.block.liquidCapacity - b.liquids.get(l))); } }
    public void step(){
        if(st.kick && age < 2400 && age % 60 == 0) for(Building b : builds) if(b.items != null && !(b.block instanceof StorageBlock)) for(Item i : st.kickI) if(b.block.consumesItem(i) && b.items.get(i) < 3) b.items.add(i, 3); age++;
        if((!magic.isEmpty() || !magicL.isEmpty()) && tick % 10 == 0) feedMagic();
        if((tick & 255) == 0 && System.nanoTime() > deadline) throw new RuntimeException("time limit");
        for(Item i : content.items()){ int cap = core.storageCapacity, want = coreOff.contains(i) ? 0 : cap / 2, cur = core.items.get(i); coreNet[i.id] += cur - base[i.id]; if(cur != want) core.items.set(i, want); base[i.id] = want; }
        boolean as = Groups.unit.size() > 0; if(as) asyncCore.begin(); logic.update(); if(as) asyncCore.end();
        for(Building b : graphReps){ if(b.power == null) continue; PowerGraph g = b.power.graph; pNeed += g.getLastPowerNeeded(); for(Building p : g.producers) if(!(p.block instanceof mindustry.world.blocks.sandbox.PowerSource)) pMade += p.getPowerProduction() * p.delta(); }
        if(Groups.unit.size() > keep.size()){ List<Unit> rm = new ArrayList<>(); for(Unit u : Groups.unit) if(!keep.contains(u.id)) rm.add(u); for(Unit u : rm){ if(!u.spawnedByCore) units.merge(u.type.name, 1, Integer::sum); u.remove(); } }
        tick++;
    }
    public void run(float secs){ int n = Math.round(secs * 60); for(int i = 0; i < n; i++) step(); }

    /** 每分钟净流出（核心净增 + 收货口）/ 吃进。 */
    public double net(Item i){ double v = coreNet[i.id] + (core.items.get(i) - base[i.id]); for(var p : ports) v += p.got[i.id] - p.in[i.id]; return v * 3600 / tick; }
    public double netL(Liquid l){ double v = 0; for(var p : ports) v += p.lgot[l.id] - p.lin[l.id]; return v * 60 / tick; } //每秒
    public double net(Item i, boolean gross){ double v = 0; for(var p : ports) v += p.got[i.id]; return v * 3600 / tick; }
    public int lost(){ int n = 0; for(Building b : builds) if(!b.isValid()) n++; return n; }
}
