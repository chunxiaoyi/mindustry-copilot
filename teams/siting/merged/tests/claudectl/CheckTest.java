package claudectl;

import arc.func.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import static mindustry.Vars.*;

/** A small plastanium plant with all its lines, then one thing after the other goes wrong. */
public class CheckTest{
    static Seq<BuildPlan> all;
    static int ok, bad;
    static boolean loud;
    static Track.Line ti, ti2, out;

    static void base(){
        Lab.load("serpulo/littoralShipyard");
        for(var d : state.teams.active) if(d.team != player.team()) for(Building b : d.buildings.copy()) b.tile.setNet(Blocks.air);
        AmmoTest.vault();
        int X = 470, Y = 300;
        if(barrier) for(int y = 284; y < 313; y++) if(world.tile(460, y).build == null) world.tile(460, y).setNet(Blocks.thoriumWall, player.team(), 0);
        Print p = Print.of(Prints.all().get(1), 0);
        Grid g = new Grid();
        g.add(p.at(X, Y, true));
        //oil from a tar pit above, power from a source beside it
        for(int x = 474; x < 476; x++) for(int y = 313; y < 315; y++){ world.tile(x, y).setFloor(Blocks.tar.asFloor()); world.tile(x, y).setOverlay(Blocks.air); }
        Port pump = new Port("pump").liquid(Liquids.oil, 30);
        g.add(Seq.with(new BuildPlan(474, 313, 0, Blocks.rotaryPump)));
        world.tile(468, 308).setNet(Blocks.powerSource, player.team(), 0);
        pump.around(g, 474, 313, 475, 314, false, true);
        for(Port q : p.in) if(q.item != null){
            var l = Track.find(g, Ends.source(g, q.item, null, false), p.move(q, X, Y), Blocks.titaniumConveyor);
            Track.commit(g, l);
            if(ti == null || ti2 != null){ ti = l; ti2 = null; }else ti2 = l;
        }
        var o = Track.find(g, pump, p.move(p.in.find(q -> q.liquid != null), X, Y), Blocks.pulseConduit);
        Track.commit(g, o);
        out = Track.find(g, p.move(p.out.first(), X, Y), Ends.sink(g, Items.plastanium, null, false), Blocks.titaniumConveyor);
        Track.commit(g, out);
        g.add(Seq.with(new BuildPlan(470, 306, 0, Blocks.powerNode, new Point2[]{new Point2(468 - 470, 308 - 306), new Point2(3, 301 - 306 )}), new BuildPlan(473, 310, 0, Blocks.powerNode, new Point2[]{new Point2(468 - 473, 308 - 310), new Point2(1, 3)})));
        all = g.plans.copy();
    }

    /** @param before what happens before anything is built  @param after once all stands  @param obey whether repairs and settings are carried out */
    static void go(String name, Cons<Seq<BuildPlan>> before, Runnable after, boolean obey, boolean good, String... want){
        if(only != null && !name.contains(only)) return;
        ti = ti2 = null;
        base();
        if(before != null) before.get(all);
        judge(name, all, all, after, obey, good, want);
    }

    static Runnable during;

    static void judge(String name, Seq<BuildPlan> plans, Seq<BuildPlan> build, Runnable after, boolean obey, boolean good, String... want){
        Check c = new Check(name, plans, 20);
        Lab.build(build);
        if(after != null) after.run();
        int s = 0, fixed = 0, again = 0;
        for(; s < 400 && !c.done(); s++){
            var a = c.tick();
            again += a.size;
            if(obey) Lab.build(a);
            for(Object[] f : c.fixes()){
                fixed++;
                if(obey) ((Building)f[0]).configure(f[1]);
            }
            if(s == 8 && during != null) during.run();
            Lab.run(1);
        }
        during = null;
        String r = c.report() + "\nneeds " + c.needs();
        boolean fine = c.good == good && c.done();
        for(String w : want) if(!java.util.regex.Pattern.compile(w, java.util.regex.Pattern.DOTALL).matcher(r + "\nfixes " + fixed + " again " + again).find()) fine = false;
        if(fine) ok++; else bad++;
        System.out.println((fine ? "ok   " : "FAIL ") + name + " (" + s + " s, " + again + " orders again, " + fixed + " settings)" + (fine ? "" : " wanted good=" + good + " " + new Seq<>(want)) + "\n     " + r.replace("\n", "\n     "));
    }

    static BuildPlan mid(Track.Line l){
        Seq<BuildPlan> b = l.plans.select(p -> p.block instanceof Conveyor);
        return b.get(b.size / 2);
    }

