package bench;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.game.Schematic.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/** 自动找接口、试料、挑最好的接法，再长跑和断料测试。 */
public class Solver{
    final String file; final Map<String, String> opt; Schematic s;
    TreeMap<Integer, Float> consI = new TreeMap<>(), prodI = new TreeMap<>(), consL = new TreeMap<>(), prodL = new TreeMap<>(), optI = new TreeMap<>();
    LinkedHashSet<Item> raw = new LinkedHashSet<>(); LinkedHashSet<Liquid> rawL = new LinkedHashSet<>(); TreeSet<String> logicUnits = new TreeSet<>(); String pumpFloor = "deep-water"; boolean hasPump, usesUnits, onlyE, onlyS, needWall; boolean hasDrill, hasFrack, hasGen, hasUnload, hasUnit;
    String planet = "serpulo"; int sims = 0; List<String> notes = new ArrayList<>();

    public Solver(String f, Map<String, String> o) throws Exception{ file = f; opt = o; s = Text.load(f); }

    static float fieldTime(Block b){
        for(String n : new String[]{"craftTime", "itemDuration", "useTime", "constructTime"}) try{ return ((Number)b.getClass().getField(n).get(b)).floatValue(); }catch(Exception e){}
        return 60f;
    }
    Item fuel(Boolf0 f){ String want = opt.get("fuel"); if(want != null && f.get(content.item(want))) return content.item(want); for(Item i : new Item[]{Items.coal, Items.sporePod, Items.thorium, Items.blastCompound, Items.pyratite}) if(f.get(i)) return i; for(Item i : content.items()) if(f.get(i)) return i; return null; }
    interface Boolf0{ boolean get(Item i); }

    /** 一座建筑一定要吃的东西，每秒。 */
    void needs(Block b, Object config, Map<Integer, Float> it, Map<Integer, Float> li, Map<Integer, Float> op){
        float t = fieldTime(b) / 60f; if(t <= 0) t = 1;
        for(Consume c : b.consumers){
            boolean o = c.optional || c.booster;
            if(c instanceof ConsumeItems ci){ for(ItemStack k : ci.items) (o ? op : it).merge((int)k.item.id, k.amount / t, Float::sum); }
            else if(c.getClass().getSimpleName().equals("ConsumeItemExplode")){ }
            else if(c instanceof ConsumeItemFilter cf){ if(!o){ Item i = fuel(cf.filter::get); if(i != null) it.merge((int)i.id, 1 / t, Float::sum); } }
            else if(c instanceof ConsumeLiquid cl){ if(!o) li.merge((int)cl.liquid.id, cl.amount * 60, Float::sum); }
            else if(c instanceof ConsumeLiquids cl){ if(!o) for(LiquidStack k : cl.liquids) li.merge((int)k.liquid.id, k.amount * 60, Float::sum); }
        }
        if(b instanceof UnitFactory uf){ int p = config instanceof Integer i ? i : config instanceof UnitType u ? uf.plans.indexOf(x -> x.unit == u) : -1; if(p >= 0 && p < uf.plans.size){ var pl = uf.plans.get(p); for(ItemStack k : pl.requirements) it.merge((int)k.item.id, k.amount / (pl.time / 60f), Float::sum); } }
        if(b instanceof mindustry.world.blocks.payloads.BlockProducer bp && config instanceof Block rb){ float bt = Math.max(1f, Compat.buildTime(rb)) / 60f; for(ItemStack k : rb.requirements) it.merge((int)k.item.id, k.amount / bt, Float::sum); }
        if(b instanceof ItemTurret tu){ String a = opt.get("ammo"); Item pick = null; if(a != null) for(String q : a.split(",")) if(pick == null && tu.ammoTypes.containsKey(content.item(q))) pick = content.item(q); if(pick == null) for(Item i : new Item[]{Items.graphite, Items.metaglass, Items.silicon, Items.surgeAlloy, Items.thorium}) if(tu.ammoTypes.containsKey(i)){ pick = i; break; } if(pick != null) it.merge((int)pick.id, 0.5f, Float::sum); }
    }

    void analyse(){
        for(Stile t : s.tiles){
            Block b = t.block;
            needs(b, t.config, consI, consL, optI);
            if(b instanceof GenericCrafter g){ if(g.outputItems != null) for(ItemStack k : g.outputItems) prodI.merge((int)k.item.id, k.amount * 60f / g.craftTime, Float::sum); if(g.outputLiquids != null) for(LiquidStack k : g.outputLiquids) prodL.merge((int)k.liquid.id, k.amount * 60f, Float::sum); }
            if(b instanceof Separator g) for(ItemStack k : g.results) prodI.merge((int)k.item.id, 0.1f, Float::sum);
            if(b instanceof Drill){ hasDrill = true; }
            if(b instanceof BeamDrill || b instanceof BurstDrill) hasDrill = true;
            if(b instanceof SolidPump p){ prodL.merge((int)p.result.id, 9999f, Float::sum); if(b instanceof Fracker) hasFrack = true; }
            else if(b instanceof Pump) hasPump = true;
            if(b instanceof PowerGenerator) hasGen = true;
            if(b instanceof Unloader || b instanceof DirectionalUnloader) hasUnload = true;
            if(b instanceof UnitFactory || b instanceof Reconstructor || b instanceof UnitAssembler || b instanceof mindustry.world.blocks.payloads.BlockProducer) hasUnit = true;
            if(!Compat.on(b, Planets.serpulo)) onlyE = true; if(!Compat.on(b, Planets.erekir)) onlyS = true; if(b instanceof BeamDrill || b instanceof WallCrafter) needWall = true;
        }
        if(onlyE) planet = onlyS ? "mix" : "erekir";
        for(Stile t : s.tiles) if(t.block instanceof LogicBlock){ String c = Text.code(t.config); if(c == null) continue; var mt = java.util.regex.Pattern.compile("@([a-z]+)\\b").matcher(c); if(c.contains("ubind")) while(mt.find()) if(content.unit(mt.group(1)) != null) logicUnits.add(mt.group(1)); if(c.contains("ubind")) usesUnits = true; }
        if(opt.containsKey("planet")) planet = opt.get("planet");
        if(hasPump){ Liquid pl = Liquids.water; if(opt.containsKey("pump")){ pumpFloor = opt.get("pump"); pl = content.block(pumpFloor).asFloor().liquidDrop; } else{ LinkedHashMap<Liquid, String> fl = new LinkedHashMap<>(); fl.put(Liquids.water, "deep-water"); fl.put(Liquids.slag, "molten-slag"); fl.put(Liquids.arkycite, "arkycite-floor"); fl.put(Liquids.oil, "tar"); fl.put(Liquids.cryofluid, "cryofluid"); for(var e : fl.entrySet()) if(consL.containsKey((int)e.getKey().id) && !prodL.containsKey((int)e.getKey().id)){ pl = e.getKey(); pumpFloor = e.getValue(); break; } } prodL.merge((int)pl.id, 9999f, Float::sum); }
        for(var e : consI.entrySet()) if(prodI.getOrDefault(e.getKey(), 0f) < e.getValue() * 0.98f) raw.add(content.item(e.getKey()));
        for(var e : consL.entrySet()) if(prodL.getOrDefault(e.getKey(), 0f) < e.getValue() * 0.98f) rawL.add(content.liquid(e.getKey()));
    }

    // ---------- 口子
    static final int[][] D = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    static class C{ int bx, by, tx, ty; String kind; Building b; }

    boolean free(Sim m, int x, int y){ int wx = x + m.ox, wy = y + m.oy; if(wx < 6 && wy < 6 || wy >= m.H - 9) return false; Tile t = world.tile(wx, wy); return t != null && t.build == null; }
    /** 建筑外面贴着的空格子。 */
    List<int[]> around(Sim m, Building b){
        List<int[]> r = new ArrayList<>(); for(Point2 p : b.block.getEdges()){ int x = b.tileX() + p.x - m.ox, y = b.tileY() + p.y - m.oy; if(free(m, x, y)) r.add(new int[]{x, y}); } return r;
    }
    static Building linkOf(Building b){ if(b instanceof ItemBridge.ItemBridgeBuild i){ Tile o = world.tile(i.link); return o != null && ((ItemBridge)b.block).linkValid(b.tile, o) ? o.build : null; } if(b instanceof DirectionBridge.DirectionBridgeBuild d) return d.findLink(); return null; }
    static boolean isBridge(Building b){ return b instanceof ItemBridge.ItemBridgeBuild || b instanceof DirectionBridge.DirectionBridgeBuild; }
    static boolean isBelt(Building b){ return b instanceof Conveyor.ConveyorBuild || b instanceof StackConveyor.StackConveyorBuild || b instanceof Duct.DuctBuild; }
    static boolean isPipe(Building b){ return b instanceof Conduit.ConduitBuild; }
    boolean bridgedInto(Sim m, Building b){ for(Building o : m.builds) if(isBridge(o) && linkOf(o) == b) return true; return false; }
    boolean facedBy(Building b, boolean liquid){ for(Building n : b.proximity) if((liquid ? isPipe(n) : isBelt(n)) && n.front() == b) return true; return false; }
    void add(List<C> l, Building b, int[] t, String kind, Sim m){ C c = new C(); c.b = b; c.bx = b.tileX() - m.ox; c.by = b.tileY() - m.oy; c.tx = t[0]; c.ty = t[1]; c.kind = kind; l.add(c); }

