package industry;

import arc.math.geom.Geometry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import mindustry.content.Liquids;
import mindustry.game.Team;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Pump;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;

/** Straight, isolated oil supply. The caller reserves the receiving plant and powers both pumps. */
final class OilIntake {
    static final int MAX_PIPES = 12;

    /** Nominal oil per second on four full oil tiles per powered pump. */
    static double rate(int pumps) {
        var pump = (Pump) rotaryPump;
        return 60f * pump.pumpAmount * pump.size * pump.size * Math.max(0, pumps);
    }

    static List<Site> plan(Team team, Access access, Set<Tile> reserved, Tile inlet, int direction, int pumps) {
        if (inlet == null || direction < 0 || direction > 3 || inlet.nearby(direction) == null ||
                pumps < 1 || pumps > 2 || rotaryPump.size != 2 ||
                !rotaryPump.isPlaceable() || !rotaryPump.unlockedNowHost() ||
                !pulseConduit.isPlaceable() || !pulseConduit.unlockedNowHost()) return null;

        int back = (direction + 2) & 3, left = (direction + 1) & 3, right = (direction + 3) & 3;
        var sites = new ArrayList<Site>(MAX_PIPES + pumps);
        Tile tip = inlet, previous = null;
        Site side = null;
        for (int n = 1; n <= MAX_PIPES && tip != null; n++) {
            if (reserved.contains(tip) || !isolated(tip) ||
                    !Site.free(tip, pulseConduit, direction, team, access)) break;
            sites.add(new Site(tip, pulseConduit, direction));

            // A side pump spans two existing pipe positions, entirely off the axis.
            // The terminal pump starts beyond the tip, so neither can overlap the other.
            if (pumps == 2 && side == null && previous != null) {
                side = pump(team, access, reserved, previous, left, back);
                if (side == null) side = pump(team, access, reserved, previous, right, back);
            }
            if (pumps == 1 || side != null) {
                Site end = pump(team, access, reserved, tip, back, left);
                if (end == null) end = pump(team, access, reserved, tip, back, right);
                if (end != null) {
                    sites.add(end);
                    if (side != null) sites.add(side);
                    return List.copyOf(sites);
                }
            }
            previous = tip;
            tip = tip.nearby(back);
        }
        return null;
    }

    /** A pump covers offsets 1..2 away from the pipe and 0..1 across it. */
    private static Site pump(Team team, Access access, Set<Tile> reserved, Tile pipe, int away, int across) {
        Tile near = pipe.nearby(away);
        if (near == null || near.floor().liquidDrop != Liquids.oil) return null;
        Tile far = near.nearby(Geometry.d4x(away) + Geometry.d4x(across),
                               Geometry.d4y(away) + Geometry.d4y(across));
        if (far == null) return null;
        int x = Math.min(near.x, far.x), y = Math.min(near.y, far.y);
        for (int i = x; i < x + 2; i++) for (int j = y; j < y + 2; j++) {
            Tile cell = world.tile(i, j);
            if (cell.floor().liquidDrop != Liquids.oil || cell.floor().liquidMultiplier < 1 ||
                    reserved.contains(cell) || !isolated(cell)) return null;
        }
        Tile anchor = world.tile(x, y);
        return Site.free(anchor, rotaryPump, 0, team, access) ? new Site(anchor, rotaryPump, 0) : null;
    }

    private static boolean isolated(Tile cell) {
        // Construction checks the perimeter of the entire order, including
        // the pump and pipe. A neighbouring pole can invalidate the site
        // even though it cannot exchange oil.
        for (int d = 0; d < 4; d++) {
            Tile other = cell.nearby(d);
            if (other != null && (other.build!=null || liquid(other.block())))
                return false;
        }
        return true;
    }

    private static boolean liquid(Block block) {
        return block != null && (block.hasLiquids || block.outputsLiquid);
    }
}
