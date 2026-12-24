package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Everything that once went wrong on a real map, with what was wrong. CasesMaps [part of a name] */
public class CasesMaps{
    static int good, bad;
    static String only;
    static Seq<Schematic> prints;

    interface Test{
        /** @return what is wrong, or null */
        String run() throws Exception;
    }

    static void test(String name, Test t) throws Exception{
        if(only != null && !name.contains(only)) return;
        String no;
        try{
            no = t.run();
        }catch(Throwable e){
            no = Pool.trace(e);
        }
        if(no == null) good++;
        else bad++;
        System.out.println((no == null ? "ok   " : "FAIL ") + name + (no == null ? "" : " → " + no));
    }

    static boolean open(String name) throws Exception{
        var r = name.contains("/real/") ? Pool.rows(name).first() : Pool.rows("/root/w/pool/list.tsv").find(x -> x.name.equals(name));
        return Lab.open(r.file, r.save);
    }

    static String last;
    static int ms, slice;

    /** One order the way the game runs it. Twice, the first time everything is still slow. */
    static String say(String line, int times){
        for(int i = 0; i < times; i++){
            Plant.reset();
            Ctl.Batch b = new Ctl.Batch("");
            long t = System.nanoTime();
            try{
                Cmd.run(b, line);
                Lab.finish(b);
                last = b.out.toString();
            }catch(CmdError e){
                last = "✗ " + e.getMessage();
            }
            ms = (int)((System.nanoTime() - t) / 1000000);
        }
        return last;
    }

    /** No longer than this, and it says this. */
    static String expect(String line, int most, String says){
        String s = say(line, 3);
        if(!s.contains(says)) return "says " + s.replace("\n", " | ");
        return ms > most ? ms + " ms" : null;
    }

    /** Builds the first place and lets it run. */
    static String build(String print, String opts, long seed){
        Batch.rand = new Rand(seed);
        for(int k = 0; k < 5; k++) Batch.rand.nextInt();
        for(Team t : Team.all) if(t != player.team()) t.rules().unitDamageMultiplier = t.rules().blockDamageMultiplier = 0f;
        state.rules.fire = false;
        Schematic s = prints.find(x -> x.name().equals(print));
        Batch.supplies(s);
        Plant p = Plant.plan(s, Plant.parse(opts));
        if(p.offers.isEmpty() || !p.offers.first().whole) return "nothing whole: " + p.preview().replace("\n", " | ");
        Seq<String> l = Batch.check(p.offers.first(), opts);
        return l.isEmpty() ? null : l.toString("; ");
    }

    /** One of Batch's random scenes with its order, by its number. */
    static String scene(long number) throws Exception{
        Kit.lab = true;
        try{
            Batch.rand = new Rand(number);
            for(int k = 0; k < 5; k++) Batch.rand.nextInt();
            Lab.load(Batch.mapNames[Batch.rand.nextInt(Batch.mapNames.length)]);
            Seq<Schematic> l = Prints.all();
            for(java.io.File f : new java.io.File("/root/w/deliver/D/prints").listFiles()) if(f.getName().endsWith(".msch")) l.add(Schematics.read(new java.io.FileInputStream(f)));
            Schematic s = l.get(Batch.rand.nextInt(l.size));
            String opts = Batch.scene();
            Plant p = Plant.plan(s, Plant.parse(opts));
            if(p.offers.isEmpty() || !p.offers.first().whole) return "nothing whole for " + s.name() + ": " + p.preview().replace("\n", " | ");
            Seq<String> no = Batch.check(p.offers.first(), opts);
            if(Boolean.getBoolean("show")) Grow.show(p.offers.first(), p);
            return no.isEmpty() ? null : s.name() + ": " + no.toString("; ");
        }finally{
            Kit.lab = false;
        }
    }

    public static void main(String[] a) throws Exception{
        only = a.length > 0 ? a[0] : null;
        Lab.boot();
        Kit.lab = false;
        prints = Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0);
        schematics.all().addAll(prints);