    /** 物品入口候选：主口（带子尾巴、桥头、没人喂的路由/分类器、仓库），以及直接贴机器。 */
    void inputs(Sim m, List<C> prim, List<C> sec){
        for(Building b : m.builds){
            int x = b.tileX() - m.ox, y = b.tileY() - m.oy;
            if(isBelt(b)){ int d = b.rotation; int[] t = {x - D[d][0], y - D[d][1]}; if(b.block.size == 1 && free(m, t[0], t[1])) add(prim, b, t, b instanceof StackConveyor.StackConveyorBuild sc && (sc.state != 1 || dumpedInto(b)) && free(m, t[0] - D[d][0], t[1] - D[d][1]) ? "ext" : "belt", m); }
            else if(isBridge(b) && b.items != null && b.block.hasItems && !((b.block instanceof LiquidBridge || b.block instanceof DirectionLiquidBridge))){ if(linkOf(b) != null && !bridgedInto(m, b) && !facedBy(b, false)){ var a = around(m, b); if(a.size() > 0){ int[] best = a.get(0); Building l = linkOf(b); double bd = -1e9; for(int[] q : a){ double dd = Math.hypot(q[0] + m.ox - l.tileX(), q[1] + m.oy - l.tileY()); if(dd > bd){ bd = dd; best = q; } } add(prim, b, best, "bridge", m); }else{ int[] e = extend(m, b, b instanceof DirectionBridge.DirectionBridgeBuild ? (b.rotation + 2) % 4 : -1); if(e != null) add(prim, b, e, "ext", m); } } }
            else if(b instanceof Junction.JunctionBuild){ for(int d = 0; d < 4; d++){ int[] t = {x - D[d][0], y - D[d][1]}; Building to = b.nearby(d); if(free(m, t[0], t[1]) && to != null && to != b) add(prim, b, t, "junction", m); } }
            else if(b instanceof Router.RouterBuild || b instanceof Sorter.SorterBuild || b instanceof OverflowGate.OverflowGateBuild || b instanceof OverflowDuct.OverflowDuctBuild || b instanceof DuctRouter.DuctRouterBuild){ if(!facedBy(b, false) && !bridgedInto(m, b)){ var a = around(m, b); if(a.size() > 0) add(prim, b, a.get(0), "router", m); } }
            else if(b instanceof StorageBlock.StorageBuild sb && !(b instanceof CoreBlock.CoreBuild)){ if(sb.linkedCore == null){ var a = around(m, b); int n = 0; for(int[] q : a) if(n < Math.max(1, raw.size())){ add(prim, b, q, "store", m); n++; } } }
            else if(b instanceof MassDriver.MassDriverBuild d){ if(!driverLinked(m, d) && !driverIn(m, b) && (flipDrv || !fedInside(m, b))) add(prim, b, new int[]{-8, drvIx(m, b)}, "driver", m); }
            else if(eats(b)){ var a = around(m, b); if(a.size() > 0) add(sec, b, a.get(0), "direct", m); }
        }
    }
    int drvIx(Sim m, Building b){ int k = 0; for(Building o : m.builds){ if(o == b) break; if(o instanceof MassDriver.MassDriverBuild) k++; } return k % Math.max(1, s.height + 4); }
    boolean flipDrv; boolean driverOut(Sim m, MassDriver.MassDriverBuild d){ return !flipDrv && driverOut0(m, d); }
    boolean driverOut0(Sim m, MassDriver.MassDriverBuild d){ if(driverLinked(m, d)) return false; Stile q = s.tiles.find(z -> z.x == d.tileX() - m.ox && z.y == d.tileY() - m.oy); boolean far = q != null && q.config instanceof Point2 p && (p.x != 0 || p.y != 0) && Math.hypot(p.x, p.y) <= 60; return far || fedInside(m, d); }
    boolean driverLinked(Sim m, MassDriver.MassDriverBuild d){ return d.link != -1 && world.build(d.link) instanceof MassDriver.MassDriverBuild; }
    boolean fedInside(Sim m, Building b){ return facedBy(b, false) || bridgedInto(m, b); }
    boolean driverIn(Sim m, Building b){ for(Building o : m.builds) if(o instanceof MassDriver.MassDriverBuild d && d.link == b.pos()) return true; return false; }
    boolean takesAny(Building b){ if(b.block instanceof StorageBlock || b.block instanceof UnitFactory || b.block instanceof Reconstructor || b.block instanceof ItemTurret || b.block instanceof MassDriver) return true; for(int i : prodI.keySet()) if(b.block.consumesItem(content.item(i))) return true; for(Item i : raw) if(b.block.consumesItem(i)) return true; return false; }
    boolean eatsProd(Building b){ for(int i : prodI.keySet()) if(b.block.consumesItem(content.item(i))) return true; return b.block instanceof StorageBlock; }
    boolean eats(Building b){ for(Item i : raw) if(uses(b, i)) return true; return false; }
    Map<Building, Set<Integer>> usesI = new IdentityHashMap<>();
    boolean uses(Building b, Item i){ return b.block.consumesItem(i) && !(b.block instanceof StorageBlock) && !isOptional(b.block, i) || (b.block instanceof UnitFactory || b.block instanceof mindustry.world.blocks.payloads.BlockProducer) && b.acceptItem(b, i) || b.block instanceof ItemTurret t && t.ammoTypes.containsKey(i); }
    static boolean isOptional(Block b, Item i){ boolean any = false; for(Consume c : b.consumers) if(c instanceof ConsumeItems ci) for(ItemStack k : ci.items) if(k.item == i){ if(!c.optional) return false; any = true; } return any; }
    static boolean dumpedInto(Building b){ for(Building n : b.proximity) if(n.block instanceof GenericCrafter g && g.outputItems != null || n.block instanceof Drill) return true; return false; }
    void liquidInputs(Sim m, List<C> prim, List<C> sec){ liquidInputs0(m, prim, sec); List<String> ord = List.of("pipe", "tank", "pipebridge", "ext"); prim.sort(Comparator.comparingInt(c -> ord.indexOf(c.kind))); }
    static boolean routed(Building b){ for(Building n : b.proximity) if(n instanceof LiquidRouter.LiquidRouterBuild) return true; return false; }
    void liquidInputs0(Sim m, List<C> prim, List<C> sec){
        for(Building b : m.builds){
            int x = b.tileX() - m.ox, y = b.tileY() - m.oy;
            if(isPipe(b)){ int d = b.rotation; int[] t = {x - D[d][0], y - D[d][1]}; if(free(m, t[0], t[1])) add(prim, b, t, "pipe", m); }
            else if((b.block instanceof LiquidBridge || b.block instanceof DirectionLiquidBridge)){ if(linkOf(b) != null && !bridgedInto(m, b) && !facedBy(b, true)){ var a = around(m, b); if(a.size() > 0){ Building l = linkOf(b); a.sort(Comparator.comparingDouble(q -> -Math.hypot(q[0] + m.ox - l.tileX(), q[1] + m.oy - l.tileY()))); add(prim, b, a.get(0), "pipebridge", m); } else if(!routed(b)){ int[] e = extend(m, b, b instanceof DirectionBridge.DirectionBridgeBuild ? (b.rotation + 2) % 4 : -1); if(e != null) add(prim, b, e, "ext", m); } } }
            else if(b instanceof LiquidRouter.LiquidRouterBuild || b instanceof LiquidJunction.LiquidJunctionBuild){ if(!facedBy(b, true)){ var a = around(m, b); if(a.size() > 0) add(prim, b, a.get(0), "tank", m); } }
            else for(Liquid l : rawL) if(b.block.consumesLiquid(l)){ var a = around(m, b); if(a.size() > 0) add(sec, b, a.get(a.size() - 1), "direct", m); break; }
        }
    }
    void outputs(Sim m, List<C> prim, List<C> sec, List<C> liq, List<C> liqSec){
        for(Building b : m.builds){
            int x = b.tileX() - m.ox, y = b.tileY() - m.oy;
            if(b instanceof MassDriver.MassDriverBuild d){ if(driverOut(m, d)) add(prim, b, new int[]{-8, drvIx(m, b)}, "driver", m); }
            else if(isBelt(b)){ int[] t = {x + D[b.rotation][0], y + D[b.rotation][1]}; if(free(m, t[0], t[1])) add(prim, b, t, b instanceof StackConveyor.StackConveyorBuild sc && sc.state != 2 && free(m, t[0] + D[b.rotation][0], t[1] + D[b.rotation][1]) ? "ext" : "belt", m); }
            else if(isPipe(b)){ int[] t = {x + D[b.rotation][0], y + D[b.rotation][1]}; if(free(m, t[0], t[1])) add(liq, b, t, "pipe", m); }
            else if(isBridge(b) && linkOf(b) == null && b instanceof ItemBridge.ItemBridgeBuild && outLink(b, x, y) != null){ int[] q = outLink(b, x, y); if(free(m, q[0], q[1])) add(b.block instanceof LiquidBridge ? liq : prim, b, q, "ext", m); }
            else if(isBridge(b) && linkOf(b) == null && (bridgedInto(m, b) || b instanceof DirectionBridge.DirectionBridgeBuild && fedish(b))){
                boolean lq = (b.block instanceof LiquidBridge || b.block instanceof DirectionLiquidBridge); boolean inner = false; for(Building n : b.proximity) if(!(n instanceof Port.PortBuild) && !isBridge(n) && !(isBelt(n) && n.front() == b) && !(isPipe(n) && n.front() == b) && (lq ? isPipe(n) : isBelt(n) || n.block instanceof Junction || n.block instanceof Sorter || n.block instanceof OverflowGate)) inner = true;
                if(b instanceof DirectionBridge.DirectionBridgeBuild){ Building fr = b.front(); boolean ok = fr == null || fr instanceof Port.PortBuild; if(!ok && !(lq ? fr.block.hasLiquids && isPipe(fr) : isBelt(fr) || fr.block.acceptsItems && eatsProd(fr))){ int[] e = extend(m, b, b.rotation); if(e != null) add(lq ? liq : prim, b, e, "ext", m); }else if(ok){ int[] q = {x + D[b.rotation][0], y + D[b.rotation][1]}; if(free(m, q[0], q[1])) add(lq ? liq : prim, b, q, "bridge", m); } }
                else if(!inner){ var a = around(m, b); for(int[] q : a) add(lq ? liq : prim, b, q, "bridge", m); if(a.isEmpty()){ boolean eat = false; for(Building n : b.proximity) if(!isBridge(n) && !(isBelt(n) && n.front() == b) && !(isPipe(n) && n.front() == b) && (lq ? n.block.hasLiquids : takesAny(n))) eat = true; int[] e = eat ? null : extend(m, b, -1); if(e != null) add(lq ? liq : prim, b, e, "ext", m); } }
            }else if(b instanceof Junction.JunctionBuild){ for(int d = 0; d < 4; d++){ int[] t = {x + D[d][0], y + D[d][1]}; Building fr = b.nearby((d + 2) % 4); if(free(m, t[0], t[1]) && fr != null){ if(isBelt(fr) && fr.front() == b) add(prim, b, t, "junction", m); else if(fr instanceof Router.RouterBuild || fr instanceof Sorter.SorterBuild || fr instanceof OverflowGate.OverflowGateBuild || fr instanceof Junction.JunctionBuild || fr.block instanceof GenericCrafter) add(sec, b, t, "router", m); } } }
            else if(b instanceof Router.RouterBuild || b instanceof Sorter.SorterBuild || b instanceof OverflowGate.OverflowGateBuild){ var a = around(m, b); if(a.size() > 0 && facedBy(b, false)) for(int[] q : a) add(sec, b, q, "router", m); }
            else if(b.block instanceof GenericCrafter g && (g.outputItems != null || g.outputLiquids != null)){ boolean fin = false; if(g.outputItems != null) for(ItemStack k : g.outputItems) if(hasFinal() ? consI.getOrDefault((int)k.item.id, 0f) == 0 : prodI.getOrDefault((int)k.item.id, 0f) > consI.getOrDefault((int)k.item.id, 0f) * 1.02f) fin = true; var a = around(m, b); if(fin && a.size() > 0) add(sec, b, a.get(a.size() / 2), "direct", m); if(g.outputLiquids != null && a.size() > 0) add(liqSec, b, a.get(a.size() / 2), "direct", m); }
            else if((b.block instanceof Separator || b.block instanceof Drill && prodI.isEmpty()) && around(m, b).size() > 0) add(sec, b, around(m, b).get(0), "direct", m);
            else if(b instanceof StorageBlock.StorageBuild && !(b instanceof CoreBlock.CoreBuild)) {}
        }
    }

