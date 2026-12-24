package claudectl;
import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;

/**
 * From an empty core and nothing else, how fast does raw material come in: who=hand|dumb|grow map= [core=] [mins=15]
 * [stock=graphite:200,…] [judge=1] [log=1]. One line of numbers per run, in Book units (copper and lead 1.4, titanium 2.2).
 */
public class Race{
    public static void main(String[] a) throws Exception{ Rig.main(a, Race::one); }

    /** Nothing but the unit's own hands, copper and lead two to one. */
    static class Hand extends Algo{
        Hand(){ super("hand", 10, "digs by hand"); }
        static Item now = Items.copper;
        static Item pick(){
            CoreBuild c = player.team().core();
            int cu = earned(Items.copper), pb = earned(Items.lead); boolean cuFull = c.items.get(Items.copper) >= c.storageCapacity, pbFull = c.items.get(Items.lead) >= c.storageCapacity;
            //a hundred of one kind at a time, so that it doesn't fly to and fro
            if(cuFull != pbFull) return now = cuFull ? Items.lead : Items.copper;
            if(now == Items.copper && cu > 2 * pb + 200) now = Items.lead; else if(now != Items.copper && cu < 2 * pb) now = Items.copper;
            return now;
        }
        @Override public void run(Board b){ Pilot.digItem = pick(); }
    }

    /** Always six mechanical drills on the nearest copper, then on the nearest lead, by turns, as soon as they can be paid. */
    static class Dumb extends Algo{
        int turn, fails; Seq<BuildPlan> next; ItemSeq cost; float posted;
        final ObjectIntMap<Item> skip = new ObjectIntMap<>();
        Dumb(){ super("dumb", 10, "one line after another"); }
        @Override public void run(Board b){
            CoreBuild c = player.team().core();
            if(next != null && !next.contains(p -> !stands(p))){ next = null; b.drop("dumb"); turn++; }
            if(next == null && fails < 8){
                Item i = turn % 2 == 0 ? Items.copper : Items.lead;
                int far = skip.get(i, 0);
                Seq<Vec2> l = near(i);
                if(far >= l.size){ turn++; fails++; }
                else try{
                    Vec2 v = l.get(far);
                    Plan.Mine m = Plan.mine(i, (Drill)Blocks.mechanicalDrill, Blocks.conveyor, 6, (int)v.x, (int)v.y, 22, c.tile.x, c.tile.y);
                    Seq<BuildPlan> p = new Seq<>(); p.addAll(m.route.plans); p.addAll(m.belt); p.addAll(m.drills);
                    if(m.drills.size < 3) throw new CmdError("too little");
                    Seq<BuildPlan> join = new Seq<>(); String jam = Flow.jam(p, join); if(jam != null) throw new CmdError(jam);
                    next = p; cost = Plan.cost(p); fails = 0; posted = (float)state.tick;
                }catch(CmdError e){ skip.increment(i); }
            }
            if(next != null){
                if(state.tick - posted > 60 * 90){ next = null; b.drop("dumb"); skip.increment(turn % 2 == 0 ? Items.copper : Items.lead); return; }
                Board.Need n = b.post(name, "dumb", Board.Kind.BUILD, next.first().x, next.first().y, 40, 60, "a line"); n.plans.set(next);
                if(cost.get(Items.copper) > c.items.get(Items.copper)){ Pilot.digItem = Items.copper; return; }
                if(cost.get(Items.lead) > c.items.get(Items.lead)){ Pilot.digItem = Items.lead; return; }
            }
            Pilot.digItem = Hand.pick();
        }
        /** patches, the nearest first */
        static Seq<Vec2> near(Item i){ CoreBuild c = player.team().core(); Seq<Vec2> l = Spot.patches(i, c.tile.x, c.tile.y, 8); l.sort(v -> v.dst(c.tile.x, c.tile.y)); return l; }
    }

    static boolean stands(BuildPlan p){ Building b = world.build(p.x, p.y); return b != null && b.block == p.block && (!p.block.rotate || b.rotation == p.rotation); }

