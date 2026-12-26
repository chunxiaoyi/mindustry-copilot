package claudectl;

import arc.math.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * A corner of the core that is kept free from the start for a container and the unloaders round it. By the time the store is
 * full enough to feed the guns, belts that come in lie on every side of the core, and nothing can be taken out any more.
 * The container touches the core with one tile only, so that costs a single way in.
 */
final class Depot{
    static final boolean on = !Boolean.getBoolean("claudectl.nodepot");
    /** the one that asks is who it is kept for */
    static boolean open;
    private static Object map;
    private static int core = -1;
    /** lower left of the container, and the ground that is kept, ends included; -1 when no corner is free */
    static int x = -1, y = -1;
    private static int x0, y0, x1, y1;

    private Depot(){
    }

    static void look(){
        CoreBuild c = player.team().core();
        if(!on || c == null || map == world.tiles && core == c.pos()) return;
        map = world.tiles;
        core = c.pos();
        x = -1;
        int l = Plan.lo(c.block, c.tile.x), r = Plan.hi(c.block, c.tile.x), d = Plan.lo(c.block, c.tile.y), u = Plan.hi(c.block, c.tile.y);
        Tile from = spawner.getSpawns().isEmpty() ? null : spawner.getSpawns().min(t -> t.dst2(c));
        float best = 0;
        for(int sx = -1; sx <= 1; sx += 2) for(int sy = -1; sy <= 1; sy += 2) for(int side = 0; side < 2; side++){
            //beside the core at its corner and past it, or above it and past it
            int ax = sx > 0 ? side == 0 ? r + 1 : r : side == 0 ? l - 4 : l - 3, ay = sy > 0 ? side == 0 ? u : u + 1 : side == 0 ? d - 3 : d - 4;
            int bx = sx > 0 ? ax : ax + 2, by = sy > 0 ? ay : ay + 2;
            float v = 10;
            for(int tx = ax; tx < ax + 4; tx++) for(int ty = ay; ty < ay + 4; ty++){
                Tile t = world.tile(tx, ty);
                boolean box = tx >= bx && tx < bx + 2 && ty >= by && ty < by + 2, can = t != null && t.build == null && !t.solid() && t.floor().placeableOn && !t.floor().isDeep();
                if(!can && box) v = -99;
                else if(!can) v -= 1.2f;
                else if(t.overlay().itemDrop != null) v -= 0.7f;
            }
            if(from != null) v += 2f * Mathf.clamp(((ax + 1.5f - c.tile.x) * (from.x - c.tile.x) + (ay + 1.5f - c.tile.y) * (from.y - c.tile.y)) / Math.max(1f, Mathf.dst(from.x, from.y, c.tile.x, c.tile.y) * 4f), -1f, 1f);
            if(v <= best) continue;
            best = v;
            x = bx;
            y = by;
            x0 = ax;
            y0 = ay;
            x1 = ax + 3;
            y1 = ay + 3;
        }
    }

    static boolean holds(int tx, int ty){
        if(!on || open) return false;
        look();
        return x >= 0 && tx >= x0 && tx <= x1 && ty >= y0 && ty <= y1;
    }

    /** Whether that is the container the ground is kept for. */
    static boolean meant(Block b, int tx, int ty){
        return on && b == Blocks.container && x >= 0 && Plan.lo(b, tx) == x && Plan.lo(b, ty) == y;
    }

    static boolean stands(){
        Building b = x < 0 ? null : world.build(x, y);
        return b instanceof StorageBlock.StorageBuild s && s.linkedCore != null;
    }

    /** The order for the container, null when it stands, can't be paid or has no place. */
    static @Nullable String wanted(CoreBuild c){
        if(!on) return null;
        look();
        if(x < 0 || stands() || Plan.available(Blocks.container) != null || Plan.available(Blocks.unloader) != null) return null;
        if(!state.rules.infiniteResources && (!Plan.pays(Blocks.container, 1) || c.items.get(Items.titanium) < 200 * state.rules.buildCostMultiplier)) return null;
        return "build container " + (x + (Blocks.container.size - 1) / 2) + "," + (y + (Blocks.container.size - 1) / 2);
    }
}
