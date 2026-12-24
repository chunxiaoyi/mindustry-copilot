package exam.scenes;

import exam.*;
import mindustry.content.*;

/** Everything is in sight: a container of coal, unloaders on both sides, a press on one of them, belts to the core. A second press fits on the other side. A pneumatic drill's worth of graphite is asked for. */
public class SalvoStore extends Making{
    @Override void plan(Exam e){
        machine = Blocks.graphitePress; wanted = Blocks.pneumaticDrill; product = Items.graphite; scarce = Items.copper;
        rest.put(Items.lead, 200);
        e.put(Blocks.container, 25, 20, 0).items.set(Items.coal, 60);
        e.put(Blocks.unloader, 25, 22, 0); e.put(Blocks.unloader, 25, 19, 0);
        ax = 25; ay = 23; bx = 25; by = 17;
        e.put(machine, ax, ay, 0);
        for(int x = 27; x < 39; x++) e.put(Blocks.conveyor, x, 20, 0);
        for(int y = 24; y > 20; y--) e.put(Blocks.conveyor, 27, y, 3);
        for(int y = 17; y < 20; y++) e.put(Blocks.conveyor, 27, y, 1);
    }
}
