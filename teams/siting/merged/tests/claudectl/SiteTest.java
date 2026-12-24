package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/** SiteTest [slow] [map…]: every place found has to be one the game accepts, and with "slow" none better may have been missed. */
public class SiteTest{
    static int ok, bad;
    static Seq<Float> times = new Seq<>();

    /** time this thread worked, so that other programs on the machine don't count */
    static long cpu(){
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
    }

    static void fail(String s){
        bad++;
        System.out.println("  FAIL " + s);
    }

    /** Something to keep away from and to stay near to: a vault, power, turrets, a belt. */
    static void base(){
        Tile c = player.team().core().tile;
        int s = player.team().core().block.size, o = s / 2 + 2;
        Seq<BuildPlan> l = new Seq<>();
        l.add(new BuildPlan(c.x + o, c.y, 0, Blocks.vault), new BuildPlan(c.x, c.y - o, 0, Blocks.vault));
        for(int i = 0; i < 12; i++) l.add(new BuildPlan(c.x + o + 4 + i, c.y + 6, 0, Blocks.titaniumConveyor));
        l.add(new BuildPlan(c.x + 8, c.y + 10, 0, Blocks.combustionGenerator), new BuildPlan(c.x + 10, c.y + 10, 0, Blocks.powerNode));
        l.add(new BuildPlan(c.x + 14, c.y - 8, 0, Blocks.ripple), new BuildPlan(c.x - 14, c.y + 8, 0, Blocks.lancer), new BuildPlan(c.x + 6, c.y + 14, 0, Blocks.scatter));
        Seq<String> no = Lab.build(l);
        Lab.fill();
        if(no.any()) System.out.println("  base without " + no.size + " pieces");
    }

    static Seq<Site.Pull> pulls(Print p){
        Tile c = player.team().core().tile;
        Seq<Site.Pull> l = new Seq<>();
        for(Port q : p.in) if(!l.contains(x -> x.name.equals(q.what()))) l.add(q.item != null ? new Site.Pull(c.x + 4, c.y, 1f, q.what()) : new Site.Pull(c.x - 20, c.y + 5, 1f, q.what()));
        for(Port q : p.out) if(!l.contains(x -> x.name.equals(q.what()))) l.add(new Site.Pull(c.x, c.y - 4, 1f, q.what()));
        if(l.isEmpty()) l.add(new Site.Pull(c.x, c.y, 0.5f, ""));
        return l;
    }

    static String key(Flow.Meeting m){
        return m.at + ":" + m.adds;
    }

    static void check(String map, Schematic s, boolean slow){
        long t0 = cpu();
        Seq<Print> turns = new Seq<>();
        for(int r = 0; r < 4; r++) turns.add(Print.of(s, r));
        long t1 = cpu();
        Grid g = new Grid();
        Seq<Site.Pull> pulls = pulls(turns.first());
        Site.clocks = new StringBuilder();
        long t2 = cpu();
        Seq<Site.Spot> spots = Site.find(g, turns, pulls, null, 0, 3);
        long t3 = cpu();
        float ms = (t3 - t2) / 1e6f;
        times.add(ms);
        System.out.printf("  %-8s %2d plans: read %d ms, grid %d ms, search %.0f ms, %d places, %d looked at, %d checked%s%n", s.name(), turns.first().plans.size, (t1 - t0) / 1000000, (t2 - t1) / 1000000, ms, Site.lastPlaces, Site.lastLooked, Site.lastChecked, Site.lastCut ? ", CUT" : "");
        if(ms > 100) System.out.println("     " + Site.clocks);
        if(spots.isEmpty()){
            long t4 = cpu();
            System.out.println("     none: " + Site.whyNone(g, turns, null, 0) + " (" + (cpu() - t4) / 1000000 + " ms)");
        }
        for(int i = 0; i < spots.size; i++) for(int k = 0; k < i; k++) if(Site.Search.same(spots.get(i), spots.get(k).print, spots.get(k).x, spots.get(k).y)) fail("two of the same");
        float last = Float.POSITIVE_INFINITY;
        for(Site.Spot o : spots){
            System.out.println("     " + Math.round(o.score * 10) / 10f + " " + o.text());
            if(o.score > last + 0.05f) fail("not in order");
            last = o.score;
            verify(o);
        }
        if(slow) exhaust(g, turns, pulls, spots);
    }

