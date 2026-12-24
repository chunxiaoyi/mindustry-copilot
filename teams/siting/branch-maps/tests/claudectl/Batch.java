package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import java.io.*;

import static mindustry.Vars.*;

/**
 * How often one order really gives a running plant. Batch [runs] [seed] [folder with .msch] [v]
 * Every run: a map, a blueprint, a core with a vault, a field full of things that are in the way, then
 * plan, build, two minutes, look at every machine and every belt.
 */
public class Batch{
    static final String[] mapNames = {"serpulo/littoralShipyard", "serpulo/nuclearComplex", "serpulo/windsweptIslands", "serpulo/tarFields", "serpulo/overgrowth", "serpulo/desolateRift", "serpulo/stainedMountains", "serpulo/saltFlats", "default/fork", "default/fortress", "default/shattered", "default/veins"};
    static Rand rand;
    /** belts of the scene that its own drills spoil */
    static final Seq<String> noise = new Seq<>();

    public static void main(String[] a) throws Exception{
        int runs = a.length > 0 ? Integer.parseInt(a[0]) : 60;
        long seed = a.length > 1 ? Long.parseLong(a[1]) : 1;
        File dir = a.length > 2 && !a[2].equals("-") ? new File(a[2]) : null;
        boolean verbose = a.length > 3;
        Kit.lab = !Boolean.getBoolean("real");
        Lab.boot();
        Prof.start(Thread.currentThread());
        int ok = 0, none = 0, soft = 0;
        ObjectMap<String, Seq<String>> why = new OrderedMap<>();
        FloatSeq times = new FloatSeq();
        for(int i = 0; i < runs; i++){
            long s = Long.getLong("only", seed * 1000 + i);
            rand = new Rand(s);
            for(int k = 0; k < 5; k++) rand.nextInt();
            String map = mapNames[rand.nextInt(mapNames.length)];
            Lab.load(map);
            Seq<Schematic> prints = Prints.all();
            if(dir != null) for(File f : dir.listFiles()) if(f.getName().endsWith(".msch")) prints.add(Schematics.read(new FileInputStream(f)));
            Schematic print = prints.get(rand.nextInt(prints.size));
            String opts = scene();
            if(!Kit.lab) opts = (opts + " " + supplies(print)).trim();
            if(Boolean.getBoolean("anyway")) opts = (opts + " anyway=ok").trim();
            Seq<String> bad = new Seq<>();
            Plant p = null;
            String head = "#" + s + " " + map.substring(map.indexOf('/') + 1) + " " + print.name() + " " + opts;
            try{
                Prof.on = true;
                synchronized(Prof.hits){ Prof.hits.clear(); }
                p = Plant.plan(print, Plant.parse(opts));
                Prof.on = false;
                times.add(p.took);
                if(p.took > 2500) System.out.println("SLOW " + p.took + " ms " + head + "\n" + Prof.top(22));
                if(p.offers.isEmpty() || !p.offers.first().whole){
                    Seq<String> l = new Seq<>(p.problems);
                    if(p.offers.any()) l.addAll(p.offers.first().problems);
                    String r = l.isEmpty() ? "no offer" : l.first();
                    none++;
                    if(Boolean.getBoolean("show")){
                        System.out.println(p.preview());
                        java.util.regex.Matcher at = java.util.regex.Pattern.compile("@(\\d+),(\\d+)").matcher(r);
                        if(at.find() && p.offers.any()){
                            int x = Integer.parseInt(at.group(1)), y = Integer.parseInt(at.group(2));
                            System.out.println("x from " + (x - 16) + "\n" + Lab.draw(x - 16, y - 10, x + 16, y + 10, p.offers.first().plans));
                        }
                    }
                    note(why, "NO PLAN " + group(r), head + " → " + r);
                    if(verbose) System.out.println("---- " + head + " → " + l);
                    continue;
                }
                bad = check(p.offers.first(), opts);
                if(Boolean.getBoolean("show")) Grow.show(p.offers.first(), p);
                if(p.offers.first().lines.contains(l -> l.beside > 0)) soft++;
            }catch(Throwable t){
                StringWriter w = new StringWriter();
                t.printStackTrace(new PrintWriter(w));
                String[] ls = w.toString().split("\n");
                bad.add("ERROR " + ls[0] + " " + (ls.length > 1 ? ls[1].trim() : "") + (ls.length > 2 ? ls[2].trim() : ""));
            }
            if(bad.isEmpty()) ok++;
            else note(why, group(bad.first()), head + " → " + bad.toString(" | "));
            if(verbose) System.out.println((bad.isEmpty() ? "ok   " : "FAIL ") + head + (bad.isEmpty() ? "" : " → " + bad.toString(" | ")) + "  " + p.took + " ms");
        }
        times.sort();
        System.out.println("\nruns " + runs + ": good " + ok + ", bad " + (runs - ok - none) + ", said no beforehand " + none + "; of those it built " + (runs == none ? "-" : Math.round(100f * ok / (runs - none)) + " %") + " worked; belts beside belts in " + soft);
        System.out.println("planning median " + times.get(times.size / 2) + " ms, worst " + times.peek() + " ms");
        if(noise.any()) System.out.println(noise.size + "× the scene spoiled its own belt, like " + noise.first());
        why.each((k, v) -> {
            System.out.println(v.size + "× " + k);
            for(int i = 0; i < Math.min(3, v.size); i++) System.out.println("     " + v.get(i));
        });
        System.exit(0);
    }

