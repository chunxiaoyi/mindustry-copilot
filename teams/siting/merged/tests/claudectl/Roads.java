package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/**
 * What lines leave of a map, with the price of the ground and without: the same sites get the same lines to the core,
 * one after the other, on real maps. Roads [part of] : one line a map and way of counting, summed up at the end.
 */
public class Roads{
    static final int[] sizes = {8, 12, 16};

    static class Sum{
        int lines, no, length, bends, bridges, beside, bundled, ring, idle;
        float worth, ms, worst;
        int[] lots = new int[sizes.length];

        void add(Sum o){
            lines += o.lines; no += o.no; length += o.length; bends += o.bends; bridges += o.bridges; beside += o.beside; bundled += o.bundled; ring += o.ring; idle += o.idle;
            worth += o.worth; ms += o.ms; worst = Math.max(worst, o.worst);
            for(int i = 0; i < lots.length; i++) lots[i] += o.lots[i];
        }

        @Override
        public String toString(){
            return Strings.format("lines @ no @ | lots lost 8: @ 12: @ 16: @ | worth covered @ | length @ bends @ bridges @ beside @ bundled @ ring @ idle @ | ms @ worst @", lines, no, lots[0], lots[1], lots[2], Math.round(worth), length, bends, bridges, beside, bundled, ring, idle, Math.round(ms), Math.round(worst));
        }
    }

    /** Squares of this size that fit beside each other on free ground, first come first served. */
    static int lots(Grid g, int s){
        int w = g.w, h = g.h, n = 0;
        boolean[] used = new boolean[w * h];
        for(int i = 0; i < used.length; i++) used[i] = g.block[i] != null || (g.ground[i] & (Grid.wall | Grid.deep)) != 0;
        int[] up = new int[w * h];
        for(int y = 0; y + s <= h; y++) for(int x = 0; x + s <= w; x++){
            boolean ok = true;
            for(int b = 0; b < s && ok; b++) for(int a = s - 1; a >= 0; a--) if(used[x + a + (y + b) * w]){
                x += a;
                ok = false;
                break;
            }
            if(!ok) continue;
            for(int a = 0; a < s; a++) for(int b = 0; b < s; b++) used[x + a + (y + b) * w] = true;
            n++;
            x += s - 1;
        }
        return n;
    }

    static class Place{
        Item item;
        int x, y;
    }

    /** Where mines or factories would stand: the best fields of every ore around the core, moved to where a 3x3 fits. */
    static Seq<Place> places(){
        Seq<Place> l = new Seq<>();
        var core = player.team().core();
        Grid g = new Grid();
        for(Item i : new Item[]{Items.copper, Items.lead, Items.sand, Items.coal, Items.titanium}) for(Vec2 v : Spot.patches(i, core.tileX(), core.tileY(), i == Items.copper ? 2 : 1)){
            Place p = null;
            for(int r = 0; r < 12 && p == null; r++) for(int dx = -r; dx <= r && p == null; dx++) for(int dy = -r; dy <= r; dy++){
                int x = (int)v.x + dx, y = (int)v.y + dy;
                if(Math.max(Math.abs(dx), Math.abs(dy)) != r || !clear(g, x, y) || Mathf_dst(x, y, core.tileX(), core.tileY()) < 14) continue;
                p = new Place();
                p.x = x;
                p.y = y;
                p.item = i;
                break;
            }
            if(p == null) continue;
            l.add(p);
            g.add(Seq.with(new BuildPlan(p.x, p.y, 0, Blocks.siliconSmelter)));
        }
        return l;
    }

    static float Mathf_dst(int x, int y, int a, int b){
        return arc.math.Mathf.dst(x, y, a, b);
    }

    static boolean clear(Grid g, int x, int y){
        for(int a = -2; a <= 2; a++) for(int b = -2; b <= 2; b++) if(!g.free(x + a, y + b)) return false;
        return true;
    }

