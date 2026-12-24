package exam.scenes;

import exam.*;
import mindustry.content.*;

/** A lancer needs silicon, a smelter with two inputs of its own makes it, a second smelter eats the lead the lancer needs. */
public class LancerSmelter extends Making{
    @Override void plan(Exam e){
        machine = Blocks.siliconSmelter; wanted = Blocks.lancer; product = Items.silicon; scarce = Items.lead;
        own.put(Items.coal, 60); own.put(Items.sand, 120);
        rest.put(Items.copper, 600); rest.put(Items.titanium, 200);
        line(e, 22);
        ax = 20; ay = 20; bx = 20; by = 17;
        e.put(machine, ax, ay, 0);
    }
}