    static void note(ObjectMap<String, Seq<String>> m, String k, String v){
        m.get(k, Seq::new).add(v);
    }

    static String group(String s){
        return s.replaceAll("@?-?\\d+,-?\\d+", "#").replaceAll("\\d+", "n").replaceAll("^(.{90}).*", "$1");
    }

    /** Fills the surroundings of the core with things to get in the way. @return the options of the order */
    static String scene(){
        Building core = player.team().core();
        int cx = core.tile.x, cy = core.tile.y, half = core.block.size / 2 + 2, low = (core.block.size - 1) / 2 + 2;
        String opts = "";
        //vaults at the core
        boolean vault = false;
        for(int k = 0; k < 6 && !vault; k++){
            int d = rand.nextInt(4), off = rand.range(core.block.size / 2);
            int far = d < 2 ? half : low;
            int x = cx + Geometry.d4x(d) * far + (d % 2 == 0 ? 0 : off), y = cy + Geometry.d4y(d) * far + (d % 2 == 0 ? off : 0);
            if(Build.validPlace(Blocks.vault, player.team(), x, y, 0)){
                Lab.build(Seq.with(new BuildPlan(x, y, 0, Blocks.vault)));
                vault = true;
            }
        }
        if(!vault || rand.chance(0.15)) opts += "edge=ok ";
        //walls, drills, machines
        int r = 40;
        for(int i = 0; i < 26; i++){
            int x = cx + rand.range(r), y = cy + rand.range(r);
            if(Math.abs(x - cx) < half + 4 && Math.abs(y - cy) < half + 4) continue;
            Block b = new Block[]{Blocks.titaniumWallLarge, Blocks.thoriumWallLarge, Blocks.pneumaticDrill, Blocks.laserDrill, Blocks.siliconSmelter, Blocks.graphitePress, Blocks.kiln, Blocks.lancer, Blocks.battery}[rand.nextInt(9)];
            if(Build.validPlace(b, player.team(), x, y, 0)) Lab.build(Seq.with(new BuildPlan(x, y, 0, b)));
        }
        //belts that run, each with an endless source and somewhere to go
        for(int i = 0; i < 6; i++){
            int x = cx + rand.range(r), y = cy + rand.range(r), d = rand.nextInt(4), n = 8 + rand.nextInt(30);
            Item it = new Item[]{Items.copper, Items.lead, Items.sand, Items.coal, Items.scrap, Items.titanium}[rand.nextInt(6)];
            Seq<BuildPlan> l = new Seq<>();
            for(int k = 0; k < n; k++){
                int px = x + Geometry.d4x(d) * k, py = y + Geometry.d4y(d) * k;
                if(Math.abs(px - cx) < half + 4 && Math.abs(py - cy) < half + 4 || !Build.validPlace(Blocks.titaniumConveyor, player.team(), px, py, d) || world.build(px, py) != null) break;
                l.add(new BuildPlan(px, py, d, Blocks.titaniumConveyor));
            }
            if(l.size < 6) continue;
            Lab.build(l);
            BuildPlan f = l.first(), e = l.peek();
            Lab.put(Seq.with(new BuildPlan(f.x, f.y, 0, Blocks.itemSource, it), new BuildPlan(e.x, e.y, 0, Blocks.itemVoid)));
        }
        if(rand.chance(0.5)){
            for(int k = 0; k < 30; k++){
                int x = cx + rand.range(45), y = cy + rand.range(45);
                Tile t = world.tile(x, y);
                if(t == null || t.solid() || t.floor().isDeep() || x < 12 || y < 12 || x > world.width() - 12 || y > world.height() - 12) continue;
                opts += "near=" + x + "," + y + " ";
                break;
            }
        }
        if(rand.chance(0.15)) opts += "by=driver ";
        Lab.fill();
        Lab.run(6);
        return opts.trim();
    }

