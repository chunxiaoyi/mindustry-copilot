package rig;
import mindustry.content.*; import mindustry.entities.*; import mindustry.gen.*; import mindustry.world.*;
import static mindustry.Vars.*;
/** does a core full of fuel burn down? */
public class CoreFire{
    public static void main(String[] a) throws Exception{
        Rig.boot("/tmp/cf-" + ProcessHandle.current().pid());
        for(Block b : new Block[]{Blocks.coreShard, Blocks.coreFoundation, Blocks.coreNucleus, Blocks.vault}) for(int mode = 0; mode < 3; mode++){
            Rig.blank(80, 80, Blocks.darksand, 5); Rig.play();
            Building c = Rig.put(b, 40, 40, 0);
            if(b == Blocks.vault) Rig.put(Blocks.coreShard, 10, 10, 0);
            if(mode > 0) c.items.set(Items.coal, b.itemCapacity);
            if(mode > 1){ c.items.set(Items.sporePod, b.itemCapacity); c.items.set(Items.pyratite, b.itemCapacity); }
            float f = c.tile.getFlammability(), h = c.health; int max = 0; String when = "stands";
            Fires.create(c.tile);
            for(int i = 0; i < 60 * 300; i++){ Rig.tick(); if(i % 60 == 0) max = Math.max(max, Main.fires()); if(!c.isValid()){ when = "dead at " + i / 60 + "s"; break; } }
            System.out.println(b.name + " fuel " + mode + " flammability " + f + " max fires " + max + " " + when + " hp " + c.health + "/" + h + " fires left " + Main.fires());
        }
        System.exit(0);
    }
}
