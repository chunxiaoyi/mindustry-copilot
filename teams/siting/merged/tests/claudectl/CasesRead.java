package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.storage.*;

import java.io.*;
import java.util.*;

import static mindustry.Vars.*;

/** CasesRead [folder]: what the reader has to make of real blueprints, and what happens to them once they stand. The folder isn't part of the mod. */
public class CasesRead{
    static int ok, bad;
    static String dir = (System.getProperty("mc.real", "build/real12") + "/");

    static void is(boolean good, String what){
        if(good) ok++;
        else{
            bad++;
            System.out.println("  FAIL " + what);
        }
    }

    static Schematic file(String n) throws Exception{
        try(InputStream in = new FileInputStream(dir + n + ".msch")){
            return Schematics.read(in);
        }
    }

    /** @param want pieces of the reader's text that have to be there; with a ! in front, that must not be there */
    static void read(String file, int core, int in, int out, String... want) throws Exception{
        Schematic s = file(file);
        Print.side = core;
        Print p = Print.of(s, 0);
        String t = p.text();
        int before = bad;
        is(p.in.size == in && p.out.size == out, s.name() + " core " + core + ": " + p.in.size + " in and " + p.out.size + " out, not " + in + " and " + out);
        for(String w : want) is(w.startsWith("!") != t.contains(w.startsWith("!") ? w.substring(1) : w), s.name() + " core " + core + ": " + w);
        //turned it is the same blueprint
        for(int r = 1; r < 4; r++){
            Print q = Print.of(s, r);
            is(q.in.size == in && q.out.size == out && q.problems.size == p.problems.size && q.vaults.size == p.vaults.size && Math.abs(q.in.sumf(x -> x.rate) - p.in.sumf(x -> x.rate)) < 0.01f, s.name() + " core " + core + " turned " + r + " reads differently:\n" + q.text());
        }
        if(bad > before) System.out.println(t);
        Print.side = 0;
    }

    static void readings() throws Exception{
        read("1635412371698", 5, 2, 4, "in lead 9/s", "silicon-crucible silicon 8/s", "!⚠");
        read("1635479249150", 5, 2, 0, "silicon 0.2/s", "phase-fabric 0.2/s", "look for a flare", "!⚠");
        read("1635636585728", 5, 4, 0, "titanium 4/s", "lead 6/s", "sand 6/s", "coal 3/s", "needs a charge to start", "!pyratite", "!⚠");
        read("1638938283042", 5, 2, 1, "coal 36/s", "water 36/s", "graphite 24/s", "!⚠");
        for(int core = 4; core < 6; core++){
            read("1638942088996", core, 1, 0, "cryofluid 1050/s", "stands at the core", "choose what 6 of its unloaders", "!⚠");
            read("t5(s)-core-2-B", core, 3, 0, "cryofluid 1050/s", "surge-alloy 10/s", "phase-fabric 7.4/s", "keeps those shut", "!⚠");
            read("1639117007382", core, 1, 1, "sand 60/s @ driver", "stands against a store with thorium, thorium", "left over sand leaves together with the phase-fabric", "!⚠");
        }
        read("1639116952067", 5, 0, 0, "vault@1,3, vault@1,6, vault@1,9 touch", "look for a mono", "!⚠");
        read("1639116952067", 4, 4, 0, "a core of 5x5 would touch them all", "!⚠");
        read("1640523737818", 5, 1, 1, "titanium 36/s @ driver", "plastanium 18/s @ driver", "!⚠");
        read("1640692581347", 5, 2, 1, "lead 10/s", "sand 10/s", "metaglass 10/s", "!⚠");
        read("1641215485406", 5, 2, 1, "sand 18/s", "coal 9/s", "silicon 9/s", "!⚠");
        read("1642583118875", 5, 2, 6, "titanium 10/s", "water 240/s", "cryofluid 96/s", "fill it with water before it runs", "!⚠");
        //the ends of a row of gates: each item has one of its own
        Print p = Print.of(file("1635636585728"), 0);
        is(Print.distinct(p.in), "every item gets a tile of its own");
        for(Port q : p.in) if(q.item != Items.titanium) is(q.ends.size >= 3, q + " could go in at three tiles or more");
    }

    static boolean same(Object a, Object b){
        return a instanceof byte[] x && b instanceof byte[] y ? Arrays.equals(x, y) : a instanceof Object[] v && b instanceof Object[] w ? Arrays.equals(v, w) : Objects.equals(a, b);
    }