    /** What came in so far: what lies in the core and what stands. */
    static int earned(Item i){
        int n = player.team().core().items.get(i) - start.get(i);
        for(Building b : player.team().data().buildings){
            if(b instanceof CoreBuild) continue;
            Block k = b instanceof ConstructBuild c ? c.current : b.block; float part = b instanceof ConstructBuild c ? c.progress : 1f;
            for(ItemStack s : k.requirements) if(s.item == i) n += Math.round(s.amount * state.rules.buildCostMultiplier * part);
        }
        return n;
    }
    static ItemSeq start;
    static float value(){ float v = 0; for(Item i : content.items()) v += earned(i) * Book.base(i); return v; }

    static Algo racer(String who){
        return switch(who){ case "hand" -> new Hand(); case "dumb" -> new Dumb(); default -> make(who); };
    }
    static Algo make(String who){ try{ return (Algo)Class.forName("claudectl.Grow").getDeclaredConstructor().newInstance(); }catch(Exception e){ throw new RuntimeException(e); } }

    static int edge(){
        CoreBuild c = player.team().core(); int n = 0;
        for(Point2 e : Edges.getEdges(c.block.size)){ Building b = world.build(c.tile.x + e.x, c.tile.y + e.y); if(b != null && b != c && b.team == c.team) n++; }
        return n;
    }

    static void one(ObjectMap<String, String> o) throws Throwable{
        Rig.open(o);
        String who = o.get("who", "grow");
        CoreBuild core = player.team().core();
        start = new ItemSeq(); Hand.now = Items.copper;
        if(o.containsKey("stock")) for(String s : o.get("stock").split(",")){ String[] q = s.split(":"); core.items.set(content.item(q[0]), Integer.parseInt(q[1])); start.add(content.item(q[0]), Integer.parseInt(q[1])); }
        Algo a = racer(who);
        Auto.add(new Crew());
        if(o.get("judge", "0").equals("1")) Auto.add(new Algo("steward", 30, "x"){ public void run(Board q){ Judge.round(q); } });
        Auto.add(a);
        a.on = true;
        if(!who.equals("hand") && !who.equals("dumb")) a.set("on" + (o.containsKey("policy") ? " " + o.get("policy") : ""));
        double t0 = state.tick;
        int mins = Rig.i(o, "mins", 15), drill = -1, goal = -1;
        StringBuilder line = new StringBuilder();
        FloatSeq ms = new FloatSeq(); float worst = 0;
        float[] past = new float[mins * 6 + 1]; float peak = 0; int full = -1;
        for(int k = 0; k < mins * 60; k++){
            for(int i = 0; i < 60; i++){
                long was = a.spent; Rig.step();
                float d = (a.spent - was) / 1e6f; if(d > 0 && k > 5){ ms.add(d); worst = Math.max(worst, d); }
                if(drill < 0 && i % 6 == 0) for(Building b : player.team().data().buildings) if(b.block instanceof Drill){ drill = k; break; }
            }
            if(goal < 0 && earned(Items.copper) >= 1000 && earned(Items.lead) >= 500) goal = k;
            if(full < 0 && core.items.get(Items.copper) >= core.storageCapacity * 0.98f && core.items.get(Items.lead) >= core.storageCapacity * 0.98f) full = k;
            if(k % 10 == 9){ float v = value(); past[(k + 1) / 10] = v; if(k >= 59) peak = Math.max(peak, v - past[(k + 1) / 10 - 6]); }
            int m = (k + 1) / 60;
            if((k + 1) % 60 == 0 && (m == 3 || m == 6 || m == 10 || m == mins)) line.append(Strings.format(" | @min@ @ (cu@ pb@ ti@)", m, "", (int)value(), core.items.get(Items.copper), core.items.get(Items.lead), core.items.get(Items.titanium)));
        }
        Flow f = new Flow(null, null);
        int jams = f.jams().count(j -> j.at.build != null && (Flow.present(j.at.build) & j.stuck) != 0), wrong = 0, drills = 0;
        for(Item i : content.items()) if(i.lowPriority || i == Items.scrap) wrong += core.items.get(i);
        for(Building b : player.team().data().buildings) if(b.block instanceof Drill) drills++;
        ms.sort();
        System.out.println(Strings.format("@ @ @ t@ goal@ full@", who + (o.containsKey("policy") ? "-" + o.get("policy") : ""), new Fi(o.get("map")).nameWithoutExtension() + (o.containsKey("core") ? "-" + o.get("core") : ""), core.block.name.replace("core-", ""), drill, goal, full) + line
            + Strings.format(" | peak @/min drills @ edge @ jams @ wrong @ ms @ worst @", (int)peak, drills, edge(), jams, wrong, ms.isEmpty() ? 0 : Strings.autoFixed(ms.get(ms.size / 2), 2), Strings.autoFixed(worst, 1)));
        if(o.containsKey("sheet")) try(var w = new java.io.FileWriter(o.get("sheet"), true)){ StringBuilder s = new StringBuilder(who + "," + new Fi(o.get("map")).nameWithoutExtension()); for(int m : new int[]{3, 6, 10, mins}) s.append(",").append((int)past[m * 6]); s.append(",").append(goal).append(",").append(full).append(",").append(edge()).append("\n"); w.write(s.toString()); }
        if(o.get("log", "0").equals("1")) System.out.print(Auto.diary(400).replaceAll("(?m)^", "    "));
        if(o.containsKey("lines")) lines();
        if(o.containsKey("draw")) draw(Rig.i(o, "draw", 40));
        if(o.containsKey("times")) System.out.print(Auto.times());
    }

