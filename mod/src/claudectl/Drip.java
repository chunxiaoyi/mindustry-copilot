//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;

import java.util.*;

import static mindustry.Vars.*;

/** The same as Flow for liquids: which one can get where, through pipes, routers and bridges, built or only planned. */
public class Drip{
    static final class Pipe{
        final Block block;
        final int x, y, rot;
        final @Nullable Building build;
        int link = -1;
        /** sides that bridges come in from */
        int back;
        long liquids;
        Seq<Pipe> near;

        Pipe(Block block, int x, int y, int rot, @Nullable Building build){
            this.block = block;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.build = build;
        }

        @Override
        public String toString(){
            return block.name + "@" + x + "," + y;
        }
    }

    final int w, h;
    final Pipe[] grid;
    final Seq<Pipe> pipes = new Seq<>();
    private final ArrayDeque<Object[]> work = new ArrayDeque<>();
    private final boolean onMap;
    /** what pumps of a blueprint that lies nowhere stand on, by their place */
    private final @Nullable IntMap<Long> pumps;

    Drip(Seq<BuildPlan> plans){
        this(plans, world.width(), world.height(), true);
    }

    /** @param world whether what stands on the map counts too */
    Drip(@Nullable Seq<BuildPlan> plans, int w, int h, boolean world){
        this(plans, w, h, world, null);
    }

    Drip(@Nullable Seq<BuildPlan> plans, int w, int h, boolean world, @Nullable IntMap<Long> pumps){
        onMap = world;
        this.pumps = pumps;
        this.w = w;
        this.h = h;
        grid = new Pipe[w * h];
        if(world){
            for(Building b : player.team().data().buildings){
                if(b instanceof ConstructBuild c){
                    if(c.current != null && !c.activeDeconstruct && SiteClearance.standing(c) != null)
                        put(new Pipe(c.current, c.tile.x, c.tile.y, c.rotation, null), c.lastConfig);
                }else put(new Pipe(b.block, b.tile.x, b.tile.y, b.rotation, b), b instanceof ItemBridge.ItemBridgeBuild i ? (Object)i.link : null);
            }
            for(BuildPlan p : Pilot.waiting) put(p);
            for(BuildPlan p : Pilot.held) put(p);
            if(!player.dead()) for(BuildPlan p : player.unit().plans) put(p);
        }
        if(plans != null) for(BuildPlan p : plans) put(p);
        pipes.removeAll(p -> grid[p.x + p.y * w] != p);
        for(Pipe p : pipes) if(p.link >= 0){
            Pipe t = at(Point2.x(p.link), Point2.y(p.link));
            if(t == null || t.block != p.block || t == p) p.link = -1;
            else t.back |= 1 << (p.x == t.x ? (p.y > t.y ? 1 : 3) : p.x > t.x ? 0 : 2);
        }
        for(Pipe p : pipes){
            long out = gives(p);
            if(world && p.build != null && p.build.liquids != null && carrier(p.block) && p.build.liquids.currentAmount() > 0.1f) out |= Grid.bit(p.build.liquids.current());
            if(out != 0) give(p, -1, out);
        }
        run();
    }

    private void put(BuildPlan p){
        if(!p.breaking && p.block != null) put(new Pipe(p.block, p.x, p.y, p.rotation, null), p.config);
    }