    /** 作者的桥本来就连到图外面：那一格就是出口。 */
    int[] outLink(Building b, int x, int y){ Stile q = s.tiles.find(z -> z.x == x && z.y == y); if(q == null || !(q.config instanceof Point2 p) || p.x == 0 && p.y == 0 || p.x != 0 && p.y != 0 || Math.abs(p.x + p.y) > ((ItemBridge)b.block).range) return null; int tx = x + p.x, ty = y + p.y; return tx < 0 || ty < 0 || tx >= s.width || ty >= s.height ? new int[]{tx, ty} : null; }
    static boolean fedish(Building b){ for(Building n : b.proximity) if(n instanceof Unloader.UnloaderBuild || n instanceof DirectionalUnloader.DirectionalUnloaderBuild && n.front() == b || isBelt(n) && n.front() == b || n.block instanceof GenericCrafter g && g.outputItems != null) return true; return false; }
    /** 桥朝外伸：在 r 格以内找一格外面的空地，再外一格也要空。dir<0 表示四个方向都试。 */
    int[] extend(Sim m, Building b, int dir){ int r = b.block instanceof ItemBridge ib ? ib.range : b.block instanceof DirectionBridge db ? db.range : 0; int[] best = null; int bd = 99; int x = b.tileX() - m.ox, y = b.tileY() - m.oy;
        for(int d = 0; d < 4; d++){ if(dir >= 0 && d != dir) continue; for(int k = 1; k <= r; k++){ int px = x + D[d][0] * k, py = y + D[d][1] * k; boolean out = px < 0 || py < 0 || px >= s.width || py >= s.height; if(out && free(m, px, py) && free(m, px + D[d][0], py + D[d][1])){ if(k < bd){ bd = k; best = new int[]{px, py}; } break; } } } return best; }

    static Sim.P port(C c){ Sim.P p = new Sim.P(); p.tx = c.tx; p.ty = c.ty; p.bx = c.bx; p.by = c.by; p.kind = c.kind + ":" + c.b.block.name; return p; }

    Set<Liquid> refuseL; Set<Liquid> noOutL(){ if(refuseL == null){ refuseL = new LinkedHashSet<>(rawL); if(hasDrill && !prodL.containsKey((int)Liquids.water.id)) refuseL.add(Liquids.water); for(var e : prodL.entrySet()) if(consL.getOrDefault(e.getKey(), 0f) * 1.3f >= e.getValue() || e.getValue() > 9000f) refuseL.add(content.liquid(e.getKey())); } return refuseL; }
    Boolean fin; boolean hasFinal(){ if(fin == null){ fin = false; for(int i : prodI.keySet()) if(consI.getOrDefault(i, 0f) == 0) fin = true; } return fin; }
    Set<Item> refuse; Set<Item> noOut(){ if(refuse == null){ refuse = new LinkedHashSet<>(raw); for(var e : prodI.entrySet()) if(consI.getOrDefault(e.getKey(), 0f) * 1.02f >= e.getValue() || (hasFinal() || hasGen) && consI.getOrDefault(e.getKey(), 0f) > 0) refuse.add(content.item(e.getKey())); } return refuse; }
    Sim sim(Sim.Setup st){ sims++; return new Sim(s, st, noOut(), noOutL()); }

    // ---------- 打分
    double score(Sim m){
        double v = 0; for(var e : prodI.entrySet()){ Item i = content.item(e.getKey()); double n = m.net(i); if(!raw.contains(i) && n > 0) v += n * Math.max(i.cost, 0.3); }
        for(var e : prodL.entrySet()) v += Math.max(0, m.netL(content.liquid(e.getKey()))) * 0.5;
        for(var e : m.units.entrySet()) v += e.getValue() * content.unit(e.getKey()).health / (m.tick / 3600.0) * 0.1;
        if(hasUnit) for(Item i : raw) v += Math.max(0, -m.net(i)) * i.cost * 0.01;
        if(hasGen) v += Math.max(0, (m.pMade - m.pNeed) * 60 / m.tick) * 0.1;
        if(hasDrill && prodI.isEmpty()) for(Item i : content.items()) v += Math.max(0, m.net(i)) * 0.3;
        return v;
    }
    double quick(Sim.Setup st, float warm, float meas){ if(hasUnit){ warm *= 2; meas *= 2; } Sim m = sim(st); if(hasGen){ m.run(15); boolean any = false; for(Building z : m.builds) if(z instanceof ImpactReactor.ImpactReactorBuild r){ r.warmup = 1f; any = true; } } m.run(warm * 0.5f); if(!hasUnit){ m.resetCount(); m.run(warm * 0.25f); if(idle(m)) return 0; m.run(warm * 0.25f); }else m.run(warm * 0.5f); m.resetCount(); m.run(meas); return score(m) * (m.lost() > 0 ? 0.3 : 1); }

    boolean idle(Sim m){ if(score(m) > 1e-6) return false; double f = 0; for(Item i : content.items()) f += Math.abs(m.net(i)); for(Liquid l : content.liquids()) f += Math.abs(m.netL(l)); return f < 1e-6 && m.pMade <= 1e-6; }
    boolean reached(Sim m, Item i){ for(Building b : m.builds) if(b.items != null && uses(b, i) && b.items.get(i) > 0) return true; else if(b instanceof ItemTurret.ItemTurretBuild t && uses(b, i) && t.totalAmmo > 0) return true; return false; }
    boolean reachedL(Sim m, Liquid l){ for(Building b : m.builds) if(b.liquids != null && b.block.consumesLiquid(l) && b.liquids.get(l) > 0.5f) return true; return false; }

