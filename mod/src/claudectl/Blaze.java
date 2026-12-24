package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** What burns and what would burn, read from the game as it stands. Knows no factory by name: only what is stored where. */
public class Blaze{
    /** Fire gets across a gap that is narrower than this many tiles (measured: 4 empty tiles held back half of the fires, 5 most of them). */
    static final int JUMP = 5;
    /** a building holds this much: fire on it spreads to the next tile by itself (FireComp) */
    static final float HOT = 1f;

    /** Whether there can be fire at all here: switched on in the rules and air to burn in. */
    static boolean possible(){
        return state.rules.fire && state.rules.hasEnv(Env.oxygen);
    }

    /**
     * On a server the client never hears that a fire went out, and sometimes drops one too early; but every fire that is
     * alive there comes with each snapshot, five times a second.
     */
    static boolean burns(@Nullable Fire f){
        return f != null && f.tile != null && (net.client() ? Time.timeSinceMillis(f.lastUpdated()) < 350 : f.isAdded() && f.time < f.lifetime);
    }

    static boolean burns(int x, int y){
        return x >= 0 && y >= 0 && x < world.width() && y < world.height() && burns(world.tiles.getFire(x + y * world.width()));
    }

    /** All burning tiles as x + y * width. Fires are in the list of synced things, which is a lot shorter than a big map has tiles. */
    static IntSeq tiles(){
        IntSeq l = new IntSeq();
        Groups.sync.each(e -> {
            if(e instanceof Fire f && burns(f)) l.add(f.tile.array());
        });
        return l;
    }

    /** The game's own measure of how well a building burns: from what it holds right now. */
    static float heat(Building b){
        return b.items == null && b.liquids == null ? 0f : b.tile.getFlammability();
    }

    /** Belts, pipes and bridges: fire creeps along them, but they are not worth a turret of their own. */
    static boolean carrier(Block b){
        return b.size == 1 && (b.group == BlockGroup.transportation || b.group == BlockGroup.liquids) || b.underBullets;
    }

    static boolean core(Building b){
        return b instanceof CoreBlock.CoreBuild || b instanceof StorageBlock.StorageBuild s && s.linkedCore != null;
    }

    /** What feeds it, the most first: "spore-pod, coal". */
    static String fuel(Seq<Building> l){
        ObjectFloatMap<String> sum = new ObjectFloatMap<>();
        for(Building b : l){
            Slice.breathe();
            if(b.items != null) for(Item i : content.items()) if(i.flammability > 0f && b.items.get(i) > 0) sum.increment(i.name, 0, i.flammability * Math.min(b.items.get(i), b.block.itemCapacity));
            if(b.liquids != null) for(Liquid q : content.liquids()) if(q.flammability > 0f && b.liquids.get(q) > 0.5f) sum.increment(q.name, 0, q.flammability * b.liquids.get(q) / 1.6f);
        }
        Seq<String> names = sum.keys().toSeq();
        names.sort(n -> -sum.get(n, 0));
        names.truncate(3);
        return names.isEmpty() ? "nothing that burns by itself" : names.toString(", ");
    }

    /** Kinds of buildings with their number, the most frequent first. */
    static String kinds(Seq<Building> l){
        ObjectIntMap<String> n = new ObjectIntMap<>();
        for(Building b : l) n.increment(b.block.name);
        Seq<String> k = n.keys().toSeq();
        k.sort(s -> -n.get(s));
        k.truncate(3);
        return k.map(s -> n.get(s) + " " + s).toString(", ");
    }

    /** Puts things that are closer together than gap into one group. at gives x + y * width of each. */
    static Seq<IntSeq> groups(IntSeq at, int gap){
        int w = world.width();
        IntMap<IntSeq> cells = new IntMap<>();
        for(int i = 0; i < at.size; i++) cells.get(at.get(i) % w / gap + at.get(i) / w / gap * 10000, IntSeq::new).add(i);
        Seq<IntSeq> all = new Seq<>();
        boolean[] seen = new boolean[at.size];
        for(int i = 0; i < at.size; i++){
            Slice.breathe();
            if(seen[i]) continue;
            IntSeq g = new IntSeq(), open = IntSeq.with(i);
            seen[i] = true;
            while(!open.isEmpty()){
                int k = open.pop(), p = at.get(k), x = p % w, y = p / w;
                g.add(p);
                for(int cx = x / gap - 1; cx <= x / gap + 1; cx++) for(int cy = y / gap - 1; cy <= y / gap + 1; cy++){
                    IntSeq c = cells.get(cx + cy * 10000);
                    if(c == null) continue;
                    for(int m = 0; m < c.size; m++){
                        Slice.breathe();
                        int o = c.get(m);
                        if(seen[o] || Math.max(Math.abs(at.get(o) % w - x), Math.abs(at.get(o) / w - y)) > gap) continue;
                        seen[o] = true;
                        open.add(o);
                    }
                }
            }
            all.add(g);
        }
        return all;
    }

    /** Tiles between a tile and the nearest edge of a building. */
    static int gap(Building b, int x, int y){
        int dx = Math.max(0, Math.max(Plan.lo(b.block, b.tile.x) - x, x - Plan.hi(b.block, b.tile.x))), dy = Math.max(0, Math.max(Plan.lo(b.block, b.tile.y) - y, y - Plan.hi(b.block, b.tile.y)));
        return Math.max(dx, dy);
    }

    static int gap(Building a, Building b){
        int dx = Math.max(0, Math.max(Plan.lo(a.block, a.tile.x) - Plan.hi(b.block, b.tile.x), Plan.lo(b.block, b.tile.x) - Plan.hi(a.block, a.tile.x)));
        int dy = Math.max(0, Math.max(Plan.lo(a.block, a.tile.y) - Plan.hi(b.block, b.tile.y), Plan.lo(b.block, b.tile.y) - Plan.hi(a.block, a.tile.y)));
        return Math.max(dx, dy);
    }
}