    /** Power and strange liquids that a base would have by then, somewhere in the neighbourhood. */
    static String supplies(Schematic print){
        Building core = player.team().core();
        String opts = "";
        Seq<Liquid> l = new Seq<>();
        for(Port p : Print.of(print, 0).in) if(p.liquid != null && p.liquid != Liquids.water) l.addUnique(p.liquid);
        l.insert(0, (Liquid)null);
        for(Liquid q : l) for(int k = 0; k < 400; k++){
            int x = core.tile.x + rand.range(20 + k / 10), y = core.tile.y + rand.range(20 + k / 10);
            if(Math.abs(x - core.tile.x) < 7 && Math.abs(y - core.tile.y) < 7) continue;
            Block b = q == null ? Blocks.powerNodeLarge : Blocks.liquidTank;
            if(!Build.validPlace(b, player.team(), x, y, 0) || !Build.validPlace(Blocks.copperWall, player.team(), x + 2, y, 0)) continue;
            Lab.put(Seq.with(new BuildPlan(x + 2, y, 0, q == null ? Blocks.powerSource : Blocks.liquidSource, q)));
            Lab.build(Seq.with(new BuildPlan(x, y, 0, b, q == null ? new Point2[]{new Point2(2, 0)} : null)));
            if(q != null) opts += q.name + "=" + x + "," + y + " ";
            break;
        }
        Lab.run(3);
        return opts.trim();
    }

    /** share of the time each kind of machine worked in the last check */
    static final ObjectMap<String, Float> ran = new OrderedMap<>();

