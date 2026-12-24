package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.ItemBridge.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Turns the game into short text. */
public class View{

    // ---- status ----

    static String time(float ticks){
        int s = (int)(ticks / 60f);
        return s >= 60 ? s / 60 + "m" + (s % 60 < 10 ? "0" : "") + s % 60 + "s" : s + "s";
    }

    static String waveLine(){
        StringBuilder s = new StringBuilder("wave ").append(state.wave);
        if(state.rules.winWave > 0) s.append("/").append(state.rules.winWave);
        if(state.rules.waves){
            if(state.rules.waveTimer) s.append(", next in ").append(time(state.wavetime));
            else s.append(", waves only on request");
        }else s.append(", no waves");
        int e = Groups.unit.count(u -> u.team != player.team() && u.team != Team.derelict);
        s.append(" · enemies ").append(e);
        return s.toString();
    }

    static String status(){
        return status(false);
    }

    static String status(boolean all){
        if(state.isMenu()) return NetCtl.line() + "in the menu, no match running. start <map> <mode> · join <address> <name> · sector groundZero · load <name> · maps · saves";
        StringBuilder s = new StringBuilder();
        Team team = player.team();
        s.append(state.rules.sector != null ? "campaign sector " + state.rules.sector.name() : "map " + state.map.plainName());
        s.append(" ").append(world.width()).append("x").append(world.height()).append(" · ").append(state.rules.sector != null ? "campaign" : state.rules.mode().name());
        s.append(" · t").append((long)state.tick).append(" (").append(time((float)state.tick)).append(") ").append(state.isPaused() ? "paused" : "RUNNING").append('\n');
        s.append(NetCtl.line());
        s.append(waveLine());
        if(state.gameOver) s.append(" · GAME OVER, ").append(state.won ? "won" : "lost");
        s.append(Cheat.suffix()).append('\n');

        for(CoreBuild c : team.cores()) s.append("core ").append(c.block.name).append('@').append(c.tile.x).append(',').append(c.tile.y).append(" hp ").append((int)c.health).append('/').append((int)c.maxHealth).append(" cap ").append(c.storageCapacity).append('\n');
        CoreBuild core = team.core();
        if(core != null){
            Seq<String> it = new Seq<>();
            for(Item i : content.items()){
                int n = core.items.get(i), r = Ctl.digest.perMinute(i);
                if(n > 0 || r > 0) it.add(i.name + " " + n + (r > 0 ? " (+" + r + "/min)" : ""));
            }
            s.append("  ").append(it.toString(" · ")).append('\n');
        }
        for(var d : state.teams.active){
            if(d.team == team || d.cores.isEmpty()) continue;
            s.append("enemy ").append(d.team.name).append(" cores: ").append(d.cores.toString(" ", c -> c.block.name + "@" + c.tile.x + "," + c.tile.y + " hp" + (int)c.health)).append('\n');
        }
        if(player.dead()) s.append("you: dead, respawning\n");
        else{
            Unit u = player.unit();
            s.append("you: ").append(u.type.name).append('@').append(u.tileX()).append(',').append(u.tileY()).append(" hp ").append((int)u.health).append('/').append((int)u.maxHealth);
            if(u.stack.amount > 0) s.append(" carrying ").append(u.item().name).append(' ').append(u.stack.amount);
            if(Pilot.friend != null) s.append(Pilot.assist ? " helping " : " following ").append(NetCtl.name(Pilot.friend));
            if(Pilot.fleeing) s.append(" FALLING BACK");
            if(Pilot.digItem != null) s.append(" digging ").append(Pilot.digItem.name);
            String q = Pilot.queueLine();
            s.append(" · ").append(q == null ? "idle" : q);
            if(Pilot.lastFail != null) s.append(" · last problem: ").append(Pilot.lastFail);
            s.append('\n');
        }
        if(all || state.isPaused() && Watch.round < 3){
            String p = power(false);
            if(!p.isEmpty()) s.append(p);
        }else s.append(powerLine());
        ObjectIntMap<String> mine = new ObjectIntMap<>();
        for(Unit u : team.data().units) if(!u.isPlayer()) mine.increment(u.type.name);
        if(mine.size > 0) s.append("units: ").append(Ctl.counts(mine)).append('\n');
        Seq<String> first = Watch.first();
        if(first.any()){
            s.append("look at first:\n");
            for(int i = 0; i < first.size; i++) s.append("  ").append(i + 1).append(". ").append(first.get(i)).append('\n');
        }
        String idle = builds(null, true, null, 0);
        if(all && !idle.isEmpty()) s.append("not working:\n").append(idle);
        else if(!all) s.append("more: status all\n");
        return s.toString();
    }

    // ---- power ----

    static String power(boolean full){
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        Seq<PowerGraph> graphs = new Seq<>();
        for(Building b : player.team().data().buildings) if(b.power != null && b.power.graph != null && seen.add(b.power.graph)) graphs.add(b.power.graph);
        graphs.removeAll(g -> g.producers.isEmpty() && g.consumers.isEmpty() && g.batteries.isEmpty());
        //bridges and other blocks with an unused power module
        graphs.removeAll(g -> g.producers.isEmpty() && g.batteries.isEmpty() && !g.consumers.contains(c -> c.block.consPower != null));
        graphs.sort(g -> -g.all.size);
        StringBuilder s = new StringBuilder();
        int i = 0;
        //the game scales these by the last frame's length, which says nothing while the clock stands still
        float frame = Time.delta;
        Time.delta = 1f;
        for(PowerGraph g : graphs){
            if(i++ >= (full ? 30 : 4)){
                s.append("… ").append(graphs.size - i + 1).append(" more power grids, see: power\n");
                break;
            }
            Building at = g.producers.any() ? g.producers.first() : g.all.first();
            s.append("power grid near ").append(at.tile.x).append(',').append(at.tile.y).append(": makes ").append(Strings.autoFixed(g.getPowerProduced() * 60, 1)).append("/s, needs ").append(Strings.autoFixed(g.getPowerNeeded() * 60, 1)).append("/s, satisfied ").append((int)(g.getSatisfaction() * 100)).append('%');
            if(g.getTotalBatteryCapacity() > 0) s.append(", battery ").append((int)g.getBatteryStored()).append('/').append((int)g.getTotalBatteryCapacity());
            if(full){
                ObjectIntMap<String> m = new ObjectIntMap<>();
                for(Building b : g.all) m.increment(b.block.name);
                s.append(" · ").append(Ctl.counts(m));
            }
            s.append('\n');
        }
        Time.delta = frame;
        return s.toString();
    }