    /** Programs, links and settings: exactly what the game itself would put down, turned or not, and what was drawn to be linked is linked. */
    static void settings() throws Exception{
        for(File f : new File(dir).listFiles()) if(f.getName().endsWith(".msch")){
            Schematic s = Schematics.read(new FileInputStream(f));
            for(int r = 0; r < 4; r++){
                Lab.blank(90, 90);
                Print p = Print.of(s, r);
                Seq<BuildPlan> ours = p.at(30, 30, true), game = new Seq<>();
                int x0 = 1000, y0 = 1000;
                for(BuildPlan b : schematics.toPlans(r == 0 ? s : Schematics.rotate(s, r), 40, 40)){
                    game.add(b);
                    x0 = Math.min(x0, Plan.lo(b.block, b.x));
                    y0 = Math.min(y0, Plan.lo(b.block, b.y));
                }
                int diff = 0;
                for(BuildPlan g : game){
                    int gx = g.x - x0 + 30, gy = g.y - y0 + 30;
                    BuildPlan o = ours.find(b -> b.x == gx && b.y == gy && b.block == g.block);
                    //a receiving driver aims at nothing, wherever it was aimed at home
                    if(o == null || o.rotation != g.rotation || !same(o.config, g.config) && !(g.block instanceof mindustry.world.blocks.distribution.MassDriver && o.config == null)) diff++;
                }
                is(diff == 0 && ours.size == game.size, s.name() + " turned " + r + ": " + diff + " pieces differ from what the game makes of it");
                Seq<String> no = Lab.build(ours);
                for(BuildPlan b : ours) if(world.build(b.x, b.y) instanceof LogicBlock.LogicBuild l && l.block == b.block){
                    int want = Wits.of((byte[])b.config).links.size;
                    l.updateTile();
                    int have = l.links.count(k -> k.valid && world.build(k.x, k.y) != null);
                    if(p.loose() == 0) is(have == want, s.name() + " turned " + r + ": processor at " + b.x + "," + b.y + " has " + have + " of " + want + " links");
                    is(new String(l.code).length() > 0, "its program is there");
                }
            }
        }
    }

    static Plant plan(String file, String map, String core, String opts) throws Exception{
        Lab.load(map);
        Schematic s = file(file);
        Run12.core(content.block("core-" + core));
        Lab.fill();
        Lab.run(1);
        Plant.reset();
        return Plant.plan(s, Plant.parse(opts));
    }

    /** Without leave it shows the place and says what it takes; with it, it is ready. */
    static void leave() throws Exception{
        for(String f : new String[]{"1638942088996", "1639116952067", "t5(s)-core-2-B"}){
            Plant p = plan(f, "serpulo/windsweptIslands", "nucleus", "");
            is(p.offers.any() && !p.offers.first().whole && p.offers.first().spot.slots > 0 && p.preview().contains("Say edge=ok"), f + " without leave:\n" + p.preview());
            p = plan(f, "serpulo/windsweptIslands", "nucleus", "edge=ok");
            is(p.offers.any() && p.offers.first().whole && p.preview().contains("at the core's edge"), f + " with leave:\n" + p.preview());
        }
        Plant p = plan("1639117007382", "default/fork", "nucleus", "edge=ok");
        is(p.offers.any() && !p.offers.first().whole && p.preview().contains("hands sand"), "sand into the core has to be said:\n" + p.preview());
        //the only container at the core has room for those that need no place at the core itself
        Lab.load("default/fork");
        Building c = player.team().core();
        Lab.build(Seq.with(new BuildPlan(c.tile.x + c.block.size / 2 + 2, c.tile.y, 0, Blocks.vault)));
        Lab.run(1);
        p = Plant.plan(PrintsR.all().get(2), Plant.parse(""));
        is(p.offers.any() && p.offers.first().whole && p.offers.first().spot.slots == 0, "beside the vault, not at the core:\n" + p.preview());
    }

    /** Machines whose own faces are the exit: one belt collects them as long as it has room, a place at the core's edge is worth a way round. */
    static void faces() throws Exception{
        Lab.load("default/fork");
        Lab.fill();
        Lab.run(1);
        Schematic s = Prints.make("三石墨", """
            container 4 3 0
            unloader 3 3 0 coal
            graphite-press 1 3 0
            unloader 6 3 0 coal
            graphite-press 7 3 0
            unloader 4 5 0 coal
            graphite-press 4 6 0
            """);
        Print r = Print.of(s, 0);
        is(r.in.size == 1 && r.out.size == 3 && r.problems.isEmpty(), "three faces:\n" + r.text());
        Plant p = Plant.plan(s, Plant.parse("edge=ok"));
        String t = p.preview();
        Plant.Offer o = p.offers.isEmpty() ? null : p.offers.first();
        is(o != null && o.whole && t.contains("takes 2 places at the core's edge"), "one belt for three faces:\n" + t);
        if(o == null) return;
        Lab.build(o.plans);
        for(int i = 0; i < 60; i++) Lab.run(1);
        for(BuildPlan b : o.plans) if(b.block == Blocks.graphitePress) is(world.build(b.x, b.y).efficiency > 0.5f, "press at " + b.x + "," + b.y + " runs: " + Kit.idle(world.build(b.x, b.y)));
    }

