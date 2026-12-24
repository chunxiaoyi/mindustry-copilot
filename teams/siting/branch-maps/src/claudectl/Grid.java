package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * The map as one round of planning sees it: what stands, what is queued and what this round has already decided to
 * build. Planning only reads the game and writes here, nothing gets ordered.
 */
public class Grid{
    /** slot: touches a core of ours. Those places are few, nothing goes there unless it was said so. */
    static final byte wall = 1, deep = 2, ore = 4, wet = 8, slot = 16,
        /** deep water without a shallow or dry tile beside it, there the game lets not even a pipe be built */
        offshore = 32;

    final int w = world.width(), h = world.height();
    final Team team = player.team();
    final byte[] ground = new byte[w * h];
    /** what stands or is going to stand on a tile, null when it is free */
    final Block[] block = new Block[w * h];
    final byte[] rot = new byte[w * h];
    /** everything this round wants to build, in building order */
    final Seq<BuildPlan> plans = new Seq<>();
    /** items and liquids that lines of this round carry, for tiles the flow analysis can't know about yet */
    final IntMap<Long> carried = new IntMap<>(), poured = new IntMap<>();
    /** extra price of a tile, for places a route should rather stay away from */
    final @Nullable float[] dear;

    /** what Site worked out about this map, as long as nothing changes */
    @Nullable Site.Field field;
    private @Nullable Flow flow;
    private @Nullable Drip drip;
    /** by the side the giver is on */
    private Sides push, spill;
    /** only what comes off other belts, that is all an armored belt takes from its sides */
    private Sides belts;
    /** what comes from things that share it out between their neighbours, whoever lies there takes a part away from the others */
    private Sides shared;

    Grid(){
        this((float[])null);
    }

    Grid(@Nullable float[] dear){
        this.dear = dear;
        for(int i = 0; i < w * h; i++){
            if((i & 1023) == 0) Slice.check();
            Tile t = world.tiles.geti(i);
            byte g = 0;
            Floor f = t.floor();
            if(!f.placeableOn || t.build == null && t.block() != Blocks.air && !t.block().alwaysReplace || world.getDarkness(t.x, t.y) >= 3) g |= wall;
            if(f.isDeep()) g |= deep;
            if(f.isLiquid) g |= wet;
            if(t.overlay().itemDrop != null) g |= ore;
            if(state.rules.fog && state.rules.staticFog && !fogControl.isDiscovered(team, t.x, t.y)) g |= wall;
            ground[i] = g;
            if(t.build != null){
                block[i] = t.build instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c && c.current != null ? c.current : t.block();
                rot[i] = (byte)t.build.rotation;
            }
        }
        for(int y = 0, i = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++, i++) if((ground[i] & deep) != 0
            && (x == 0 || (ground[i - 1] & deep) != 0) && (x == w - 1 || (ground[i + 1] & deep) != 0) && (y == 0 || (ground[i - w] & deep) != 0) && (y == h - 1 || (ground[i + w] & deep) != 0)) ground[i] |= offshore;
        guarded();
        for(var c : team.cores()) for(Point2 e : Edges.getEdges(c.block.size)) if(in(c.tile.x + e.x, c.tile.y + e.y)) ground[c.tile.x + e.x + (c.tile.y + e.y) * w] |= slot;
        for(BuildPlan p : Pilot.waiting) mark(p);
        for(BuildPlan p : Pilot.held) mark(p);
        if(!player.dead()) for(BuildPlan p : player.unit().plans) mark(p);
    }

    /** No building near an enemy core, or on its side of the map, whichever the rules say. */
    private void guarded(){
        if(state.rules.polygonCoreProtection){
            Seq<Building> cores = new Seq<>(Building.class);
            for(var d : state.teams.active) if(d.team.rules().protectCores) for(var c : d.cores) cores.add(c);
            if(!cores.contains(c -> c.team != team)) return;
            for(int y = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++){
                Building near = null;
                float min = Float.MAX_VALUE;
                for(int i = 0; i < cores.size; i++){
                    Building c = cores.items[i];
                    float d = c.dst2(x * 8f, y * 8f);
                    if(d < min){
                        min = d;
                        near = c;
                    }
                }
                if(near != null && near.team != team) ground[x + y * w] |= wall;
            }
        }else for(var d : state.teams.active) if(d.team != team && d.team.rules().protectCores) for(var c : d.cores) around(c.tile.x, c.tile.y, (int)(state.rules.buildRadius(d.team) / 8) + 2);
        if(state.rules.placeRangeCheck) for(var d : state.teams.active) if(d.team != team && d.team.rules().checkPlacement) for(Building b : d.buildings){
            Slice.tick();
            if(!b.inFogTo(team)) around(b.tile.x, b.tile.y, (int)(Blocks.conveyor.placeOverlapRange / 8f) + 2 + b.block.size / 2);
        }
    }

