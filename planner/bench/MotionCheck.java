package claudectl;

import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import static mindustry.Vars.*;

/** On a fresh map, build a distant Duo, then ask the same unit to fetch copper for it. */
final class MotionCheck {
    private Unit unit;
    private float x, y, distance, moved;
    private Tile site;
    private Pilot.Errand delivery;
    private int ticks, built = -1, stock;
    boolean passed;

    boolean step(Player actor) {
        ticks++;
        if (actor.dead()) {
            if (ticks > 300 || unit != null) throw new IllegalStateException("missing worker");
            return false;
        }
        var core = actor.team().core();
        if (unit == null) {
            if (state.rules.infiniteResources || core == null) throw new IllegalStateException("need a paying core");
            unit = actor.unit();
            x = unit.x;
            y = unit.y;
            stock = core.items.get(Items.copper);
            float range = Pilot.buildRange(unit);
            float min = Math.max(range, 2 * itemTransferRange) + 12 * tilesize;
            for (Tile tile : world.tiles) {
                float d = tile.dst(x, y);
                if (d < min || d > min + 5 * tilesize || tile.block() != Blocks.air
                        || tile.within(core, itemTransferRange * 2) || Plan.whyNot(Blocks.duo, tile.x, tile.y, 0, null) != null)
                    continue;
                site = tile;
                distance = d / tilesize;
                break;
            }
            if (site == null || stock < 50) throw new IllegalStateException("invalid travel fixture");
            Pilot.waiting.add(new BuildPlan(site.x, site.y, 0, Blocks.duo));
        }
        if (actor.unit() != unit) throw new IllegalStateException("worker changed");
        moved = Math.max(moved, unit.dst(x, y) / tilesize);
        if (site.build instanceof ItemTurretBuild t && t.block == Blocks.duo && t.team == actor.team()) {
            if (delivery == null) {
                built = ticks;
                delivery = Pilot.bring("motion-check", t, Items.copper, 5);
            }
            passed = moved >= 10 && delivery.delivered == 5 && t.totalAmmo > 0
                    && core.items.get(Items.copper) < stock - 5;
        }
        if (!passed && ticks < 2700) return false;
        System.out.printf(java.util.Locale.ROOT,
                "MOTION pass=%s local=%s remote=%s site=%d,%d range=%.1f target=%.1f maxMove=%.1f builtTick=%d ammoCopper=%d spent=%d ticks=%d%n",
                passed, unit.isLocal(), unit.isRemote(), site.x, site.y, Pilot.buildRange(unit)/tilesize, distance,
                moved, built, delivery == null ? 0 : delivery.delivered, stock - core.items.get(Items.copper), ticks);
        return true;
    }
}
