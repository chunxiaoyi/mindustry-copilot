//守家
package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import mindustry.type.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * A place where they come through the line that Seal draws. A few turrets behind a wall do there what it takes a ring of
 * them to do at the core.
 */
class Neck{
    /** steps from the core, at most */
    static final int farthest = 90;

    /** where the wall goes, and how many tiles wide it is there */
    int x, y, width, steps;
    /** where the turrets go: some steps further in */
    int px, py;
    /** with a wall here as well they would come another way: a hole stays */
    boolean ajar;
    /** how much more than was reckoned it has to hold, because somebody got through; who did in this wave, and how much health they had */
    float extra = 1f, gotHealth;
    /** the same for those that step over every wall: only guns help against them */
    float step = 1f;
    int got;
    /** seconds from the first hit to the end, over all that were shot at here in the last wave; 0 when nobody was */
    float seconds;
    /** how many times the guns here are worth what was reckoned, as that shows; 0 as long as nothing was seen */
    float proved;
    /** the part of the last wave that got in here, in health */
    float leaked;
    /** those of the last wave that stood at the wall for a while and came in then, and those that never stopped */
    int broke, ran;
    /** who comes this way: 1 on foot, 2 on legs that step over walls and rocks, 4 by water. No wall holds the last two up */
    int kinds = 1;
    /** Last stretch of a route that does not cross a walkable gate. */
    IntSeq approach = new IntSeq();
    /** Last navigable tiles all the way to shore, for guns defending a breach behind the first row. */
    IntSeq water = new IntSeq();

    void shippingLane(Seq<Tile> way){
        for(int j = Math.max(0,way.size-64); j < way.size; j++){
            Tile t = way.get(j);
            int cell = t.x + t.y*world.width();
            if(t.floor().isLiquid && !water.contains(cell)) water.add(cell);
        }
    }
    /** out of how many places they come together here */
    int crowd = 1;

    private static Object map;
    private static int core;
    private static double at;
    private static final Seq<Neck> found = new Seq<>();
    /** places further out than this were given up */
    private static int limit = farthest;
    /** how far out this map asks for: as far as what we live on lies, no further than usual when it all lies close */
    private static int most = farthest;
    static final boolean wide = !Boolean.getBoolean("claudectl.nowide");

    /** the ground on the enemy's side of it, null when there is no such place */
    private static @Nullable Bits beyond;
    private static boolean busy;
    /** What lies beyond may be built on: the line holds so well that the ore out there is worth going for. */
    static boolean open;
    /** The guns are worth so much more than what comes that the line may move out. */
    static boolean strong;
    static final boolean firm = !Boolean.getBoolean("claudectl.nofirm");

    /** Whether that is ground the enemy comes through before he meets the turrets. Nothing they live on may lie there. */
    static boolean outside(int x, int y){
        return beyond != null && map == world.tiles && x >= 0 && y >= 0 && x < world.width() && beyond.get(x + y * world.width());
    }

    //Only the current planning job may rely on an armed outpost. The defensive line itself stays put.
    private static final ThreadLocal<ItemTurretBuild> escort = new ThreadLocal<>();

    static <T> T coveredBy(ItemTurretBuild gun, arc.func.Prov<T> job){
        ItemTurretBuild old = escort.get();
        escort.set(gun);
        try{
            return job.get();
        }finally{
            if(old == null) escort.remove();
            else escort.set(old);
        }
    }

    static boolean exposed(int x, int y){
        return exposed(x, y, tilesize);
    }

    static boolean exposed(int x, int y, float margin){
        if(open || !outside(x, y)) return false;
        ItemTurretBuild gun = escort.get();
        return gun == null || !gun.isValid() || gun.team != player.team() || gun.healthf() < 0.9f || !gun.hasAmmo()
            || !gun.within(x * tilesize, y * tilesize, gun.range() - margin);
    }

    static void reset(){
        beyond = null;
        open = strong = false;
        map = null;
        limit = most = farthest;
        Seal.dear.clear();
        found.clear();
        Seal.fresh();
    }

