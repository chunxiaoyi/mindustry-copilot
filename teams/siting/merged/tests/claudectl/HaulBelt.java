package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** What arrives at the end of a belt that goes over 0, 2, 3 or 4 mass drivers, per second. */
public class HaulBelt{
    public static void main(String[] a) throws Exception{
        Lab.boot();
        for(var belt : new mindustry.world.Block[]{Blocks.conveyor, Blocks.titaniumConveyor}) for(int n : new int[]{0, 2, 3, 4}){
            Lab.blank(260, 60);
            int x = 20, y = 30;
            Seq<BuildPlan> l = new Seq<>();
            l.add(new BuildPlan(x - 1, y, 0, Blocks.itemSource, Items.titanium));
            for(int i = 0; i < 8; i++) l.add(new BuildPlan(x + i, y, 0, belt));
            x += 9;
            for(int k = 0; k < n; k++){
                l.add(new BuildPlan(x + k * 50, y, 0, Blocks.massDriver, k < n - 1 ? new Point2(50, 0) : null));
                l.add(new BuildPlan(x + k * 50, y + 2, 0, Blocks.powerSource));
            }
            x = n == 0 ? x - 1 : x + (n - 1) * 50 + 2;
            for(int i = 0; i < 8; i++) l.add(new BuildPlan(x + i, y, 0, belt));
            l.add(new BuildPlan(x + 9, y, 0, Blocks.vault));
            Lab.put(l);
            Lab.run(90);
            Building v = world.build(x + 9, y);
            v.items.clear();
            Lab.run(60);
            System.out.println(belt.name + " over " + n + " drivers: " + v.items.total() / 60f + "/s");
        }
        System.exit(0);
    }
}
