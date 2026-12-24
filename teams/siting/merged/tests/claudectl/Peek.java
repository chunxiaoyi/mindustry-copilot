package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.units.*;

import java.io.*;

import static mindustry.Vars.*;

/** Peek file map core seconds: what the unit blocks of a blueprint hold as time goes by. */
public class Peek{
    public static void main(String[] a) throws Exception{
        Kit.lab = true;
        Lab.load(a[1]);
        Schematic s = Schematics.read(new FileInputStream(a[0]));
        Run12.core(content.block("core-" + a[2]));
        Lab.fill();
        Lab.run(1);
        Plant.Offer o = Plant.plan(s, Plant.parse("edge=ok")).offers.first();
        Lab.build(o.plans.select(b -> !Plant.helper(b.block)));
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        var core = player.team().core();
        for(int t = 0; t < Integer.parseInt(a[3]); t++){
            for(Item i : content.items()) core.items.set(i, core.storageCapacity * 6 / 10);
            Lab.run(1);
            if(t % 10 == 9) for(BuildPlan p : o.plans){
                Building b = world.build(p.x, p.y);
                if(b == null || !(b.block instanceof UnitFactory || b.block instanceof Reconstructor)) continue;
                System.out.println(t + " " + b.block.name + " " + (b.items == null ? "" : b.items) + " payload " + b.getPayload() + " eff " + b.efficiency);
            }
        }
        System.exit(0);
    }
}