    private void around(int cx, int cy, int r){
        for(int x = Math.max(0, cx - r); x <= Math.min(w - 1, cx + r); x++) for(int y = Math.max(0, cy - r); y <= Math.min(h - 1, cy + r); y++) if((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) ground[x + y * w] |= wall;
    }

    /** A second map to try something on. */
    Grid(Grid o){
        dear = o.dear;
        System.arraycopy(o.ground, 0, ground, 0, ground.length);
        System.arraycopy(o.block, 0, block, 0, block.length);
        System.arraycopy(o.rot, 0, rot, 0, rot.length);
        plans.addAll(o.plans);
        carried.putAll(o.carried);
        poured.putAll(o.poured);
    }

    private void mark(BuildPlan p){
        if(p.breaking || p.block == null) return;
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(in(x, y)){
            block[x + y * w] = p.block;
            rot[x + y * w] = (byte)p.rotation;
        }
    }

    /** Takes these for granted from now on. */
    void add(Seq<BuildPlan> l){
        for(BuildPlan p : l){
            //a router put into a belt of this round takes the belt's place
            plans.removeAll(o -> o.x == p.x && o.y == p.y && o.block.size == p.block.size);
            mark(p);
            plans.add(p);
        }
        Slice.check();
        flow = null;
        drip = null;
        push = spill = belts = shared = null;
        field = null;
    }

    boolean in(int x, int y){
        return x >= 0 && y >= 0 && x < w && y < h;
    }

    /** Whether something of one tile can be put there. @param floats whether it may stand in deep water */
    boolean free(int x, int y, boolean floats){
        if(!in(x, y)) return false;
        int i = x + y * w;
        return block[i] == null && (ground[i] & (wall | slot)) == 0 && (ground[i] & (floats ? offshore : deep)) == 0;
    }

    /** Gives a place at the core's edge free for this round. */
    void allow(int x, int y){
        if(in(x, y)) ground[x + y * w] &= ~slot;
        field = null;
    }

    boolean slot(int x, int y){
        return in(x, y) && (ground[x + y * w] & slot) != 0;
    }

    boolean free(int x, int y){
        return free(x, y, false);
    }

    boolean fits(Block b, int x, int y){
        boolean floats = b.floating || b.placeableLiquid, shore = !floats || b.size == 1;
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++){
            if(b.size == 1 || !floats){
                if(!free(cx, cy, floats)) return false;
            }else{
                if(!in(cx, cy) || block[cx + cy * w] != null || (ground[cx + cy * w] & (wall | slot)) != 0) return false;
                shore |= (ground[cx + cy * w] & offshore) == 0;
            }
        }
        //something large may reach out into the deep as long as one side of it touches the shore
        return shore;
    }

    @Nullable Block at(int x, int y){
        return in(x, y) ? block[x + y * w] : null;
    }

    Flow flow(){
        return flow == null ? flow = new Flow(plans, null) : flow;
    }

    Drip drip(){
        return drip == null ? drip = new Drip(plans) : drip;
    }

    // ---- what would run into a belt or pipe on a tile ----

    /** Items that neighbours would put onto a belt lying here, all bits when that can't be told. @param not a side to leave out, a belt takes nothing from ahead */
    long push(int x, int y, int not){
        if(push == null){
            push = new Sides(w, h);
            belts = new Sides(w, h);
            shared = new Sides(w, h);
            Flow f = flow();
            for(Flow.Node n : f.nodes) given(n);
            Slice.check();
        }
        return push.all(x, y, not);
    }

    /** Items that somebody's unloader, router or bridge end would share with a belt lying here. @param d the side to leave out */
    long shared(int x, int y, int d){
        push(x, y, -1);
        return shared.all(x, y, d);
    }

    long sharedFrom(int x, int y, int side){
        push(x, y, -1);
        return shared.get(x, y, side);
    }

    /** The same for an armored belt that leads to d: from machines and bridges it only takes what comes straight from behind. */
    long pushArmored(int x, int y, int d){
        push(x, y, -1);
        return belts.all(x, y, d) | push.get(x, y, (d + 2) % 4);
    }