    private static String powerLine(){
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        float make = 0, need = 0, stored = 0, cap = 0;
        int n = 0;
        float frame = Time.delta;
        Time.delta = 1f;
        for(Building b : player.team().data().buildings) if(b.power != null && b.power.graph != null && seen.add(b.power.graph) && !b.power.graph.producers.isEmpty()){
            make += b.power.graph.getPowerProduced() * 60;
            need += b.power.graph.getPowerNeeded() * 60;
            stored += b.power.graph.getBatteryStored();
            cap += b.power.graph.getTotalBatteryCapacity();
            n++;
        }
        Time.delta = frame;
        return n == 0 ? "" : "power: makes " + (int)make + "/s, needs " + (int)need + "/s" + (cap > 0 ? ", batteries " + (int)stored + "/" + (int)cap : "") + (n > 1 ? ", " + n + " separate grids" : "") + "\n";
    }

    static Seq<Building> turrets(Teams.TeamData d){
        Seq<Building> l = new Seq<>();
        for(Building b : d.buildings) if(b.block instanceof Turret) l.add(b);
        return l;
    }

    // ---- buildings ----

    /** @return why a building does nothing, or null when it works or has nothing to do */
    static String why(Building b){
        if(b instanceof ConstructBuild c) return "unfinished " + (int)(c.progress * 100) + "%";
        if(!b.enabled) return "switched off";
        if(b instanceof Turret.TurretBuild t && b.block instanceof ItemTurret it){
            if(!t.hasAmmo()) return "no ammo, takes " + it.ammoTypes.keys().toSeq().toString("/", i -> i.name);
            return null;
        }
        if(b instanceof UnitFactory.UnitFactoryBuild f){
            if(f.currentPlan == -1) return "no unit chosen, use: config " + b.tile.x + "," + b.tile.y + " <unit>";
        }
        if(b instanceof Turret.TurretBuild || b.block.consumers.length > 0 || b instanceof Drill.DrillBuild || b instanceof GenericCrafter.GenericCrafterBuild){
            Seq<String> miss = new Seq<>();
            for(Consume c : b.block.consumers){
                if(c.optional || c.booster) continue;
                float e;
                try{
                    e = c.efficiency(b);
                }catch(Throwable t){
                    continue;
                }
                if(e > 0.01f) continue;
                if(c instanceof ConsumePower) miss.add("power");
                else if(c instanceof ConsumeItems ci){
                    for(ItemStack s : ci.items) if(b.items == null || b.items.get(s.item) < s.amount) miss.add(s.item.name);
                }else if(c instanceof ConsumeLiquid cl) miss.add(cl.liquid.name);
                else if(c instanceof ConsumeLiquids cl) for(LiquidStack s : cl.liquids) miss.add(s.liquid.name);
                else if(c instanceof ConsumeItemDynamic cd){
                    for(ItemStack s : cd.items.get(b)) if(b.items.get(s.item) < s.amount) miss.add(s.item.name + " " + b.items.get(s.item) + "/" + s.amount);
                }else if(c instanceof ConsumeItemFilter cf && !(c instanceof ConsumeItemExplode)) miss.add(content.items().select(cf.filter::get).toString("/", i -> i.name));
                else miss.add(c.getClass().getSimpleName().replace("Consume", "").toLowerCase());
            }
            if(miss.size > 0) return "needs " + miss.toString(", ");
            if(b instanceof Drill.DrillBuild d){
                if(d.dominantItem == null) return "no ore";
                if(b.items.total() >= b.block.itemCapacity) return "full, nothing takes its " + d.dominantItem.name;
                return null;
            }
            if(b instanceof GenericCrafter.GenericCrafterBuild && !b.shouldConsume()) return "output full, nothing takes it";
            if(b instanceof UnitFactory.UnitFactoryBuild f && f.payload != null) return "finished unit can't get out";
            if(b.block.consPower != null && b.block.consPower.buffered == false && b.shouldConsume() && b.power.status < 0.5f) return "only " + (int)(b.power.status * 100) + "% power";
        }
        return null;
    }

    static String builds(@Nullable String filter, boolean idleOnly, @Nullable Point2 near, int r){
        ObjectMap<Block, Seq<Building>> by = new OrderedMap<>();
        for(Building b : player.team().data().buildings){
            Block k = b instanceof ConstructBuild c ? c.current : b.block;
            if(filter != null && !k.name.contains(filter)) continue;
            if(near != null && Math.max(Math.abs(b.tile.x - near.x), Math.abs(b.tile.y - near.y)) > r) continue;
            by.get(k, Seq::new).add(b);
        }
        StringBuilder s = new StringBuilder();
        for(Block k : by.keys().toSeq().sort(x -> x.category.ordinal() * 1000 + x.id)){
            Seq<Building> all = by.get(k);
            ObjectMap<String, Seq<Building>> reasons = new OrderedMap<>();
            int pauses = 0;
            for(Building b : all){
                String w = why(b);
                float share = Watch.share(b);
                //a hopper that is empty for a second is no shortage
                if(w != null && share >= 0 && share < 0.4f){
                    pauses++;
                    continue;
                }
                if(w != null) reasons.get(w + (share >= 0 ? share > 0.9f ? " all the time" : " most of the time" : ""), Seq::new).add(b);
            }
            if(idleOnly && reasons.isEmpty()) continue;
            boolean list = filter != null && !(k instanceof Conveyor);
            s.append("  ").append(k.name).append('×').append(all.size);
            if(!idleOnly && list) s.append(" @ ").append(coords(all, 40));
            s.append('\n');
            for(var e : reasons) s.append("     ").append(e.value.size).append(' ').append(e.key).append(" @ ").append(coords(e.value, 8)).append('\n');
            if(pauses > 0 && !idleOnly) s.append("     ").append(pauses).append(" pause now and then\n");
        }
        return s.toString();
    }