    static Sum run(Seq<Place> places, boolean on){
        Land.on = on;
        Sum s = new Sum();
        Grid g = new Grid();
        for(Place p : places) g.add(Seq.with(new BuildPlan(p.x, p.y, 0, Blocks.siliconSmelter)));
        int[] before = new int[sizes.length];
        for(int i = 0; i < sizes.length; i++) before[i] = lots(g, sizes[i]);
        float[] worth = Land.resources();
        var core = player.team().core();
        for(Place p : places) for(int k = 0; k < 2; k++){
            long t = System.nanoTime();
            try{
                Port a = new Port(p.item.name + k).item(p.item, 8f).around(g, p.x - 1, p.y - 1, p.x + 1, p.y + 1, false, false);
                Track.Line l = Track.find(g, a, Ends.sink(g, p.item, null, true), Blocks.titaniumConveyor);
                //bridges with nothing under them that a belt couldn't lie on
                for(BuildPlan b : l.plans) if(b.config instanceof Point2 o){
                    boolean idle = true;
                    for(int r = 1, d = Math.abs(o.x) + Math.abs(o.y); r < d; r++) if(!g.free(b.x + Integer.signum(o.x) * r, b.y + Integer.signum(o.y) * r)) idle = false;
                    if(idle) s.idle++;
                }
                Track.commit(g, l);
                s.lines++;
                s.length += l.length;
                s.bends += l.bends;
                s.bridges += l.bridges;
                s.beside += l.beside;
                s.bundled += l.bundled;
                for(BuildPlan b : l.plans){
                    s.worth += worth[b.x + b.y * g.w] / Land.rare;
                    if(Math.max(Math.abs(b.x - core.tileX()), Math.abs(b.y - core.tileY())) <= core.block.size / 2 + 3) s.ring++;
                }
            }catch(CmdError e){
                s.no++;
                if(Boolean.getBoolean("why")) System.out.println("   " + (on ? "new " : "old ") + e.getMessage());
            }
            float ms = (System.nanoTime() - t) / 1e6f;
            s.ms += ms;
            s.worst = Math.max(s.worst, ms);
        }
        for(int i = 0; i < sizes.length; i++) s.lots[i] = before[i] - lots(g, sizes[i]);
        if(Boolean.getBoolean("draw")) System.out.println(Lab.draw(core.tileX() - 60, core.tileY() - 40, core.tileX() + 60, core.tileY() + 40, g.plans));
        return s;
    }

    /** -Dland.rare=3 and the like, to try other prices than the ones in the mod */
    static float tried(String name, float usual){
        return Float.parseFloat(System.getProperty("land." + name, usual + ""));
    }

    public static void main(String[] a){
        Land.rare = tried("rare", Land.rare);
        Land.field = tried("field", Land.field);
        Land.bend = tried("bend", Land.bend);
        Land.hop = tried("hop", Land.hop);
        Land.detour = tried("detour", Land.detour);
        int part = a.length > 0 ? Integer.parseInt(a[0]) : 0, of = a.length > 1 ? Integer.parseInt(a[1]) : 1;
        Seq<String> maps = new Seq<>();
        if(a.length > 2) for(int i = 2; i < a.length; i++) maps.add(a[i]);
        else for(String d : new String[]{"default", "serpulo"}) for(var f : new arc.files.Fi(System.getProperty("mc.maps") + "/" + d).seq().sort(f -> f.name().hashCode())) maps.add(d + "/" + f.nameWithoutExtension());
        Sum[] all = {new Sum(), new Sum()};
        for(int m = 0; m < maps.size; m++) if(m % of == part){
            String n = maps.get(m);
            try{
                Lab.boot();
                //the ore of some maps is laid out by chance
                arc.math.Mathf.rand.setSeed(7);
                Lab.load(n);
                if(player.team().core() == null) continue;
                Seq<Place> places = places();
                run(places.size > 2 ? Seq.with(places.first()) : places, true);
                for(int k = 0; k < 2; k++){
                    Sum s = run(places, k == 1);
                    all[k].add(s);
                    System.out.println((k == 0 ? "old " : "new ") + n + " " + world.width() + "x" + world.height() + ": " + s);
                }
            }catch(Throwable e){
                System.out.println("skip " + n + ": " + e);
            }
        }
        System.out.println("SUM old " + all[0] + "\nSUM new " + all[1]);
        System.exit(0);
    }
}
