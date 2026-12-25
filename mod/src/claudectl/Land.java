//选址走线
package claudectl;

import arc.*;
import arc.math.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * What it costs the others, and ourselves later, when a line lies on a tile. Two things make a tile dear: what can be
 * won there (ore, vents, heat, oil, scarce sand), and how much room for a factory is lost when something cuts through
 * right there. The second is told by how far it is to the next thing in the way: along a wall or along a belt that
 * lies already a line takes a strip, through the middle it takes the field. So lines come together by themselves, and
 * the first one that has to go through a field opens the way for those that follow.
 *
 * Prices are in belt tiles. None is so high that a line goes far out of its way: what a way may cost more than the
 * short one is bounded by the price of the short one.
 */
public class Land{
    /** off: the prices from before, for tests that compare */
    static boolean on = true;
    /** price of a tile of the scarcest ground */
    static float rare = 4f;
    /** price of a tile in the middle of a field with room for a factory */
    static float field = 0.7f;
    /** tiles to the next obstacle from where on a field counts as whole, and up to where nothing gets lost */
    static final int far = 8, strip = 2;
    /** a turn, so that lines don't follow every dent of a wall */
    static float bend = 1.2f;
    /** what a bridge costs on top, or lines would hop from one dear tile to the next */
    static float hop = 1.5f;
    /** a line may get this much longer than the shortest one, and a few tiles on top */
    static float detour = 1.4f;
    static final int slack = 6;
    /** the tiles right around a core belong to everybody who brings something, a line that isn't for it stays off them */
    static float ring = 1.5f;
    static final int around = 3;

    private static float[] worth;
    private static Object worthOf;

    final Grid g;
    final int w, h;
    /** tiles to the next obstacle in any direction, up to far */
    final byte[] room;
    /** what somebody said a tile is worth, on top, like the rent of the planner */
    final @Nullable float[] more;
    private final float[] won;
    private final boolean[] near;

    Land(Grid g, @Nullable float[] more){
        this.g = g;
        w = g.w;
        h = g.h;
        room = new byte[w * h];
        this.more = more;
        won = resources();
        near = new boolean[w * h];
        for(Building c : player.team().cores()) for(int x = c.tileX() - reach(c); x <= c.tileX() + reach(c); x++) for(int y = c.tileY() - reach(c); y <= c.tileY() + reach(c); y++) if(g.in(x, y)) near[x + y * w] = true;
        measure(0, 0, w - 1, h - 1);
    }

    Land(Grid g, Land o){
        this.g = g;
        w = o.w;
        h = o.h;
        room = o.room.clone();
        more = o.more;
        won = o.won;
        near = o.near;
    }

    private static int reach(Building c){
        return c.block.size / 2 + around;
    }

    /** What a line pays for this tile besides its length. */
    float price(int i){
        return won[i] + cut(i);
    }

    /** The part of the price that is for room lost, a bridge over the tile takes that too. */
    float cut(int i){
        int r = room[i];
        return (r > strip ? field * (r - strip) / (far - strip) : 0f) + (near[i] ? ring : 0f) + (more != null ? more[i] : 0f);
    }

    /** Something was put there: the ground around it has less room now. */
    void changed(int x0, int y0, int x1, int y1){
        measure(Math.max(0, x0 - far), Math.max(0, y0 - far), Math.min(w - 1, x1 + far), Math.min(h - 1, y1 + far));
    }

    private boolean open(int x, int y){
        int i = x + y * w;
        return g.block[i] == null && (g.ground[i] & (Grid.wall | Grid.deep)) == 0;
    }

    /** Distance to the next thing in the way, a diagonal step counts one. What lies outside the window is right already or far enough. */
    private void measure(int x0, int y0, int x1, int y1){
        for(int y = y0; y <= y1; y++) for(int x = x0; x <= x1; x++){
            int i = x + y * w;
            if(!open(x, y)){
                room[i] = 0;
                continue;
            }
            int m = far;
            if(x == 0 || y == 0 || x == w - 1) m = 1;
            else m = Math.min(m, 1 + Math.min(Math.min(room[i - 1], room[i - w]), Math.min(room[i - w - 1], room[i - w + 1])));
            room[i] = (byte)m;
        }
        for(int y = y1; y >= y0; y--) for(int x = x1; x >= x0; x--){
            int i = x + y * w, m = room[i];
            if(m <= 1) continue;
            if(y == h - 1) m = 1;
            else m = Math.min(m, 1 + Math.min(Math.min(room[i + 1], room[i + w]), Math.min(room[i + w - 1], room[i + w + 1])));
            room[i] = (byte)m;
        }
    }

    // ---- what can be won on a tile ----

    private static final Attribute[] kinds = {Attribute.heat, Attribute.steam, Attribute.oil};

    static{
        //a map of the same size gets the same object back
        Events.on(WorldLoadEvent.class, e -> worth = null);
    }

    /** Kinds of ground by what they give. The fewer tiles of a kind a map has, the dearer each. */
    static float[] resources(){
        int w = world.width(), h = world.height();
        if(worth != null && worthOf == world.tiles && worth.length == w * h) return worth;
        long[] has = new long[w * h];
        int[] count = new int[64];
        for(int i = 0; i < w * h; i++){
            long m = has[i] = gives(world.tiles.geti(i));
            for(; m != 0; m &= m - 1) count[Long.numberOfTrailingZeros(m)]++;
        }
        float[] v = new float[w * h];
        for(int y = 0; y < h; y++) for(int x = 0; x < w; x++){
            float top = 0;
            for(long m = has[x + y * w]; m != 0; m &= m - 1){
                long bit = m & -m;
                //a tile or two alone feed no drill
                int same = 0;
                for(int ny = Math.max(0, y - 1); ny <= Math.min(h - 1, y + 1); ny++) for(int nx = Math.max(0, x - 1); nx <= Math.min(w - 1, x + 1); nx++) if((has[nx + ny * w] & bit) != 0) same++;
                top = Math.max(top, Math.min(1f, same / 5f) * Math.min(1f, Mathf.sqrt(200f / count[Long.numberOfTrailingZeros(bit)])));
            }
            v[x + y * w] = top * rare;
        }
        worthOf = world.tiles;
        return worth = v;
    }

    /** What a tile gives, a bit for every kind: items first, liquids after them, then what machines draw from the ground. */
    private static long gives(Tile t){
        Floor f = t.floor();
        if(!f.placeableOn || f.isDeep()) return 0;
        long m = 0;
        Item i = t.overlay().itemDrop != null ? t.overlay().itemDrop : f.itemDrop;
        if(i != null && i.id < 40) m |= 1L << i.id;
        if(f.liquidDrop != null && f.liquidDrop.id < 20) m |= 1L << 40 + f.liquidDrop.id;
        for(int k = 0; k < kinds.length; k++) if(f.attributes.get(kinds[k]) > 0.2f) m |= 1L << 60 + k;
        return m;
    }
}
