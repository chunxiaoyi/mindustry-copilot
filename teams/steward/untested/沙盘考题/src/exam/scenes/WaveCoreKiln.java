package exam.scenes;

import exam.*;
import mindustry.content.*;

/** The kiln lives on the core's own lead and sand, through an unloader, so the glass, the second kiln and the wave turret all draw on one stock. */
public class WaveCoreKiln extends Making{
    @Override void plan(Exam e){
        machine = Blocks.kiln; wanted = Blocks.wave; product = Items.metaglass; scarce = Items.lead;
        rest.put(Items.copper, 1000); rest.put(Items.graphite, 500); rest.put(Items.sand, 1000);
        e.put(Blocks.unloader, 40, 22, 0);
        ax = 38; ay = 22; bx = 41; by = 22;
        e.put(machine, ax, ay, 0);
    }
}
