package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.*;
import static mindustry.Vars.*;
/** What different pieces of a line let through, per second. */
public class LineRate{
    static Block belt;
    static Seq<BuildPlan> l;
    static int x, y;

    static void belt(int n){ for(int i = 0; i < n; i++) l.add(new BuildPlan(x++, y, 0, belt)); }
    static void hop(int d){ l.add(new BuildPlan(x, y, 0, Blocks.itemBridge, new Point2(d, 0))); x += d; }
    static void end(){ l.add(new BuildPlan(x++, y, 0, Blocks.itemBridge)); }

    static void go(String name, Runnable r){
        Lab.blank(120, 60);
        l = new Seq<>();
        x = 22; y = 30;
        l.add(new BuildPlan(20 - 1, y, 0, Blocks.vault));
        l.add(new BuildPlan(21, y, 0, Blocks.unloader, Items.titanium));
        r.run();
        l.add(new BuildPlan(x + 1, y, 0, Blocks.vault));
        Lab.put(l);
        world.build(19, 30).items.set(Items.titanium, 1000);
        Building v = world.build(x + 1, y);
        for(int i = 0; i < 30; i++){ Lab.run(1); world.build(19, 30).items.set(Items.titanium, 1000); }
        int got = 0;
        for(int i = 0; i < 60; i++){ v.items.clear(); Lab.run(1); got += v.items.total(); world.build(19, 30).items.set(Items.titanium, 1000); }
        System.out.println(String.format("%-20s %-40s %.2f/s", belt.name, name, got / 60f));
    }

    public static void main(String[] a) throws Exception{
        Lab.boot();
        for(Block b : new Block[]{Blocks.conveyor, Blocks.titaniumConveyor}){
            belt = b;
            go("straight", () -> belt(12));
            go("first piece turned", () -> { l.add(new BuildPlan(x, y, 1, belt)); y++; l.add(new BuildPlan(x, y, 0, belt)); x++; belt(8); });
            go("one bridge of 4", () -> { belt(3); hop(3); end(); belt(4); });
            go("three bridges in a row", () -> { belt(3); hop(3); hop(3); hop(3); end(); belt(4); });
            go("bridge right at the unloader", () -> { hop(3); end(); belt(4); });
            go("bridge, then to the side", () -> { belt(3); hop(3); l.add(new BuildPlan(x, y, 0, Blocks.itemBridge)); y++; l.add(new BuildPlan(x, y, 1, belt)); y++; l.add(new BuildPlan(x, y, 0, belt)); x++; belt(4); });
            go("three separate bridges", () -> { belt(2); hop(3); end(); belt(2); hop(3); end(); belt(2); hop(3); end(); belt(3); });
            go("one bridge over 4", () -> { belt(3); hop(4); end(); belt(4); });
            go("two bridges over 4 in a row, at the unloader", () -> { hop(4); hop(4); end(); belt(4); });
            go("six bridges over 4 in a row", () -> { belt(2); for(int i = 0; i < 6; i++) hop(4); end(); belt(4); });
            go("bridge end, belt, next bridge", () -> { belt(2); hop(4); end(); belt(1); hop(4); end(); belt(4); });
            go("router in the middle", () -> { belt(4); l.add(new BuildPlan(x++, y, 0, Blocks.router)); belt(4); });
            go("four turns", () -> { belt(2); for(int i = 0; i < 2; i++){ l.add(new BuildPlan(x, y, 1, belt)); y++; l.add(new BuildPlan(x, y, 0, belt)); x++; belt(1); l.add(new BuildPlan(x, y, 3, belt)); y--; l.add(new BuildPlan(x, y, 0, belt)); x++; belt(1);} belt(2); });
        }
        System.exit(0);
    }
}
