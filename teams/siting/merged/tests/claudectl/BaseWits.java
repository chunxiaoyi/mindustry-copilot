package claudectl;
import mindustry.gen.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.storage.*;
import static mindustry.Vars.*;
/** BaseWits: processors of the real base that hold a lock on unloaders without an item, and what those do now */
public class BaseWits{
    public static void main(String[] a) throws Exception{
        Lab.load("serpulo/littoralShipyard");
        Base.put((System.getProperty("mc.real", "build/real12") + "/base.tsv"));
        for(Building b : player.team().data().buildings) if(b instanceof LogicBlock.LogicBuild l) System.out.println(l + " links " + l.links.size + " code " + l.code.length());
        System.exit(0);
    }
}
