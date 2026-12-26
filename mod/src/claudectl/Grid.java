//选址走线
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
    /** what the ground is worth to others and to ourselves later, worked out when the first line asks */
    private @Nullable Land land;
    private final @Nullable float[] more;

    private @Nullable Flow flow;
    private @Nullable Drip drip;
    /** by the side the giver is on */
    private long[][] push, spill;
    /** only what comes off other belts, that is all an armored belt takes from its sides */
    private long[][] belts;

    Grid(){
        this((float[])null);
    }

    static Grid survey(){ return new Grid(null,Auto.board.managed); }

    /** @param more extra price of every tile on top, in belt tiles, like the rent of the planner */
    Grid(@Nullable float[] more){
        this(more,false);
    }

    private Grid(@Nullable float[] more,boolean preview){
        this.more = more;
        for(int i = 0; i < w * h; i++){
            Tile t = world.tiles.geti(i);
            byte g = 0;
            Floor f = t.floor();
            if(!f.placeableOn || t.build == null && t.block() != Blocks.air && !t.block().alwaysReplace || world.getDarkness(t.x, t.y) >= 3) g |= wall;
            if(f.isDeep()) g |= deep;
            if(f.isLiquid) g |= wet;
            if(t.overlay().itemDrop != null) g |= ore;
            if(state.rules.fog && state.rules.staticFog && !fogControl.isDiscovered(team, t.x, t.y)) g |= wall;
            boolean occupied=t.build!=null && (!preview || SiteClearance.standing(t.build)!=null);
            if(!occupied && !Plan.over && DefenseSafety.blocked(DefenseSafety.Use.supply,t.x,t.y)) g |= wall;
            ground[i] = g;
            if(occupied){
                block[i] = t.build instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c && c.current != null ? c.current : t.block();
                rot[i] = (byte)t.build.rotation;
            }
        }
        for(int y = 0, i = 0; y < h; y++) for(int x = 0; x < w; x++, i++) if((ground[i] & deep) != 0
            && (x == 0 || (ground[i - 1] & deep) != 0) && (x == w - 1 || (ground[i + 1] & deep) != 0) && (y == 0 || (ground[i - w] & deep) != 0) && (y == h - 1 || (ground[i + w] & deep) != 0)) ground[i] |= offshore;
        //no building near an enemy core
        for(var d : state.teams.active) if(d.team != team) for(var c : d.cores){
            int r = (int)((state.rules.polygonCoreProtection ? 0 : state.rules.enemyCoreBuildRadius) / 8) + 2;
            for(int x = Math.max(0, c.tile.x - r); x <= Math.min(w - 1, c.tile.x + r); x++) for(int y = Math.max(0, c.tile.y - r); y <= Math.min(h - 1, c.tile.y + r); y++)
                if((x - c.tile.x) * (x - c.tile.x) + (y - c.tile.y) * (y - c.tile.y) <= r * r) ground[x + y * w] |= wall;
        }
        for(var c : team.cores()) for(Point2 e : Edges.getEdges(c.block.size)) if(in(c.tile.x + e.x, c.tile.y + e.y)) ground[c.tile.x + e.x + (c.tile.y + e.y) * w] |= slot;
        for(BuildPlan p : Pilot.waiting) mark(p);
        for(BuildPlan p : Pilot.held) mark(p);
        if(!player.dead()) for(BuildPlan p : player.unit().plans) mark(p);
        //what the others are about to build, the game shows it to everyone in the team
        if(net.active()) for(Player o : Groups.player) if(o != player && o.team() == player.team()) for(BuildPlan p : o.getPreviewPlans()) if(p != null && p.block != null) mark(p);
    }

    /** A second map to try something on. */
    Grid(Grid o){
        System.arraycopy(o.ground, 0, ground, 0, ground.length);
        System.arraycopy(o.block, 0, block, 0, block.length);
        System.arraycopy(o.rot, 0, rot, 0, rot.length);
        plans.addAll(o.plans);
        carried.putAll(o.carried);
        poured.putAll(o.poured);
        more = o.more;
        land = o.land == null ? null : new Land(this, o.land);
    }

    /** What a line pays for the ground, null when that is switched off. */
    @Nullable Land land(){
        if(land == null && Land.on) land = new Land(this, more);
        return Land.on ? land : null;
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
            if(land != null && p.block != null && !p.breaking) land.changed(Plan.lo(p.block, p.x), Plan.lo(p.block, p.y), Plan.hi(p.block, p.x), Plan.hi(p.block, p.y));
        }
        flow = null;
        drip = null;
        push = spill = belts = null;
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
    }

    boolean slot(int x, int y){
        return in(x, y) && (ground[x + y * w] & slot) != 0;
    }

    boolean free(int x, int y){
        return free(x, y, false);
    }

    boolean fits(Block b, int x, int y){
        var use=DefenseSafety.use(b);
        boolean floats = b.floating || b.placeableLiquid, shore = !floats || b.size == 1;
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++){
            if(b.size == 1 || !floats){
                if(!free(cx, cy, floats)) return false;
            }else{
                if(!in(cx, cy) || block[cx + cy * w] != null || (ground[cx + cy * w] & (wall | slot)) != 0) return false;
                shore |= (ground[cx + cy * w] & offshore) == 0;
            }
            if(!Plan.over && DefenseSafety.restricted(use,cx,cy)) return false;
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
            push = new long[4][w * h];
            belts = new long[4][w * h];
            Flow f = flow();
            for(Flow.Node n : f.nodes) given(n);
        }
        return sum(push, x, y, not);
    }

    /** The same for an armored belt that leads to d: from machines and bridges it only takes what comes straight from behind. */
    long pushArmored(int x, int y, int d){
        push(x, y, -1);
        return in(x, y) ? sum(belts, x, y, d) | push[(d + 2) % 4][x + y * w] : 0;
    }

    private long sum(long[][] of, int x, int y, int not){
        if(!in(x, y)) return 0;
        long m = 0;
        for(int d = 0; d < 4; d++) if(d != not) m |= of[d][x + y * w];
        return m;
    }

    private void given(Flow.Node n){
        Block k = n.block;
        long m = n.items | carried.get(Point2.pack(n.x, n.y), 0L);
        if(k instanceof Conveyor || k instanceof Duct || k instanceof StackConveyor){
            int fx = n.x + Geometry.d4x(n.rot), fy = n.y + Geometry.d4y(n.rot);
            to(fx, fy, n.rot, m == 0 ? -1L : m);
            if(k instanceof Conveyor && in(fx, fy)) belts[(n.rot + 2) % 4][fx + fy * w] |= m == 0 ? -1L : m;
            if(k instanceof StackConveyor) around(n, m == 0 ? -1L : m);
        }else if(k instanceof ItemBridge){
            //one that leads on gives nothing to its sides
            if(n.link >= 0 || !k.hasItems) return;
            for(int d = 0; d < 4; d++){
                boolean back = false;
                if(n.incoming != null) for(Flow.Node i : n.incoming) back |= (i.x == n.x ? (i.y > n.y ? 1 : 3) : i.x > n.x ? 0 : 2) == d;
                if(!back) to(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d), d, m == 0 ? -1L : m);
            }
        }else if(k instanceof MassDriver){
            if(n.link < 0 || n.incoming != null) around(n, m == 0 ? -1L : m);
        }else if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate || k instanceof Junction) around(n, m == 0 ? -1L : m);
        else if(k instanceof Unloader){
            Item only = Flow.unloads(n);
            around(n, only != null ? Flow.bit(only) : m == 0 ? -1L : m);
        }else if(k instanceof Drill){
            Item i = n.build instanceof Drill.DrillBuild b ? b.dominantItem : Flow.digs((Drill)k, n.x, n.y);
            if(i != null) around(n, Flow.bit(i));
        }else if(k instanceof GenericCrafter g){
            if(g.outputItems != null) for(ItemStack s : g.outputItems) around(n, Flow.bit(s.item));
        }else if(k instanceof Separator s){
            for(ItemStack r : s.results) around(n, Flow.bit(r.item));
        }else if(!(k instanceof StorageBlock) && k.outputsItems()) around(n, -1L);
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
        if(in(x, y)) push[(d + 2) % 4][x + y * w] |= m;
    }

    /** Liquids that would run into a pipe lying here. */
    long spill(int x, int y, int not){
        if(spill == null) spill = drip().spills(this);
        return sum(spill, x, y, not);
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

    /** Belts that run along the same axis right beside this tile: none of them, only ours with the same goods the same way, or others. */
    static final int alone = 0, bundle = 1, foreign = 2;

    /** @param bits what the line carries that would lie here, 0 when it must keep away from all of them */
    int belt(int x, int y, int dir, long bits){
        int m = alone;
        for(int s = 1; s <= 3; s += 2){
            int nx = x + Geometry.d4x((dir + s) % 4), ny = y + Geometry.d4y((dir + s) % 4);
            Block b = at(nx, ny);
            if(!(b instanceof Conveyor || b instanceof Duct || b instanceof StackConveyor) || (rot[nx + ny * w] - dir) % 2 != 0) continue;
            if(!Land.on || bits == 0 || rot[nx + ny * w] != dir || !(b instanceof Conveyor) || !same(nx, ny, bits)) return foreign;
            m = bundle;
        }
        return m;
    }

    /** Whether the belt there is ours and carries exactly this. */
    private boolean same(int x, int y, long bits){
        Long c = carried.get(Point2.pack(x, y));
        if(c != null) return c == bits;
        Building b = world.build(x, y);
        if(b == null || !Deed.holds(b)) return false;
        Flow.Node n = flow().at(x, y);
        return n != null && n.items == bits;
    }
}