    static void verify(Site.Spot o){
        Print p = o.print;
        Seq<BuildPlan> l = p.at(o.x, o.y, true);
        int before = bad;
        for(BuildPlan b : l){
            String no = Plan.whyNot(b.block, b.x, b.y, b.rotation, null);
            if(no != null) fail(b.block.name + " at " + b.x + "," + b.y + ": " + no);
        }
        ObjectSet<String> old = new ObjectSet<>(), oldJam = new ObjectSet<>();
        Flow f = new Flow(null, null);
        for(var m : f.meetings()) old.add(key(m));
        for(var m : f.jams()) oldJam.add(m.toString());
        Seq<String> no = Lab.build(l);
        if(no.any()) fail("the game refused " + no);
        for(BuildPlan b : l){
            Building x = world.build(b.x, b.y);
            if(x == null || x.block != b.block){
                fail(b.block.name + " doesn't stand");
                continue;
            }
            int k = Point2.pack(b.x - o.x + Print.margin, b.y - o.y + Print.margin);
            if(x instanceof Drill.DrillBuild d && p.digs.containsKey(k) && (d.dominantItem == null || (Flow.bit(d.dominantItem) & p.digs.get(k)) == 0)) fail("drill digs " + d.dominantItem);
            if(x instanceof Pump.PumpBuild d && !(x.block instanceof SolidPump) && (d.liquidDrop == null || p.pumps.containsKey(k) && (Grid.bit(d.liquidDrop) & p.pumps.get(k)) == 0)) fail("pump in " + d.liquidDrop);
        }
        for(BuildPlan b : p.stores) if(!world.build(b.x + o.x - Print.margin, b.y + o.y - Print.margin).proximity.contains(x -> x instanceof StorageBlock.StorageBuild)) fail("unloader without a store");
        for(BuildPlan b : p.vaults) if(!(world.build(b.x + o.x - Print.margin, b.y + o.y - Print.margin) instanceof StorageBlock.StorageBuild c && c.linkedCore != null)) fail(b.block.name + " doesn't hang on the core");
        int slots = 0;
        for(BuildPlan b : l) for(int x = Plan.lo(b.block, b.x); x <= Plan.hi(b.block, b.x); x++) for(int y = Plan.lo(b.block, b.y); y <= Plan.hi(b.block, b.y); y++) for(int d = 0; d < 4; d++) if(world.build(x + Geometry.d4x(d), y + Geometry.d4y(d)) instanceof CoreBlock.CoreBuild c && c.team == player.team()){
            slots++;
            break;
        }
        if(slots != o.slots || slots > 0 && !p.standing()) fail("takes " + slots + " places at the core, says " + o.slots);
        f = new Flow(null, null);
        for(var m : f.meetings()) if(!old.contains(key(m))) fail("mixes: " + m);
        for(var m : f.jams()) if(!oldJam.contains(m.toString())) fail("jams: " + m);
        if(bad == before) ok++;
        Seq<BuildPlan> away = new Seq<>();
        for(BuildPlan b : l) away.add(new BuildPlan(b.x, b.y));
        Lab.build(away);
    }

    /** One position after the other, asking the game itself. */
    static void exhaust(Grid g, Seq<Print> turns, Seq<Site.Pull> pulls, Seq<Site.Spot> spots){
        Site.Field f = new Site.Field(g, null, 0);
        //the same order as the search: at the core's edge only what has to or can't do without
        boolean close = turns.contains(p -> p.vaults.any()) || turns.contains(p -> p.stores.any()) && spots.any() && spots.first().slots > 0;
        Site.Search s = new Site.Search(f, turns, pulls, 1, true, close);
        float best = Float.POSITIVE_INFINITY;
        String where = "";
        int legal = 0, wrong = 0, touch = 0;
        for(int r = 0; r < turns.size; r++){
            Print p = turns.get(r);
            Seq<BuildPlan> l = p.at(0, 0, true);
            Site.Turn turn = new Site.Turn(f, p, true, close);
            long[] near = f.full();
            for(int i = 0; i < turn.names.size; i++) if(turn.names.get(i).startsWith("neighbours") || turn.names.get(i).startsWith("a gap") || turn.names.get(i).startsWith("ground outside")) Site.both(near, turn.rules.get(i));
            for(int y = 0; y < g.h; y++) for(int x = 0; x < g.w; x++){
                boolean fast = (s.legal.get(r)[x / 64 + y * f.words] >>> x & 1) != 0;
                boolean slow = true;
                for(BuildPlan b : l){
                    if(!g.in(x + b.x, y + b.y) || !slowFits(g, p, b, x, y, close)){
                        slow = false;
                        break;
                    }
                }
                if(slow) for(Seq<Port> ps : Seq.with(p.in, p.out)) for(Port q : ps) if(!q.optional){
                    int px = x, py = y;
                    slow &= q.ends.contains(e -> g.free(e.x - Print.margin + px, e.y - Print.margin + py, q.liquid != null) || ps == p.out && p.straight(q) && stock(world.build(e.x - Print.margin + px, e.y - Print.margin + py)));
                }
                if(slow != fast){
                    //the rules about neighbours have no slow twin, they are checked by building
                    boolean only = slow && (near[x / 64 + y * f.words] >>> x & 1) == 0;
                    if(only) touch++;
                    else if(wrong++ < 5) System.out.println("     differs at " + x + "," + y + " turn " + r + ": slow " + slow + " fast " + fast + " " + s.whyNot(p, x, y));
                }
                if(!fast || !slow) continue;
                legal++;
                float c = s.cost(r, x, y);
                if(c < best){
                    best = c;
                    where = x + "," + y + " turn " + r;
                }
            }
        }
        System.out.println("     slow check: " + legal + " legal places, " + touch + " more only touch a neighbour, " + wrong + " differ, best " + -best + " at " + where);
        if(wrong > 0) fail(wrong + " places judged differently");
        else ok++;
        if(spots.isEmpty() != (legal == 0)) fail("found " + spots.size + " of " + legal);
        else if(legal > 0 && Math.abs(-best - spots.first().score) > 0.05f) fail("missed the best");
        else ok++;
    }