    // ---------- 给定核心位置（或没有），把口接好
    Object[] wire(Sim.Setup base){ //{Setup, score}
        Sim m0 = sim(base); List<C> inP = new ArrayList<>(), inS = new ArrayList<>(), lp = new ArrayList<>(), ls = new ArrayList<>(), oP = new ArrayList<>(), oS = new ArrayList<>(), oL = new ArrayList<>(), oLS = new ArrayList<>();
        inputs(m0, inP, inS); liquidInputs(m0, lp, ls); outputs(m0, oP, oS, oL, oLS);
        Sim.Setup st = base.copy(); Set<Long> used = new HashSet<>();
        for(C c : oP){ Sim.P p = port(c); p.out = true; st.ports.add(p); used.add(key(c)); }
        for(C c : oL){ Sim.P p = port(c); p.outLiquid = true; st.ports.add(p); used.add(key(c)); }
        int fixed = 0; //作者留在图里的测试源和测试坑：位置和物品就是他想要的接法
        for(Stile q : s.tiles){ boolean is = q.block instanceof mindustry.world.blocks.sandbox.ItemSource, ls2 = q.block instanceof mindustry.world.blocks.sandbox.LiquidSource, iv = q.block instanceof mindustry.world.blocks.sandbox.ItemVoid, lv = q.block instanceof mindustry.world.blocks.sandbox.LiquidVoid; if(!is && !ls2 && !iv && !lv) continue; if(!free(m0, q.x, q.y)) continue;
            if(iv || lv){ boolean dup = false; for(Sim.P p : st.ports) if(p.tx == q.x && p.ty == q.y) dup = true; if(!dup){ Sim.P p = new Sim.P(); p.tx = q.x; p.ty = q.y; p.bx = q.x; p.by = q.y; p.out = iv; p.outLiquid = lv; p.kind = "void:author"; st.ports.add(p); used.add((long)(q.x + 500) * 100000 + q.y + 500); } continue; }
            if(q.config == null) continue;
            for(int[] d : D){ int nx = q.x + d[0], ny = q.y + d[1]; if(nx < 0 || ny < 0 || nx >= s.width || ny >= s.height) continue; Building b = m0.grid[nx][ny]; if(b == null || isBelt(b) && b.front() != null && b.front().tileX() - m0.ox == q.x && b.front().tileY() - m0.oy == q.y) continue; Sim.P p = new Sim.P(); p.tx = q.x; p.ty = q.y; p.bx = nx; p.by = ny; p.kind = "source:author"; if(is && q.config instanceof Item i && b.block.hasItems){ p.items = new Item[]{i}; p.w = new float[]{1}; }else if(ls2 && q.config instanceof Liquid l && b.block.hasLiquids) p.liquid = l; else continue; st.ports.add(p); used.add((long)(q.x + 500) * 100000 + q.y + 500); fixed++; } }
        final Sim.Setup withFixed = st.copy();
        //核心已经供上的料不用再接
        LinkedHashSet<Item> miss = new LinkedHashSet<>(raw); LinkedHashSet<Liquid> missL = new LinkedHashSet<>(rawL);
        if(base.coreType != null || m0.schemCore || hasDrill || fixed > 0){ Sim m = sim(st); m.run(45); miss.removeIf(i -> reached(m, i)); missL.removeIf(l -> reachedL(m, l)); }
        if(hasDrill && !missL.contains(Liquids.water) && !lp.isEmpty() && !rawL.contains(Liquids.water)){ boolean opt2 = false; for(Building b : m0.builds) if((b.block instanceof Drill || b.block instanceof BeamDrill) && b.block.consumesLiquid(Liquids.water)) opt2 = true; if(opt2){ Sim m = sim(st); m.run(45); if(!reachedL(m, Liquids.water)) missL.add(Liquids.water); } }
        //产物是液体：进水口和出货口长得一样，一个个试
        Set<Liquid> finL = new LinkedHashSet<>(); for(var e : prodL.entrySet()) if(consL.getOrDefault(e.getKey(), 0f) == 0 && e.getValue() < 9000f) finL.add(content.liquid(e.getKey()));
        if(!finL.isEmpty() && !missL.isEmpty() && prodI.isEmpty()){
            List<C> outs = new ArrayList<>(oL); for(Building b : m0.builds) if(b instanceof LiquidRouter.LiquidRouterBuild){ var a = around(m0, b); if(a.size() > 0) add(outs, b, a.get(a.size() - 1), "tank", m0); }
            for(C c : ls) if(lp.isEmpty()) lp.add(c); List<Liquid> raws = new ArrayList<>(missL); double gl = 0; for(Liquid l : finL) gl += prodL.get((int)l.id);
            java.util.function.Function<Map<C, Liquid>, Sim.Setup> ms = q -> { Sim.Setup t = withFixed.copy(); t.ports.removeIf(p -> p.outLiquid && !p.kind.startsWith("void")); for(var e : q.entrySet()){ Sim.P p = port(e.getKey()); p.liquid = e.getValue(); t.ports.add(p); } for(C c : outs){ boolean cl = false; for(C z : q.keySet()) if(z.b.tileX() == c.b.tileX() && z.b.tileY() == c.b.tileY() || z.tx == c.tx && z.ty == c.ty) cl = true; if(cl || has(t, c)) continue; Sim.P p = port(c); p.outLiquid = true; t.ports.add(p); } return t; };
            java.util.function.BiFunction<Map<C, Liquid>, Set<Liquid>, Double> sc = (q, mg) -> { Sim m = sim(ms.apply(q)); m.magic.addAll(raw); m.magicL.addAll(mg); m.run(40); m.resetCount(); m.run(20); double v = 0; for(Liquid l : finL) v += Math.max(0, m.netL(l)); return v; };
            Map<C, Liquid> cur = new LinkedHashMap<>(); Set<Liquid> left = new LinkedHashSet<>(raws); double cv = 0;
            for(Liquid l : raws){ left.remove(l); C b = null; double bv = 1e-6; for(C c : lp){ if(cur.containsKey(c)) continue; Map<C, Liquid> q = new LinkedHashMap<>(cur); q.put(c, l); double v = sc.apply(q, left); if(v > bv * 1.02){ bv = v; b = c; } if(bv >= gl * 0.97) break; } if(b != null){ cur.put(b, l); cv = bv; } }
            for(int pass = 0; pass < 6 && cv > 0 && cv < gl * 0.97; pass++){ C b = null; Liquid bl = null; double bv = cv * 1.03; for(Liquid l : raws) for(C c : lp){ if(cur.containsKey(c)) continue; Map<C, Liquid> q = new LinkedHashMap<>(cur); q.put(c, l); double v = sc.apply(q, Set.of()); if(v > bv){ bv = v; b = c; bl = l; } } if(b == null) break; cur.put(b, bl); cv = bv; }
            if(cv > 0){ st.ports.clear(); st.ports.addAll(ms.apply(cur).ports); used.clear(); for(Sim.P p : st.ports) used.add((long)(p.tx + 500) * 100000 + p.ty + 500); missL.clear(); }
        }
        //液体
        for(Liquid l : missL){
            boolean any = false; for(List<C> src : List.of(lp, ls)){ if(any) break;
                for(C c : src){ if(used.contains(key(c))) continue; Sim.Setup t = base.copy(); Sim.P p = port(c); p.liquid = l; t.ports.add(p); Sim m = sim(t); boolean ok = false; for(int k = 0; k < 20 && !ok; k++){ m.run(1); ok = reachedL(m, l); } if(ok){ st.ports.add(p); any = true; used.add(key(c)); } } }
            if(!any) notes.add("no way in for " + l.name);
        }
        //物品
        Map<C, List<Item>> feas = new LinkedHashMap<>(); Set<Item> done = new HashSet<>();
        for(List<C> src : List.of(inP, inS)){
            for(C c : src){ if(used.contains(key(c))) continue; int probed = 0;
                for(Item i : miss){ if(src == inS && (done.contains(i) || !uses(c.b, i))) continue;
                    if(src == inS){ feas.computeIfAbsent(c, z -> new ArrayList<>()).add(i); continue; }
                    Sim.Setup t = base.copy(); for(C o : oP){ Sim.P q = port(o); q.out = true; t.ports.add(q); } Sim.P p = port(c); p.items = new Item[]{i}; p.w = new float[]{1}; t.ports.add(p);
                    Sim m = sim(t); boolean ok = false; double li = -1; int still = 0; for(int k = 0; k < 24 && !ok && still < 4; k++){ m.run(1.5f); ok = reached(m, i) || stored(m, i, c); double now = 0; for(var q2 : m.ports) now += q2.in[i.id] + q2.got[i.id]; still = now == li ? still + 1 : 0; li = now; }
                    if(ok) feas.computeIfAbsent(c, z -> new ArrayList<>()).add(i); } }
            if(src == inP) for(var e : feas.values()) done.addAll(e);
        }
        for(Item i : miss){ boolean any = false; for(var e : feas.values()) any |= e.contains(i); if(!any) notes.add("no way in for " + i.name); }
        List<C> cs = new ArrayList<>(feas.keySet()); int n = cs.size(); int[] lim = new int[n]; //选项：0 混料（或唯一的料），1..f 单种，最后一个 不接
        for(int k = 0; k < n; k++){ int f = feas.get(cs.get(k)).size(); lim[k] = cs.get(k).kind.equals("direct") || f == 1 ? 2 : f + 2; }
        Sim.Setup best = null; double bbs = -1; boolean anyR = false;
        boolean coreOut = base.coreType != null || m0.schemCore; for(int var = coreOut || !oP.isEmpty() ? -1 : 0; var < (oP.isEmpty() ? 2 : 0); var++){
        List<C> rOut = new ArrayList<>(); if(var >= 0) for(C c : oS) if(c.kind.equals("router") == (var == 0)) rOut.add(c); if(var == 1 && rOut.isEmpty()) break; if(var >= 0 && coreOut && bbs > 1e-6 && (goal <= 0 || bbs >= goal * 0.9) || goal > 0 && bbs >= goal * 0.95) break; Sim.Setup sv = st.copy(); for(C c : rOut){ Sim.P p = port(c); p.out = true; if(!has(sv, c)) sv.ports.add(p); }
        java.util.function.Function<int[], Sim.Setup> mk = q -> { Sim.Setup t = sv.copy(); for(int k = 0; k < n; k++) if(q[k] < lim[k] - 1){ C c = cs.get(k); if(!rOut.isEmpty()) t.ports.removeIf(p -> p.out && p.items == null && p.tx == c.tx && p.ty == c.ty); t.ports.addAll(feed(c, feas.get(c), q[k], lim[k] - 1)); } return t; };
        Map<String, Double> memo = new HashMap<>(); java.util.function.ToDoubleFunction<int[]> ev = q -> memo.computeIfAbsent(Arrays.toString(q), z -> quick(mk.apply(q), 120, 60));
        List<int[]> starts = new ArrayList<>(); starts.add(new int[n]);
        if(n > 1 && n <= 40){
            int[] side = new int[n]; for(int k = 0; k < n; k++){ C c = cs.get(k); side[k] = c.tx < 0 ? 0 : c.tx >= s.width ? 1 : c.ty < 0 ? 2 : c.ty >= s.height ? 3 : 4; if(side[k] == 4){ boolean[] cl = {true, true, true, true}; for(Stile z : s.tiles){ int r0 = z.block.size, o0 = (r0 - 1) / 2; for(int a = 0; a < r0; a++) for(int b = 0; b < r0; b++){ int zx = z.x - o0 + a, zy = z.y - o0 + b; if(zy == c.ty){ if(zx < c.tx) cl[0] = false; if(zx > c.tx) cl[1] = false; } if(zx == c.tx){ if(zy < c.ty) cl[2] = false; if(zy > c.ty) cl[3] = false; } } } int[] ds = {c.tx, s.width - 1 - c.tx, c.ty, s.height - 1 - c.ty}; int bd = 99; for(int d = 0; d < 4; d++) if(cl[d] && ds[d] < bd){ bd = ds[d]; side[k] = d; } } if(c.kind.equals("driver")) side[k] = 5; }
            List<Item> ms = new ArrayList<>(); for(Item i : miss) for(var e : feas.values()) if(e.contains(i)){ ms.add(i); break; }
            int[] sides = Arrays.stream(side).distinct().toArray();
            if(ms.size() > 0 && sides.length > 1) for(int a : sides){ int[] q = new int[n]; for(int k = 0; k < n; k++) q[k] = side[k] == a ? 0 : lim[k] - 1; starts.add(q); }
            if(ms.size() == 2) for(int a : sides) for(int b : sides) if(a != b){ int[] q = new int[n]; boolean ok = true; for(int k = 0; k < n; k++){ Item w = side[k] == a ? ms.get(0) : side[k] == b ? ms.get(1) : null; int ix = w == null ? -1 : feas.get(cs.get(k)).indexOf(w); q[k] = ix < 0 ? lim[k] - 1 : lim[k] == 2 ? 0 : ix + 1; } starts.add(q); }
            if(ms.size() == 3) for(int a : sides) for(int b : sides) for(int c : sides) if(a != b && b != c && a != c){ int[] q = new int[n]; for(int k = 0; k < n; k++){ Item w = side[k] == a ? ms.get(0) : side[k] == b ? ms.get(1) : side[k] == c ? ms.get(2) : null; int ix = w == null ? -1 : feas.get(cs.get(k)).indexOf(w); q[k] = ix < 0 ? lim[k] - 1 : lim[k] == 2 ? 0 : ix + 1; } starts.add(q); }
            if(ms.size() > 1) for(int r = 0; r < 2; r++){ int[] q = new int[n]; for(int k = 0; k < n; k++) q[k] = lim[k] == 2 ? 0 : 1 + (k + r) % (lim[k] - 2); starts.add(q); }
            String[] kinds = cs.stream().map(c -> c.kind).distinct().toArray(String[]::new); if(kinds.length > 1) for(String kd : kinds){ int[] q = new int[n]; for(int k = 0; k < n; k++) q[k] = cs.get(k).kind.equals(kd) ? 0 : lim[k] - 1; starts.add(q); }
            boolean ex = false, ne = false; for(C c : cs) if(c.kind.startsWith("ext")) ex = true; else ne = true;
            if(ex && ne){ List<int[]> more = new ArrayList<>(); for(int[] q0 : starts){ int[] q = q0.clone(); boolean ch = false; for(int k = 0; k < n; k++) if(cs.get(k).kind.startsWith("ext") && q[k] != lim[k] - 1){ q[k] = lim[k] - 1; ch = true; } if(ch) more.add(q); } starts.addAll(more); }
        }
        int[] bch = starts.get(0); double bs = -1; boolean found = false; for(int[] q : starts){ double v = ev.applyAsDouble(q); if(goal > 0 && v >= goal * 0.96){ double lv = quick(mk.apply(q), 420, 60); if(lv >= goal * 0.95){ bs = lv; bch = q; found = true; break; } } if(v > bs * 1.01 + 1e-9){ bs = v; bch = q; } }
        if(n > 0 && !found){ int budget = n <= 8 ? 60 : 40; for(int pass = 0; pass < 2 && budget > 0; pass++){ boolean ch = false; for(int k = 0; k < n && budget > 0; k++) for(int v = 0; v < lim[k] && budget > 0; v++){ if(v == bch[k]) continue; int[] q = bch.clone(); q[k] = v; if(!memo.containsKey(Arrays.toString(q))) budget--; double sc = ev.applyAsDouble(q); if(sc > bs * 1.02 + 1e-9){ bs = sc; bch = q; ch = true; } } if(!ch) break; } }
        //短跑好的几种再长跑一遍，挑不会堵的
        if(memo.size() > 1 && bs > 0 && !found){ List<Map.Entry<String, Double>> es = new ArrayList<>(memo.entrySet()); es.sort((x, y) -> Double.compare(y.getValue(), x.getValue())); double lb = -1; int cnt = 0; int[] lq = bch;
            for(var e : es){ if(cnt >= 5 || e.getValue() < bs * 0.6) break; cnt++; String z = e.getKey(); int[] q = z.length() <= 2 ? new int[0] : Arrays.stream(z.substring(1, z.length() - 1).split(", ")).mapToInt(Integer::parseInt).toArray(); double v = quick(mk.apply(q), 420, 60); int nc = 0; for(int k = 0; k < n; k++) if(q[k] < lim[k] - 1) nc++; v *= 1 - 0.002 * nc; if(v > lb){ lb = v; lq = q; } }
            bch = lq; bs = lb; }
            if(best == null || bs > bbs * 1.15 + 1e-9){ best = mk.apply(bch); bbs = bs; anyR = !rOut.isEmpty(); }
        }
        double bs = bbs;
        //没有出口就直接贴着机器收
        if(bs <= 1e-6 || oP.isEmpty()){ for(int k = 0; k < 2; k++){ Sim.Setup t = best.copy(); for(C c : k == 0 ? oS : oS) if(!has(t, c)){ if(k == 0 && c.kind.equals("router")) continue; Sim.P p = port(c); p.out = true; t.ports.add(p); } for(C c : oLS) if(oL.isEmpty() && !has(t, c)){ Sim.P p = port(c); p.outLiquid = true; t.ports.add(p); } double sc = quick(t, 90, 40); if(sc > bs * (anyR ? 1.15 : 1.02) + 1e-9){ bs = sc; best = t; } } }
        //去掉没用的进口
        if(bs > 0) for(int k = best.ports.size() - 1; k >= 0; k--){ if(best.ports.get(k).items == null) continue; Sim.Setup t = best.copy(); t.ports.remove(k); double sc = quick(t, 120, 60); if(sc >= bs * 0.985){ best = t; bs = Math.max(bs, sc); } }
        //原料口放行（末端是外接的直通线）
        if((!oP.isEmpty() || anyR) && !(goal > 0 && bs >= goal * 0.93)){ Sim.Setup t = best.copy(); t.refuseRaw = false; double sc = quick(t, 120, 60); if(sc > bs * 1.10 + 1e-9){ bs = sc; best = t; } }
        //机器憋满了又有空边：作者留给外面接的出口；缺料又有空边：直接贴着喂
        if(goal > 0 && bs < goal * 0.95) for(int pass = 0; pass < 3; pass++){ Sim m = sim(best); m.run(120); Sim.Setup t = best.copy(); boolean ch = false;
            if(pass == 2){ for(Building z : m.builds) if(z instanceof Unloader.UnloaderBuild u){ boolean st2 = false; for(Building y : z.proximity) if(y instanceof StorageBlock.StorageBuild || y instanceof Port.PortBuild q && q.items.any()) st2 = true; if(st2) continue; Item ci = u.sortItem; List<Item> it = new ArrayList<>(); if(ci != null){ if(raw.contains(ci)) it.add(ci); }else it.addAll(raw); if(it.isEmpty()) continue; var a = around(m, z); a.removeIf(q -> q[0] >= 0 && q[1] >= 0 && q[0] < s.width && q[1] < s.height); if(a.isEmpty()) continue; Sim.P p = new Sim.P(); p.tx = a.get(0)[0]; p.ty = a.get(0)[1]; p.bx = z.tileX() - m.ox; p.by = z.tileY() - m.oy; p.kind = "stock:unloader"; p.items = it.toArray(new Item[0]); p.w = new float[it.size()]; Arrays.fill(p.w, 1); boolean clash = false; for(Sim.P o : t.ports) if(o.tx == p.tx && o.ty == p.ty) clash = true; if(!clash){ t.ports.add(p); ch = true; } } }
            else
            if(pass == 0){ for(C c : oLS) if(!has(t, c) && m.at(c.bx, c.by) instanceof GenericCrafter.GenericCrafterBuild g && !g.shouldConsume()){ Sim.P p = port(c); p.outLiquid = true; t.ports.add(p); ch = true; } for(C c : oS) if(c.kind.equals("direct") && !has(t, c) && m.at(c.bx, c.by) instanceof GenericCrafter.GenericCrafterBuild g && !g.shouldConsume()){ Sim.P p = port(c); p.out = true; t.ports.add(p); ch = true; } }
            else for(C c : inS) if(m.at(c.bx, c.by) instanceof GenericCrafter.GenericCrafterBuild g && g.shouldConsume() && g.efficiency <= 0){ List<Item> lack = new ArrayList<>(); for(Item i : miss) if(uses(g, i) && g.items.get(i) < 2) lack.add(i); C z = c; if(has(t, c)) for(int[] q : around(m, c.b)){ C y = new C(); y.b = c.b; y.bx = c.bx; y.by = c.by; y.kind = c.kind; y.tx = q[0]; y.ty = q[1]; if(!has(t, y)){ z = y; break; } } if(lack.isEmpty() || has(t, z)) continue; t.ports.addAll(feed(z, lack, 0, 1)); ch = true; }
            if(ch){ double sc = quick(t, 150, 60); if(sc > bs * 1.05 + 1e-9){ bs = sc; best = t; } } }
        return new Object[]{best, bs};
    }
    static boolean has(Sim.Setup t, C c){ for(Sim.P p : t.ports) if(p.tx == c.tx && p.ty == c.ty) return true; return false; }
    boolean stored(Sim m, Item i, C c){ return c.kind.equals("store") && s.tiles.contains(t -> t.block instanceof Unloader); }
    static long key(C c){ return (long)(c.tx + 500) * 100000 + c.ty + 500; }
    List<Sim.P> feed(C c, List<Item> f, int ch, int lim){
        Sim.P p = port(c);
        if(lim == 1 || ch == 0){ p.items = f.toArray(new Item[0]); p.w = new float[f.size()]; for(int i = 0; i < p.w.length; i++) p.w[i] = Math.max(0.01f, consI.getOrDefault((int)f.get(i).id, 0.1f) - prodI.getOrDefault((int)f.get(i).id, 0f)); }
        else{ p.items = new Item[]{f.get(ch - 1)}; p.w = new float[]{1}; }
        return List.of(p);
    }

