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
    /** Mobility mask for surface routes. Flyers have their own paths in Skies. */
    int kinds = 1;
    /** Last stretch of a route that does not cross a walkable gate. */
    IntSeq approach = new IntSeq();
    /** Last navigable tiles all the way to shore, for guns defending a breach behind the first row. */
    IntSeq water = new IntSeq();

    /** A bank may be 13 tiles off the path. Compare waterways themselves.
     * A shared bend alone does not make two inlets the same approach. */
    boolean joins(Seq<Tile> route){
        int run=0;
        for(int j=Math.max(0,route.size-40);j<route.size;j++){
            Tile t=route.get(j);
            if(water.contains(t.x+t.y*world.width())){
                if(++run>=10) return true;
            }else run=0;
        }
        return false;
    }

    boolean reaches(ItemTurretBuild gun){
        if(water.isEmpty()) return false;
        var turret=(mindustry.world.blocks.defense.turrets.ItemTurret)gun.block;
        float reach=gun.range(), min=turret.minRange;
        for(int j=0;j<water.size;j++){
            int p=water.get(j);
            float d=gun.dst2(p%world.width()*tilesize,p/world.width()*tilesize);
            if(d>=min*min && d<=reach*reach) return true;
        }
        return false;
    }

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
        return beyond != null && map == world.tiles && x >= 0 && y >= 0 && x < world.width() && y < world.height() && beyond.get(x + y * world.width());
    }

    /** A power relay must stay behind the actual screen even when the terrain
     * cut is further out, or an ore expedition is temporarily allowed outside.
     * A ray from the site crossing our wall before our gun faces inward. */
    static boolean exposedRelay(mindustry.world.Block block,int x,int y){
        for(int cx=Plan.lo(block,x);cx<=Plan.hi(block,x);cx++)
            for(int cy=Plan.lo(block,y);cy<=Plan.hi(block,y);cy++){
                if(outside(cx,cy)) return true;
                for(int d=0;d<4;d++){
                    int dx=arc.math.geom.Geometry.d4x(d),dy=arc.math.geom.Geometry.d4y(d);
                    boolean screen=false;
                    for(int r=1;r<=10;r++){
                        var b=world.build(cx+dx*r,cy+dy*r);
                        if(b==null || b.team!=player.team()) continue;
                        if(b.block instanceof mindustry.world.blocks.defense.Wall) screen=true;
                        if(b.block instanceof mindustry.world.blocks.defense.turrets.Turret){
                            if(screen) return true;
                            break;
                        }
                    }
                }
            }
        return false;
    }

    /** A snapshot of the same frontier as outside(). A gate is a point on land.
     * At sea the last reachable water can be much closer than that gate.
     * Never use the temporary permission to build outside to turn the walls around. */
    record Bearing(int dx,int dy){
        int distance2(){ return dx*dx+dy*dy; }
        int direction(){ return Math.abs(dx)>Math.abs(dy) ? dx>0?0:2 : dy>0?1:3; }
    }

    Bearing from(int sx,int sy,int kind){
        int bx=x-sx, by=y-sy, best=bx*bx+by*by;
        if((kind & (Mobility.surface & ~1))!=0){
            IntSeq path=(kind&4)!=0 && !water.isEmpty()?water:approach;
            // A route, when known, replaces the virtual point used to seed
            // the search. The seed itself may be on the opposite bank.
            if(!path.isEmpty()) best=Integer.MAX_VALUE;
            for(int j=0;j<path.size;j++){
                int p=path.get(j), dx=p%world.width()-sx, dy=p/world.width()-sy;
                int d=dx*dx+dy*dy;
                if(d!=0 && (best==0 || d<best)){ bx=dx; by=dy; best=d; }
            }
        }
        return new Bearing(bx,by);
    }

    /** Project the approach onto a row's normal. Resolve a parallel route from
     * the actual outside tiles, then from the original gate if both banks tie. */
    int face(int sx,int sy,int dir){
        int ux=arc.math.geom.Geometry.d4x(dir), uy=arc.math.geom.Geometry.d4y(dir);
        Bearing b=from(sx,sy,kinds);
        int dot=b.dx*ux+b.dy*uy;
        if(dot==0){
            for(int r=1;r<=6;r++){
                boolean a=outside(sx+r*ux,sy+r*uy), z=outside(sx-r*ux,sy-r*uy);
                if(a!=z) return a?1:-1;
            }
            dot=(x-sx)*ux+(y-sy)*uy;
        }
        return dot>=0?1:-1;
    }

    /** One vote per distinct approach. A bend in a single shipping lane does
     * not justify surrounding a turret and obstructing its own supply. */
    record Faces(int primary,int mask){}
    static Faces faces(int x,int y,float range,int kinds){
        float limit=(range+3)*(range+3), best=limit;
        int primary=-1, mask=0;
        for(Neck n:found) for(int k=1;k<=Mobility.hover.bit;k*=2){
            if((kinds&n.kinds&k)==0) continue;
            Bearing b=n.from(x,y,k);
            int d=b.distance2();
            if(d==0 || d>=limit) continue;
            int dir=b.direction();
            mask|=1<<dir;
            if(d<best){ best=d; primary=dir; }
        }
        return new Faces(primary,mask);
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
        SeaLanes.reset();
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
        return Mobility.of(t).bit;
    }

    /** Unknown routes must be budgeted separately, never credited to a land wall. */
    boolean takes(UnitType t){
        int k = kind(t);
        return (kinds & k) != 0;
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
            SeaLanes.survey(c);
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
            Neck n = found.get(i), o = old.find(k -> (k.kinds & n.kinds) != 0 && (k.kinds & 1) == (n.kinds & 1) && Math.abs(k.x - n.x) + Math.abs(k.y - n.y) <= Math.max(12, Math.min(30, n.width + 8)));
            if(o != null){
                o.kinds = n.kinds;
                o.approach = n.approach;
                o.water = n.water;
                //the line itself has moved: a wall and guns for the place where it was are of no use any more
                if((o.kinds & 1) == 0 || !Seal.lies(o.x, o.y)){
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