        test("a blueprint whose vault sticks out looked beyond the upper edge of the map", () -> {
            open("River_of_separation");
            state.rules.planet = mindustry.content.Planets.sun;
            state.rules.bannedBlocks.clear();
            for(String n : new String[]{"塑钢四台带库", "塑钢3贴仓", "塑钢12"}) for(String o : new String[]{"", " edge=ok", " power=none"}) say("?plant " + n + o, 1);
            return null;
        });
        test("a map where only the nearest core's owner may build", () -> {
            open("default/glacier");
            Grid g = new Grid();
            int n = 0;
            for(int i = 0; i < g.ground.length; i += 7){
                int x = i % g.w, y = i / g.w;
                boolean may = Build.validPlaceIgnoreUnits(mindustry.content.Blocks.conveyor, player.team(), x, y, 0, true, true);
                if(g.free(x, y) && !may) return "the grid calls " + x + "," + y + " free";
                n++;
            }
            return null;
        });
        test("ways in that were walled in had it look over half the map, 5.7 s", () -> {
            open("each_unit_each_way");
            return expect("?plant Unit-T5-2-Core near=75,93", 1500, "place");
        });
        test("places for mass drivers around 149 ends, 2.6 s", () -> {
            open("sandbox_test_v3.1");
            return expect("?plant 塑钢10 near=29,58 edge=ok by=driver power=none", 900, "places");
        });
        test("three items for two tiles, 2.5 s to find out", () -> {
            open("serpulo/hidden/247");
            return expect("?plant [POWER]内置水六冲 edge=ok power=none", 200, "would have to share 2 tiles");
        });
        test("an underflow gate entered from the side left the first machine without anything", () -> {
            open("The_break_in");
            return build("相织布4带沙钻", "edge=ok by=driver", 7919 + "The_break_in".hashCode());
        });
        test("nothing researched: an empty blueprint fitted everywhere", () -> {
            System.setProperty("unresearched", "true");
            open("/root/w/real/sector-serpulo-229.msav");
            System.clearProperty("unresearched");
            return expect("?plant 塑钢12", 100, "researched yet");
        });
        test("a planet without conveyors, one sentence and nothing else", () -> {
            open("erekir/crevice");
            for(String c : new String[]{"plant 塑钢12", "?plant 塑钢12", "water plasma-bore", "ammo breach"}){
                String s = expect(c, 50, "not on this planet yet");
                if(s != null) return s;
                if(Pilot.waiting.any() || Plant.busy()) return "something was ordered";
            }
            return null;
        });
        test("no core at all", () -> {
            open("Pugna");
            return expect("?plant 塑钢12", 100, "you have no core");
        });
        test("banned blocks are named before anybody looks for a place", () -> {
            open("Rampant_Field");
            return expect("?plant 塑钢12", 60, "banned by this map's rules");
        });
        test("17: 12,756 buildings", () -> {
            open("/root/w/real/17.msav");
            String s = expect("?plant [Si]6硅 edge=ok", 2500, "place");
            if(s != null) return s;
            s = say("mix", 3);
            return s.contains("⚠") ? "a base that runs is said to jam: " + s : ms > 600 ? "mix " + ms + " ms" : null;
        });
        test("sector 229: a crowded base", () -> {
            open("/root/w/real/sector-serpulo-229.msav");
            String s = expect("?plant [Si]6硅 edge=ok", 1500, "place");
            if(s != null) return s;
            s = say("mix", 3);
            return s.contains("⚠") ? "a base that runs is said to jam: " + s : ms > 600 ? "mix " + ms + " ms" : null;
        });
        test("work in pieces: the longest one", () -> {
            int most = 0;
            for(String m : new String[]{"Front-line", "serpulo/hidden/27", "serpulo/littoralShipyard"}){
                open(m);
                for(int i = 0; i < 4; i++){
                    Slice c = new Slice(() -> Plant.plan(prints.find(x -> x.name().equals("塑钢12")), Plant.parse("塑钢12 edge=ok")));
                    int s = Pool.steps(c);
                    if(i > 1) most = Math.max(most, s);
                }
            }
            return most > 20 ? most + " ms" : null;
        });
        test("work in pieces: stopped halfway, nothing is ordered and the next order works", () -> {
            open("serpulo/hidden/27");
            Plant.reset();
            Ctl.Batch b = new Ctl.Batch("");
            Slice.piece = 1f;
            Cmd.run(b, "plant [Si]6硅 edge=ok power=none");
            if(b.blocker == null) return "it was done in one piece";
            for(int i = 0; i < 5; i++) if(b.blocker.get()) return "done after " + i + " pieces";
            b.gone = true;
            if(!b.blocker.get()) return "goes on although nobody waits for it";
            Slice.piece = 10f;
            if(Pilot.waiting.any() || Plant.busy()) return "something was ordered";
            return expect("?plant [Si]6硅 edge=ok power=none", 1500, "place");
        });
        test("work in pieces: a mistake in it comes out as it was", () -> {
            Slice c = new Slice(() -> {
                for(int i = 0; i < 100000; i++) Slice.check();
                throw new CmdError("no");
            });
            Slice.piece = 0.1f;
            try{
                while(!c.step());
                return "no mistake came out";
            }catch(CmdError e){
                return e.getMessage().equals("no") ? null : e.getMessage();
            }finally{
                Slice.piece = 10f;
            }
        });
        test("what comes in went into an item void or an incinerator next to the bridge or the driver", () -> scene(7112));
        test("the second line of an item, laid past the end of the first, took it all", () -> scene(7014));
        test("promised as if its own wells had no limit", () -> {
            String s = scene(7054);
            return s != null ? s : scene(7084);
        });
        test("promised as if the sand for its wells had no limit", () -> {
            open("serpulo/nuclearComplex");
            return build("塑钢4自产油", "edge=ok anyway=ok", 1);
        });
        test("a line that enters the blueprint's own belt from the side was called foreign mixing", () -> scene(7001));
        test("an overdriven plant that waits between two rounds is no lame one", () -> scene(7014));
        test("one drill with too much sand was thought to help the well of the other one", () -> scene(8026));
        test("two kinds that meet inside a gate, nobody said so", () -> {
            Lab.blank(60, 60);
            Block belt = mindustry.content.Blocks.conveyor;
            Seq<BuildPlan> l = new Seq<>();
            for(int i = 0; i < 5; i++){
                l.add(new BuildPlan(10 + i, 30, 0, belt));
                l.add(new BuildPlan(16 + i, 30, 0, belt));
                l.add(new BuildPlan(15, 35 - i, 3, belt));
            }
            l.add(new BuildPlan(15, 30, 0, mindustry.content.Blocks.overflowGate));
            Lab.build(l);
            Lab.put(Seq.with(new BuildPlan(9, 30, 0, mindustry.content.Blocks.itemSource, mindustry.content.Items.sand),
                new BuildPlan(15, 36, 0, mindustry.content.Blocks.itemSource, mindustry.content.Items.coal)));
            Seq<Flow.Meeting> m = new Flow(null, null).meetings();
            return m.size == 1 ? null : m.size + " places: " + m;
        });
        System.out.println("good " + good + ", bad " + bad);
        System.exit(bad > 0 ? 1 : 0);
    }
}
