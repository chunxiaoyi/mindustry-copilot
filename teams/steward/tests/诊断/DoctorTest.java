package claudectl;

import arc.files.*;
import arc.func.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Builds small real bases, lets them run, breaks one thing in each and looks whether the doctor finds it.
 * Lines: scene=glass|silicon|graphite|erekir|traps [only=part of a case's name] [show=1] [seed=n]
 *        scene=prints bp=A003,-3,12,graphite n=10: destroys random pieces of a blueprint that stands on the core
 *        save=file [run=90] [hit=x,y,radius] [only=item] [raw=x,y/x,y]: asks about everything in a real base, before and after a hit
 */
public class DoctorTest{
    static int cx, cy, passed, failed;
    static boolean show;
    static final Seq<String> bad = new Seq<>();

    public static void main(String[] a) throws Exception{
        Rig.main(a, o -> {
            ti = Blocks.titaniumConveyor;
            show = o.containsKey("show");
            if(o.containsKey("save")){
                save(o);
                return;
            }
            String only = o.get("only", "").replace('_', ' ');
            Seq<Cs> cases = switch(o.get("scene")){
                case "glass" -> glass();
                case "silicon" -> silicon();
                case "graphite" -> graphite();
                case "erekir" -> erekir();
                case "traps" -> traps();
                case "prints" -> prints(o.get("bp"), Rig.i(o, "n", 8), Rig.i(o, "seed", 1));
                default -> new Seq<>();
            };
            for(Cs c : cases) if(c.name.contains(only)) run(c, o);
            System.out.println(o.get("scene") + ": " + passed + " passed, " + failed + " failed" + (bad.any() ? ": " + bad.toString(", ") : ""));
        });
    }

    // ---- tools ----

    static class Cs{
        String name;
        Runnable build, hurt = () -> {};
        float settle = 150, wait = 60;
        Prov<Doctor.Case> ask;
        Func<Doctor.Case, String> wrong;
        /** whether the plans of the first trouble must bring the rate back */
        boolean mend;
        /** what it must make again, 0 for nearly as much as before */
        float back;
    }

    static void run(Cs c, ObjectMap<String, String> o) throws Exception{
        Mathf(o);
        here = c;
        c.build.run();
        Rig.run(c.settle);
        Doctor.Case before = last = c.ask.get();
        c.hurt.run();
        Rig.run(c.wait);
        Doctor.Case k = c.ask.get();
        String w, after = "";
        try{
            w = c.wrong.get(k);
        }catch(Throwable t){
            w = t.toString();
        }
        if(w == null && c.mend){
            if(k.troubles.isEmpty() || k.troubles.first().fix.isEmpty()) w = "no plan to repair it";
            else{
                Doctor.Case f = k;
                //what burns takes its neighbours along, so there may be a second round
                for(int i = 0; i < 4 && f.troubles.any() && f.troubles.first().fix.any(); i++){
                    for(BuildPlan p : f.troubles.first().fix){
                        ConstructBlock.constructFinish(world.tile(p.x, p.y), p.block, null, (byte)p.rotation, player.team(), p.config);
                        world.build(p.x, p.y).placed();
                    }
                    Rig.run(i == 0 ? 150 : 100);
                    f = c.ask.get();
                    after += "\n      after repair: " + f.text().replace("\n", "\n      ");
                }
                Doctor.Trouble old = k.troubles.first().root();
                if(f.makes < (c.back > 0 ? c.back : before.makes * 0.85f) || f.troubles.contains(t -> c.back <= 0 || t.root().x == old.x && t.root().y == old.y)) w = "the repair doesn't bring it back: " + before.makes + " → " + f.makes;
            }
        }
        if(w == null) passed++;
        else{
            failed++;
            bad.add(c.name);
        }
        System.out.println((w == null ? "ok   " : "FAIL ") + c.name + (w == null ? "" : ": " + w));
        if(show || w != null) System.out.println("      before: " + before.text().replace("\n", "\n      ") + "\n      now: " + k.text().replace("\n", "\n      ") + after);
        else if(k.troubles.any()) System.out.println("      " + k.troubles.first().text());
    }

    static Cs here;
    static Doctor.Case last;
    static ObjectMap<String, String> opts;
    static void Mathf(ObjectMap<String, String> o){ opts = o; }

    static void open(String map, String core){
        try{
            ObjectMap<String, String> o = new ObjectMap<>(opts);
            o.put("map", System.getProperty("mc.maps", "build/maps") + "/" + map + ".msav");
            if(core != null) o.put("core", core);
            Rig.open(o);
        }catch(Exception e){ throw new RuntimeException(e); }
        //one thing breaks at a time
        state.rules.fire = false;
        //nobody else on the map
        for(Building b : Groups.build.copy(new Seq<>())) if(b.team != player.team()) b.tile.remove();
        for(Unit u : Groups.unit.copy(new Seq<>())) if(u != player.unit()) u.remove();
        Building c = player.team().core();
        cx = c.tile.x;
        cy = c.tile.y;
    }

    /** bare ground, relative to the core */
    static void flat(int x0, int y0, int x1, int y1, Block floor){
        for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
            Tile t = world.tile(cx + x, cy + y);
            if(t == null) throw new RuntimeException("outside the map " + x + "," + y);
            if(t.build != null) continue;
            t.setBlock(Blocks.air);
            t.setFloor(floor.asFloor());
            t.setOverlay(Blocks.air);
        }
    }

    static Tile tile(int x, int y){ return world.tile(cx + x, cy + y); }
    static Building at(int x, int y){ return tile(x, y).build; }

    static Building put(Block b, int x, int y, int rot, Object config){
        Tile t = tile(x, y);
        t.setBlock(b, player.team(), rot);
        if(config != null) t.build.configureAny(config);
        t.build.placed();
        return t.build;
    }

    static Building put(Block b, int x, int y){ return put(b, x, y, 0, null); }

    /** a belt from the first to the last tile, both included, turning at the corners given as x,y pairs; the last tile keeps the last direction */
    static void belt(Block b, int... p){
        for(int i = 0; i + 3 < p.length; i += 2){
            int dx = Integer.signum(p[i + 2] - p[i]), dy = Integer.signum(p[i + 3] - p[i + 1]), rot = dx > 0 ? 0 : dy > 0 ? 1 : dx < 0 ? 2 : 3;
            int x = p[i], y = p[i + 1];
            while(x != p[i + 2] || y != p[i + 3]){
                put(b, x, y, rot, null);
                x += dx;
                y += dy;
            }
            if(i + 4 >= p.length) put(b, x, y, rot, null);
        }
    }

    /** drills with their ore under them */
    static void drills(Block drill, Block ore, int... p){
        for(int i = 0; i + 1 < p.length; i += 2){
            int s = drill.size, o = (s - 1) / 2;
            for(int x = 0; x < s; x++) for(int y = 0; y < s; y++){
                if(ore instanceof OreBlock) tile(p[i] - o + x, p[i + 1] - o + y).setOverlay(ore);
                else tile(p[i] - o + x, p[i + 1] - o + y).setFloor(ore.asFloor());
            }
            put(drill, p[i], p[i + 1]);
        }
    }

    static int[] row(int x, int y, int step, int n){
        int[] r = new int[n * 2];
        for(int i = 0; i < n; i++){
            r[i * 2] = x + step * i;
            r[i * 2 + 1] = y;
        }
        return r;
    }

    static void print(String name, int x, int y){
        try{
            Schematic s = Schematics.read(new Fi(System.getProperty("mc.archive", "private/archive") + "/" + name + ".msch"));
            for(var t : s.tiles) tile(x + t.x, y + t.y).setBlock(t.block, player.team(), t.rotation);
            for(var t : s.tiles) if(t.config != null) at(x + t.x, y + t.y).configureAny(t.config);
        }catch(Exception e){ throw new RuntimeException(e); }
    }

    static Point2[] ties(int... p){
        Point2[] r = new Point2[p.length / 2];
        for(int i = 0; i < r.length; i++) r[i] = new Point2(p[i * 2], p[i * 2 + 1]);
        return r;
    }

    static void kill(int... p){
        for(int i = 0; i + 1 < p.length; i += 2){
            if(at(p[i], p[i + 1]) == null) throw new RuntimeException("nothing to break at " + p[i] + "," + p[i + 1]);
            at(p[i], p[i + 1]).kill();
        }
    }

    static Cs c(String name, Runnable build, Prov<Doctor.Case> ask, Runnable hurt, Func<Doctor.Case, String> wrong){
        Cs c = new Cs();
        c.name = name;
        c.build = build;
        c.ask = ask;
        c.hurt = hurt;
        c.wrong = wrong;
        return c;
    }

    static Cs longer(float wait, Cs c){
        c.wait = wait;
        return c;
    }

    static Cs back(float rate, Cs c){
        c.mend = true;
        c.back = rate;
        return c;
    }

    static Cs mend(Cs c){
        c.mend = true;
        return c;
    }

    /** The first trouble must come down to this. */
    static Func<Doctor.Case, String> root(Doctor.Trouble.Why why, int x, int y, @Nullable UnlockableContent what){
        return root(why, x, y, 0, what);
    }

    static Func<Doctor.Case, String> root(Doctor.Trouble.Why why, int x, int y, int off, @Nullable UnlockableContent what){
        return k -> {
            if(k.troubles.isEmpty()) return "found nothing";
            Doctor.Trouble r = k.troubles.first().root();
            if(r.why != why) return "says " + r.why + ", should be " + why;
            if(Math.max(Math.abs(r.x - cx - x), Math.abs(r.y - cy - y)) > off) return "looks at " + (r.x - cx) + "," + (r.y - cy) + ", should be " + x + "," + y;
            if(what != null && r.item != what && r.liquid != what) return "says " + (r.item != null ? r.item : r.liquid) + ", should be " + what;
            return null;
        };
    }

    static Func<Doctor.Case, String> root(Doctor.Trouble.Why why, Block b, @Nullable UnlockableContent what){
        return k -> {
            if(k.troubles.isEmpty()) return "found nothing";
            Doctor.Trouble r = k.troubles.first().root();
            return r.why != why ? "says " + r.why + ", should be " + why : b != null && r.block != b ? "names " + r.block + ", should be " + b : what != null && r.item != what && r.liquid != what ? "says " + (r.item != null ? r.item : r.liquid) + ", should be " + what : null;
        };
    }

    static Func<Doctor.Case, String> and(Func<Doctor.Case, String> a, Func<Doctor.Case, String> b){
        return k -> {
            String s = a.get(k);
            return s != null ? s : b.get(k);
        };
    }

    static Func<Doctor.Case, String> says(Doctor.Verdict v, float wanted){
        return k -> k.verdict(wanted) == v ? null : "verdict for " + wanted + " is " + k.verdict(wanted) + ", should be " + v;
    }

    static Func<Doctor.Case, String> near(String what, Floatf<Doctor.Case> f, float lo, float hi){
        return k -> f.get(k) >= lo && f.get(k) <= hi ? null : what + " is " + f.get(k) + ", should be " + lo + " to " + hi;
    }

    static final Func<Doctor.Case, String> none = k -> k.troubles.isEmpty() ? null : "false alarm";

    // ---- glass: drills, belts, a real blueprint, burners ----

    static Block ti;

    static void glassBase(){
        open("default/veins", null);
        flat(3, -30, 65, 30, Blocks.stone);
        plant(0);
    }

    /** One complete works with its own drills, dy tiles further up. */
    static void plant(int dy){
        print("A133", 29, -2 + dy);
        belt(ti, 28, dy, 3, dy);
        belt(ti, 58, -2 + dy, 37, -2 + dy);
        drills(Blocks.pneumaticDrill, Blocks.oreLead, row(39, -1 + dy, 2, 10));
        drills(Blocks.pneumaticDrill, Blocks.oreLead, row(39, -4 + dy, 2, 10));
        belt(ti, 58, 6 + dy, 37, 6 + dy, 37, 2 + dy);
        put(ti, 37, 2 + dy, 2, null);
        drills(Blocks.pneumaticDrill, Blocks.sand, row(39, 7 + dy, 2, 9));
        drills(Blocks.pneumaticDrill, Blocks.sand, row(39, 4 + dy, 2, 9));
        belt(Blocks.conveyor, 50, -9 + dy, 39, -9 + dy);
        for(int i = 0; i < 4; i++){
            put(Blocks.router, 38 - i, -9 + dy);
            put(Blocks.combustionGenerator, 38 - i, -8 + dy);
        }
        drills(Blocks.pneumaticDrill, Blocks.oreCoal, row(41, -8 + dy, 2, 4));
        drills(Blocks.pneumaticDrill, Blocks.oreCoal, row(41, -11 + dy, 2, 2));
        put(Blocks.powerNode, 36, -7 + dy, 0, ties(-1, 6));
    }

    static Seq<Cs> glass(){
        Seq<Cs> l = new Seq<>();
        var B = Doctor.Trouble.Why.BROKEN;
        Runnable base = DoctorTest::glassBase;
        Prov<Doctor.Case> ask = () -> Doctor.look(Items.metaglass);
        l.add(c("healthy", base, ask, () -> {}, and(none, and(near("can", k -> k.can, 599, 601), and(near("makes", k -> k.makes, 540, 605), near("arrives", k -> k.arrives, 540, 640))))));
        l.add(c("healthy wants more", base, ask, () -> {}, says(Doctor.Verdict.BUILD, 300)));
        l.add(mend(c("belt to the core", base, ask, () -> kill(15, 0), and(root(B, 15, 0, null), and(says(Doctor.Verdict.REPAIR, 300), k -> k.lostOnTheWay ? null : "not lost")))));
        l.add(mend(c("three belt tiles", base, ask, () -> kill(15, 0, 16, 0, 20, 0), and(root(B, 15, 0, null), k -> k.troubles.first().fix.size == 3 ? null : "fix has " + k.troubles.first().fix.size))));
        l.add(mend(c("lead belt", base, ask, () -> kill(37, -2), root(B, 37, -2, null))));
        l.add(mend(c("bridge end in the blueprint", base, ask, () -> kill(32, -2), root(B, 32, -2, null))));
        l.add(mend(c("bridge of the output", base, ask, () -> kill(29, 0), root(B, 29, 0, null))));
        l.add(mend(c("power node", base, ask, () -> kill(35, -1), root(B, 35, -1, null))));
        l.add(mend(c("coal belt", base, ask, () -> kill(40, -9), root(B, 40, -9, null))));
        l.add(mend(c("sand drills", base, ask, () -> kill(39, 7, 41, 7, 43, 7, 45, 7, 47, 7, 49, 7), root(B, Blocks.pneumaticDrill, null))));
        l.add(mend(c("burners", base, ask, () -> kill(38, -8, 37, -8, 35, -8), root(B, Blocks.combustionGenerator, null))));
        l.add(mend(c("kilns", base, ask, () -> kill(30, -2, 33, 1), and(root(B, Blocks.kiln, null), says(Doctor.Verdict.REPAIR, 200)))));
        l.add(c("copper on the lead belt", base, ask, () -> drills(Blocks.pneumaticDrill, Blocks.oreCopper, 59, -2), root(Doctor.Trouble.Why.CLOGGED, 34, -1, 6, Items.copper)));
        l.add(c("kilns off", base, ask, () -> { for(int[] p : new int[][]{{30, -2}, {30, 1}, {33, -2}, {33, 1}, {35, 0}}) at(p[0], p[1]).enabled = false; }, root(Doctor.Trouble.Why.OFF, Blocks.kiln, null)));
        l.add(c("belt off", base, ask, () -> at(38, -2).enabled = false, root(Doctor.Trouble.Why.OFF, 38, -2, null)));
        l.add(mend(c("belt taken away", base, ask, () -> tile(15, 0).remove(), root(Doctor.Trouble.Why.FULL, 16, 0, Items.metaglass))));
        l.add(mend(c("lead belt taken away", base, ask, () -> tile(38, -2).remove(), root(Doctor.Trouble.Why.FULL, 39, -2, Items.lead))));
        l.add(c("half the lead", base, ask, () -> { for(int i = 0; i < 10; i++) tile(39 + 2 * i, -1).remove(); }, and(root(Doctor.Trouble.Why.NO_INPUT, Blocks.kiln, Items.lead), and(says(Doctor.Verdict.UPSTREAM, 200), near("makes", k -> k.makes, 230, 400)))));
        l.add(c("core full", base, ask, () -> { state.rules.coreIncinerates = false; player.team().core().items.set(Items.metaglass, player.team().core().storageCapacity); }, and(none, says(Doctor.Verdict.NOTHING, 300))));
        l.add(c("core full of the other thing", () -> { glassBase(); state.rules.coreIncinerates = false; }, ask, () -> { player.team().core().items.set(Items.copper, player.team().core().storageCapacity); for(int i = 5; i < 27; i++) at(i, 0).handleItem(at(i + 1, 0), Items.copper); }, root(Doctor.Trouble.Why.CLOGGED, 3, 0, Items.copper)));
        l.add(mend(c("belt not finished", base, ask, () -> { tile(15, 0).remove(); Build.beginPlace(null, ti, player.team(), cx + 15, cy, 2, null); }, root(Doctor.Trouble.Why.UNFINISHED, 15, 0, null))));
        Runnable two = () -> { open("default/veins", null); flat(3, -30, 65, 45, Blocks.stone); plant(0); print("A133", 29, 28); belt(ti, 28, 30, 1, 30, 1, 3); plant2(30); };
        l.add(c("two works", two, ask, () -> {}, and(none, near("can", k -> k.can, 1199, 1201))));
        l.add(mend(c("two works, one cut", two, ask, () -> kill(15, 30), and(root(B, 15, 30, null), and(near("costs", k -> k.troubles.first().costs, 560, 601), and(near("makes", k -> k.makes, 540, 800), says(Doctor.Verdict.REPAIR, 500)))))));
        l.add(c("two works, one cut, more wanted", two, ask, () -> kill(15, 30), says(Doctor.Verdict.BUILD, 900)));
        Cs young = c("only just built", base, ask, () -> {}, and(none, says(Doctor.Verdict.NOTHING, 300)));
        young.settle = 6;
        young.wait = 0;
        l.add(young);
        l.add(c("lead only feeds kilns", base, () -> Doctor.look(Items.lead), () -> {}, and(none, near("aside", k -> k.aside, 600, 700))));
        l.add(mend(c("power, coal belt", base, Doctor::lookPower, () -> kill(40, -9), root(B, 40, -9, null))));
        l.add(mend(c("power, node", base, Doctor::lookPower, () -> kill(35, -1), and(root(B, 35, -1, null), k -> k.lostOnTheWay ? null : "not lost"))));
        l.add(c("power, healthy", base, Doctor::lookPower, () -> {}, none));
        l.add(c("processor", () -> { glassBase(); put(Blocks.microProcessor, 30, -5); }, ask, () -> {
            var p = (mindustry.world.blocks.logic.LogicBlock.LogicBuild)at(30, -5);
            Seq<mindustry.world.blocks.logic.LogicBlock.LogicLink> s = new Seq<>();
            for(int[] q : new int[][]{{30, -2}, {30, 1}, {33, -2}}) s.add(new mindustry.world.blocks.logic.LogicBlock.LogicLink(q[0] - 30, q[1] + 5, "", true));
            p.configureAny(mindustry.world.blocks.logic.LogicBlock.compress("control enabled kiln1 0 0 0 0\ncontrol enabled kiln2 0 0 0 0\ncontrol enabled kiln3 0 0 0 0", s));
        }, and(root(Doctor.Trouble.Why.OFF, Blocks.kiln, null), k -> k.troubles.first().root().note.contains("processor") ? null : "doesn't name the processor")));
        return l;
    }

    static void plant2(int dy){
        belt(ti, 58, -2 + dy, 37, -2 + dy);
        drills(Blocks.pneumaticDrill, Blocks.oreLead, row(39, -1 + dy, 2, 10));
        drills(Blocks.pneumaticDrill, Blocks.oreLead, row(39, -4 + dy, 2, 10));
        belt(ti, 58, 6 + dy, 37, 6 + dy, 37, 2 + dy);
        put(ti, 37, 2 + dy, 2, null);
        drills(Blocks.pneumaticDrill, Blocks.sand, row(39, 7 + dy, 2, 9));
        drills(Blocks.pneumaticDrill, Blocks.sand, row(39, 4 + dy, 2, 9));
        for(int i = 0; i < 3; i++) put(Blocks.largeSolarPanel, 30 + 3 * i, -6 + dy);
        put(Blocks.powerNode, 35, -4 + dy, 0, ties(0, 3));
    }

    // ---- silicon: from the core's store, through mass drivers and a plastanium belt, one smelter on a container ----

    static void siliconBase(){
        open("default/fork", "core-nucleus");
        flat(-34, -30, 54, 14, Blocks.stone);
        print("A056", -7, 1);
        put(Blocks.powerNodeLarge, -10, 3, 0, ties(5, 0));
        for(int i = 0; i < 5; i++) put(Blocks.largeSolarPanel, -12 - 3 * i, 4);
        //sand: belt, plastanium, belt
        belt(ti, 49, 0, 31, 0);
        belt(Blocks.plastaniumConveyor, 30, 0, 12, 0);
        belt(ti, 11, 0, 3, 0);
        drills(Blocks.pneumaticDrill, Blocks.sand, row(32, 1, 2, 9));
        drills(Blocks.pneumaticDrill, Blocks.sand, row(32, -2, 2, 9));
        //coal: two mass drivers
        belt(ti, 46, -20, 30, -20);
        drills(Blocks.pneumaticDrill, Blocks.oreCoal, row(32, -19, 2, 8));
        drills(Blocks.pneumaticDrill, Blocks.oreCoal, row(32, -22, 2, 8));
        put(Blocks.massDriver, 10, -12);
        put(Blocks.massDriver, 28, -20, 0, new Point2(-18, 8));
        for(int[] q : new int[][]{{28, -23}, {25, -23}, {10, -15}, {13, -15}}) put(Blocks.largeSolarPanel, q[0], q[1]);
        belt(ti, 8, -12, 0, -12, 0, -3);
        //one on a container
        put(Blocks.container, -20, -12);
        put(Blocks.itemSource, -21, -12, 0, Items.sand);
        put(Blocks.itemSource, -21, -11, 0, Items.coal);
        put(Blocks.unloader, -18, -12, 0, Items.sand);
        put(Blocks.unloader, -18, -11, 0, Items.coal);
        put(Blocks.siliconSmelter, -17, -12);
        put(Blocks.largeSolarPanel, -16, -14);
        belt(Blocks.conveyor, -15, -12, -2, -12, -2, -3);
        stock(Items.sand, 9000);
        stock(Items.coal, 9000);
    }

    static void stock(Item i, int n){ player.team().core().items.set(i, n); }

    static Seq<Cs> silicon(){
        Seq<Cs> l = new Seq<>();
        var B = Doctor.Trouble.Why.BROKEN;
        Runnable base = DoctorTest::siliconBase;
        Prov<Doctor.Case> ask = () -> Doctor.look(Items.silicon);
        l.add(c("healthy", base, ask, () -> {}, and(none, near("makes", k -> k.makes, 640, 725))));
        l.add(c("sand healthy", base, () -> Doctor.look(Items.sand), () -> {}, none));
        l.add(c("coal healthy", base, () -> Doctor.look(Items.coal), () -> {}, none));
        l.add(mend(c("coal unloader", base, ask, () -> kill(-1, 3), root(B, -1, 3, null))));
        l.add(back(330, c("sand cut far away, store empty", base, ask, () -> { kill(31, 0); stock(Items.sand, 0); }, root(B, 31, 0, null))));
        l.add(mend(c("plastanium cut", base, () -> Doctor.look(Items.sand), () -> kill(20, 0), root(B, 20, 0, null))));
        l.add(back(500, c("receiving driver, store empty", base, ask, () -> { kill(10, -12); stock(Items.coal, 0); }, root(B, 10, -12, null))));
        l.add(mend(c("driver without power", base, () -> Doctor.look(Items.coal), () -> kill(28, -23), root(B, 28, -23, null))));
        l.add(c("too little sand", base, ask, () -> stock(Items.sand, 0), and(root(Doctor.Trouble.Why.NO_INPUT, Blocks.siliconSmelter, Items.sand), says(Doctor.Verdict.UPSTREAM, 200))));
        l.add(mend(c("container's unloader", base, ask, () -> kill(-18, -11), and(root(B, -18, -11, null), near("costs", k -> k.troubles.first().costs, 75, 95)))));
        l.add(c("container gets no coal", base, ask, () -> { tile(-21, -11).remove(); at(-20, -12).items.set(Items.coal, 0); }, root(Doctor.Trouble.Why.NO_INPUT, Blocks.siliconSmelter, Items.coal)));
        l.add(c("unloader off", base, ask, () -> at(-1, 3).enabled = false, root(Doctor.Trouble.Why.OFF, -1, 3, null)));
        l.add(mend(c("node of the works", base, ask, () -> kill(-10, 3), root(B, -10, 3, null))));
        l.add(mend(c("two smelters", base, ask, () -> kill(-7, 1, -6, 4), root(B, null, null))));
        l.add(mend(c("far panels", base, ask, () -> kill(-12, 4), root(B, -12, 4, null))));
        return l;
    }

    // ---- graphite: big presses with water, pipes, a private press for a turret ----

    static void graphiteBase(){
        open("serpulo/frozenForest", null);
        flat(3, -8, 55, 25, Blocks.stone);
        put(Blocks.itemSource, 50, 2, 0, Items.coal);
        put(Blocks.itemSource, 50, -2, 0, Items.coal);
        belt(ti, 49, 2, 33, 2);
        belt(ti, 49, -2, 33, -2);
        put(Blocks.multiPress, 31, 2);
        put(Blocks.multiPress, 31, -2);
        belt(ti, 29, 2, 29, 0, 2, 0);
        belt(ti, 29, -2, 29, -1);
        for(int x = 31; x <= 33; x++){
            tile(x, 12).setFloor(Blocks.water.asFloor());
            put(Blocks.mechanicalPump, x, 12);
        }
        belt(Blocks.conduit, 33, 11, 31, 11, 31, 9);
        put(Blocks.liquidRouter, 31, 8);
        belt(Blocks.conduit, 31, 7, 31, 4);
        belt(Blocks.conduit, 32, 8, 35, 8, 35, 5);
        put(Blocks.bridgeConduit, 35, 0);
        put(Blocks.bridgeConduit, 35, 4, 0, new Point2(0, -4));
        belt(Blocks.conduit, 34, 0, 33, 0);
        put(Blocks.conduit, 32, 0, 3, null);
        for(int i = 0; i < 3; i++) put(Blocks.largeSolarPanel, 25, 8 + 3 * i);
        put(Blocks.powerNodeLarge, 26, 5, 0, ties(5, -3, 5, -7));
        put(Blocks.itemSource, 20, 20, 0, Items.coal);
        put(Blocks.graphitePress, 21, 20);
        belt(Blocks.conveyor, 23, 20, 25, 20);
        put(Blocks.hail, 26, 20);
    }

    static Seq<Cs> graphite(){
        Seq<Cs> l = new Seq<>();
        var B = Doctor.Trouble.Why.BROKEN;
        Runnable base = DoctorTest::graphiteBase;
        Prov<Doctor.Case> ask = () -> Doctor.look(Items.graphite), water = () -> Doctor.look(Liquids.water);
        l.add(c("healthy", base, ask, () -> {}, and(none, and(near("aside", k -> k.aside, 35, 45), near("makes", k -> k.makes, 440, 490)))));
        l.add(c("water healthy", base, water, () -> {}, none));
        l.add(mend(c("conduit", base, ask, () -> kill(31, 6), and(root(B, 31, 6, null), near("costs", k -> k.troubles.first().costs, 220, 245)))));
        l.add(mend(c("bridge conduit", base, ask, () -> kill(35, 0), root(B, 35, 0, null))));
        l.add(mend(c("liquid router", base, ask, () -> kill(31, 8), root(B, 31, 8, null))));
        l.add(longer(240, mend(c("two pumps", base, ask, () -> kill(31, 12, 32, 12), root(B, Blocks.mechanicalPump, null)))));
        l.add(longer(240, c("two pumps taken away", base, ask, () -> { tile(31, 12).remove(); tile(32, 12).remove(); }, and(root(Doctor.Trouble.Why.NO_LIQUID, Blocks.multiPress, Liquids.water), says(Doctor.Verdict.UPSTREAM, 100)))));
        l.add(mend(c("water, conduit", base, water, () -> kill(33, 11), root(B, 33, 11, null))));
        l.add(c("oil in the pipe", base, ask, () -> { for(int y = 4; y <= 7; y++){ at(31, y).liquids.clear(); at(31, y).liquids.add(Liquids.oil, 9f); } }, root(Doctor.Trouble.Why.CLOGGED, 31, 4, 3, Liquids.oil)));
        l.add(mend(c("conduit taken away", base, ask, () -> tile(31, 6).remove(), root(Doctor.Trouble.Why.FULL, 31, 7, Liquids.water))));
        l.add(c("no coal any more", base, ask, () -> tile(50, 2).remove(), root(Doctor.Trouble.Why.NO_INPUT, Blocks.multiPress, Items.coal)));
        l.add(mend(c("two panels", base, ask, () -> kill(25, 11), root(B, 25, 11, null))));
        l.add(c("panels taken away", base, ask, () -> { tile(25, 11).remove(); tile(25, 14).remove(); }, and(root(Doctor.Trouble.Why.NO_POWER, Blocks.multiPress, null), says(Doctor.Verdict.UPSTREAM, 200))));
        l.add(mend(c("one press", base, ask, () -> kill(31, -2), and(root(B, 31, -2, null), says(Doctor.Verdict.REPAIR, 200)))));
        l.add(c("turret full of it", base, ask, () -> {}, none));
        l.add(c("power healthy", base, Doctor::lookPower, () -> {}, none));
        return l;
    }

    // ---- Erekir: ducts, wall crushers, bores, vents, beam nodes ----

    static void erekirBase(){
        open("erekir/onset", null);
        state.rules.limitMapArea = false;
        flat(-3, -20, 45, 16, Blocks.arkyicStone);
        for(int x = 23; x <= 42; x++){
            for(int y = 6; y <= 7; y++) tile(x, y).setBlock(Blocks.sandWall);
            tile(x, -7).setBlock(Blocks.stoneWall);
            tile(x, -7).setOverlay(Blocks.wallOreGraphite);
        }
        for(int i = 0; i < 6; i++){
            put(Blocks.cliffCrusher, 24 + 3 * i, 4, 1, null);
            if(i < 5) put(Blocks.beamNode, 26 + 3 * i, 4);
        }
        belt(Blocks.duct, 41, 3, 20, 3);
        put(Blocks.ductRouter, 19, 3, 2, null);
        belt(Blocks.duct, 18, 3, 17, 3);
        belt(Blocks.duct, 19, 4, 19, 7);
        put(Blocks.siliconArcFurnace, 15, 3);
        put(Blocks.siliconArcFurnace, 19, 9);
        for(int i = 0; i < 4; i++){
            put(Blocks.plasmaBore, 24 + 3 * i, -4, 3, null);
            if(i < 3) put(Blocks.beamNode, 26 + 3 * i, -4);
        }
        belt(Blocks.duct, 34, -2, 16, -2);
        put(Blocks.ductRouter, 15, -2, 2, null);
        belt(Blocks.duct, 15, -1, 15, 1);
        belt(Blocks.duct, 14, -2, 12, -2, 12, -1);
        put(Blocks.ductBridge, 12, 0, 1, null);
        put(Blocks.ductBridge, 12, 4, 1, null);
        belt(Blocks.duct, 12, 5, 12, 9, 17, 9);
        belt(Blocks.duct, 13, 2, 11, 2);
        put(Blocks.ductBridge, 10, 2, 2, null);
        put(Blocks.ductBridge, 7, 2, 2, null);
        belt(Blocks.duct, 6, 2, 3, 2);
        belt(Blocks.duct, 20, 11, 0, 11, 0, 3);
        for(int i = 0; i < 5; i++){
            for(int x = 0; x < 3; x++) for(int y = 0; y < 3; y++) tile(15 + 3 * i - 1 + x, -15 + y).setFloor(Blocks.yellowStoneVent.asFloor());
            put(Blocks.turbineCondenser, 15 + 3 * i, -14);
        }
        for(int[] q : new int[][]{{16, -12}, {16, -4}, {16, 6}, {18, 6}, {22, 6}, {22, 4}}) put(Blocks.beamNode, q[0], q[1]);
    }

    static Seq<Cs> erekir(){
        Seq<Cs> l = new Seq<>();
        var B = Doctor.Trouble.Why.BROKEN;
        Runnable base = DoctorTest::erekirBase;
        Prov<Doctor.Case> ask = () -> Doctor.look(Items.silicon);
        l.add(c("healthy", base, ask, () -> {}, none));
        l.add(c("sand healthy", base, () -> Doctor.look(Items.sand), () -> {}, none));
        l.add(c("graphite healthy", base, () -> Doctor.look(Items.graphite), () -> {}, none));
        l.add(mend(c("duct", base, ask, () -> kill(5, 2), root(B, 5, 2, null))));
        l.add(mend(c("duct bridge", base, ask, () -> kill(7, 2), root(B, 7, 2, null))));
        l.add(mend(c("duct bridge of the graphite", base, ask, () -> kill(12, 4), root(B, 12, 4, null))));
        l.add(mend(c("duct router", base, ask, () -> kill(19, 3), root(B, 19, 3, null))));
        l.add(mend(c("beam node", base, ask, () -> kill(18, 6), and(root(B, 18, 6, null), near("costs", k -> k.troubles.first().costs, 250, 290)))));
        l.add(c("beam node with a way round", base, ask, () -> kill(16, -4), none));
        l.add(c("outside the area", base, ask, () -> { state.rules.limitMapArea = state.rules.disableOutsideArea = true; state.rules.limitX = cx - 10; state.rules.limitY = cy - 30; state.rules.limitWidth = 27; state.rules.limitHeight = 60; for(Building b : player.team().data().buildings) b.checkAllowUpdate(); }, k -> k.troubles.any() && k.troubles.first().root().why == Doctor.Trouble.Why.OFF && k.troubles.first().root().note.contains("place") ? null : "doesn't see it"));
        l.add(mend(c("turbines", base, ask, () -> kill(18, -14, 21, -14, 24, -14), root(B, Blocks.turbineCondenser, null))));
        l.add(mend(c("bores", base, ask, () -> kill(24, -4, 27, -4, 30, -4), root(B, null, null))));
        l.add(mend(c("crushers", base, ask, () -> kill(24, 4, 27, 4, 30, 4, 33, 4), root(B, Blocks.cliffCrusher, null))));
        l.add(c("beryllium in the sand", base, ask, () -> { at(18, 3).items.clear(); at(17, 3).items.clear(); ((mindustry.world.blocks.distribution.Duct.DuctBuild)at(17, 3)).current = null; at(17, 3).handleItem(at(18, 3), Items.beryllium); }, root(Doctor.Trouble.Why.CLOGGED, 17, 3, Items.beryllium)));
        l.add(mend(c("duct taken away", base, ask, () -> tile(4, 2).remove(), root(Doctor.Trouble.Why.FULL, 5, 2, Items.silicon))));
        l.add(c("furnace off", base, ask, () -> at(15, 3).enabled = false, root(Doctor.Trouble.Why.OFF, 15, 3, null)));
        l.add(mend(c("power, turbine", base, Doctor::lookPower, () -> kill(18, -14), root(B, 18, -14, null))));
        return l;
    }

    // ---- traps: separators, mixed belts, circles, second faults, heat, cargo units ----

    static void ground(){
        open("default/triad", "core-shard");
        flat(-20, -20, 45, 25, Blocks.stone);
        state.rules.coreIncinerates = false;
    }

    static void mixed(int leads, int sands){
        ground();
        belt(ti, 40, 0, 12, 0);
        put(Blocks.kiln, 10, 0);
        belt(ti, 9, 0, 2, 0);
        put(Blocks.largeSolarPanel, 11, -2);
        if(leads < 9){
            //what the kiln doesn't want goes past it
            put(Blocks.overflowGate, 12, 0);
            put(Blocks.itemVoid, 12, 1);
        }
        drills(Blocks.pneumaticDrill, Blocks.oreLead, row(14, 1, 2, leads));
        drills(Blocks.pneumaticDrill, Blocks.sand, row(14, -2, 2, sands));
    }

    static void circle(){
        ground();
        drills(Blocks.laserDrill, Blocks.oreCoal, 20, 2, 23, 2, 26, 2);
        belt(ti, 28, 0, 14, 0);
        for(int i = 0; i < 4; i++){
            put(Blocks.router, 13 - i, 0);
            put(Blocks.combustionGenerator, 13 - i, 1);
        }
        belt(ti, 9, 0, 2, 0);
        put(Blocks.powerNode, 16, 3, 0, ties(-3, -2, 3, 0));
        put(Blocks.powerNode, 21, 5, 0, ties(-5, -2, 1, -2, 5, -2));
    }

    static void heat(){
        open("erekir/lake", null);
        state.rules.limitMapArea = false;
        state.rules.attributes.clear();
        flat(-3, -16, 40, 16, Blocks.arkyicStone);
        int[][] heaters = {{12, 4, 0, 10, 4}, {15, 1, 1, 17, 1}, {15, 7, 3, 17, 7}};
        for(int[] h : heaters){
            put(Blocks.slagHeater, h[0], h[1], h[2], null);
            put(Blocks.liquidSource, h[3], h[4], 0, Liquids.slag);
        }
        put(Blocks.atmosphericConcentrator, 15, 4);
        belt(Blocks.reinforcedConduit, 17, 4, 24, 4);
        put(Blocks.liquidVoid, 25, 4);
        for(int i = 0; i < 4; i++){
            for(int x = 0; x < 3; x++) for(int y = 0; y < 3; y++) tile(11 + 3 * i - 1 + x, -5 + y).setFloor(Blocks.yellowStoneVent.asFloor());
            put(Blocks.turbineCondenser, 11 + 3 * i, -4);
        }
        put(Blocks.beamNode, 17, 3);
    }

    static Seq<Cs> traps(){
        Seq<Cs> l = new Seq<>();
        var B = Doctor.Trouble.Why.BROKEN;
        Prov<Doctor.Case> glass = () -> Doctor.look(Items.metaglass);
        Runnable sep = () -> {
            ground();
            put(Blocks.itemSource, 20, 0, 0, Items.scrap);
            put(Blocks.separator, 18, 0);
            put(Blocks.liquidSource, 18, 2, 0, Liquids.slag);
            put(Blocks.largeSolarPanel, 18, -2);
            belt(ti, 17, 0, 2, 0);
        };
        l.add(c("separator healthy", sep, () -> Doctor.look(Items.copper), () -> {}, none));
        l.add(c("separator, core full of lead", sep, () -> Doctor.look(Items.copper), () -> stock(Items.lead, 4000), root(Doctor.Trouble.Why.CLOGGED, 2, 0, Items.lead)));
        l.add(c("separator, core full of the asked", sep, () -> Doctor.look(Items.lead), () -> stock(Items.lead, 4000), and(none, says(Doctor.Verdict.NOTHING, 50))));
        l.add(c("mixed belt, healthy", () -> mixed(4, 4), glass, () -> {}, none));
        l.add(c("mixed belt, too much lead", () -> mixed(9, 2), glass, () -> {}, root(Doctor.Trouble.Why.CLOGGED, 12, 0, 1, Items.lead)));
        l.add(c("mixed belt, sand gone", () -> mixed(4, 4), glass, () -> kill(14, -2, 16, -2, 18, -2, 20, -2), root(B, Blocks.pneumaticDrill, null)));
        l.add(c("circle that never starts", DoctorTest::circle, () -> Doctor.look(Items.coal), () -> {}, and(k -> k.troubles.any() && k.troubles.first().text().contains("by hand") ? null : "doesn't see the circle", k -> k.verdict(50) == Doctor.Verdict.UPSTREAM ? null : "" + k.verdict(50))));
        l.add(c("circle, running", () -> { circle(); for(int i = 0; i < 4; i++) at(13 - i, 1).items.add(Items.coal, 30); }, () -> Doctor.look(Items.coal), () -> {}, none));
        l.add(c("circle, cut", () -> { circle(); for(int i = 0; i < 4; i++) at(13 - i, 1).items.add(Items.coal, 30); }, () -> Doctor.look(Items.coal), () -> kill(16, 3), root(B, 16, 3, null)));
        l.add(c("two faults", DoctorTest::glassBase, glass, () -> { kill(35, -1); tile(15, 0).remove(); }, k -> k.troubles.size < 2 ? "only one" : !k.troubles.contains(t -> t.root().why == B) || !k.troubles.contains(t -> t.root().why == Doctor.Trouble.Why.FULL) ? "misses one" : null));
        l.add(c("no belt at all", () -> { glassBase(); put(Blocks.kiln, 10, 15); }, glass, () -> {}, k -> k.troubles.size > 0 && k.troubles.first().root().x == cx + 10 ? null : "doesn't name the lonely kiln"));
        l.add(c("overdrive", () -> { glassBase(); put(Blocks.overdriveProjector, 33, 4, 0, null); put(Blocks.powerSource, 35, 4); }, glass, () -> {}, near("can", k -> k.can, 850, 950)));
        l.add(c("ore gone", () -> mixed(4, 4), glass, () -> { for(int x = 14; x < 22; x++) for(int y = -2; y < 0; y++) tile(x, y).setFloor(Blocks.stone.asFloor()); for(int i = 0; i < 4; i++) at(14 + 2 * i, -2).onProximityUpdate(); }, root(Doctor.Trouble.Why.NO_ORE, 14, -2, 8, null)));
        l.add(c("heat healthy", DoctorTest::heat, () -> Doctor.look(Liquids.nitrogen), () -> {}, none));
        l.add(mend(c("heater", DoctorTest::heat, () -> Doctor.look(Liquids.nitrogen), () -> kill(15, 1), root(B, 15, 1, null))));
        Runnable cargo = () -> {
            open("erekir/lake", null);
            state.rules.limitMapArea = false;
            flat(-3, -16, 40, 16, Blocks.arkyicStone);
            put(Blocks.itemSource, 31, 1, 0, Items.graphite);
            put(Blocks.itemSource, 31, 2, 0, Items.sand);
            put(Blocks.siliconArcFurnace, 29, 1);
            put(Blocks.powerSource, 29, 3);
            put(Blocks.unitCargoLoader, 26, 1);
            put(Blocks.liquidSource, 26, 3, 0, Liquids.nitrogen);
            put(Blocks.unitCargoUnloadPoint, 6, 1, 0, Items.silicon);
            belt(Blocks.duct, 5, 1, 3, 1);
        };
        Runnable gun = () -> {
            ground();
            put(Blocks.itemSource, 20, 0, 0, Items.coal);
            put(Blocks.graphitePress, 18, 0);
            belt(ti, 17, 0, 2, 0);
            put(Blocks.router, 10, 0);
            put(Blocks.hail, 10, 1);
        };
        l.add(c("gun on the way, healthy", gun, () -> Doctor.look(Items.graphite), () -> {}, none));
        l.add(mend(c("gun on the way, belt behind it cut", gun, () -> Doctor.look(Items.graphite), () -> kill(5, 0), root(B, 5, 0, null))));
        l.add(c("cargo healthy", cargo, () -> Doctor.look(Items.silicon), () -> {}, none));
        l.add(mend(c("cargo point", cargo, () -> Doctor.look(Items.silicon), () -> kill(6, 1), root(B, 6, 1, null))));
        return l;
    }

    // ---- blueprints on the core, one piece after the other destroyed at random ----

    static Seq<Cs> prints(String what, int n, int seed){
        //name, lower left corner of the core as seen from the blueprint, item
        String[] q = what.split(",");
        int dx = Integer.parseInt(q[1]), dy = Integer.parseInt(q[2]);
        Item item = content.item(q[3]);
        Seq<Cs> l = new Seq<>();
        Runnable base = () -> {
            open("default/triad", "core-nucleus");
            flat(-35, -35, 35, 35, Blocks.stone);
            print(q[0], -2 - dx, -2 - dy);
            for(Item i : content.items()) if(i != item) stock(i, 12000);
            //power for every grid of it
            ObjectSet<mindustry.world.blocks.power.PowerGraph> seen = new ObjectSet<>();
            for(Building b : player.team().data().buildings.copy()) if(b.power != null && b.power.graph.consumers.any() && b.block.consPower != null && seen.add(b.power.graph)) feed(b);
        };
        Prov<Doctor.Case> ask = () -> Doctor.look(item);
        l.add(c(q[0] + " healthy", base, ask, () -> {}, k -> k.makes < 10 ? "doesn't run here" : k.troubles.contains(t -> t.sure) ? "false alarm" : null));
        arc.math.Rand rand = new arc.math.Rand(seed * 31L + 5);
        for(int i = 0; i < n; i++){
            float pick = rand.random(1f);
            BuildPlan[] hit = {null};
            l.add(c(q[0] + " piece " + i, base, ask, () -> {
                Seq<Building> all = player.team().data().buildings.select(b -> !(b instanceof CoreBuild) && !(b.block instanceof mindustry.world.blocks.sandbox.PowerSource) && b.block != Blocks.mender);
                all.sort(b -> b.tile.array());
                Building b = all.get((int)(pick * (all.size - 1)));
                hit[0] = new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block, null);
                b.kill();
            }, k -> {
                float real = 1f - Ctl.digest.perMinute(item) / last.arrives;
                String s = hit[0].block.name + "@" + hit[0].x + "," + hit[0].y + " cost " + (int)(real * 100) + "%";
                System.out.println("   " + s);
                if(real < 0.12f) return k.troubles.contains(t -> t.sure && !t.fix.contains(p -> p.x == hit[0].x && p.y == hit[0].y)) ? s + ", but it blames something else" : null;
                if(opts.containsKey("mend")) here.mend = true;
                if(k.troubles.isEmpty()) return s + ", found nothing";
                return k.troubles.first().fix.contains(p -> p.x == hit[0].x && p.y == hit[0].y) ? null : s + ", blames something else";
            }));
        }
        return l;
    }

    /** a source of power as near as it can stand */
    static void feed(Building b){
        for(int r = 1; r < 12; r++) for(int x = -r; x <= r; x++) for(int y = -r; y <= r; y++){
            Tile t = world.tile(b.tile.x + x, b.tile.y + y);
            if(Math.max(Math.abs(x), Math.abs(y)) != r || t.build != null) continue;
            boolean free = true;
            for(Point2 p : Geometry.d4) free &= t.nearby(p).build == null || !t.nearby(p).build.block.hasItems;
            if(!free) continue;
            t.setBlock(Blocks.powerSource, player.team());
            t.build.configureAny(b.pos());
            if(b.power.graph == t.build.power.graph) return;
            t.remove();
        }
        System.out.println("no place for power beside " + b);
    }

    // ---- real saves ----

    static void save(ObjectMap<String, String> o){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(o.get("save")));
        state.set(mindustry.core.GameState.State.playing);
        state.rules.waves = state.rules.waveTimer = state.rules.canGameOver = false;
        player = Player.create();
        player.team(state.rules.defaultTeam);
        player.add();
        Ctl.digest.reset();
        Pilot.reset();
        Watch.reset();
        Auto.algos.clear();
        Herd.reset();
        Book.reset();
        System.out.println(world.width() + "x" + world.height() + ", " + player.team().data().buildings.size + " buildings, " + player.team().data().plans.size + " destroyed ones");
        Rig.run(Rig.f(o, "run", 90));
        if(o.containsKey("raw")){
            for(String q : o.get("raw").split("/")){
                Building b = world.build(Integer.parseInt(q.split(",")[0]), Integer.parseInt(q.split(",")[1]));
                System.out.println("RAW " + raw(b));
                if(b != null) for(Building n : b.proximity) System.out.println("     beside " + raw(n));
            }
            return;
        }
        ObjectFloatMap<UnlockableContent> made = askAll(o.get("only", ""), !o.containsKey("hit"));
        if(!o.containsKey("hit")) return;
        String[] h = o.get("hit").split(",");
        int hx = Integer.parseInt(h[0]), hy = Integer.parseInt(h[1]), r = Integer.parseInt(h[2]);
        state.rules.fire = false;
        for(Building b : player.team().data().buildings.copy()) if(!(b instanceof CoreBuild) && b.isValid() && b.within(hx * 8, hy * 8, r * 8)) b.kill();
        System.out.println("hit: " + player.team().data().plans.size + " destroyed");
        Rig.run(60);
        askAll(o.get("only", ""), true);
        //mend what the first sure trouble of each item says, over and over
        int put = 0;
        for(int round = 0; round < 6; round++){
            Seq<BuildPlan> fix = new Seq<>();
            for(Item i : content.items()) for(Doctor.Trouble t : Doctor.look(i).troubles) if(t.sure) for(BuildPlan p : t.fix) if(!fix.contains(q -> q.x == p.x && q.y == p.y)) fix.add(p);
            for(BuildPlan p : fix) if(p.tile().build == null){
                ConstructBlock.constructFinish(p.tile(), p.block, null, (byte)p.rotation, player.team(), p.config);
                p.tile().build.placed();
                put++;
            }
            Rig.run(60);
        }
        System.out.println("put back " + put + " pieces that the doctor named, " + player.team().data().plans.size + " are still gone");
        ObjectFloatMap<UnlockableContent> again = askAll(o.get("only", ""), true);
        for(Item i : content.items()) if(made.get(i, 0) > 0) System.out.println("  " + i.name + ": made " + (int)made.get(i, 0) + " before, " + (int)again.get(i, 0) + " after the repair");
    }

    static ObjectFloatMap<UnlockableContent> askAll(String only, boolean print){
        ObjectFloatMap<UnlockableContent> made = new ObjectFloatMap<>();
        for(int round = 0; round < 4; round++){
            float worst = 0, sum = 0;
            int n = 0;
            Seq<UnlockableContent> all = new Seq<>();
            all.addAll(content.items());
            all.addAll(content.liquids());
            all.add((UnlockableContent)null);
            for(UnlockableContent c : all){
                if(!only.isEmpty() && (c == null || !c.name.equals(only))) continue;
                if(round == 3) Doctor.net = null;
                long t = System.nanoTime();
                Doctor.Case k = c == null ? Doctor.lookPower() : c instanceof Item i ? Doctor.look(i) : Doctor.look((Liquid)c);
                float ms = (System.nanoTime() - t) / 1e6f;
                sum += ms;
                worst = Math.max(worst, ms);
                n++;
                if(c != null) made.put(c, k.makes);
                if(round == 2 && print && (k.can > 0 || k.troubles.any())) System.out.println(k.text() + "\n  verdict for 100 more: " + k.verdict(100));
            }
            System.out.println("round " + round + (round == 3 ? ", net built anew each time" : "") + ": " + n + " questions, mean " + Strings.fixed(sum / n, 2) + " ms, worst " + Strings.fixed(worst, 2) + " ms");
        }
        return made;
    }

    static String raw(Building b){
        if(b == null) return "nothing";
        StringBuilder s = new StringBuilder(b.block.name + "@" + b.tile.x + "," + b.tile.y + " r" + b.rotation + (b.enabled ? "" : " DISABLED") + " eff " + b.efficiency + " rest " + Watch.share(b));
        if(b.items != null && b.items.total() > 0) s.append(" items ").append(View.items(b.items)).append(" cap ").append(b.block.itemCapacity);
        if(b.liquids != null && b.liquids.currentAmount() > 0) s.append(" liquid ").append(b.liquids.current().name).append(' ').append(b.liquids.currentAmount()).append('/').append(b.block.liquidCapacity);
        if(b.power != null) s.append(" power ").append(b.power.status).append(", grid of ").append(b.power.graph.all.size).append(" makes ").append(b.power.graph.getPowerProduced() * 60).append(" needs ").append(b.power.graph.getPowerNeeded() * 60);
        Object c = b.config();
        if(c != null && !(c instanceof byte[]) && !(c instanceof Object[])) s.append(" set ").append(c);
        return s.toString();
    }
}
