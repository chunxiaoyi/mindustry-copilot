package rig;

import arc.*;
import arc.math.*;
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
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Default against ours on the spore plant: mode=none|ours|guard polys= megas= seeds= secs= core=(tiles away) ignite= v=1 */
public class Fight{
    static int lost; static boolean counting; static float cost;
    static ObjectMap<String, String> arg = new ObjectMap<>();
    static int n(String k, int d){ return arg.containsKey(k) ? Integer.parseInt(arg.get(k)) : d; }

    public static void main(String[] a) throws Exception{
        for(String s : a) arg.put(s.substring(0, s.indexOf('=')), s.substring(s.indexOf('=') + 1));
        Rig.boot("/tmp/fight-" + ProcessHandle.current().pid());
        Events.on(BlockDestroyEvent.class, e -> { if(counting && e.tile.team() == Team.sharded){ lost++; for(ItemStack s : e.tile.block().requirements) cost += s.amount * s.item.cost; } });
        String mode = arg.get("mode", "ours");
        IntSeq outs = new IntSeq(), losses = new IntSeq(), alive = new IntSeq(), costs = new IntSeq(), drys = new IntSeq();
        Lifeline life = new Lifeline(); Douse douse = new Douse(); Hold hold = new Hold(); Firewatch watch = new Firewatch(); Algo crew = Peek.crew();
        for(int s = 0; s < n("seeds", 8); s++){
            Rig.blank(170, 150, Blocks.darksandTaintedWater, 1000 + s);
            int ox = 60, oy = 60, secs = n("secs", 150);
            Building core = Rig.put(Blocks.coreFoundation, 69 + n("core", 45), 69, 0);
            Rig.play();
            for(var i : content.items()) core.items.set(i, i.flammability > 0.2f ? 0 : 4000);
            Seq<Building> plant = Plant.build(ox, oy);
            for(int i = 0; i < n("polys", 0) + n("megas", 0); i++){
                Unit u = (i < n("polys", 0) ? UnitTypes.poly : UnitTypes.mega).create(Team.sharded);
                u.set(core.x + Mathf.range(30f), core.y + Mathf.range(30f)); u.add();
                ((CommandAI)u.controller()).command(UnitCommand.rebuildCommand);
            }
            if(n("line", 0) == 1) lines(ox, oy);
            counting = false; lost = 0; cost = 0;
            if(!mode.equals("none")){
                Me.join(UnitTypes.beta, core.x, core.y);
                if(mode.equals("guard")) Peek.set(life, douse, hold, watch, crew);
                else Peek.set(life, douse, hold, crew);
            }else mindustry.Vars.player = null;
            for(int i = 0; i < n("warm", 40) * 60; i++) step(mode);
            counting = true;
            if(n("perf", 0) == 1) HosePerf.go();
            int waves = Team.sharded.data().getBuildings(Blocks.wave).size + Team.sharded.data().getBuildings(Blocks.tsunami).size;
            for(int i = 0; i < n("ignite", 2); i++) Fires.create(world.tile(ox + 7 + Mathf.random(i / 2), oy + 6 + Mathf.random(1 + i / 2)));
            if(n("cut", 0) > 0) for(int[] c : cuts) for(int k = 0; k < n("cut", 0); k++){ Building b = world.build(c[0] + c[2] * k, c[1]); if(b != null) b.kill(); }
            int wetFor = 0, dryFor = 0;
            int out = -1; StringBuilder line = new StringBuilder();
            for(int i = 0; i < secs * 60; i++){
                step(mode);
                if(n("trace", 0) > 0 && i % n("trace", 0) == 0 && !mode.equals("none")){
                    Unit u = mindustry.Vars.player.unit(); var p = u.buildPlan(); Building k = p == null ? null : world.build(p.x, p.y);
                    System.out.println("    t" + (int)state.tick + " me " + u.tileX() + "," + u.tileY() + " plans " + u.plans.size + (p == null ? "" : " first " + p.block + "@" + p.x + "," + p.y + " stuck " + p.stuck + " progress " + p.progress + " there " + (k == null ? "-" : k.block.name + " hp " + k.health) + " burns " + Fires.has(p.x, p.y)) + " waves " + Team.sharded.data().getBuildings(Blocks.wave).size);
                }
                if(i % 60 == 0){ for(Building b : Team.sharded.data().getBuildings(Blocks.wave)) if(b.liquids.currentAmount() < 1f) dryFor++;
                    int f = Main.fires(); if(f > 0) out = -1; else if(out < 0) out = i / 60; if(n("v", 0) == 1 && i % 300 == 0) line.append(" ").append(i / 60).append("s:").append(f).append("/").append(lost); }
            }
            int up = 0;
            for(Building b : plant){ Building q = world.build(b.tile.x, b.tile.y); if(q != null && q.block == b.block) up++; }
            drys.add(dryFor); outs.add(out < 0 ? 9999 : out); losses.add(lost); costs.add((int)cost); alive.add(up * 100 / plant.size);
            if(n("v", 0) == 1) System.out.println("  seed " + s + " waves before " + waves + " out " + out + " lost " + lost + " up " + up + "/" + plant.size + line + (Peek.errors() > 0 && !mode.equals("none") ? " ERRORS" : "") + "\n" + (n("d", 0) == 1 ? Peek.diary(40) : ""));
        }
        System.out.println(String.join(" ", a) + "\n   lost " + Main.st(losses) + " | out(s) " + Main.st(outs) + " | cost " + Main.st(costs) + " | standing% " + Main.st(alive) + (n("line", 0) == 1 ? " | dry turret-seconds " + Main.st(drys) : "") + (Peek.runs > 0 ? " | auto avg " + Peek.sum / Peek.runs / 1000 + " us worst " + Peek.worst / 1000 + " us" : ""));
        System.exit(0);
    }

    static Seq<int[]> cuts = new Seq<>();
    /** the waves of tonight, west and east ones, each on its own 15 tile pipe with two pumps at the far end */
    static void lines(int ox, int oy){
        cuts.clear();
        int[][] at = {{-3, 5, -1}, {-3, 12, -1}, {20, 6, 1}, {20, 13, 1}};
        for(int[] a : at){
            int x = ox + a[0], y = oy + a[1], d = a[2];
            for(int cx = x; cx <= x + 1; cx++) for(int cy = y; cy <= y + 1; cy++) if(world.build(cx, cy) != null) world.tile(cx, cy).remove();
            Rig.put(Blocks.wave, x, y, 0);
            int px = d < 0 ? x - 1 : x + 2;
            for(int k = 0; k < 15; k++){ if(world.build(px + d * k, y) != null) world.tile(px + d * k, y).remove(); Rig.put(Blocks.conduit, px + d * k, y, d < 0 ? 0 : 2); }
            Rig.put(Blocks.mechanicalPump, px + d * 14, y + 1, 0); Rig.put(Blocks.mechanicalPump, px + d * 14, y - 1, 0); Rig.put(Blocks.mechanicalPump, px + d * 15, y, 0);
            cuts.add(new int[]{px, y, d});
        }
    }

    static void step(String mode){
        Rig.tick();
        if(mode.equals("none")) return;
        Peek.tick();
        Me.tick();
    }
}