    double prelim(Sim.Setup base){ Sim m0 = sim(base); List<C> oP = new ArrayList<>(), a = new ArrayList<>(), b = new ArrayList<>(), c = new ArrayList<>(); outputs(m0, oP, a, b, c); Sim.Setup t = base.copy(); for(C z : oP){ Sim.P p = port(z); p.out = true; t.ports.add(p); } Sim m = sim(t); m.run(hasUnit ? 60 : 90); m.resetCount(); m.run(hasUnit ? 60 : 40); double v = score(m), use = 0; for(Item i : raw) use += Math.max(0, -m.net(i)) * Math.max(0.3, i.cost); int got = 0; for(Item i : raw) if(reached(m, i)) got++; return v + use * 0.01 + got * 0.5; }

    // ---------- 核心位置候选
    List<int[]> corePlaces(){ //{type, x, y, score}
        boolean[][] occ = new boolean[s.width][s.height]; List<int[]> r = new ArrayList<>(); Sim.Setup b = base(); Sim m = sim(b);
        for(int x = 0; x < s.width; x++) for(int y = 0; y < s.height; y++) occ[x][y] = m.grid[x][y] != null;
        String[] types = planet.equals("erekir") ? CTE : new String[]{"shard", "foundation", "nucleus"};
        Set<String> seen = new HashSet<>(); for(int k = 2; k >= 0; k--){ int z = Sim.coreBlock(types[k]).size;
            for(int x = -z; x <= s.width; x++) for(int y = -z; y <= s.height; y++){
                boolean ok = true; for(int a = 0; a < z && ok; a++) for(int c = 0; c < z && ok; c++){ int px = x + a, py = y + c; if(px >= 0 && py >= 0 && px < s.width && py < s.height && occ[px][py]) ok = false; } if(!ok) continue;
                Set<Building> t = new HashSet<>(); int sc = 0;
                for(int a = 0; a < z; a++) for(int[] q : new int[][]{{x + a, y - 1}, {x + a, y + z}, {x - 1, y + a}, {x + z, y + a}}){ if(q[0] < 0 || q[1] < 0 || q[0] >= s.width || q[1] >= s.height) continue; Building g = m.grid[q[0]][q[1]]; if(g == null || !t.add(g)) continue;
                    if(g instanceof Unloader.UnloaderBuild){ boolean st = false; for(Building n : g.proximity) if(n instanceof StorageBlock.StorageBuild) st = true; sc += st ? 10 : 100; }
                    else if(g instanceof DirectionalUnloader.DirectionalUnloaderBuild){ int fx = g.tileX() - m.ox - D[g.rotation][0], fy = g.tileY() - m.oy - D[g.rotation][1]; if(fx >= x && fy >= y && fx < x + z && fy < y + z) sc += 100; }
                    else if(isBelt(g)){ int fx = g.tileX() - m.ox + D[g.rotation][0], fy = g.tileY() - m.oy + D[g.rotation][1]; if(fx >= x && fy >= y && fx < x + z && fy < y + z) sc += 60; }
                    else if(g instanceof StorageBlock.StorageBuild) sc += 80;
                    else if(isBridge(g) && linkOf(g) == null) sc += 30;
                    else if(g instanceof Junction.JunctionBuild || g instanceof Sorter.SorterBuild || g instanceof OverflowGate.OverflowGateBuild || g instanceof Router.RouterBuild) sc += 25;
                    else if(g.block instanceof GenericCrafter c && c.outputItems != null) sc += 8; }
                if(sc > 0){ StringBuilder sb = new StringBuilder(); List<Integer> ids = new ArrayList<>(); for(Building g : t) if(g instanceof Unloader.UnloaderBuild || g instanceof DirectionalUnloader.DirectionalUnloaderBuild || g instanceof StorageBlock.StorageBuild || isBelt(g) || isBridge(g) || g instanceof Junction.JunctionBuild || g instanceof Sorter.SorterBuild || g instanceof OverflowGate.OverflowGateBuild || g instanceof Router.RouterBuild || g.block instanceof GenericCrafter) ids.add(g.pos()); Collections.sort(ids); if(seen.add(ids.toString())) r.add(new int[]{k, x, y, sc}); }
            } }
        r.sort((p, q) -> q[3] - p[3]); return r;
    }

