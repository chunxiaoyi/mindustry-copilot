package claudectl;

import arc.files.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import arc.util.serialization.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.Schematic.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;

/** The blueprints an algorithm may use on its own: those with a sheet in blueprints.json that says what goes in and out where. */
public class Shelf{
    /** Where something enters or leaves. x,y is the tile outside the blueprint, to the side it touches (0 right, 1 up, 2 left, 3 down, seen from inside). */
    static class Port{
        int x, y, side;
        String how = "";
        /** a free tile inside, or the end of a plastanium belt: a plain belt can't be joined there */
        boolean inside, sheet;
        /** inlets with the same number may swap what they get, 0: this one can't */
        int pool;
        final ObjectFloatMap<Item> in = new ObjectFloatMap<>(), out = new ObjectFloatMap<>();
        @Nullable Liquid liquid;
        float rate;

        Port copy(){
            Port p = new Port();
            p.x = x;
            p.y = y;
            p.side = side;
            p.how = how;
            p.inside = inside;
            p.sheet = sheet;
            p.pool = pool;
            p.in.putAll(in);
            p.out.putAll(out);
            p.liquid = liquid;
            p.rate = rate;
            return p;
        }
    }

    static class Print{
        String name = "";
        @Nullable Item makes;
        @Nullable Liquid pours;
        boolean power;
        int stage = 1;
        final ObjectFloatMap<Item> in = new ObjectFloatMap<>(), out = new ObjectFloatMap<>();
        final ObjectFloatMap<Liquid> lin = new ObjectFloatMap<>();
        float draws, gives;
        final Seq<Port> ports = new Seq<>();
        boolean core, turns = true;
        /** in how many ways its inlets can share what goes in */
        int swaps = 1;
        @Nullable String floor;
        Schematic plan;

        /** per minute of what it is there for */
        float rate(){
            return makes == null ? 0 : out.get(makes, 0);
        }

        @Override
        public String toString(){
            return name;
        }
    }

    static final Seq<Print> prints = new Seq<>();
    static String trouble = "";

    /** Reads the sheets again and looks up each blueprint by its name. A sheet without a blueprint, or with a gap, is left out. */
    static void load(Fi sheets, Func<String, Schematic> plans){
        prints.clear();
        trouble = "";
        if(sheets == null || !sheets.exists()){
            trouble = "no blueprints.json";
            return;
        }
        int lost = 0;
        for(Jval j : Jval.read(sheets.readString("UTF-8")).get("items").asArray()){
            try{
                Print p = read(j);
                p.plan = plans.get(p.name);
                if(p.plan == null || p.makes == null && p.pours == null && !p.power) lost++;
                else prints.add(p);
            }catch(Throwable t){
                lost++;
            }
        }
        if(lost > 0) trouble = lost + " sheets left out";
    }

    interface Func<A, B>{ B get(A a); }

    private static Print read(Jval j){
        Print p = new Print();
        p.name = j.getString("name");
        String makes = j.getString("makes", "");
        p.makes = content.item(makes);
        p.pours = p.makes == null ? content.liquid(makes) : null;
        p.power = makes.equals("power");
        p.stage = j.getInt("stage", 3);
        items(j.get("in"), p.in);
        items(j.get("out"), p.out);
        if(j.get("liquid_in") != null) for(var e : j.get("liquid_in").asObject()) if(content.liquid(e.key) != null && e.value.asFloat() > 0) p.lin.put(content.liquid(e.key), e.value.asFloat());
        p.draws = j.getFloat("power_use", 0);
        p.gives = j.getFloat("power_made", 0);
        Jval core = j.get("core");
        p.core = core != null && core.isObject() && core.getBool("touch", false);
        p.turns = j.getBool("rotate", true);
        Jval floor = j.get("floor");
        p.floor = floor == null || floor.isNull() ? null : floor.asString();
        for(Jval q : j.get("ports").asArray()){
            Port o = new Port();
            o.x = q.get("at").asArray().get(0).asInt();
            o.y = q.get("at").asArray().get(1).asInt();
            o.how = q.getString("how", "");
            String side = q.getString("side", "");
            o.side = side.equals("right") ? 0 : side.equals("up") ? 1 : side.equals("left") ? 2 : 3;
            float rate = o.rate = q.getFloat("rate", 0);
            if(q.get("in") != null) for(Jval i : q.get("in").asArray()) o.in.put(content.item(i.asString()), rate / q.get("in").asArray().size);
            if(q.get("out") != null) for(Jval i : q.get("out").asArray()) o.out.put(content.item(i.asString()), rate / q.get("out").asArray().size);
            if(q.get("liquid") != null) o.liquid = content.liquid(q.getString("liquid"));
            o.inside = side.equals("inside");
            o.sheet = q.getString("block", "").equals("plastanium-conveyor");
            p.ports.add(o);
        }
        share(p);
        return p;
    }

