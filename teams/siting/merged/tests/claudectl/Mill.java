package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import java.io.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import static mindustry.Vars.*;
/**
 * Mill <file.msch or number> <map,map…> [options… base bare draw secs=n]: plans a plant, builds it, lets it run and
 * holds what reaches the core each minute against what the plan promised.
 * base: with the real base of littoralShipyard around it; bare: no vaults at the core; -Dreal=true: real pipes and power
 */
public class Mill{
    public static void main(String[] a) throws Exception{
        Kit.lab = !Boolean.getBoolean("real");
        StringBuilder t = new StringBuilder();
        boolean base = false, bare = false, draw = false;
        int secs = 180;
        for(int i = 2; i < a.length; i++) if(a[i].equals("base")) base = true; else if(a[i].equals("bare")) bare = true; else if(a[i].equals("draw")) draw = true; else if(a[i].startsWith("secs=")) secs = Integer.parseInt(a[i].substring(5)); else t.append(a[i]).append(' ');
        for(String map : a[1].split(",")) for(String f : a[0].split(",")) try{
            one(f, map, t.toString(), base, bare, draw, secs);
        }catch(Throwable e){
            System.out.println("ERROR " + map + " " + f);
            e.printStackTrace(System.out);
        }
        System.exit(0);
    }

    /** @return the worst of its products against what was planned, -1 when it was refused */
    static float one(String f, String map, String opts, boolean base, boolean bare, boolean draw, int secs) throws Exception{
        Lab.load(map.contains("/") ? map : "serpulo/" + map);
        if(base) Base.put((System.getProperty("mc.real", "build/real12") + "/base.tsv"));
        Building core = player.team().core();
        if(!bare && !base) for(int d = 0, n = 0; d < 4 && n < 2; d++){
            int s = core.block.size, x = core.tile.x + Geometry.d4x(d) * (d < 2 ? s / 2 + 2 : (s - 1) / 2 + 2), y = core.tile.y + Geometry.d4y(d) * (d < 2 ? s / 2 + 2 : (s - 1) / 2 + 2);
            if(!Build.validPlace(Blocks.vault, player.team(), x, y, 0)) continue;
            Lab.build(Seq.with(new BuildPlan(x, y, 0, Blocks.vault)));
            n++;
        }
        Lab.fill();
        if(!Kit.lab) Lab.run(3);
        Schematic s = f.matches("\\d+") ? Prints.all().get(Integer.parseInt(f)) : f.matches("air\\d+") ? Prints.air().get(Integer.parseInt(f.substring(3))) : Schematics.read(new FileInputStream(f));
        Plant.plan(s, Plant.parse(opts));
        Plant p = Plant.plan(s, Plant.parse(opts));
        System.out.println("=== " + map + (base ? " with the base" : "") + " " + opts + "\n" + p.preview());
        if(p.offers.isEmpty()) return -1;
        Plant.Offer o = p.offers.first();
        if(!o.whole && !opts.contains("anyway=ok")){
            System.out.println("RESULT " + map + (base ? "+base " : " ") + s.name() + " refused: " + p.problems + " " + o.problems);
            return -1;
        }
        Lab.build(o.plans.select(b -> !Plant.helper(b.block))).each(x -> System.out.println("refused " + x));
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        Seq<Item> makes = new Seq<>();
        for(Port q : o.spot.print.out) if(q.item != null) makes.addUnique(q.item);
        ObjectIntMap<Item> got = new ObjectIntMap<>();
        IntIntMap on = new IntIntMap();
        Seq<Integer> per = new Seq<>();
        int half = secs / 2, sum = 0;
        for(int k = 0; k < secs; k++){
            for(Item i : makes) core.items.set(i, 500);
            for(Item i : content.items()) if(!makes.contains(i)) core.items.set(i, Math.max(core.items.get(i), 3000));
            int sand = core.items.get(Items.sand);
            Lab.run(1);
            for(Item i : makes){
                if(k >= half) got.increment(i, core.items.get(i) - 500);
                sum += core.items.get(i) - 500;
            }
            if(k % 30 == 29){ per.add(sum * 2); sum = 0; }
            if(k >= half) for(BuildPlan b : o.plans){ Building c = world.build(b.x, b.y); if(c != null && Watch.works(c) && c.shouldConsume() && c.efficiency > 0.01f) on.increment(c.pos()); }
        }
        Seq<String> r = new Seq<>();
        float worst = 100;
        for(Item i : makes){
            float plan = 0;
            for(Port q : o.spot.print.out) if(q.item == i) plan += q.rate * 60f * o.share;
            float real = got.get(i, 0) * 60f / (secs - half);
            worst = Math.min(worst, real / plan);
            r.add(i.name + " " + Math.round(real) + " a minute, planned " + Math.round(plan) + " = " + Math.round(100 * real / plan) + " %");
        }
        ObjectMap<Block, float[]> run = new OrderedMap<>();
        Seq<String> idle = new Seq<>();
        for(BuildPlan b : o.plans){
            Building c = world.build(b.x, b.y);
            if(c == null || !Watch.works(c)) continue;
            float w = on.get(c.pos(), 0) / (float)(secs - half);
            float[] v = run.get(c.block, () -> new float[2]);
            v[0] += w; v[1]++;
            if(w < 0.6f) idle.add(c.block.name + "@" + b.x + "," + b.y + " " + Math.round(w * 100) + "% " + View.why(c));
        }
        Seq<String> l = new Seq<>();
        for(var e : run) l.add(e.key.name + " " + Math.round(100 * e.value[0] / e.value[1]) + "%");
        System.out.println("RESULT " + map + (base ? "+base " : " ") + s.name() + " share " + Math.round(o.share * 100) + "%: " + r.toString("; ") + " · " + l.toString(", ") + " · per half minute " + per + (idle.any() ? "\n   idle: " + (idle.size > 8 ? idle.size + "× " + idle.first() : idle.toString("; ")) : ""));
        for(BuildPlan b : o.plans) if(world.build(b.x, b.y) instanceof mindustry.world.blocks.distribution.MassDriver.MassDriverBuild m) System.out.println("   driver " + b.x + "," + b.y + " → " + (m.link == -1 ? "-" : Point2.x(m.link) + "," + Point2.y(m.link)) + " " + m.state + " " + m.items.total() + " items " + m.items.first() + " power " + (m.power == null ? 1 : m.power.status));
        if(draw) for(Track.Line n : o.lines){
            StringBuilder q = new StringBuilder("   " + n.item + " " + n.from + "→" + n.to + " limit " + n.limit + ": ");
            for(BuildPlan b : n.plans) if(world.build(b.x, b.y) instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild c) q.append(c.len);
                else if(world.build(b.x, b.y) != null) q.append(" ").append(b.block.name.charAt(0)).append(world.build(b.x, b.y).items == null ? "" : world.build(b.x, b.y).items.total()).append(" ");
            System.out.println(q);
        }
        if(draw){
            for(BuildPlan b : o.plans) if(world.build(b.x, b.y) instanceof mindustry.world.blocks.distribution.StackConveyor.StackConveyorBuild c) System.out.print(" " + b.x + "," + b.y + ":" + c.state + "/" + c.items.total() + (c.lastItem == null ? "" : c.lastItem.name.charAt(0)));
            System.out.println();
            int x0 = 10000, y0 = 10000, x1 = 0, y1 = 0;
            for(BuildPlan b : o.plans){ x0 = Math.min(x0, b.x); y0 = Math.min(y0, b.y); x1 = Math.max(x1, b.x); y1 = Math.max(y1, b.y); }
            System.out.println(Lab.draw(x0 - 2, y0 - 2, x1 + 2, y1 + 2, null));
        }
        if(Boolean.getBoolean("lines")) for(Item it : new Item[]{Items.coal, Items.titanium, Items.sand}){
            Seq<Track.Line> l2 = o.lines.select(n -> n.item == it && n.plans.contains(b -> b.block == Blocks.unloader));
            for(int k = -1; k < l2.size; k++){
                for(int j = 0; j < l2.size; j++) for(BuildPlan b : l2.get(j).plans) if(b.block == Blocks.unloader){
                    if(k >= 0 && k != j) world.tile(b.x, b.y).setNet(Blocks.air);
                    else if(world.build(b.x, b.y) == null) Lab.put(Seq.with(b));
                }
                Lab.run(20);
                int n = 0;
                for(int t = 0; t < 40; t++){ core.items.set(it, 3000); Lab.run(1); n += 3000 - core.items.get(it); }
                System.out.println("   " + it + (k < 0 ? " all lines" : " only line " + k + " " + l2.get(k)) + ": " + n / 40f + "/s");
            }
        }
        return worst;
    }
}