    static void gone(BuildPlan p){
        world.tile(p.x, p.y).setNet(Blocks.air);
    }

    static String only;
    static boolean barrier;

    /** Any piece of the plant may fail, the verdict has to point at it. */
    static void fuzz(int n){
        int right = 0, healed = 0;
        for(int i = 0; i < n; i++){
            var r = new java.util.Random(i * 31 + 7);
            barrier = i % 2 == 1;
            ti = ti2 = null;
            base();
            BuildPlan p = all.get(r.nextInt(all.size));
            Lab.build(all);
            gone(p);
            Check c = new Check("plant", all, 5);
            for(int s = 0; s < 400 && !c.done(); s++){ c.tick(); Lab.run(1); }
            String rep = c.report();
            boolean named = !c.good && rep.contains("missing " + p.block.name + "@" + p.x + "," + p.y);
            //and as the reason for a machine, unless the plant works without it
            boolean cause = rep.lines().skip(1).anyMatch(l -> !l.trim().startsWith("missing") && l.contains(p.block.name + "@" + p.x + "," + p.y));
            boolean all2 = rep.contains("all 2 run") && !rep.contains("not for long");
            if(named && (cause || all2 || p.block == Blocks.plastaniumCompressor)) right++;
            else System.out.println("  unclear: " + p.block.name + "@" + p.x + "," + p.y + "\n     " + rep.replace("\n", "\n     "));
            //now ten things at once, with repairs
            ti = ti2 = null;
            base();
            Lab.build(all);
            for(int k = 0; k < 10; k++){
                BuildPlan q = all.get(r.nextInt(all.size));
                Building b = world.build(q.x, q.y);
                if(r.nextInt(3) == 0 && b != null && (b.block == Blocks.unloader || b.block == Blocks.itemBridge)) b.configure(b.block == Blocks.unloader ? (Object)Items.lead : (Object)(-1));
                else gone(q);
            }
            c = new Check("plant", all, 10);
            for(int s = 0; s < 400 && !c.done(); s++){
                Lab.build(c.tick());
                for(Object[] f : c.fixes()) ((Building)f[0]).configure(f[1]);
                Lab.run(1);
            }
            if(c.good) healed++;
            else System.out.println("  not healed: " + c.report().replace("\n", "\n     "));
        }
        barrier = false;
        System.out.println("fuzz: cause named " + right + "/" + n + ", healed " + healed + "/" + n);
    }