    /** What the player may see of the other side, like the game shows it: nothing that lies in fog. */
    static Seq<Building> foes(){
        Seq<Building> l = new Seq<>();
        for(var d : state.teams.active) if(d.team != player.team()) for(Building b : d.buildings) if(!b.inFogTo(player.team())) l.add(b);
        return l;
    }

    static String enemyBuilds(@Nullable String filter, @Nullable Point2 near, int r){
        boolean turrets = filter != null && "turrets".startsWith(filter);
        ObjectMap<Block, Seq<Building>> by = new OrderedMap<>();
        for(Building b : foes()){
            if(turrets ? !(b.block instanceof Turret) : filter != null && !b.block.name.contains(filter)) continue;
            if(near != null && Math.max(Math.abs(b.tile.x - near.x), Math.abs(b.tile.y - near.y)) > r) continue;
            by.get(b.block, Seq::new).add(b);
        }
        StringBuilder s = new StringBuilder();
        for(Block k : by.keys().toSeq().sort(x -> x.category.ordinal() * 1000 + x.id)){
            Seq<Building> all = by.get(k);
            s.append("  ").append(k.name).append('×').append(all.size);
            if(k instanceof Turret t) s.append(" (range ").append(Math.round(t.range / 8f)).append(t.targetAir ? t.targetGround ? ", air+ground" : ", air only" : ", ground only").append(')');
            if(filter != null && !(k instanceof Conveyor)) s.append(" @ ").append(coords(all, 40));
            int dry = k instanceof Turret ? all.count(b -> !armed(b)) : 0;
            if(dry > 0) s.append(" · ").append(dry).append(" can't fire right now");
            s.append('\n');
        }
        return s.toString();
    }

    static String threat(int[] p, @Nullable int[] q, boolean air){
        Seq<Building> l = foes().select(b -> b.block instanceof Turret t && (air ? t.targetAir : t.targetGround));
        String what = air ? "air" : "ground";
        if(q == null){
            Seq<Building> hit = l.select(b -> b.within(p[0] * 8, p[1] * 8, ((Turret.TurretBuild)b).range() + b.hitSize() / 2f));
            return hit.isEmpty() ? "no enemy turret reaches " + what + " units at " + p[0] + "," + p[1] : hit.size + " reach " + what + " units at " + p[0] + "," + p[1] + ": " + byName(hit);
        }
        float len = Mathf.dst(p[0], p[1], q[0], q[1]);
        int n = Math.max(1, Math.round(len / 10f)), first = -1;
        StringBuilder s = new StringBuilder();
        for(int i = 0; i <= n; i++){
            float x = Mathf.lerp(p[0], q[0], i / (float)n), y = Mathf.lerp(p[1], q[1], i / (float)n);
            Seq<Building> hit = l.select(b -> b.within(x * 8, y * 8, ((Turret.TurretBuild)b).range() + b.hitSize() / 2f));
            if(hit.isEmpty() && first < 0) continue;
            if(first < 0 && i > 0) s.append("  nothing until\n");
            if(first < 0) first = i;
            s.append("  ").append(Math.round(x)).append(',').append(Math.round(y)).append(": ").append(hit.isEmpty() ? "none" : byName(hit)).append('\n');
        }
        return (first < 0 ? "no enemy turret reaches " + what + " units on that way" : "enemy turrets that reach " + what + " units on the way, every 10 tiles:\n" + s).trim();
    }

    /** A team with free resources fills its turrets by itself. */
    private static boolean armed(Building b){
        return ((Turret.TurretBuild)b).hasAmmo() || b.cheating() && b.block instanceof ItemTurret;
    }

    private static String byName(Seq<Building> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(Building b : l) m.increment(b.block.name + (armed(b) ? "" : "(no ammo)"));
        return Ctl.counts(m);
    }

    static String coords(Seq<? extends Building> l, int max){
        StringBuilder s = new StringBuilder();
        for(int i = 0; i < l.size && i < max; i++) s.append(i > 0 ? " " : "").append(l.get(i).tile.x).append(',').append(l.get(i).tile.y);
        if(l.size > max) s.append(" … +").append(l.size - max);
        return s.toString();
    }