    Sim.Setup base(){
        Sim.Setup b = new Sim.Setup(); b.planet = planet; if(planet.equals("erekir")) b.floor = "arkyic-stone";
        if(hasDrill || hasFrack) b.floor = "darksand"; if(opt.containsKey("floor")) b.floor = opt.get("floor"); if(opt.containsKey("ore")) b.ore = "ore-" + opt.get("ore").replace("ore-", ""); b.pump = pumpFloor;
        if(opt.containsKey("units")) b.units = Arrays.asList(opt.get("units").split(",")); else for(String u : logicUnits) if(b.units.size() < 4) b.units.add(u + ":2"); if("0".equals(opt.get("ext"))) b.ext = false; 
        return b;
    }
    static final String[] CT = {"shard", "foundation", "nucleus"}, CTE = {"bastion", "citadel", "acropolis"};

    Sim.Setup manual(){ //in=tx,ty>bx,by:sand*2+coal*1;…  out=tx,ty;…  liq=tx,ty>bx,by:water;…  core=nucleus@x,y
        if(!opt.containsKey("in") && !opt.containsKey("out") && !opt.containsKey("liq") && !"1".equals(opt.get("asis"))) return null;
        Sim.Setup b = base(); core(b);
        for(String k : new String[]{"in", "liq"}) if(opt.containsKey(k)) for(String e : opt.get(k).split(";")){ if(e.isBlank()) continue; String[] a = e.split("[>:]"); Sim.P p = new Sim.P(); p.tx = xy(a[0])[0]; p.ty = xy(a[0])[1]; p.bx = xy(a[1])[0]; p.by = xy(a[1])[1];
            if(k.equals("liq")) p.liquid = content.liquid(a[2]); else{ String[] it = a[2].split("\\+"); p.items = new Item[it.length]; p.w = new float[it.length]; for(int i = 0; i < it.length; i++){ String[] q = it[i].split("\\*"); p.items[i] = content.item(q[0]); p.w[i] = q.length > 1 ? Float.parseFloat(q[1]) : 1; } if(a.length > 3) p.rate = Float.parseFloat(a[3]); } b.ports.add(p); }
        if(opt.containsKey("out")) for(String e : opt.get("out").split(";")){ if(e.isBlank()) continue; Sim.P p = new Sim.P(); p.tx = xy(e)[0]; p.ty = xy(e)[1]; p.out = true; p.outLiquid = true; b.ports.add(p); }
        if("1".equals(opt.get("rawout"))) b.refuseRaw = false;
        return b;
    }
    static int[] xy(String t){ String[] p = t.split(","); return new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim())}; }
    boolean core(Sim.Setup b){ String c = opt.get("core"); if(c == null || c.equals("none")) return false; String[] a = c.split("@"); b.coreType = a[0]; b.cx = xy(a[1])[0]; b.cy = xy(a[1])[1]; return true; }

    public String solve(){
        analyse(); goal(); Map<String, Object> o = new LinkedHashMap<>(); o.put("file", file); o.putAll(Text.basics(s));
        Sim.Setup best = manual(); double bs = 0;
        List<Sim.Setup> tries = new ArrayList<>();
        if(best == null){
            boolean sc = s.tiles.contains(t -> t.block instanceof CoreBlock);
            Sim.Setup b = base(); if(core(b)) tries.add(b);
            else{
                boolean needCore = hasUnload;
                if(!sc && needCore && !"none".equals(opt.get("core"))){ int k = 0; Set<String> seen = new HashSet<>(); List<int[]> pl = corePlaces(); int K = Integer.parseInt(opt.getOrDefault("places", "14")); int[] per = new int[3];
                    for(int[] p : pl){ if(k >= K) continue; if(p[3] < pl.get(0)[3] * 0.4) break; per[p[0]]++; k++; Sim.Setup t = b.copy(); t.coreType = (planet.equals("erekir") ? CTE : CT)[p[0]]; t.cx = p[1]; t.cy = p[2]; tries.add(t); } }
                boolean inner = s.tiles.contains(t -> t.block instanceof StorageBlock && !(t.block instanceof CoreBlock)); boolean drv = s.tiles.contains(t -> t.block instanceof MassDriver); if(tries.isEmpty() || inner) tries.add(b); else if(drv) tries.add(0, b); else if(prodI.size() > 0) tries.add(b);
                if(hasDrill && !opt.containsKey("ore") && !opt.containsKey("floor")){ List<Item> mine = new ArrayList<>(); for(Item i : raw) if(i != Items.sand && content.block("ore-" + i.name) != null) mine.add(i); if(raw.isEmpty() && prodI.isEmpty()) mine.add(Items.titanium); for(Item i : mine){ Sim.Setup t = b.copy(); t.ore = "ore-" + i.name; tries.add(t); } }
            }
            Set<Sim.Setup> dead = Collections.newSetFromMap(new IdentityHashMap<>()); int cap = Integer.parseInt(opt.getOrDefault("k", "3")); List<Sim.Setup> cored = new ArrayList<>(); for(Sim.Setup t : tries) if(t.coreType != null) cored.add(t);
            if(cored.size() > cap){ Map<Sim.Setup, Double> pre = new IdentityHashMap<>(); int ix = 0; for(Sim.Setup t : cored) pre.put(t, prelim(t) * (1 - 0.003 * ix++)); List<Sim.Setup> so = new ArrayList<>(cored); so.sort((x, y) -> Double.compare(pre.get(y), pre.get(x))); if(opt.containsKey("debug")) for(Sim.Setup t : so) System.err.println("pre " + t.coreType + "@" + t.cx + "," + t.cy + " " + pre.get(t)); Set<Sim.Setup> keepS = Collections.newSetFromMap(new IdentityHashMap<>()); for(int z = 0; z < cap; z++) keepS.add(so.get(z)); keepS.add(cored.get(0)); tries.removeIf(t -> t.coreType != null && !keepS.contains(t)); if(pre.get(so.get(0)) <= 1e-9){ dead.addAll(keepS); tries.sort(Comparator.comparingInt(t -> t.coreType == null ? 0 : 1)); } }
            for(Sim.Setup t : tries){ if(goal > 0 && bs >= goal * 0.95) break; if(bs > 0 && dead.contains(t)){ if(goal > 0 && bs < goal * 0.9 && best != null && !flipDrv){ Object[] r = flip(b, bs); if(r != null){ best = (Sim.Setup)r[0]; bs = (Double)r[1]; } } if(goal > 0 && bs >= goal * 0.5) break; } if(opt.containsKey("debug")) System.err.println("try core=" + t.coreType + "@" + t.cx + "," + t.cy + " floor=" + t.floor + " ore=" + t.ore); int nn = notes.size(); Object[] r = wire(t); double v = (Double)r[1]; if(opt.containsKey("debug")) System.err.println("  -> " + v); if(best == null || v > bs * 1.02 + 1e-9){ best = (Sim.Setup)r[0]; bs = v; for(int z = 0; z < nn; z++) notes.remove(0); }else while(notes.size() > nn) notes.remove(notes.size() - 1); }
            if(goal > 0 && bs < goal * 0.5){ Set<Item> cyc = new HashSet<>(); for(int i : prodI.keySet()) if(consI.containsKey(i) || optI.containsKey(i)) cyc.add(content.item(i)); if(!cyc.isEmpty()){ int cnt = 0; for(Sim.Setup t0 : new ArrayList<>(tries)){ if(cnt++ >= 3 || bs >= goal * 0.9) break; Sim.Setup t = t0.copy(); t.kick = true; t.kickI = cyc; int nn = notes.size(); Object[] r = wire(t); if((Double)r[1] > bs * 1.15 + 1e-9){ best = (Sim.Setup)r[0]; bs = (Double)r[1]; for(int z = 0; z < nn; z++) notes.remove(0); notes.remove("needs a hand start"); notes.add("needs a hand start"); }else while(notes.size() > nn) notes.remove(notes.size() - 1); } } }
            if(goal > 0 && bs < goal * 0.9 && !flipDrv){ Object[] r = flip(b, bs); if(r != null){ best = (Sim.Setup)r[0]; bs = (Double)r[1]; } }
            if(hasGen && bs > 0 && !opt.containsKey("ext")){ Sim.Setup t = best.copy(); t.ext = false; double v = s.tiles.contains(z -> z.block instanceof ImpactReactor) ? 0 : quick(t, 120, 40); if(v < bs * 0.5) notes.add("needs outside power"); }
        }
        full(o, best);
        return J.o(o);
    }

    boolean flipped; Object[] flip(Sim.Setup b, double bs){ if(flipped || !s.tiles.contains(t -> t.block instanceof MassDriver)) return null; flipped = true; Sim m0 = sim(b); boolean any = false; for(Building z : m0.builds) if(z instanceof MassDriver.MassDriverBuild d && driverOut0(m0, d)) any = true; if(!any) return null; flipDrv = true; int nn = notes.size(); Object[] r = wire(b); if((Double)r[1] > bs * 1.05){ for(int z = 0; z < nn; z++) notes.remove(0); return r; } flipDrv = false; while(notes.size() > nn) notes.remove(notes.size() - 1); return null; }

    // ---------- 正式测
    double goal = 0; //理论满产的得分；到了就不再往下试
    void goal(){ if(hasUnit) return; if(hasGen){ if(!prodI.isEmpty() && hasFinal()) return; double g = 0; for(Stile q : s.tiles){ if(q.block instanceof PowerGenerator pg && !(q.block instanceof mindustry.world.blocks.sandbox.PowerSource)) g += pg.powerProduction * 60; if(q.block.consPower != null && !q.block.consPower.buffered) g -= q.block.consPower.usage * 60; } if(g > 0) goal = g * 0.1; return; } double od = 1; for(Stile q : s.tiles) if(q.block instanceof OverdriveProjector o) od = Math.max(od, o.speedBoost); for(Stile q : s.tiles) if(q.block instanceof GenericCrafter g && g.outputItems != null) for(ItemStack k : g.outputItems) if(!noOut().contains(k.item) && !raw.contains(k.item) && consI.getOrDefault((int)k.item.id, 0f) == 0) goal += k.amount * 3600.0 / g.craftTime * Math.max(k.item.cost, 0.3) * od; if(goal == 0) for(var e : prodI.entrySet()){ Item i = content.item(e.getKey()); double net = e.getValue() - consI.getOrDefault(e.getKey(), 0f); if(!raw.contains(i) && !noOut().contains(i) && net > e.getValue() * 0.3) goal += net * 60 * Math.max(i.cost, 0.3) * od; }
        if(goal == 0) for(var e : prodL.entrySet()) if(prodI.isEmpty() && consL.getOrDefault(e.getKey(), 0f) == 0 && e.getValue() < 9000f) goal += e.getValue() * 0.5 * od; }
    boolean powerMain;
    double main(Sim m, Item mi){ return powerMain ? (m.pMade - m.pNeed) * 60 / m.tick : mi == null ? score(m) : m.net(mi); }
    void full(Map<String, Object> o, Sim.Setup st){
        Sim m = sim(st); o.put("placed", m.builds.size() + "/" + s.tiles.size); if(!m.invalid.isEmpty()){ o.put("invalid", m.invalid); o.put("invalidAt", m.invalidAt.subList(0, Math.min(12, m.invalidAt.size()))); }
        o.put("planet", planet); if(needWall) notes.add("needs wall ore"); if(hasPump) o.put("pump", pumpFloor); o.put("floor", st.floor + (st.ore == null ? "" : "+" + st.ore)); if(m.schemCore) o.put("core", "in schematic: " + m.core.block.name); else o.put("core", st.coreType == null ? null : st.coreType + "@" + st.cx + "," + st.cy);
        if(opt.containsKey("fast")){ String[] w = opt.get("fast").split(","); m.run(Float.parseFloat(w[0])); m.resetCount(); m.run(Float.parseFloat(w[w.length - 1])); Map<String, Object> x = new LinkedHashMap<>(), lx = new LinkedHashMap<>(); for(Item i : content.items()){ double v = m.net(i); if(Math.abs(v) > 0.5) x.put(i.name, v); } for(Liquid l : content.liquids()){ double v = m.netL(l); if(Math.abs(v) > 0.05) lx.put(l.name, v); } o.keySet().removeAll(List.of("desc", "blocks", "cost", "name")); o.put("net_per_min", x); o.put("net_liquid_per_s", lx); o.put("net_power", (m.pMade - m.pNeed) * 60 / m.tick); if(!m.units.isEmpty()) o.put("units", m.units); o.put("score", score(m)); o.put("lost", m.lost()); return; }
        float win = 60; double prev = -1; int k = 0; int maxW = Integer.parseInt(opt.getOrDefault("maxw", hasUnit ? "12" : "14")); List<Double> sc = new ArrayList<>(); m.run(30);
        while(true){ m.resetCount(); m.run(win); double v = score(m); sc.add(v); k++; if(k >= 4 && Math.abs(v - prev) <= 0.02 * Math.max(v, prev) && Math.abs(v - sc.get(sc.size() - 3)) <= 0.03 * Math.max(v, 1e-9) && v > 0 || k >= maxW || k >= 6 && v <= 1e-6 && prev <= 1e-6) break; prev = v; }
        o.put("warm_s", 30 + (k - 1) * win); float mw = hasUnit ? 1200 : 180; if(hasUnit) m.run(600); m.resetCount(); Map<String, double[]> util = new TreeMap<>(); int n = Math.round(mw * 60);
        for(int i = 0; i < n; i++){ m.step(); if(i % 10 == 0) for(Building b : m.builds) if(b.block instanceof GenericCrafter || b.block instanceof PowerGenerator || b.block instanceof Separator || b.block instanceof UnitFactory || b.block instanceof Reconstructor || b.block instanceof OverdriveProjector || b.block instanceof Drill || b.block instanceof Pump){ double[] u = util.computeIfAbsent(b.block.name, z -> new double[2]); u[0]++; if(b instanceof ConsumeGenerator.ConsumeGeneratorBuild g) u[1] += g.productionEfficiency; else if(b instanceof PowerGenerator.GeneratorBuild g) u[1] += g.productionEfficiency; else if(b.shouldConsume() && b.enabled) u[1] += b.efficiency; } }
        if(opt.containsKey("dump")) for(Building b : m.builds){ StringBuilder z = new StringBuilder("  " + b.block.name + "@" + (b.tileX() - m.ox) + "," + (b.tileY() - m.oy) + " r" + b.rotation + " eff=" + J.o((double)b.efficiency) + (b.shouldConsume() ? "" : " idle") + (b.enabled ? "" : " OFF")); if(b.power != null && b.block.consumesPower) z.append(" pw=").append(J.o((double)b.power.status)); if(b instanceof mindustry.world.blocks.heat.HeatBlock h) z.append(" heat=").append(J.o((double)h.heat())); if(b instanceof mindustry.world.blocks.heat.HeatConsumer h) z.append(" need=").append(J.o((double)h.heatRequirement())); if(b.items != null && b.items.any()){ z.append(" {"); for(Item i : content.items()) if(b.items.get(i) > 0) z.append(i.name).append(':').append(b.items.get(i)).append(' '); z.append('}'); } if(b.liquids != null) for(Liquid l : content.liquids()) if(b.liquids.get(l) > 0.05f) z.append(' ').append(l.name).append('=').append(J.o((double)b.liquids.get(l))).append('/').append((int)b.block.liquidCapacity); if(!b.isValid()) z.append(" DEAD"); System.err.println(z); }
        Item mi = null; double mv = 0; Map<String, Object> out = new LinkedHashMap<>(), in = new LinkedHashMap<>(), lo = new LinkedHashMap<>(), li = new LinkedHashMap<>();
        for(Item i : content.items()){ double v = m.net(i); if(v > 0.5){ out.put(i.name, v); double w = v * i.cost * (raw.contains(i) ? 0.001 : 1); if(w > mv){ mv = w; mi = i; } }else if(v < -0.5) in.put(i.name, -v); }
        for(Liquid l : content.liquids()){ double v = m.netL(l); if(v > 0.05) lo.put(l.name, v); else if(v < -0.05) li.put(l.name, -v); }
        o.put("out_per_min", out); o.put("in_per_min", in); if(!lo.isEmpty()) o.put("liquid_out_per_s", lo); if(!li.isEmpty()) o.put("liquid_in_per_s", li);
        double need = m.pNeed * 60 / m.tick, made = m.pMade * 60 / m.tick; o.put("power_use", need); o.put("power_made", made); o.put("power_nets", m.graphs); o.put("ext_power", m.extGraphs > 0);
        List<Object> pa = new ArrayList<>(); for(Building gb : m.graphReps){ if(gb.power == null) continue; PowerGraph pg = gb.power.graph; Building pick = null; int bestD = 1 << 20; for(Building z : m.builds) if(z.power != null && z.power.graph == pg){ int zx = z.tileX() - m.ox, zy = z.tileY() - m.oy, dd = Math.min(Math.min(zx, s.width - 1 - zx), Math.min(zy, s.height - 1 - zy)); int sc2 = (z instanceof PowerNode.PowerNodeBuild ? 0 : z.block instanceof PowerDiode ? 1000 : z.block instanceof Battery ? 2000 : 3000) + dd; if(sc2 < bestD){ bestD = sc2; pick = z; } } if(pick != null){ Map<String, Object> q = new LinkedHashMap<>(); q.put("at", new int[]{pick.tileX() - m.ox, pick.tileY() - m.oy}); q.put("block", pick.block.name); q.put("use", pg.getLastPowerNeeded() * 60); q.put("made", pg.getLastPowerProduced() * 60); pa.add(q); } } o.put("power_at", pa);
        if(!m.units.isEmpty()){ Map<String, Object> u = new TreeMap<>(); for(var e : m.units.entrySet()) u.put(e.getKey(), e.getValue() * 3600.0 / m.tick); o.put("units_per_min", u); }
        Map<String, Object> ut = new TreeMap<>(); for(var e : util.entrySet()) ut.put(e.getKey(), e.getValue()[1] / e.getValue()[0]); o.put("busy", ut);
        List<Object> ps = new ArrayList<>(); for(Sim.P p : st.ports){ Building pb = world.build(m.ox + p.tx, m.oy + p.ty); if(p.kind.startsWith("ext")){ Building eb = m.at(p.bx, p.by); if(eb != null) pb = world.build(m.ox + p.tx + Integer.signum(p.tx - (eb.tileX() - m.ox)), m.oy + p.ty + Integer.signum(p.ty - (eb.tileY() - m.oy))); } if(!(pb instanceof Port.PortBuild b)) continue; Map<String, Object> q = new LinkedHashMap<>(); q.put("at", new int[]{p.tx, p.ty}); q.put("kind", p.kind);
            if(p.items != null){ Map<String, Object> z = new LinkedHashMap<>(); for(Item i : p.items) z.put(i.name, b.in[i.id] * 3600 / m.tick); q.put("in", z); q.put("to", new int[]{p.bx, p.by}); }
            if(p.liquid != null){ q.put("liquid", p.liquid.name); q.put("per_s", b.lin[p.liquid.id] * 60 / m.tick); q.put("to", new int[]{p.bx, p.by}); }
            if(p.out){ Map<String, Object> z = new LinkedHashMap<>(); for(Item i : content.items()) if(b.got[i.id] > 0) z.put(i.name, b.got[i.id] * 3600 / m.tick); if(z.isEmpty()) continue; q.put("out", z); }
            if(p.outLiquid && p.items == null){ Map<String, Object> z = new LinkedHashMap<>(); for(Liquid i : content.liquids()) if(b.lgot[i.id] > 0) z.put(i.name, b.lgot[i.id] * 60 / m.tick); if(z.isEmpty() && !p.out) continue; if(!z.isEmpty()) q.put("liquid_out", z); }
            ps.add(q); }
        Map<String, Object> tu = new TreeMap<>(); for(Building z : m.builds) if(z instanceof Turret.TurretBuild tb){ int[] c = (int[])tu.computeIfAbsent(z.block.name, w -> new int[2]); c[1]++; if(tb.hasAmmo() && (z.power == null || z.block.consPower == null || z.power.status > 0.9f)) c[0]++; } if(!tu.isEmpty()) o.put("turrets_ready", tu);
        o.put("ports", ps); if(!st.refuseRaw) notes.add("raw items leave through the outlets"); String mn = mi == null ? null : mi.name; double pw = made - need; powerMain = hasGen && pw > 0 && pw * 0.1 > mv; if(powerMain){ mi = null; mn = "power"; } else if(!m.units.isEmpty()) mn = "units"; else if((mi == null || mv < 5) && !lo.isEmpty()) mn = "liquid:" + lo.keySet().iterator().next(); double v0 = main(m, mi); o.put("main", mn); o.put("main_per_min", powerMain ? pw : mn != null && mn.startsWith("liquid:") ? ((Number)lo.values().iterator().next()).doubleValue() : v0); if(mn != null && mn.startsWith("liquid:")) mi = null;
        if(powerMain && m.sources.size() > 0){ for(int i = 0; i < 9000; i++){ for(Building b : m.sources) b.enabled = false; if(i == 5400) m.resetCount(); m.step(); } o.put("self_sustain", (m.pMade - m.pNeed) * 60 / m.tick); m = sim(st); m.run(30 + k * win); }
        //长跑、断料、堵出口、断电
        Map<String, Object> test = new LinkedHashMap<>();
        if(!"0".equals(opt.get("tests")) && v0 > 1e-6 && !hasUnit){
            m.run(420); m.resetCount(); m.run(90); test.put("after_10min", main(m, mi) / v0);
            Set<Item> ins = new LinkedHashSet<>(); for(Item i : content.items()) if(in.containsKey(i.name)) ins.add(i);
            for(Item i : ins){ m.coreOff.add(i); for(var p : m.ports) for(var f : p.feeds) f.off.add(i); m.run(60); m.coreOff.remove(i); for(var p : m.ports) for(var f : p.feeds) f.off.remove(i); m.run(120); m.resetCount(); m.run(60); double r = main(m, mi) / v0; test.put("no_" + i.name, r); if(r < 0.9){ m = sim(st); m.run(30 + k * win); } }
            for(Liquid l : content.liquids()) if(li.containsKey(l.name)){ for(var p : m.ports) for(var f : p.feeds) if(f.liquid == l) f.liqOff = true; m.run(60); for(var p : m.ports) for(var f : p.feeds) f.liqOff = false; m.run(120); m.resetCount(); m.run(60); double r = main(m, mi) / v0; test.put("no_" + l.name, r); if(r < 0.9){ m = sim(st); m.run(30 + k * win); } }
            boolean anyOut = false; for(var p : m.ports) anyOut |= p.out || p.outLiquid; if(anyOut){ for(var p : m.ports) p.blocked = true; m.run(150); for(var p : m.ports) p.blocked = false; m.run(120); m.resetCount(); m.run(90); double r = main(m, mi) / v0; test.put("out_blocked", r); if(r < 0.9){ m = sim(st); m.run(30 + k * win); } }
            if(m.sources.size() > 0){ for(Building b : m.sources) b.enabled = false; for(int i = 0; i < 3600; i++){ for(Building b : m.sources) b.enabled = false; m.step(); } for(Building b : m.sources) b.enabled = true; m.run(150); m.resetCount(); m.run(90); test.put("no_power", main(m, mi) / v0); }
        }
        if(m.lost() > 0) test.put("lost_blocks", m.lost()); o.put("tests", test); o.put("notes", notes); o.put("sims", sims);
    }
}