    public static void main(String[] a){
        if(a.length > 0) only = a[0];
        if(only != null && only.startsWith("fuzz")){
            fuzz(Integer.parseInt(only.substring(4)));
            System.exit(0);
        }
        barrier = true;
        go("feeding bridge points nowhere", null, () -> { BuildPlan p = ti.plans.find(q -> q.block == Blocks.itemBridge && q.config != null); world.build(p.x, p.y).configure(-1); }, false, false, "no titanium: bridge-conveyor@\\d+,\\d+ doesn't lead to \\d+,\\d+ as ordered");
        barrier = false;
        go("healthy", null, null, true, true, "all 3 run|all 2 run");
        go("belt tile gone, nobody repairs", null, () -> gone(mid(ti)), false, false, "no titanium: the line is cut, titanium-conveyor@" + "\\d+,\\d+ is missing");
        go("belt tile gone, repaired", null, () -> gone(mid(ti)), true, true, "again 1");
        go("lost while filling", null, null, true, true, "again 0");
        during = () -> gone(mid(ti));
        go("lost later, repaired", null, null, true, true, "was lost 1×", "again 1");
        go("unloader set to copper", null, () -> ((Building)world.build(ti.from.with.first().x, ti.from.with.first().y)).configure(Items.copper), false, false, "copper", "unloader@");
        go("unloader set to copper, set right at once", null, () -> ((Building)world.build(ti.from.with.first().x, ti.from.with.first().y)).configure(Items.copper), true, true, "fixes 1");
        go("sand on the belt", null, () -> { BuildPlan p = mid(ti); world.build(p.x, p.y).handleStack(Items.sand, 1, null); }, true, false, "no titanium: sand blocks", "nothing brings it in any more");
        go("plant node gone", null, () -> gone(all.find(p -> p.block == Blocks.powerNode && p.x == 473 && p.y != 310)), false, false, "power", "power-node@\\d+,\\d+ is missing");
        go("power line cut", null, () -> gone(all.find(p -> p.block == Blocks.powerNode && p.x == 470)), false, false, "no power, it isn't connected to any generator", "power-node@470,306 is missing");
        go("weak power", p -> { gone(new BuildPlan(468, 308, 0, Blocks.air)); world.tile(468, 308).setNet(Blocks.largeSolarPanel, player.team(), 0); }, null, true, false, "only 25% power, its grid makes 96/s and needs 378/s");
        go("core without titanium", null, () -> player.team().core().items.set(Items.titanium, 0), true, false, "no titanium: the core has no titanium left");
        go("conduit gone", null, () -> gone(all.select(p -> p.block == Blocks.pulseConduit).get(2)), false, false, "no oil: the pipe is cut, pulse-conduit@\\d+,\\d+ is missing");
        go("pump without power", null, () -> gone(all.find(p -> p.block == Blocks.powerNode && p.x == 473 && p.y == 310)), false, false, "no oil: rotary-pump@474,313 stands still, it needs power");
        go("product belt cut", null, () -> gone(mid(out)), false, false, "its plastanium can't leave, the belt ends at \\d+,\\d+, titanium-conveyor@\\d+,\\d+ is missing");
        go("core full", null, () -> { state.rules.coreIncinerates = false; Lab.fill(); }, true, false, "plastanium can't leave fast enough, (vault|core-\\w+)@\\d+,\\d+ is full");
        go("bridge points nowhere", null, () -> { BuildPlan p = all.find(q -> q.block == Blocks.itemBridge && q.config != null); world.build(p.x, p.y).configure(-1); }, false, false, "plastanium can't leave, bridge-conveyor@\\d+,\\d+ doesn't lead on as ordered");
        go("bridge set right", null, () -> { BuildPlan p = all.find(q -> q.block == Blocks.itemBridge && q.config != null); world.build(p.x, p.y).configure(-1); }, true, true, "fixes 1");
        go("wall in the way", p -> { BuildPlan m = mid(ti2 == null ? ti : ti2); world.tile(m.x, m.y).setNet(Blocks.thoriumWall, player.team(), 0); }, null, true, false, "missing titanium-conveyor@\\d+,\\d+: .*thorium-wall in the way", "no titanium: the line is cut");
        go("a piece can't be paid", null, () -> { BuildPlan p = all.find(q -> q.block == Blocks.plastaniumCompressor); gone(p); player.team().core().items.set(Items.graphite, 0); }, false, false, "missing plastanium-compressor@\\d+,\\d+: short of graphite", "needs .*graphite");
        go("turned belt", null, () -> { BuildPlan m = mid(ti); world.tile(m.x, m.y).setNet(Blocks.titaniumConveyor, player.team(), (m.rotation + 2) % 4); }, true, true, "again 1");
        if(only == null || "thin belt".contains(only)){
            ti = ti2 = null;
            base();
            Grid g = new Grid();
            Seq<BuildPlan> l = new Seq<>(), box = new Seq<>();
            for(int i = 0; i < 7; i++){ l.add(new BuildPlan(452 + i * 3, 315, 0, Blocks.graphitePress)); box.add(new BuildPlan(452 + i * 3, 313, 0, Blocks.container)); }
            g.add(box);
            var r = Shells.spread(g, Items.coal, l, Ends.source(g, Items.coal, null, false));
            Seq<BuildPlan> b = new Seq<>(l);
            b.addAll(box);
            b.addAll(r.plans);
            for(BuildPlan p : b) if(p.block == Blocks.titaniumConveyor) p.block = Blocks.conveyor;
            judge("thin belt", b, b, null, true, false, "too little coal: about \\d.*?/s arrives, all of them together use 9.3/s, one belt carries 5/s");
        }
        if(only == null || "turrets".contains(only)){
            base();
            Seq<BuildPlan> l = new Seq<>();
            for(int i = 0; i < 5; i++) l.add(new BuildPlan(452 + i * 4, 315, 0, Blocks.ripple));
            Grid g = new Grid();
            var r = Shells.turrets(g, l, Items.graphite, null, false);
            Seq<BuildPlan> b = new Seq<>(l);
            b.addAll(r.first().plans);
            judge("turrets with a line", b, b, null, true, true, "all 5 run");
            base();
            g = new Grid();
            r = Shells.turrets(g, l, Items.graphite, null, false);
            Seq<BuildPlan> b2 = new Seq<>(l);
            b2.addAll(r.first().plans);
            judge("turrets, line cut", b2, b2, () -> gone(b2.select(p -> p.block == Blocks.titaniumConveyor).peek()), false, false, "shells.*the line is cut, titanium-conveyor@\\d+,\\d+ is missing");
        }
        System.out.println("checks " + ok + "/" + (ok + bad));
        System.exit(0);
    }
}
