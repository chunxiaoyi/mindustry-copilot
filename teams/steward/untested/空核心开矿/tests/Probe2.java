package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import static mindustry.Vars.*;
/** How much a belt with n drills beside it really brings, drill sort and belt sort given. */
public class Probe2{
    public static void main(String[] a) throws Exception{
        Rig.main(a, o -> {
            Rig.open(o);
            var core = player.team().core();
            int n = Rig.i(o, "n", 6), pads = Rig.i(o, "gap", 0);
            Block belt = content.block(o.get("belt", "conveyor")); Drill d = (Drill)content.block(o.get("drill", "mechanical-drill"));
            int x0 = core.tile.x + core.block.size / 2 + 1, y = core.tile.y, len = n * d.size / 2 + pads + 3;
            for(int x = x0 - 1; x < x0 + len + 3; x++) for(int q = y - 4; q <= y + 4; q++){ Tile t = world.tile(x, q); if(t.build != core){ t.setFloor(Blocks.stone.asFloor()); t.setOverlay(Blocks.oreCopper); if(t.build == null) t.setBlock(Blocks.air); } }
            for(int x = x0; x < x0 + len; x++) world.tile(x, y).setBlock(belt, player.team(), 2);
            for(int k = 0; k < n; k++){ int along = x0 + pads + (k / 2) * d.size + (d.size - 1) / 2; int side = k % 2 == 0 ? y + 1 + (d.size - 1) / 2 : y - 1 - d.size / 2; world.tile(along, side).setBlock(d, player.team(), 0); }
            player.unit().mineTile = null;
            Rig.run(len / 2f + 20); int was = core.items.get(Items.copper); Rig.run(60); int got = core.items.get(Items.copper) - was;
            float want = n * d.size * d.size * 3600f / d.getDrillTime(Items.copper);
            System.out.println(belt.name + " " + n + " " + d.name + " gap " + pads + ": formula " + (int)want + ", came " + got);
        });
    }
}