    static String at(int x, int y){
        Tile t = world.tile(x, y);
        if(t == null) return "outside the map";
        StringBuilder s = new StringBuilder();
        s.append(x).append(',').append(y).append(": floor ").append(t.floor().name);
        if(t.overlay() != Blocks.air) s.append(" · ").append(t.overlay().name);
        if(t.drop() != null) s.append(" · digs ").append(t.drop().name);
        if(t.floor().isDeep()) s.append(" · too deep to build");
        if(t.build == null){
            if(t.block() != Blocks.air) s.append(" · ").append(t.block().name).append(t.block().alwaysReplace ? " (can be built over)" : t.breakable() ? " (removable)" : " (solid)");
            return s.append('\n').toString();
        }
        Building b = t.build;
        Block k = b.block;
        s.append('\n').append(b.team.name).append(' ').append(k.name).append('@').append(b.tile.x).append(',').append(b.tile.y).append(' ').append(k.size).append('x').append(k.size);
        if(k.rotate) s.append(" facing ").append(Plan.arrows[b.rotation]);
        s.append(" hp ").append((int)b.health).append('/').append((int)b.maxHealth).append('\n');
        if(b.team != player.team()) return s.toString();
        String w = why(b);
        float share = Watch.share(b);
        s.append("  ").append(w == null ? "working or ready" : w);
        if(share >= 0.1f) s.append(" (stood still ").append((int)(share * 100)).append("% of the last half minute)");
        if(b.items != null && b.items.total() > 0 && !(b instanceof CoreBuild)) s.append(" · holds ").append(items(b.items));
        if(b.liquids != null && b.liquids.currentAmount() > 0.1f) s.append(" · ").append(b.liquids.current().name).append(' ').append((int)b.liquids.currentAmount()).append('/').append((int)k.liquidCapacity);
        if(k.consPower != null) s.append(" · power ").append(k.consPower.buffered ? (int)(b.power.status * k.consPower.capacity) + "/" + (int)k.consPower.capacity : (int)(b.power.status * 100) + "%");
        if(b instanceof PowerGenerator.GeneratorBuild g) s.append(" · makes ").append(Strings.autoFixed(g.getPowerProduction() * 60, 1)).append("/s");
        if(b instanceof Turret.TurretBuild tb && k instanceof Turret tk){
            s.append(" · ammo ").append(tb.totalAmmo).append('/').append(tk.maxAmmo);
            if(k instanceof ItemTurret && tb.ammo.size > 0) s.append(" (").append(tb.ammo.toString(" ", a -> ((ItemTurret.ItemEntry)a).item.name + " " + a.amount)).append(')');
        }
        if(b instanceof Drill.DrillBuild d && d.dominantItem != null) s.append(" · ").append(d.dominantItem.name).append(' ').append(Strings.autoFixed(60f / ((Drill)k).getDrillTime(d.dominantItem) * d.dominantItems * 60f, 1)).append("/min at full speed from ").append(d.dominantItems).append(" ore tiles");
        if(b instanceof UnitFactory.UnitFactoryBuild f && f.currentPlan >= 0){
            var pl = ((UnitFactory)k).plans.get(f.currentPlan);
            s.append(" · ").append(pl.unit.name).append(' ').append((int)(f.fraction() * 100)).append("%, needs ").append(new Seq<>(pl.requirements).toString(" ", i -> i.item.name + " " + i.amount));
        }
        if(b instanceof ItemBridgeBuild ib){
            if(ib.link != -1 && world.build(ib.link) != null) s.append(" · bridge to ").append(Point2.x(ib.link)).append(',').append(Point2.y(ib.link));
            else s.append(" · bridge end");
        }
        if(b instanceof PowerNode.PowerNodeBuild) {
            Seq<String> l = new Seq<>();
            for(int i = 0; i < b.power.links.size; i++) l.add(Point2.x(b.power.links.get(i)) + "," + Point2.y(b.power.links.get(i)));
            s.append(" · linked to ").append(l.isEmpty() ? "nothing" : l.toString(" "));
        }
        Object cfg = b.config();
        if(cfg instanceof UnlockableContent u) s.append(" · set to ").append(u.name);
        String gives = Flow.about(x, y);
        if(gives != null) s.append(" · ").append(gives);
        s.append('\n');
        return s.toString();
    }

    static String items(mindustry.world.modules.ItemModule m){
        Seq<String> l = new Seq<>();
        m.each((i, n) -> l.add(i.name + " " + n));
        return l.toString(" ");
    }

    // ---- map ----

    static final ObjectMap<Block, Character> glyphs = new ObjectMap<>();
    static final ObjectMap<Character, Block> glyphOwner = new ObjectMap<>();
    static final String spare = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ΔΘΛΞΠΣΦΨΩБГДЖЗИЛЦЧШЭЮЯ";

    static void resetGlyphs(){
        glyphs.clear();
        glyphOwner.clear();
    }

    static char glyph(Block b){
        Character c = glyphs.get(b);
        if(c != null) return c;
        String want = "";
        for(String part : b.name.split("-")) if(!part.isEmpty()) want += Character.toUpperCase(part.charAt(0));
        want += b.name.toUpperCase().replaceAll("[^A-Z]", "");
        for(char x : (want + spare).toCharArray()){
            if(x == 'X') continue; //reserved for enemies
            if(!glyphOwner.containsKey(x)){
                glyphOwner.put(x, b);
                glyphs.put(b, x);
                return x;
            }
        }
        return '?';
    }

    static final ObjectMap<String, Character> oreGlyph = ObjectMap.of("copper", 'c', "lead", 'l', "sand", 's', "coal", 'k', "titanium", 't', "thorium", 'h', "scrap", 'p', "beryllium", 'b', "tungsten", 'w');