    static boolean stock(Building b){
        return b instanceof CoreBlock.CoreBuild || b instanceof StorageBlock.StorageBuild c && c.linkedCore != null;
    }

    static boolean slowFits(Grid g, Print p, BuildPlan b, int x, int y, boolean close){
        int bx = b.x + x, by = b.y + y;
        for(int cx = Plan.lo(b.block, bx); cx <= Plan.hi(b.block, bx); cx++) for(int cy = Plan.lo(b.block, by); cy <= Plan.hi(b.block, by); cy++) if(g.slot(cx, cy) && !(close && p.standing()) || g.at(cx, cy) != null) return false;
        if(Plan.whyNot(b.block, bx, by, b.rotation, null) != null) return false;
        int k = Point2.pack(b.x + Print.margin, b.y + Print.margin);
        if(b.block instanceof Drill d){
            Item i = Flow.digs(d, bx, by);
            if(i == null || p.digs.containsKey(k) && (p.digs.get(k) & Flow.bit(i)) == 0) return false;
        }
        if(b.block instanceof Pump && !(b.block instanceof SolidPump)){
            for(int cx = Plan.lo(b.block, bx); cx <= Plan.hi(b.block, bx); cx++) for(int cy = Plan.lo(b.block, by); cy <= Plan.hi(b.block, by); cy++){
                Liquid q = world.tile(cx, cy).floor().liquidDrop;
                if(q == null || p.pumps.containsKey(k) && (p.pumps.get(k) & Grid.bit(q)) == 0) return false;
            }
        }
        if(p.stores.contains(o -> o.x == b.x + Print.margin && o.y == b.y + Print.margin)){
            boolean any = false;
            for(int d = 0; d < 4; d++) any |= stock(world.build(bx + Geometry.d4x(d), by + Geometry.d4y(d)));
            return any;
        }
        if(p.vaults.contains(o -> o.x == b.x + Print.margin && o.y == b.y + Print.margin)){
            boolean any = false;
            for(Point2 e : Edges.getEdges(b.block.size)) any |= world.build(bx + e.x, by + e.y) instanceof CoreBlock.CoreBuild;
            return any;
        }
        return true;
    }

    public static void main(String[] a){
        boolean slow = a.length > 0 && a[0].equals("slow");
        Seq<String> maps = new Seq<>();
        for(String s : a) if(!s.equals("slow")) maps.add(s);
        if(maps.isEmpty()) maps = slow ? Seq.with("serpulo/frozenForest") : Seq.with("serpulo/littoralShipyard", "serpulo/stainedMountains", "serpulo/overgrowth", "serpulo/craters", "serpulo/tarFields", "serpulo/windsweptIslands", "default/fork", "default/veins", "default/islands");
        for(String map : maps){
            if(map.equals("serpulo/craters")) map = "serpulo/ruinousShores";
            Lab.load(map);
            System.out.println(map + " " + world.width() + "x" + world.height() + " core " + player.team().core().tile.x + "," + player.team().core().tile.y);
            base();
            Seq<Schematic> l = Prints.all().addAll(PrintsA.all()).addAll(PrintsR.all());
            if(!slow) l.add(PrintsA.full());
            for(Schematic s : l){
                try{
                    check(map, s, slow);
                }catch(Throwable e){
                    fail(s.name() + ": " + e);
                    e.printStackTrace(System.out);
                }
            }
        }
        times.sort();
        System.out.println("\nok " + ok + ", bad " + bad + "; search median " + times.get(times.size / 2) + " ms, worst " + times.peek() + " ms, " + times.size + " searches");
        System.exit(bad > 0 ? 1 : 0);
    }
}