    static Seq<String> check(Plant.Offer o, String opts){
        Seq<String> bad = new Seq<>();
        Building core = player.team().core();
        Seq<BuildPlan> real = o.plans.select(b -> !Plant.helper(b.block));
        IntSet slots = new IntSet();
        for(Point2 e : Edges.getEdges(core.block.size)) slots.add(Point2.pack(core.tile.x + e.x, core.tile.y + e.y));
        if(!opts.contains("edge=ok")) for(BuildPlan p : real) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(slots.contains(Point2.pack(x, y)) && bad.isEmpty()) bad.add("stands at the core's edge " + x + "," + y);
        //what others had before
        ObjectIntMap<Building> before = new ObjectIntMap<>();
        for(Building b : player.team().data().buildings) if(b instanceof ConveyorBuild) before.put(b, 1);
        Seq<String> no = Lab.build(real);
        if(no.any()) bad.add("refused " + no.first());
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        //somebody takes the liquids it makes
        for(Port q : o.spot.print.out) if(q.liquid != null) for(Port.End e : o.spot.print.move(q, o.spot.x, o.spot.y).ends) if(world.tile(e.x, e.y) != null && world.build(e.x, e.y) == null) Lab.put(Seq.with(new BuildPlan(e.x, e.y, 0, Blocks.liquidVoid)));
        int sand = core.items.get(Items.sand);
        ObjectFloatMap<Building> pace = new ObjectFloatMap<>();
        //long belts take their time to fill
        int far = 0;
        for(Wire.Line l : o.lines) far = Math.max(far, l.tiles);
        if(far > 150) Lab.run(far / 4f);
        for(int s = 0; s < Integer.getInteger("longer", 0) / 10; s++){
            Lab.run(10);
            for(Item i : content.items()) if(i != Items.sand) core.items.set(i, Mathf.clamp(core.items.get(i), ((mindustry.world.blocks.storage.CoreBlock.CoreBuild)core).storageCapacity * 4 / 10, ((mindustry.world.blocks.storage.CoreBlock.CoreBuild)core).storageCapacity * 6 / 10));
        }
        for(int s = 0; s < 120; s++){
            if(s % 10 == 0) for(Item i : content.items()) if(i != Items.sand) core.items.set(i, Mathf.clamp(core.items.get(i), ((mindustry.world.blocks.storage.CoreBlock.CoreBuild)core).storageCapacity * 4 / 10, ((mindustry.world.blocks.storage.CoreBlock.CoreBuild)core).storageCapacity * 6 / 10));
            if(s < 80){
                Lab.run(1);
                continue;
            }
            //every seven ticks, once a second falls in step with the machines
            for(int k = 0; k < 9; k++){
                Lab.run((k < 8 ? 7 : 4) / 60f);
                for(BuildPlan p : real){
                    Building b = world.build(p.x, p.y);
                    //an overdriven machine makes its share faster and then waits
                    if(b != null && Watch.works(b) && b.shouldConsume() && b.efficiency > 0.01f) pace.increment(b, 0f, b.efficiency * b.timeScale() / 9f);
                }
            }
        }
        if(core.items.get(Items.sand) > sand + 5) bad.add("sand got into the core: " + (core.items.get(Items.sand) - sand));
        ObjectMap<Block, float[]> run = new OrderedMap<>();
        Seq<String> idle = new Seq<>();
        for(BuildPlan p : real){
            Building b = world.build(p.x, p.y);
            if(b == null || b.block != p.block){
                bad.add("gone " + p.block.name + "@" + p.x + "," + p.y);
                continue;
            }
            if(Watch.works(b)){
                float[] f = run.get(p.block, () -> new float[3]);
                f[2] += pace.get(b, 0f) / 40f;
                f[0] += pace.get(b, 0f) / 40f;
                f[1]++;
                if(pace.get(b, 0f) / 40f < 0.5f * o.share) idle.add(p.block.name + "@" + p.x + "," + p.y + " " + Kit.idle(b));
            }
            if(b instanceof ConveyorBuild c){
                ObjectSet<Item> kinds = new ObjectSet<>();
                for(int i = 0; i < c.len; i++) kinds.add(c.ids[i]);
                if(kinds.size > 1 && !o.notes.contains(n -> n.startsWith("the blueprint itself")) && !o.spot.print.notes.contains(n -> n.startsWith("left over"))) bad.add("mixed on " + p.x + "," + p.y + " " + kinds);
                Wire.Line l = o.lines.find(q -> q.plans.contains(p, true) || q.plans.contains(r -> r.x == p.x && r.y == p.y));
                if(l != null && kinds.size == 1 && kinds.first() != l.item && !o.spot.print.notes.contains(n -> n.startsWith("left over"))) bad.add("wrong item " + kinds.first() + " on the " + l.item + " line at " + p.x + "," + p.y);
            }
        }
        ran.clear();
        for(var e : run) ran.put(e.key.name, e.value[2] / e.value[1]);
        //separators hand out what they like
        boolean luck = real.contains(p -> p.block instanceof Separator);
        for(var e : run) if(!(e.key instanceof Drill) && e.value[0] / e.value[1] < (luck ? 0.5f : 0.8f) * o.share) bad.add(e.key.name + " runs " + Math.round(100 * e.value[0] / e.value[1]) + " % of " + Math.round(100 * o.share) + ": " + idle.toString(", "));
        //nobody else's belt may have got something new
        for(var e : before) if(e.key instanceof ConveyorBuild c && c.isValid()){
            ObjectSet<Item> kinds = new ObjectSet<>();
            for(int i = 0; i < c.len; i++) kinds.add(c.ids[i]);
            if(kinds.size > 1){
                Flow f = new Flow(null, null);
                Seq<String> by = new Seq<>();
                for(Flow.Meeting m : f.meetings()) if(Math.abs(m.at.x - c.tile.x) + Math.abs(m.at.y - c.tile.y) < 40) by.add(m.toString() + (real.contains(p -> p.x == m.by.x && p.y == m.by.y) ? " OURS" : ""));
                boolean ours = by.contains(x -> x.endsWith("OURS")) || by.isEmpty();
                String t = "mixed somebody's belt at " + c.tile.x + "," + c.tile.y + " " + kinds + " " + by;
                if(ours) bad.add(t);
                else noise.add(t);
                break;
            }
        }
        if(bad.size > 4) bad.truncate(4);
        return bad;
    }
}