    /** The line was broken there: the next narrow place further in, or the core itself when there is none. */
    static void back(Neck from){
        limit = Math.min(limit, from.steps - 10);
        map = null;
    }

    /** Strong enough again to stand further out. */
    static boolean forward(){
        if(limit >= most) return false;
        limit = most;
        map = null;
        return true;
    }

    /** Further out than usual, for ore that is worth it; the line itself is only moved when the wall there is worth what it takes in. */
    static boolean out(Item what){
        //when the whole way was open to it from the start only the price of that ore is left to change
        if(limit < 190) limit = most = Math.min(190, Math.max(limit, farthest) + 35);
        else if(Seal.dear.get(what, 1f) >= 12f) return false;
        Seal.dear.put(what, Math.min(12f, 2f * Seal.dear.get(what, 2f)));
        map = null;
        return true;
    }

    static int kind(UnitType t){
        return t.flowfieldPathType == mindustry.ai.Pathfinder.costLegs ? 2 : t.flowfieldPathType == mindustry.ai.Pathfinder.costNaval ? 4 : 1;
    }

    /** Whether that kind comes through here. One whose way isn't known may turn up anywhere. */
    boolean takes(UnitType t){
        int k = kind(t);
        return (kinds & k) != 0 || !found.contains(n -> (n.kinds & k) != 0);
    }

    static Seq<Neck> found(){
        return found;
    }

    /** The places where they will come through the line, nothing when there is none. */
    static Seq<Neck> all(CoreBuild c){
        if(map == world.tiles && core == c.pos() && state.tick >= at && state.tick - at < 60 * 60) return found;
        if(busy && map == world.tiles) return found;
        boolean same = map == world.tiles && core == c.pos();
        if(!same){
            found.clear();
            beyond = null;
            if(wide) limit = most = Seal.far(c, farthest);
        }
        map = world.tiles;
        core = c.pos();
        at = state.tick;
        Seq<Neck> old = found.copy(), l;
        busy = true;
        try{
            //what was built out there makes that ground dearer by and by: the line follows only when it is strong enough to
            int far = limit;
            if(same && firm && !strong && old.any()) far = Math.min(limit, old.max(n -> n.steps).steps + 8);
            l = state.hasSpawns() ? Seal.look(c, far) : new Seq<>();
        }finally{
            busy = false;
        }
        found.clear();
        found.addAll(l);
        beyond = Seal.beyond;
        //the game thinks about the ways of legs and ships only once somebody asks
        if(Seal.pending) at -= 60 * 50;
        //the rows know theirs by the object, and a few tiles to the side are no reason to start another
        if(same) for(int i = 0; i < found.size; i++){
            //in a wide place they cross once here and once there: it is the same place all the same, and the guns belong to it
            Neck n = found.get(i), o = old.find(k -> (k.kinds & 1) == (n.kinds & 1) && Math.abs(k.x - n.x) + Math.abs(k.y - n.y) <= Math.max(12, Math.min(30, n.width + 8)));
            if(o != null){
                o.kinds = n.kinds;
                o.approach = n.approach;
                o.water = n.water;
                //the line itself has moved: a wall and guns for the place where it was are of no use any more
                if((o.kinds & 1) != 0 && !Seal.lies(o.x, o.y)){
                    o.x = n.x;
                    o.y = n.y;
                    o.px = n.px;
                    o.py = n.py;
                    o.width = n.width;
                    o.steps = n.steps;
                }
                o.ajar = n.ajar;
                found.set(i, o);
                old.remove(o);
            }
        }
        return found;
    }

    @Override
    public String toString(){
        return "they come at " + x + "," + y + ", " + width + " wide, " + steps + " steps out" + ((kinds & 2) != 0 ? ", legs" : "") + ((kinds & 4) != 0 ? ", ships" : "") + ", turrets round " + px + "," + py + (ajar ? ", stays ajar" : "");
    }
}
