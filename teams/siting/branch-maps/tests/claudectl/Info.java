package claudectl;
import mindustry.content.*;
import static mindustry.Vars.*;
public class Info{
    public static void main(String[] a) throws Exception{
        Lab.boot();
        System.out.println(Lab.open(a[0], a[0].contains("/real/")));
        var r = state.rules;
        System.out.println("team " + player.team() + " core " + player.team().core() + " infinite " + r.infiniteResources + " editor " + r.editor + " planet " + r.planet + " sector " + r.sector + " banned " + r.bannedBlocks + " cores " + player.team().cores().size + " fog " + r.fog + " " + r.staticFog + " limit " + r.limitMapArea + " cost " + r.buildCostMultiplier + " polygon " + r.polygonCoreProtection + " range " + r.placeRangeCheck + " attack " + r.attackMode);
        for(var b : new mindustry.world.Block[]{Blocks.conveyor, Blocks.titaniumConveyor, Blocks.plastaniumCompressor, Blocks.unloader, Blocks.phaseWeaver}) System.out.println(b.name + " " + Plan.available(b));
        System.out.println(player.team().core().items);
        System.exit(0);
    }
}
