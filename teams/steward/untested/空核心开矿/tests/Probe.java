package claudectl;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.distribution.*;
import static mindustry.Vars.*;
public class Probe{
    public static void main(String[] a) throws Exception{
        Rig.main(a, o -> {
            Rig.open(o);
            var core = player.team().core();
            System.out.println(o.get("map") + " " + world.width() + "x" + world.height() + " core " + core.block.name + " cap " + core.storageCapacity + " at " + core.tile.x + "," + core.tile.y + " unit " + player.unit().type.name + " build " + player.unit().type.buildSpeed + "*" + state.rules.buildSpeed(player.team()) + " costmul " + state.rules.buildCostMultiplier + " mine " + player.unit().type.mineSpeed + " tier " + player.unit().type.mineTier + " mr " + player.unit().type.mineRange + " br " + player.unit().type.buildRange + " unitMine " + state.rules.unitMineSpeed(player.team()) + " env " + state.rules.env + " planet " + state.rules.planet + " sector " + state.rules.sector);
            if(o.containsKey("blocks")) for(Block b : content.blocks()) if((b instanceof Drill || b instanceof Conveyor || b instanceof ItemBridge || b instanceof Junction || b instanceof Pump || b instanceof BeamDrill) && b.requirements.length > 0){
                StringBuilder s = new StringBuilder(); for(ItemStack q : b.requirements) s.append(q.item.name + q.amount + " ");
                System.out.println("  " + b.name + " size " + b.size + " time " + b.buildTime + " " + s + " av " + Plan.available(b) + (b instanceof Conveyor c ? " " + c.displayedSpeed + " " + c.speed : "") + (b instanceof Drill d ? " cu/min per tile " + 3600f / d.getDrillTime(mindustry.content.Items.copper) + " cap " + d.itemCapacity + " warm " + d.warmupSpeed + " boost " + d.liquidBoostIntensity : ""));
            }
            for(Item i : content.items()){
                if(!indexer.hasOre(i)) continue;
                Tile t = indexer.findClosestOre(core.x, core.y, i);
                int n28 = 0, n40 = 0, n60 = 0;
                for(Tile q : world.tiles) if(q.block() == mindustry.content.Blocks.air && q.drop() == i){ float d = q.dst(core) / 8f; if(d < 28) n28++; if(d < 40) n40++; if(d < 60) n60++; }
                System.out.println("    " + i.name + " low " + i.lowPriority + " hard " + i.hardness + " cost " + i.cost + " base " + Book.base(i) + " closest " + (t == null ? "-" : (int)(t.dst(core) / 8) + "") + " tiles<28 " + n28 + " <40 " + n40 + " <60 " + n60);
            }
        });
    }
}