    private void put(Pipe p, @Nullable Object config){
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
            if(x < 0 || y < 0 || x >= w || y >= h) return;
        }
        boolean wet = p.block.hasLiquids || p.block instanceof LiquidJunction;
        for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) grid[x + y * w] = wet ? p : null;
        if(!wet) return;
        if(p.block instanceof ItemBridge) p.link = config instanceof Point2 c ? Point2.pack(p.x + c.x, p.y + c.y) : config instanceof Integer i ? i : -1;
        pipes.add(p);
    }

    @Nullable Pipe at(int x, int y){
        return x < 0 || y < 0 || x >= w || y >= h ? null : grid[x + y * w];
    }

    static boolean carrier(Block b){
        return b instanceof Conduit || b instanceof LiquidRouter || b instanceof LiquidJunction || b instanceof ItemBridge && b.hasLiquids;
    }

    /** What a block brings into the world by itself. */
    static long makes(Pipe p){
        Block k = p.block;
        long m = 0;
        if(k instanceof SolidPump s) m |= Grid.bit(s.result);
        else if(k instanceof Pump){
            if(p.build instanceof Pump.PumpBuild b && b.liquidDrop != null) m |= Grid.bit(b.liquidDrop);
            else if(p.build == null){
                Tile t = world.tile(p.x, p.y);
                if(t != null && t.floor().liquidDrop != null) m |= Grid.bit(t.floor().liquidDrop);
            }
        }else if(k instanceof GenericCrafter g && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) m |= Grid.bit(s.liquid);
        else if(k instanceof ConsumeGenerator g && g.outputLiquid != null) m |= Grid.bit(g.outputLiquid.liquid);
        else if(k instanceof mindustry.world.blocks.sandbox.LiquidSource && p.build != null && p.build.config() instanceof Liquid l) m |= Grid.bit(l);
        return m;
    }

    /** The same for a pump of a blueprint that has no ground under it yet. */
    long gives(Pipe p){
        if(!onMap && p.block instanceof Pump && !(p.block instanceof SolidPump)) return pumps == null ? 0 : pumps.get(Point2.pack(p.x, p.y), 0L);
        return makes(p);
    }

    /** Everything a block uses, boosters included. */
    static long uses(Block k){
        long m = 0;
        for(Liquid l : content.liquids()) if(k.consumesLiquid(l)) m |= Grid.bit(l);
        if(k instanceof LiquidTurret t) for(Liquid l : t.ammoTypes.keys()) m |= Grid.bit(l);
        return m;
    }

    /** @param d direction from the giver into the taker  @return which of these b takes from something on tile x,y */
    long accepts(int x, int y, int d, Block by, Pipe b, long liquids){
        Block k = b.block;
        if(k instanceof ArmoredConduit && !(by instanceof Conduit) && d != b.rot) return 0;
        if(k instanceof Conduit) return Math.abs(d - b.rot) == 2 ? 0 : liquids;
        if(k instanceof LiquidJunction || k instanceof LiquidRouter) return liquids;
        if(k instanceof ItemBridge){
            if(b.link < 0) return 0;
            int out = b.x == Point2.x(b.link) ? (Point2.y(b.link) > b.y ? 1 : 3) : Point2.x(b.link) > b.x ? 0 : 2;
            return (d + 2) % 4 == out ? 0 : liquids;
        }
        return liquids & uses(k);
    }

    private void give(Pipe a, int from, long m){
        Block k = a.block;
        if(k instanceof Conduit) hand(a, a.x, a.y, a.rot, m);
        else if(k instanceof LiquidJunction){
            if(from >= 0) hand(a, a.x, a.y, from, m);
        }else if(k instanceof ItemBridge){
            if(a.link >= 0){
                Pipe t = at(Point2.x(a.link), Point2.y(a.link));
                if(t != null) work.add(new Object[]{t, -1, m});
            }else for(int d = 0; d < 4; d++) if((a.back & 1 << d) == 0) hand(a, a.x, a.y, d, m);
        }else edges(a, (x, y, d) -> hand(a, x, y, d, m));
    }

    interface Edge{
        /** x,y is a tile of the block, d the side that leads out of it */
        void at(int x, int y, int d);
    }

    static void edges(Pipe a, Edge e){
        int x0 = Plan.lo(a.block, a.x), x1 = Plan.hi(a.block, a.x), y0 = Plan.lo(a.block, a.y), y1 = Plan.hi(a.block, a.y);
        for(int x = x0; x <= x1; x++){
            e.at(x, y0, 3);
            e.at(x, y1, 1);
        }
        for(int y = y0; y <= y1; y++){
            e.at(x0, y, 2);
            e.at(x1, y, 0);
        }
    }

    private void hand(Pipe a, int x, int y, int d, long m){
        Pipe t = at(x + Geometry.d4x(d), y + Geometry.d4y(d));
        if(t == null || t == a) return;
        long in = accepts(x, y, d, a.block, t, m);
        if(in != 0) work.add(new Object[]{t, d, in});
    }

    /** Lets a liquid in at a place, to see where it ends up. */
    void inject(Pipe p, int d, long m){
        work.add(new Object[]{p, d, m});
        run();
    }

    /** what pipes and tanks were filled with before anything else came, by their place: they take no other liquid */
    private @Nullable IntMap<Long> kept;

    /** Starts over, with these liquids there before any machine runs. Each is {x, y, side it comes from or -1, liquid}. */
    void first(Seq<long[]> l){
        for(Pipe p : pipes){
            p.liquids = 0;
            p.back &= 0xff;
        }
        kept = new IntMap<>();
        for(long[] a : l){
            inject(at((int)a[0], (int)a[1]), (int)a[2], a[3]);
            for(Pipe p : pipes) if(carrier(p.block) && !(p.block instanceof LiquidJunction) && (p.liquids & a[3]) != 0) kept.put(Point2.pack(p.x, p.y), p.liquids);
        }
        for(Pipe p : pipes){
            long out = gives(p);
            if(out != 0) give(p, -1, out);
        }
        run();
    }

    /** The pipes and tanks that get what this one machine gives, and nothing else counts. Afterwards only that is known here. */
    Seq<Pipe> reached(Pipe from, long m){
        for(Pipe p : pipes){
            p.liquids = 0;
            p.back &= 0xff;
        }
        give(from, -1, m);
        run();
        return pipes.select(p -> carrier(p.block) && (p.liquids & m) != 0);
    }

    private long takes(Pipe p, long m){
        return kept == null ? m : m & kept.get(Point2.pack(p.x, p.y), -1L);
    }

    /** Whether somebody beside a machine takes this from it. */
    boolean rid(Pipe a, long m){
        boolean[] any = {false};
        edges(a, (x, y, d) -> {
            Pipe t = at(x + Geometry.d4x(d), y + Geometry.d4y(d));
            any[0] |= t != null && t != a && takes(t, accepts(x, y, d, a.block, t, m)) != 0;
        });
        return any[0];
    }

    private void run(){
        int steps = 0;
        while(!work.isEmpty() && steps++ < 2000000){
            Object[] j = work.poll();
            Pipe p = (Pipe)j[0];
            int d = (Integer)j[1];
            long m = takes(p, (Long)j[2]);
            if(m == 0) continue;
            boolean through = p.block instanceof LiquidJunction;
            long fresh = through ? m : m & ~p.liquids;
            boolean again = through && (p.liquids & m) == m && (p.back & 1 << 8 + Math.max(d, 0)) != 0;
            p.liquids |= m;
            if(through) p.back |= 1 << 8 + Math.max(d, 0);
            if(fresh == 0 || again || !carrier(p.block)) continue;
            give(p, d, fresh);
        }
    }

    /** For every tile what would run into a pipe lying there, by the side the giver is on. */
    long[][] spills(Grid g){
        long[][] s = new long[4][w * h];
        for(Pipe p : pipes){
            Block k = p.block;
            long m = p.liquids | gives(p) | g.poured.get(Point2.pack(p.x, p.y), 0L), all = m == 0 ? -1L : m;
            if(k instanceof Conduit) to(s, p.x, p.y, p.rot, all);
            else if(k instanceof ItemBridge){
                if(p.link < 0) for(int d = 0; d < 4; d++) if((p.back & 1 << d) == 0) to(s, p.x, p.y, d, all);
            }else if(k instanceof LiquidRouter || k instanceof LiquidJunction) edges(p, (x, y, d) -> to(s, x, y, d, all));
            else{
                //what gives something nobody can name, like a tank that stands alone, may give anything
                long made = gives(p), out = made == 0 && k.outputsLiquid && !(k instanceof Pump) ? -1L : made;
                if(out != 0) edges(p, (x, y, d) -> to(s, x, y, d, out));
            }
        }
        return s;
    }

    private void to(long[][] s, int x, int y, int d, long m){
        x += Geometry.d4x(d);
        y += Geometry.d4y(d);
        if(x >= 0 && y >= 0 && x < w && y < h) s[(d + 2) % 4][x + y * w] |= m;
    }

    static String names(long m){
        Seq<String> l = new Seq<>();
        for(Liquid i : content.liquids()) if((m & Grid.bit(i)) != 0) l.add(i.name);
        return l.toString("+");
    }
}