    /** What every line should bring and what it does bring. */
    static void lines(){
        Dig.Net net = new Dig.Net("grow"); Pilot.digItem = null; player.unit().mineTile = null;
        CoreBuild c = player.team().core(); for(Item i : content.items()) c.items.set(i, 0);
        ObjectIntMap<Dig.Pipe> got = new ObjectIntMap<>(); ObjectMap<Dig.Pipe, Integer> last = new ObjectMap<>();
        Auto.on = false; int[] full = new int[1];
        for(int k = 0; k < 3600; k++) Rig.step();
        for(Dig.Pipe p : net.pipes.values()) if(p.next == null) System.out.println("    line at " + p.n + " " + Flow.names(p.n.items) + " load " + (int)p.load + " cap " + (int)p.cap);
        for(Dig.Pipe p : net.pipes.values()) for(Flow.Node n : p.drills){ if(n.build.items.total() >= n.block.itemCapacity){ full[0]++; if(full[0] < 12) System.out.println("    full drill " + n + " at pipe " + p.n + " room " + p.room + " stuck " + (p.n.build instanceof Conveyor.ConveyorBuild b ? b.clogHeat + " len " + b.len : "")); } }
        System.out.println("    in a minute: copper " + c.items.get(Items.copper) + " lead " + c.items.get(Items.lead) + ", full drills " + full[0]);
    }

    /** What stands around the core, for a look with one's own eyes. */
    static void draw(int r){
        CoreBuild c = player.team().core();
        for(int y = Math.min(world.height() - 1, c.tile.y + r); y >= Math.max(0, c.tile.y - r); y--){
            StringBuilder s = new StringBuilder();
            for(int x = Math.max(0, c.tile.x - r); x <= Math.min(world.width() - 1, c.tile.x + r); x++){
                Tile t = world.tile(x, y); Building b = t.build;
                Item i = t.drop();
                char ch = b == null ? t.block() != Blocks.air ? '#' : t.floor().isDeep() ? '~' : i == Items.copper ? 'c' : i == Items.coal ? 'k' : i == Items.lead ? 'l' : i == Items.titanium ? 't' : i == Items.sand ? '.' : i == null ? ' ' : i.name.charAt(0) : b instanceof CoreBuild ? 'O' : b.block instanceof Drill ? 'D' : b.block instanceof Conveyor ? ">^<v".charAt(b.rotation) : b.block instanceof ItemBridge ? 'B' : b.block instanceof Junction ? '+' : b instanceof ConstructBuild ? '?' : 'X';
                s.append(ch);
            }
            System.out.println(s);
        }
    }
}