    private void given(Flow.Node n){
        Block k = n.block;
        long m = n.items | carried.get(Point2.pack(n.x, n.y), 0L);
        if(k instanceof Conveyor || k instanceof Duct || k instanceof StackConveyor){
            int fx = n.x + Geometry.d4x(n.rot), fy = n.y + Geometry.d4y(n.rot);
            to(fx, fy, n.rot, m == 0 ? -1L : m);
            if(k instanceof Conveyor) belts.or(fx, fy, (n.rot + 2) % 4, m == 0 ? -1L : m);
            if(k instanceof StackConveyor) around(n, m == 0 ? -1L : m);
        }else if(k instanceof ItemBridge){
            //one that leads on gives nothing to its sides
            if(n.link >= 0 || !k.hasItems) return;
            for(int d = 0; d < 4; d++){
                boolean back = false;
                if(n.incoming != null) for(Flow.Node i : n.incoming) back |= (i.x == n.x ? (i.y > n.y ? 1 : 3) : i.x > n.x ? 0 : 2) == d;
                if(!back) to(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d), d, m == 0 ? -1L : m);
                if(!back) shared.or(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d), (d + 2) % 4, m);
            }
        }else if(k instanceof MassDriver){
            if(n.link < 0 || n.incoming != null){
                around(n, m == 0 ? -1L : m);
                share(n, m);
            }
        }else if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate || k instanceof Junction){
            around(n, m == 0 ? -1L : m);
            if(!(k instanceof Junction)) share(n, m);
        }else if(k instanceof Unloader){
            Item only = Flow.unloads(n);
            around(n, only != null ? Flow.bit(only) : m == 0 ? -1L : m);
            if(only != null) share(n, Flow.bit(only));
        }else if(k instanceof Drill){
            Item i = n.build instanceof Drill.DrillBuild b ? b.dominantItem : Flow.digs((Drill)k, n.x, n.y);
            if(i != null) around(n, Flow.bit(i));
        }else if(k instanceof GenericCrafter g){
            if(g.outputItems != null) for(ItemStack s : g.outputItems) around(n, Flow.bit(s.item));
        }else if(k instanceof Separator s){
            for(ItemStack r : s.results) around(n, Flow.bit(r.item));
        }else if(!(k instanceof StorageBlock) && k.outputsItems()) around(n, -1L);
    }

    private void share(Flow.Node n, long m){
        if(m != 0) for(Point2 e : Edges.getEdges(n.block.size)){
            int x = n.x + e.x, y = n.y + e.y, d = x < Plan.lo(n.block, n.x) ? 0 : x > Plan.hi(n.block, n.x) ? 2 : y < Plan.lo(n.block, n.y) ? 1 : 3;
            shared.or(x, y, d, m);
        }
    }

    private void around(Flow.Node n, long m){
        int x0 = Plan.lo(n.block, n.x) - 1, x1 = Plan.hi(n.block, n.x) + 1, y0 = Plan.lo(n.block, n.y) - 1, y1 = Plan.hi(n.block, n.y) + 1;
        for(int x = x0 + 1; x < x1; x++){
            to(x, y0, 3, m);
            to(x, y1, 1, m);
        }
        for(int y = y0 + 1; y < y1; y++){
            to(x0, y, 2, m);
            to(x1, y, 0, m);
        }
    }

    /** @param d which way things move from the giver onto this tile */
    private void to(int x, int y, int d, long m){
        push.or(x, y, (d + 2) % 4, m);
    }

    /** Liquids that would run into a pipe lying here. */
    long spill(int x, int y, int not){
        if(spill == null) spill = drip().spills(this);
        return spill.all(x, y, not);
    }

    /**
     * Whether what stands next to a tile would take an item from a block on that tile.
     * @param by the block that would stand on x,y  @param d the side it hands the item to
     */
    boolean takes(Block by, int x, int y, int d, long items){
        int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
        Flow f = flow();
        Flow.Node t = f.at(nx, ny);
        if(t == null) return false;
        Flow.Node a = new Flow.Node(by, x, y, d, null, null, true);
        return f.accepts(a, t, items) != 0;
    }

    /** Same for a liquid. */
    boolean drinks(Block by, int x, int y, int d, long liquids){
        Drip f = drip();
        Drip.Pipe t = f.at(x + Geometry.d4x(d), y + Geometry.d4y(d));
        return t != null && f.accepts(x, y, d, by, t, liquids) != 0;
    }

    /** What touches a tile on this side. */
    @Nullable Building beside(int x, int y, int d){
        return world.build(x + Geometry.d4x(d), y + Geometry.d4y(d));
    }

    static long bit(Liquid l){
        return 1L << l.id;
    }

    /** A belt that runs along the same axis right beside this tile. */
    boolean belt(int x, int y, int dir){
        for(int s = 1; s <= 3; s += 2){
            int nx = x + Geometry.d4x((dir + s) % 4), ny = y + Geometry.d4y((dir + s) % 4);
            Block b = at(nx, ny);
            if((b instanceof Conveyor || b instanceof Duct || b instanceof StackConveyor) && (rot[nx + ny * w] - dir) % 2 == 0) return true;
        }
        return false;
    }
}
