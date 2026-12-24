package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** How much gets into a plastanium line over one or two starts, by what brings it. */
public class LoadRate{
    static Seq<BuildPlan> l;
    /** a store with an unloader and a way of n tiles that ends at x,y moving towards d; kind b belt, r bridge at the end, R bridges only */
    static void feed(int x, int y, int d, char kind){
        int bx = Geometry.d4x(d), by = Geometry.d4y(d), n = 8;
        if(kind == 'b') for(int i = 0; i < n; i++) l.add(new BuildPlan(x - bx * i, y - by * i, d, Blocks.titaniumConveyor));
        else if(kind == 'r'){
            l.add(new BuildPlan(x, y, 0, Blocks.itemBridge));
            l.add(new BuildPlan(x - bx * 3, y - by * 3, 0, Blocks.itemBridge, new Point2(bx * 3, by * 3)));
            for(int i = 4; i < n; i++) l.add(new BuildPlan(x - bx * i, y - by * i, d, Blocks.titaniumConveyor));
        }else{
            l.add(new BuildPlan(x, y, 0, Blocks.itemBridge));
            l.add(new BuildPlan(x - bx * 3, y - by * 3, 0, Blocks.itemBridge, new Point2(bx * 3, by * 3)));
            l.add(new BuildPlan(x - bx * 6, y - by * 6, 0, Blocks.itemBridge, new Point2(bx * 3, by * 3)));
            n = 7;
        }
        l.add(new BuildPlan(x - bx * n, y - by * n, 0, Blocks.unloader, Items.coal));
        l.add(new BuildPlan(x - bx * (n + 2), y - by * (n + 2), 0, Blocks.vault));
    }
    static void go(String name, Runnable r){
        Lab.blank(120, 60);
        l = new Seq<>();
        r.run();
        Lab.put(l);
        Seq<Building> v = new Seq<>();
        for(BuildPlan p : l) if(p.block == Blocks.vault) v.add(world.build(p.x, p.y));
        int got = 0;
        for(int i = 0; i < 90; i++){
            for(Building b : v) b.items.set(Items.coal, 1000);
            world.build(66, 30).items.clear();
            Lab.run(1);
            if(i >= 30) got += world.build(66, 30).items.total();
        }
        System.out.println(String.format("start %-30s %.2f/s", name, got / 60f));
    }
    static void line(int from){
        for(int x = from; x < 64; x++) l.add(new BuildPlan(x, 30, 0, Blocks.plastaniumConveyor));
        l.add(new BuildPlan(66, 30, 0, Blocks.router.size == 1 ? Blocks.vault : Blocks.vault));
        l.add(new BuildPlan(64, 30, 0, Blocks.plastaniumConveyor));
    }
    /** the same from an endless source, a full belt */
    static void full(int x, int y, int d){
        for(int i = 0; i < 9; i++) l.add(new BuildPlan(x - Geometry.d4x(d) * i, y - Geometry.d4y(d) * i, i == 8 ? 0 : d, i == 8 ? Blocks.itemSource : Blocks.titaniumConveyor, i == 8 ? Items.coal : null));
    }
    /** starts t above, b below, k behind the first piece, each with so many belts */
    static void three(int t, int b, int k){
        go(t + " above, " + b + " below, " + k + " behind", () -> {
            line(50);
            if(t > 0) l.add(new BuildPlan(50, 31, 3, Blocks.plastaniumConveyor));
            if(b > 0) l.add(new BuildPlan(50, 29, 1, Blocks.plastaniumConveyor));
            if(k > 0) l.add(new BuildPlan(49, 30, 0, Blocks.plastaniumConveyor));
            if(t > 0) full(50, 32, 3);
            if(t > 1) full(51, 31, 2);
            if(b > 0) full(50, 28, 1);
            if(b > 1) full(51, 29, 2);
            if(k > 0) full(48, 30, 0);
        });
    }
    static void out(String k){
        Lab.blank(120, 60);
        l = new Seq<>();
        for(int x = 50; x < 65; x++) l.add(new BuildPlan(x, 30, 0, Blocks.plastaniumConveyor));
        l.add(new BuildPlan(50, 31, 3, Blocks.plastaniumConveyor));
        l.add(new BuildPlan(50, 29, 1, Blocks.plastaniumConveyor));
        full(50, 32, 3); full(50, 28, 1); full(51, 31, 2); full(51, 29, 2); full(49, 31, 0); full(49, 29, 0);
        Seq<Point2> v = new Seq<>();
        for(int i = 0; i < k.length(); i++){
            int d = i, x = 64, y = 30, bx = Geometry.d4x(d == 2 ? 3 : d), by = Geometry.d4y(d == 2 ? 3 : d), dd = d == 2 ? 3 : d;
            for(int n = 1; n <= 8; n++) if(k.charAt(i) == 'b') l.add(new BuildPlan(x + bx * n, y + by * n, dd, Blocks.titaniumConveyor));
                else if(n % 3 == 1) l.add(new BuildPlan(x + bx * n, y + by * n, 0, Blocks.itemBridge, n < 7 ? new Point2(bx * 3, by * 3) : null));
                else if(n == 8) l.add(new BuildPlan(x + bx * n, y + by * n, dd, Blocks.titaniumConveyor));
            l.add(new BuildPlan(x + bx * 10, y + by * 10, 0, Blocks.vault));
            v.add(new Point2(x + bx * 10, y + by * 10));
        }
        l.sort(p -> p.block == Blocks.itemBridge && p.config == null ? 0 : 1);
        Lab.put(l);
        int got = 0;
        for(int i = 0; i < 90; i++){
            for(Point2 q : v) world.build(q.x, q.y).items.clear();
            Lab.run(1);
            if(i >= 30) for(Point2 q : v) got += world.build(q.x, q.y).items.total();
        }
        System.out.println(String.format("start end over %s %.2f/s", k, got / 60f));
    }
    public static void main(String[] a){
        Lab.boot();
        for(int[] n : new int[][]{{1, 0, 0}, {2, 0, 0}, {1, 1, 0}, {2, 1, 0}, {2, 2, 0}, {1, 1, 1}, {2, 1, 1}, {2, 2, 1}}) three(n[0], n[1], n[2]);
        //the other end: so many belts away from the last piece, b belts, r bridges right away
        for(String k : new String[]{"b", "r", "bb", "br", "rr", "bbb", "rrr"}) out(k);
        if(a.length > 0) System.exit(0);
        for(String k : new String[]{"b", "r", "R", "bb", "br", "rr", "RR", "bbb"}){
            go("one start " + k, () -> { line(50); feed(49, 30, 0, k.charAt(0)); if(k.length() > 1) feed(50, 31, 3, k.charAt(1)); if(k.length() > 2) feed(50, 29, 1, k.charAt(2)); });
            go("two starts, each " + k, () -> {
                line(50);
                l.add(new BuildPlan(50, 31, 3, Blocks.plastaniumConveyor));
                l.add(new BuildPlan(50, 29, 1, Blocks.plastaniumConveyor));
                feed(50, 32, 3, k.charAt(0)); feed(50, 28, 1, k.charAt(0));
                if(k.length() > 1){ feed(49, 31, 0, k.charAt(1)); feed(51, 29, 2, k.charAt(1)); }
                if(k.length() > 2){ feed(51, 31, 2, k.charAt(2)); feed(49, 29, 0, k.charAt(2)); }
            });
        }
        System.exit(0);
    }
}