    /** Several inlets that all take the same few things: each gets one of them, so that no belt has to carry two. */
    private static void share(Print p){
        for(Port a : p.ports){
            if(a.in.size < 2) continue;
            Seq<Port> same = p.ports.select(b -> b.in.size == a.in.size && !b.in.keys().toSeq().contains(i -> !a.in.containsKey(i)));
            if(same.size != a.in.size) continue;
            Seq<Item> what = a.in.keys().toSeq().sort(i -> i.id);
            p.swaps = Math.max(p.swaps, same.size);
            for(int i = 0; i < same.size; i++){
                same.get(i).pool = p.ports.indexOf(a) + 1;
                same.get(i).in.clear();
                same.get(i).in.put(what.get(i), p.in.get(what.get(i), 0));
            }
        }
    }

    private static void items(@Nullable Jval j, ObjectFloatMap<Item> to){
        if(j == null || !j.isObject()) return;
        for(var e : j.asObject()) if(content.item(e.key) != null && e.value.asFloat() > 0) to.put(content.item(e.key), e.value.asFloat());
    }

    // ---- put down somewhere ----

    /** A blueprint at a place, turned; plans and ports in map tiles. */
    static class Laid{
        Print print;
        int x, y, turn, x0, y0, x1, y1;
        final Seq<BuildPlan> plans = new Seq<>();
        final Seq<Port> ports = new Seq<>();
    }

    private static final ObjectMap<Print, Laid[]> turned = new ObjectMap<>();

    /** The blueprint turned, its lower left corner at 0,0. */
    static Laid turned(Print p, int turn){
        Laid[] l = turned.get(p, () -> new Laid[4]);
        if(l[turn] != null) return l[turn];
        Laid r = new Laid();
        r.print = p;
        r.turn = turn;
        Schematic s = p.plan;
        int w = s.width, h = s.height;
        for(Stile t : s.tiles){
            int x = t.x, y = t.y, ww = w, hh = h;
            Object c = t.config;
            for(int k = 0; k < turn; k++){
                //a quarter to the left; blocks of even size have their middle on the lower left of the four
                int nx = hh - 1 - y - (t.block.size % 2 == 0 ? 1 : 0), ny = x;
                x = nx;
                y = ny;
                int z = ww;
                ww = hh;
                hh = z;
                int even = t.block.size % 2 == 0 ? 1 : 0;
                c = BuildPlan.pointConfig(t.block, c, q -> q.set(even - q.y, q.x));
            }
            r.plans.add(new BuildPlan(x, y, t.block.rotate ? (t.rotation + turn) % 4 : t.rotation, t.block, c));
        }
        for(Port o : p.ports){
            Port q = o.copy();
            int ww = w, hh = h;
            for(int k = 0; k < turn; k++){
                int nx = hh - 1 - q.y, ny = q.x;
                q.x = nx;
                q.y = ny;
                q.side = (q.side + 1) % 4;
                int z = ww;
                ww = hh;
                hh = z;
            }
            r.ports.add(q);
        }
        r.x1 = (turn % 2 == 0 ? w : h) - 1;
        r.y1 = (turn % 2 == 0 ? h : w) - 1;
        return l[turn] = r;
    }

    /** The same moved to the map, its lower left corner at x,y. */
    static Laid at(Print p, int turn, int x, int y){
        Laid o = turned(p, turn), r = new Laid();
        r.print = p;
        r.turn = turn;
        r.x = r.x0 = x;
        r.y = r.y0 = y;
        r.x1 = x + o.x1;
        r.y1 = y + o.y1;
        for(BuildPlan b : o.plans) r.plans.add(new BuildPlan(b.x + x, b.y + y, b.rotation, b.block, b.config));
        for(Port q : o.ports){
            Port c = q.copy();
            c.x += x;
            c.y += y;
            r.ports.add(c);
        }
        return r;
    }

    /** Hands what the inlets of a pool get round by so many places. */
    static void swap(Laid at, int by){
        if(by == 0) return;
        ObjectSet<Port> done = new ObjectSet<>();
        for(Port a : at.ports){
            if(a.pool == 0 || done.contains(a)) continue;
            Seq<Port> l = at.ports.select(b -> b.pool == a.pool);
            Seq<ObjectFloatMap<Item>> in = l.map(b -> new ObjectFloatMap<>(b.in));
            for(int i = 0; i < l.size; i++){
                l.get(i).in.clear();
                l.get(i).in.putAll(in.get((i + by) % l.size));
                done.add(l.get(i));
            }
        }
    }

    static void reset(){
        turned.clear();
    }

    static ItemSeq cost(Print p){
        return Plan.cost(turned(p, 0).plans);
    }
}