    /** Builds the first place and lets the job judge it. */
    static String job(Plant p, @arc.util.Nullable UnitType helper){
        Plant.Offer o = p.offers.first();
        Plant.Job j = new Plant.Job("plant", o.plans, null).of(o.spot);
        Lab.build(o.plans.select(b -> !Plant.helper(b.block)));
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        for(Port q : o.spot.print.out) if(q.liquid != null) for(Port.End e : o.spot.print.move(q, o.spot.x, o.spot.y).ends) if(world.tile(e.x, e.y) != null && world.build(e.x, e.y) == null) Lab.put(Seq.with(new BuildPlan(e.x, e.y, 0, Blocks.liquidVoid)));
        if(helper != null){
            Unit u = helper.create(player.team());
            u.set(player.team().core().x + 60, player.team().core().y + 60);
            u.add();
        }
        Plant.jobs.add(j);
        for(int s = 0; s < 600 && !j.over; s++){
            CoreBlock.CoreBuild core = player.team().core();
            for(Item i : content.items()) core.items.set(i, core.storageCapacity * 7 / 10);
            Lab.run(0.5f);
            for(int k = 0; k < 31; k++) Plant.tick();
        }
        for(BuildPlan b : o.plans) if(b.block instanceof LogicBlock && !Plant.helper(b.block)) is(world.build(b.x, b.y) instanceof LogicBlock.LogicBuild l && l.code.length() > 0, "the program at " + b.x + "," + b.y + " is still there");
        return j.line();
    }

    static void runs() throws Exception{
        String map = "serpulo/windsweptIslands";
        String t = job(plan("1639116952067", map, "nucleus", "edge=ok"), UnitTypes.mono);
        is(t.startsWith("✓"), "twelve smelters at the core with a mono: " + t);
        t = job(plan("1639116952067", map, "nucleus", "edge=ok"), null);
        is(!t.startsWith("✓") && t.contains("switched off by micro-processor") && t.contains("mono"), "without a mono: " + t);
        for(String f : new String[]{"1638942088996", "t5(s)-core-2-B"}) for(String core : new String[]{"nucleus", "foundation"}){
            t = job(plan(f, map, core, "edge=ok"), null);
            is(t.startsWith("✓"), f + " " + core + ": " + t);
        }
        t = job(plan("1635636585728", map, "nucleus", "edge=ok"), null);
        is(t.startsWith("✓"), "reactors on an endless grid: " + t);
        t = job(plan("1642583118875", map, "nucleus", "edge=ok"), null);
        is(t.startsWith("✓"), "cryofluid: " + t);
        t = job(plan("1635479249150", map, "nucleus", "edge=ok"), UnitTypes.flare);
        is(t.startsWith("✓"), "dome: " + t);
    }

    /** A generator blueprint needs a charge, not a grid that carries it. */
    static void start() throws Exception{
        Kit.lab = false;
        for(int stored = 0; stored < 2; stored++){
            Lab.load("default/fork");
            Schematic s = file("1635636585728");
            Building c = player.team().core();
            int x = c.tile.x - 12, y = c.tile.y + 12;
            Seq<BuildPlan> l = Seq.with(new BuildPlan(x, y, 0, Blocks.combustionGenerator), new BuildPlan(x + 1, y, 0, Blocks.battery), new BuildPlan(x + 3, y, 0, Blocks.powerNodeLarge), new BuildPlan(x - 1, y, 0, Blocks.battery));
            for(int i = 0; i < 4; i++) l.add(new BuildPlan(x - 6 + i * 3, y + 4, 0, Blocks.batteryLarge));
            Seq<String> no = Lab.build(l);
            for(BuildPlan b : l){
                Building q = world.build(b.x, b.y);
                if(q != null && q.block.consPower != null && q.block.consPower.buffered) q.power.status = stored;
                if(q != null && q.block == Blocks.combustionGenerator) q.items.add(Items.coal, 1);
            }
            Lab.run(0.2f);
            Plant p = Plant.plan(s, Plant.parse("edge=ok"));
            String t = p.preview();
            is(t.contains("nothing there can start it") == (stored == 0) || t.contains("no grid"), "stored " + stored + ": " + t + " " + no);
            is(!t.contains("power/s to spare, this needs") && t.contains("more than it uses once it runs"), "it feeds itself: " + t);
        }
        Kit.lab = true;
    }

    public static void main(String[] a) throws Exception{
        if(a.length > 0) dir = a[0] + "/";
        Kit.lab = true;
        String only = System.getProperty("only", "read settings leave faces runs start");
        Lab.load("default/fork");
        if(only.contains("read")) readings();
        System.out.println("read: ok " + ok + ", bad " + bad);
        if(only.contains("settings")) settings();
        System.out.println("settings: ok " + ok + ", bad " + bad);
        if(only.contains("leave")) leave();
        System.out.println("leave: ok " + ok + ", bad " + bad);
        if(only.contains("faces")) faces();
        System.out.println("faces: ok " + ok + ", bad " + bad);
        if(only.contains("runs")) runs();
        System.out.println("runs: ok " + ok + ", bad " + bad);
        if(only.contains("start")) start();
        System.out.println("ok " + ok + ", bad " + bad);
        System.exit(bad > 0 ? 1 : 0);
    }
}
