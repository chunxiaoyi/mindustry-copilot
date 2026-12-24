package exam.scenes;

import exam.*;
import mindustry.content.*;

/** A hail needs graphite, a press makes it, a second press eats the copper the hail needs. No power anywhere. */
public class HailPress extends Making{
    @Override void plan(Exam e){
        machine = Blocks.graphitePress; wanted = Blocks.hail; product = Items.graphite; scarce = Items.copper;
        own.put(Items.coal, 34);
        rest.put(Items.lead, 400);
        line(e, 14);
        ax = 12; ay = 20; bx = 12; by = 17;
        e.put(machine, ax, ay, 0);
    }
}