    static String map(int cx, int cy, int hw, int hh, boolean path){
        int x0 = Math.max(0, cx - hw), x1 = Math.min(world.width() - 1, cx + hw), y0 = Math.max(0, cy - hh), y1 = Math.min(world.height() - 1, cy + hh);
        int W = x1 - x0 + 1, H = y1 - y0 + 1;
        char[][] g = new char[H][W];
        OrderedMap<Character, String> legend = new OrderedMap<>();
        ObjectIntMap<String> enemyB = new ObjectIntMap<>();
        Team team = player.team();

        for(int y = y0; y <= y1; y++) for(int x = x0; x <= x1; x++){
            Tile t = world.rawTile(x, y);
            char c;
            Building b = t.build;
            if(state.rules.fog && state.rules.staticFog && !fogControl.isDiscovered(team, x, y)){
                c = ' ';
                legend.put(c, "(blank) not explored");
            }else if(b != null && b.team == team){
                Block k = b instanceof ConstructBuild cb ? cb.current : b.block;
                if(k instanceof Conveyor || k instanceof Duct){
                    c = Plan.arrows[b.rotation].charAt(0);
                    legend.put('>', "belts > ^ < v");
                }else{
                    c = glyph(k);
                    legend.put(c, k.name);
                }
            }else if(b != null && b.team == Team.derelict){
                c = '%';
                legend.put(c, "derelict ruins");
            }else if(b != null){
                c = 'X';
                enemyB.increment(b.block.name);
            }else if(t.block() != Blocks.air && !t.block().alwaysReplace){
                c = t.breakable() ? 'o' : '#';
                legend.put(c, c == 'o' ? "boulder, removable" : "wall");
            }else if(t.overlay() == Blocks.spawn){
                c = '$';
                legend.put(c, "enemy ground spawn");
            }else if(t.floor().isDeep()){
                c = '~';
                legend.put(c, "deep liquid, no building");
            }else if(t.overlay().itemDrop != null){
                c = oreGlyph.get(t.overlay().itemDrop.name, '*');
                legend.put(c, t.overlay().itemDrop.name + " ore");
            }else if(!t.floor().placeableOn){
                c = '=';
                legend.put(c, "floor that can't be built on");
            }else if(t.floor().itemDrop != null){
                c = '\'';
                legend.put(c, t.floor().itemDrop.name + " floor, drillable");
            }else if(t.floor().isLiquid){
                c = ',';
                legend.put(c, "shallow " + (t.floor().liquidDrop == null ? "liquid" : t.floor().liquidDrop.name) + ", buildable");
            }else if(t.floor().attributes.get(Attribute.steam) > 0){
                c = '"';
                legend.put(c, "vent");
            }else c = '.';
            g[y - y0][x - x0] = c;
        }
        if(path) for(Point2 p : enemyPath()) if(p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1){
            char o = g[p.y - y0][p.x - x0];
            if(".'clsktph,".indexOf(o) >= 0) g[p.y - y0][p.x - x0] = ':';
            legend.put(':', "ground enemies walk here");
        }
        if(!player.dead()) for(var p : player.unit().plans){
            if(p.breaking || p.block == null) continue;
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++)
                if(x >= x0 && x <= x1 && y >= y0 && y <= y1 && !(world.rawTile(x, y).build != null && world.rawTile(x, y).team() == team)){
                    g[y - y0][x - x0] = '+';
                    legend.put('+', "queued, not built yet");
                }
        }
        for(Unit u : Groups.unit){
            int x = u.tileX(), y = u.tileY();
            if(x < x0 || x > x1 || y < y0 || y > y1) continue;
            if(u.team != team && u.inFogTo(team)) continue;
            char c = u == player.unit() ? '@' : u.team == team ? (u.isPlayer() ? '*' : '&') : '!';
            g[y - y0][x - x0] = c;
            legend.put(c, c == '@' ? "you" : c == '*' ? "another player" : c == '&' ? "your unit" : "enemy unit");
        }

