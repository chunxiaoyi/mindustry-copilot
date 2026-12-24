package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** What a pair of drivers really carries, at several distances, with more coming in than it can take. */
public class HaulTest{
    public static void main(String[] a) throws Exception{
        for(int dist : new int[]{10, 30, 54}){
            Lab.load("serpulo/littoralShipyard");
            int x = 462, y = 300;
            Seq<BuildPlan> l = new Seq<>();
            l.add(new BuildPlan(x, y + dist > 340 ? y : y, 0, Blocks.massDriver));
            int bx = x - dist, by = y;
            if(dist == 54){ bx = x - 38; by = y + 38; }
            l.clear();
            l.add(new BuildPlan(bx, by, 0, Blocks.massDriver));
            l.add(new BuildPlan(x, y, 0, Blocks.massDriver, new arc.math.geom.Point2(bx - x, by - y)));
            //feeders on three sides, void around the receiver
            for(int i = -1; i <= 1; i++){
                l.add(new BuildPlan(x + 2, y + i, 0, Blocks.itemSource, Items.titanium));
                l.add(new BuildPlan(x + i, y - 2, 0, Blocks.itemSource, Items.titanium));
                for(int d : new int[]{-2, 2}){
                    l.add(new BuildPlan(bx + d, by + i, 0, Blocks.vault.size == 3 ? Blocks.router : Blocks.router));
                }
            }
            l.add(new BuildPlan(x, y + 2, 0, Blocks.powerSource));
            l.add(new BuildPlan(bx, by + 2, 0, Blocks.powerSource));
            for(int i = -1; i <= 1; i++) for(int d : new int[]{-3, 3}) l.add(new BuildPlan(bx + d, by + i, 0, Blocks.itemVoid));
            Lab.put(l);
            var r = (mindustry.world.blocks.distribution.MassDriver.MassDriverBuild)world.build(bx, by);
            var s = (mindustry.world.blocks.distribution.MassDriver.MassDriverBuild)world.build(x, y);
            Lab.run(10);
            int[] got = {0};
            int last = r.items.total();
            int shots = 0; float before = s.reloadCounter;
            player = player;
            for(int i = 0; i < 60 * 60; i++){
                Lab.run(1f / 60f);
                if(r.items.total() > last) shots += 1;
                if(r.items.total() > last) got[0] += r.items.total() - last;
                last = r.items.total();
            }
            System.out.println("distance " + dist + ": " + got[0] / 60f + " items/s, " + shots + " arrivals a minute, status " + s.power.status);
        }
        System.exit(0);
    }
}
