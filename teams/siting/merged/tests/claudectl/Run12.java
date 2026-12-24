package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;

import java.io.*;

import static mindustry.Vars.*;

/**
 * Run12 file maps cores seconds [options]: reads, places, builds and runs one blueprint on several maps.
 * maps and cores are lists with commas; core is a block name without "core-".
 */
public class Run12{
    static void core(Block b){
        Building c = player.team().core();
        if(c.block == b) return;
        Tile t = c.tile;
        t.setNet(b, player.team(), 0);
        world.build(t.x, t.y).updateProximity();
    }


    public static void main(String[] a) throws Exception{
        Kit.lab = !Boolean.getBoolean("real");
        String opts = "";
        for(int i = 4; i < a.length; i++) opts += a[i] + " ";
        for(String map : a[1].split(",")) for(String core : a[2].split(",")){
            Lab.load(map);
            Schematic s = Schematics.read(new FileInputStream(a[0]));
            core(content.block("core-" + core));
            Lab.fill();
            Lab.run(1);
            Plant p = Plant.plan(s, Plant.parse(opts));
            if(Boolean.getBoolean("brief")){
                Plant.Offer b = p.offers.isEmpty() ? null : p.offers.first();
                System.out.println("==== " + s.name() + " " + map + " " + core + " " + p.took + " ms, " + p.offers.size + " places " + (b == null ? "" : (b.whole ? "whole " : "NOT WHOLE ") + Math.round(b.share * 100) + " % " + (b.limit == null ? "" : b.limit)) + (p.problems.any() ? "\n  ! " + p.problems : "") + (b != null && b.problems.any() ? "\n  ! " + b.problems : ""));
            }else System.out.println("==== " + map + " " + core + " " + p.took + " ms\n" + p.preview());
            if(p.offers.isEmpty()) continue;
            Plant.Offer o = p.offers.first();
            if(!o.whole && !Boolean.getBoolean("force")) continue;
            run(o, Integer.parseInt(a[3]));
        }
        System.exit(0);
    }

    static void run(Plant.Offer o, int seconds){
        Seq<BuildPlan> real = o.plans.select(b -> !Plant.helper(b.block));
        Seq<String> no = Lab.build(real);
        if(no.any()) System.out.println("refused " + no);
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        for(Port q : o.spot.print.out) if(q.liquid != null) for(Port.End e : o.spot.print.move(q, o.spot.x, o.spot.y).ends) if(world.tile(e.x, e.y) != null && world.build(e.x, e.y) == null) Lab.put(Seq.with(new BuildPlan(e.x, e.y, 0, Blocks.liquidVoid)));
        for(BuildPlan v : o.spot.print.vaults){
            Building b = world.build(v.x + o.spot.x - Print.margin, v.y + o.spot.y - Print.margin);
            System.out.println("  " + b.block.name + "@" + b.tile.x + "," + b.tile.y + (b instanceof StorageBlock.StorageBuild c && c.linkedCore != null ? " hangs on the core" : " DOESN'T TOUCH THE CORE"));
        }
        for(String n : o.spot.print.notes) if(n.contains("look for a ")){
            UnitType t = content.unit(n.replaceAll(".*look for a ([a-z]+).*", "$1"));
            Unit u = t.create(player.team());
            u.set(player.team().core().x + 40, player.team().core().y + 40);
            u.add();
            System.out.println("  a " + t.name + " flies along");
        }
        var core = player.team().core();
        ObjectIntMap<Building> on = new ObjectIntMap<>();
        int[] before = new int[content.items().size];
        ObjectFloatMap<Item> got = new ObjectFloatMap<>();
        int half = seconds / 2;
        for(int t = 0; t < seconds; t++){
            for(Item i : content.items()) core.items.set(i, core.storageCapacity * 6 / 10);
            for(Item i : content.items()) before[i.id] = core.items.get(i);
            Lab.run(1);
            if(t >= half){
                for(Item i : content.items()) got.increment(i, 0f, core.items.get(i) - before[i.id]);
                for(BuildPlan p : real){
                    Building b = world.build(p.x, p.y);
                    if(b != null && b.shouldConsume() && b.efficiency > 0.01f) on.increment(b);
                }
            }
        }
        if(System.getProperty("look") != null) for(String at : System.getProperty("look").split(";")){
            String[] q = at.split(",");
            Building b = world.build(o.spot.x + Integer.parseInt(q[0]), o.spot.y + Integer.parseInt(q[1]));
            System.out.println("  look " + at + " " + b + " on " + (b != null && b.enabled) + " config " + (b == null ? null : b.config()) + " items " + (b == null || b.items == null ? null : b.items) + " eff " + (b == null ? 0 : b.efficiency) + " near " + (b == null ? "" : b.proximity.toString(" ")));
        }
        ObjectMap<String, float[]> sum = new OrderedMap<>();
        Seq<String> idle = new Seq<>();
        for(BuildPlan p : real){
            Building b = world.build(p.x, p.y);
            if(b == null){
                System.out.println("  GONE " + p.block.name + "@" + p.x + "," + p.y);
                continue;
            }
            if((b.block.consumers.length == 0 || b.block instanceof Battery) && !(b instanceof Drill.DrillBuild)) continue;
            float[] f = sum.get(b.block.name, () -> new float[2]);
            float share = on.get(b) / (float)(seconds - half);
            f[0] += share;
            f[1]++;
            if(share < 0.5f) idle.add(b.block.name + "@" + (p.x - o.spot.x) + "," + (p.y - o.spot.y) + " " + Math.round(share * 100) + "% " + Kit.idle(b));
        }
        StringBuilder all = new StringBuilder("  runs:");
        for(var e : sum) all.append(' ').append(e.key).append(" x").append((int)e.value[1]).append(' ').append(Math.round(100 * e.value[0] / e.value[1])).append("%,");
        System.out.println(all);
        if(idle.any()) System.out.println("  idle: " + idle.toString("\n        "));
        StringBuilder g = new StringBuilder("  core per second:");
        for(Item i : content.items()) if(Math.abs(got.get(i, 0f)) > 1) g.append(' ').append(i.name).append(' ').append(Strings.fixed(got.get(i, 0f) / (seconds - half), 1));
        System.out.println(g);
        ObjectIntMap<String> u = new ObjectIntMap<>();
        for(Unit x : Groups.unit) if(x.team == player.team()) u.increment(x.type.name);
        if(u.size > 0) System.out.println("  units " + u);
    }
}