        StringBuilder s = new StringBuilder();
        s.append("x ").append(x0).append("..").append(x1).append(", y ").append(y0).append("..").append(y1).append(", top = larger y\n");
        StringBuilder r1 = new StringBuilder("    "), r2 = new StringBuilder("    ");
        for(int x = x0; x <= x1; x++){
            r1.append(x % 10 == 0 ? (char)('0' + (x / 10) % 10) : ' ');
            r2.append((char)('0' + x % 10));
        }
        s.append(r1).append('\n').append(r2).append('\n');
        for(int y = y1; y >= y0; y--){
            s.append(String.format("%3d ", y)).append(new String(g[y - y0]).replaceAll("\\s+$", "")).append('\n');
        }
        Seq<String> l = new Seq<>();
        for(var e : legend) l.add(e.key == ' ' ? e.value : e.key == '>' ? e.value : e.key + " " + e.value);
        if(enemyB.size > 0) l.add("X enemy: " + Ctl.counts(enemyB));
        s.append(l.toString(" | ")).append('\n');
        return s.toString();
    }

    /** The whole map, several tiles per character. */
    static String overview(){
        int k = Math.max(1, Mathf.ceil(Math.max(world.width() / 100f, world.height() / 60f)));
        StringBuilder s = new StringBuilder("whole map ").append(world.width()).append('x').append(world.height()).append(", one character = ").append(k).append('x').append(k).append(" tiles, top = larger y\n");
        ObjectSet<Point2> path = new ObjectSet<>();
        for(Point2 p : enemyPath()) path.add(new Point2(p.x / k, p.y / k));
        StringBuilder r = new StringBuilder("    ");
        for(int x = 0; x * k < world.width(); x++) if(x % 10 == 0) r.append(String.format("%-10d", x * k));
        s.append(r.toString().replaceAll("\\s+$", "")).append('\n');
        for(int cy = (world.height() - 1) / k; cy >= 0; cy--){
            StringBuilder line = new StringBuilder(String.format("%3d ", cy * k));
            for(int cx = 0; cx * k < world.width(); cx++){
                int walls = 0, deep = 0, n = 0;
                char hard = 0;
                ObjectIntMap<Item> ores = new ObjectIntMap<>();
                for(int x = cx * k; x < Math.min((cx + 1) * k, world.width()); x++) for(int y = cy * k; y < Math.min((cy + 1) * k, world.height()); y++){
                    Tile t = world.rawTile(x, y);
                    n++;
                    if(t.build != null && t.build.team != Team.derelict){
                        boolean core = t.build instanceof CoreBuild;
                        char c = t.build.team == player.team() ? (core ? '@' : 'B') : (core ? 'X' : 'x');
                        if(hard == 0 || core) hard = c;
                    }else if(t.overlay() == Blocks.spawn) hard = '$';
                    else if(t.block() != Blocks.air && !t.block().alwaysReplace && !t.breakable()) walls++;
                    else if(t.floor().isDeep()) deep++;
                    else if(t.overlay().itemDrop != null) ores.increment(t.overlay().itemDrop);
                }
                char c = '.';
                if(hard != 0) c = hard;
                else if(path.contains(new Point2(cx, cy))) c = ':';
                else if(walls * 2 > n) c = '#';
                else if(deep * 2 > n) c = '~';
                else if(ores.size > 0){
                    Item top = null;
                    for(Item i : ores.keys()) if(top == null || ores.get(i) > ores.get(top)) top = i;
                    if(ores.get(top) * 4 >= n) c = oreGlyph.get(top.name, '*');
                }
                line.append(c);
            }
            s.append(line).append('\n');
        }
        return s.append("@ your core | B yours | X enemy core | x enemy | $ ground spawn | : enemy ground route | # wall | ~ deep | c copper l lead s sand k coal t titanium h thorium p scrap b beryllium w tungsten\n").toString();
    }

    /** whether the last look at the route got to a core; the game works routes out beside itself, which takes a moment */
    static boolean arrives;

    /** Tiles that ground enemies take to the core right now, from the game's own flow field. */
    static Seq<Point2> enemyPath(){
        Seq<Point2> out = new Seq<>();
        if(!state.hasSpawns() && !state.rules.attackMode) return out;
        Seq<Tile> starts = new Seq<>();
        spawner.eachGroundSpawn((x, y) -> {
            Tile t = world.tile(x, y);
            if(t != null) starts.add(t);
        });
        var field = pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
        arrives = false;
        for(Tile st : starts){
            Tile t = st;
            IntSet seen = new IntSet();
            for(int i = 0; i < 3000 && seen.add(t.pos()); i++){
                out.add(new Point2(t.x, t.y));
                Tile n = pathfinder.getTargetTile(t, field);
                arrives |= n != null && n.build instanceof CoreBuild;
                if(n == null || n == t || n.build instanceof CoreBuild) break;
                t = n;
            }
        }
        return out;
    }

    static String pathText(){
        Seq<Point2> p = enemyPath();
        if(p.size > 1 && !arrives && p.size < 30) return "the ground route is still being worked out, let some seconds pass and ask again\n";
        if(p.size < 2) return "no ground route (no ground spawn, or the route isn't worked out yet: let some ticks pass)\n";
        StringBuilder s = new StringBuilder("ground route, every 6th tile: ");
        for(int i = 0; i < p.size; i += 6) s.append(p.get(i).x).append(',').append(p.get(i).y).append(' ');
        s.append("→ ").append(p.peek().x).append(',').append(p.peek().y).append(" (").append(p.size).append(" tiles)\n");
        return s.toString();
    }

    // ---- ores ----

    static String ores(@Nullable Item only, int cx, int cy, int maxPer){
        int w = world.width(), h = world.height();
        boolean[] seen = new boolean[w * h];
        ObjectMap<Item, Seq<int[]>> found = new OrderedMap<>();
        IntQueue q = new IntQueue();
        for(int i = 0; i < w * h; i++){
            if(seen[i]) continue;
            Tile t = world.tiles.geti(i);
            Item it = ore(t, only);
            if(it == null || only != null && it != only) continue;
            int n = 0, open = 0, sx = 0, sy = 0, ax = w, ay = h, bx = 0, by = 0, near = Integer.MAX_VALUE, nx = 0, ny = 0;
            q.clear();
            q.addLast(i);
            seen[i] = true;
            while(!q.isEmpty()){
                int p = q.removeFirst(), x = p % w, y = p / w;
                n++;
                if(world.tiles.geti(p).build == null) open++;
                sx += x;
                sy += y;
                ax = Math.min(ax, x);
                ay = Math.min(ay, y);
                bx = Math.max(bx, x);
                by = Math.max(by, y);
                int d = Math.max(Math.abs(x - cx), Math.abs(y - cy));
                if(d < near){
                    near = d;
                    nx = x;
                    ny = y;
                }
                for(int dx = -2; dx <= 2; dx++) for(int dy = -2; dy <= 2; dy++){
                    int ox = x + dx, oy = y + dy;
                    if(ox < 0 || oy < 0 || ox >= w || oy >= h || seen[ox + oy * w]) continue;
                    if(ore(world.tiles.geti(ox + oy * w), only) == it){
                        seen[ox + oy * w] = true;
                        q.addLast(ox + oy * w);
                    }
                }
            }
            if(n >= 6) found.get(it, Seq::new).add(new int[]{n, open, ax, ay, bx, by, near, nx, ny});
        }
        StringBuilder s = new StringBuilder("ore fields, nearest first, distances from ").append(cx).append(',').append(cy).append('\n');
        for(Item it : content.items()){
            Seq<int[]> l = found.get(it);
            if(l == null) continue;
            l.sort(a -> a[6]);
            s.append("  ").append(it.name).append(": ");
            for(int i = 0; i < Math.min(maxPer, l.size); i++){
                int[] a = l.get(i);
                s.append(i > 0 ? " | " : "").append(a[0]).append(" tiles").append(a[1] < a[0] ? " (" + a[1] + " free)" : "").append(" x").append(a[2]).append("..").append(a[4]).append(" y").append(a[3]).append("..").append(a[5]).append(", ").append(a[6]).append(" away at ").append(a[7]).append(',').append(a[8]);
            }
            if(l.size > maxPer) s.append(" | +").append(l.size - maxPer).append(" more");
            s.append('\n');
        }
        return s.toString();
    }

    private static Item ore(Tile t, Item only){
        if(t.block() != Blocks.air && t.build == null && !t.block().alwaysReplace && !t.breakable()) return null;
        if(t.overlay().itemDrop != null) return t.overlay().itemDrop;
        //sand floors are everywhere, list them only when asked for
        return only != null && t.floor().itemDrop == only ? only : null;
    }

    // ---- units and waves ----

    static String units(String which){
        StringBuilder s = new StringBuilder();
        Team team = player.team();
        CoreBuild core = team.core();
        UnitType only = which.equals("all") || which.equals("mine") || which.equals("enemy") ? null : Cmd.unit(which);
        if(!which.equals("enemy")){
            //one line for all that are of one kind and do the same thing
            ObjectMap<String, Seq<Unit>> groups = new OrderedMap<>();
            Seq<Unit> l = team.data().units.select(u -> !u.isPlayer() && (only == null || u.type == only));
            l.sort(u -> u.type.id * 100000f + u.id);
            for(Unit u : l){
                StringBuilder k = new StringBuilder(u.type.name);
                if(u.controller() instanceof CommandAI ai){
                    k.append("×# ").append(ai.currentCommand().name);
                    if(ai.targetPos != null && ai.attackTarget == null) k.append(" → ").append(mindustry.core.World.toTile(ai.targetPos.x)).append(',').append(mindustry.core.World.toTile(ai.targetPos.y));
                    if(ai.attackTarget != null) k.append(" attacking ").append(mindustry.core.World.toTile(ai.attackTarget.getX())).append(',').append(mindustry.core.World.toTile(ai.attackTarget.getY()));
                    if(ai.targetPos == null && ai.attackTarget == null) k.append(", no orders");
                    if(ai.commandQueue.size > 0) k.append(" (+").append(ai.commandQueue.size).append(" more stops)");
                }else k.append("×#");
                groups.get(k.toString(), Seq::new).add(u);
            }
            for(var e : groups){
                Seq<Unit> g = e.value;
                float hp = 0, max = 0;
                for(Unit u : g){
                    hp += u.health;
                    max += u.maxHealth;
                }
                s.append("  ").append(e.key.replace("×#", "×" + g.size)).append(" · hp ").append(Math.round(hp / max * 100)).append("%:");
                for(Unit u : g){
                    s.append(" #").append(u.id).append('@').append(u.tileX()).append(',').append(u.tileY());
                    if(u.health < u.maxHealth * 0.9f) s.append('(').append(Math.round(u.health / u.maxHealth * 100)).append("%)");
                    if(u.stack.amount > 0) s.append('[').append(u.item().name).append(' ').append(u.stack.amount).append(']');
                }
                s.append('\n');
            }
            if(s.length() == 0) s.append(only == null ? "  you have no units besides your own\n" : "  none\n");
            s.insert(0, "yours (limit " + Units(team) + " per type):\n");
        }
        if(!which.equals("mine")){
            Seq<Unit> l = new Seq<>();
            for(Unit u : Groups.unit) if(u.team != team && u.team != Team.derelict && !u.inFogTo(team) && (only == null || u.type == only)) l.add(u);
            s.append("enemies: ").append(l.size).append('\n');
            if(core != null) l.sort(u -> u.dst2(core));
            for(int i = 0; i < Math.min(l.size, 25); i++){
                Unit u = l.get(i);
                s.append("  #").append(u.id).append(' ').append(u.type.name).append('@').append(u.tileX()).append(',').append(u.tileY()).append(" hp ").append((int)u.health).append(u.shield > 0 ? "+" + (int)u.shield : "").append(u.isFlying() ? " air" : "");
                if(core != null) s.append(", ").append((int)(u.dst(core) / 8)).append(" from core");
                s.append('\n');
            }
            if(l.size > 25) s.append("  … +").append(l.size - 25).append('\n');
        }
        return s.toString();
    }

    private static int Units(Team t){
        return mindustry.entities.Units.getCap(t);
    }

    static String waves(int n){
        if(!state.rules.waves || state.rules.spawns.isEmpty()) return "this match has no waves\n";
        StringBuilder s = new StringBuilder(waveLine()).append('\n');
        for(int w = state.wave; w < state.wave + n; w++){
            Seq<String> g = new Seq<>();
            for(SpawnGroup sg : state.rules.spawns){
                int c = sg.getSpawned(w - 1);
                if(c <= 0 || sg.type == null) continue;
                float sh = sg.getShield(w - 1);
                g.add(sg.type.name + "×" + c + (sg.type.flying ? " air" : "") + (sh > 0 ? " shield " + (int)sh : "") + (sg.effect == StatusEffects.boss ? " BOSS" : "") + (sg.spawn != -1 ? " @" + Point2.x(sg.spawn) + "," + Point2.y(sg.spawn) : ""));
            }
            s.append("  when the counter leaves ").append(w).append(": ").append(g.isEmpty() ? "nothing" : g.toString(", ")).append('\n');
        }
        s.append("each group appears at every spawn: ").append(spawner.getSpawns().toString(" ", t -> t.x + "," + t.y)).append(" (").append(spawner.countSpawns()).append(" ground spawns, keep ").append((int)(state.rules.dropZoneRadius / 8)).append(" tiles away)\n");
        return s.toString();
    }

    // ---- content ----

    static String blocks(@Nullable String cat){
        StringBuilder s = new StringBuilder();
        for(Category c : Category.all){
            if(cat != null && !c.name().equals(cat)) continue;
            Seq<String> l = new Seq<>();
            int locked = 0;
            for(Block b : content.blocks()){
                if(b.category != c || !b.buildVisibility.visible() || b.isHidden() || !b.environmentBuildable()) continue;
                if(Plan.available(b) != null){
                    locked++;
                    continue;
                }
                l.add(b.name + (b.size > 1 ? " " + b.size + "x" + b.size : "") + " (" + new Seq<>(b.requirements).toString(" ", i -> abbr(i.item) + Math.round(i.amount * state.rules.buildCostMultiplier)) + ")");
            }
            if(l.isEmpty() && locked == 0) continue;
            s.append(c.name()).append(": ").append(l.toString(", ")).append(locked > 0 ? " [+" + locked + " locked]" : "").append('\n');
        }
        return s.toString();
    }

    static String abbr(Item i){
        return switch(i.name){
            case "copper" -> "cu";
            case "lead" -> "pb";
            case "graphite" -> "gr";
            case "silicon" -> "si";
            case "titanium" -> "ti";
            case "metaglass" -> "mg";
            case "thorium" -> "th";
            case "plastanium" -> "plast";
            case "phase-fabric" -> "phase";
            case "surge-alloy" -> "surge";
            default -> i.name;
        };
    }

    static String info(MappableContent c){
        StringBuilder s = new StringBuilder(c.name);
        if(c instanceof Block b){
            String av = Plan.available(b);
            s.append(' ').append(b.size).append('x').append(b.size).append(" hp ").append(b.health).append(" · costs ").append(new Seq<>(b.requirements).toString(" ", i -> i.item.name + " " + Math.round(i.amount * state.rules.buildCostMultiplier)));
            if(!player.dead() && player.unit().type.buildSpeed > 0) s.append(" · you build it in ").append(Strings.autoFixed(b.buildTime * state.rules.buildCostMultiplier / 60f / player.unit().type.buildSpeed / state.rules.buildSpeed(player.team()), 1)).append('s');
            if(av != null) s.append(" · NOT AVAILABLE: ").append(av);
            s.append('\n');
            if(b.consPower != null) s.append("  uses power ").append(Strings.autoFixed(b.consPower.usage * 60, 1)).append("/s\n");
            for(Consume k : b.consumers){
                String o = k.optional ? "  optional " : "  uses ";
                if(k instanceof ConsumeItems ci) s.append(o).append(new Seq<>(ci.items).toString(" + ", i -> i.item.name + " " + i.amount)).append('\n');
                else if(k instanceof ConsumeLiquid cl) s.append(o).append(cl.liquid.name).append(' ').append(Strings.autoFixed(cl.amount * 60, 1)).append("/s\n");
                else if(k instanceof ConsumeItemFilter cf && !(k instanceof ConsumeItemExplode)) s.append(o).append(content.items().select(cf.filter::get).toString(" or ", i -> i.name)).append('\n');
            }
            if(b instanceof GenericCrafter g){
                s.append("  every ").append(Strings.autoFixed(g.craftTime / 60, 2)).append("s makes ");
                if(g.outputItems != null) s.append(new Seq<>(g.outputItems).toString(" + ", i -> i.item.name + " " + i.amount));
                if(g.outputLiquids != null) s.append(' ').append(new Seq<>(g.outputLiquids).toString(" + ", i -> i.liquid.name + " " + Strings.autoFixed(i.amount * 60, 1) + "/s"));
                s.append('\n');
            }
            if(b instanceof PowerGenerator g) s.append("  makes power ").append(Strings.autoFixed(g.powerProduction * 60, 1)).append("/s\n");
            if(b instanceof Turret t){
                s.append("  range ").append(Strings.autoFixed(t.range / 8, 1)).append(" tiles, hits ").append(t.targetGround ? "ground " : "").append(t.targetAir ? "air" : "").append(", reload ").append(Strings.autoFixed(t.reload / 60, 2)).append("s × ").append(t.shoot.shots).append(" shots\n");
                if(b instanceof ItemTurret it) for(var e : it.ammoTypes) s.append("  ammo ").append(e.key.name).append(": ").append(bullet(e.value, t)).append(", 1 item = ").append(Strings.autoFixed(e.value.ammoMultiplier, 1)).append(" shots\n");
                else if(b instanceof PowerTurret pt) s.append("  shot: ").append(bullet(pt.shootType, t)).append('\n');
                else if(b instanceof LiquidTurret lt) for(var e : lt.ammoTypes) s.append("  ammo ").append(e.key.name).append(": ").append(bullet(e.value, t)).append('\n');
            }
            if(b instanceof Drill d) for(Item i : content.items()) if(i.hardness <= d.tier && content.blocks().contains(o -> o instanceof Floor f && f.itemDrop == i)) s.append("  ").append(i.name).append(": ").append(Strings.autoFixed(60f / d.getDrillTime(i) * d.size * d.size * 60f, 1)).append("/min on full ore\n");
            if(b instanceof Conveyor k) s.append("  moves ").append(Strings.autoFixed(k.displayedSpeed, 1)).append(" items/s\n");
            if(b instanceof ItemBridge k) s.append("  reaches ").append(k.range).append(" tiles\n");
            if(b instanceof PowerNode k) s.append("  laser reaches ").append(k.laserRange).append(" tiles, ").append(k.maxNodes).append(" links\n");
            if(b instanceof UnitFactory f) for(var p : f.plans) s.append("  ").append(p.unit.name).append(p.unit.unlockedNowHost() && !p.unit.isBanned() ? "" : " (locked)").append(": ").append(new Seq<>(p.requirements).toString(" ", i -> i.item.name + " " + i.amount)).append(", ").append((int)(p.time / 60)).append("s\n");
            if(b instanceof Reconstructor r) s.append("  upgrades ").append(r.upgrades.toString(", ", u -> u[0].name + "→" + u[1].name)).append(", ").append((int)(r.constructTime / 60)).append("s\n");
            if(b instanceof MendProjector m) s.append("  heals ").append((int)m.healPercent).append("% every ").append(Strings.autoFixed(m.reload / 60, 1)).append("s within ").append(Strings.autoFixed(m.range / 8, 1)).append(" tiles\n");
        }else if(c instanceof UnitType u){
            s.append(" hp ").append((int)u.health).append(" armor ").append((int)u.armor).append(u.flying ? " · flies" : " · ground").append(" · speed ").append(Strings.autoFixed(u.speed * 60 / 8, 1)).append(" tiles/s · range ").append(Strings.autoFixed(u.maxRange / 8, 1)).append(" tiles · about ").append((int)u.dpsEstimate).append(" dps").append(u.canAttack ? "" : " · doesn't attack");
            if(u.buildSpeed > 0) s.append(" · builds ×").append(u.buildSpeed);
            if(u.mineTier >= 0) s.append(" · digs up to hardness ").append(u.mineTier);
            s.append('\n').append("  commands: ").append(u.commands.toString(" ", k -> k.name)).append('\n');
        }else if(c instanceof Item i){
            s.append(" hardness ").append(i.hardness).append(" flammable ").append(i.flammability).append(" explosive ").append(i.explosiveness).append('\n');
        }else s.append('\n');
        return s.toString();
    }

    static String bullet(BulletType b, Turret t){
        String r = (int)b.damage + " dmg" + (b.splashDamage > 0 ? " + " + (int)b.splashDamage + " splash r" + Strings.autoFixed(b.splashDamageRadius / 8, 1) : "");
        if(b.fragBullet != null) r += " + " + b.fragBullets + " frags of " + (int)Math.max(b.fragBullet.damage, b.fragBullet.splashDamage);
        if(b.reloadMultiplier != 1f) r += ", fire rate ×" + Strings.autoFixed(b.reloadMultiplier, 2);
        if(b.rangeChange != 0) r += ", range " + (b.rangeChange > 0 ? "+" : "") + Strings.autoFixed(b.rangeChange / 8, 1);
        if(b.status != StatusEffects.none) r += ", " + b.status.name;
        return r;
    }
}
