package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.StorageBlock.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Where a projector can stand, how it gets power there, and who would hand it its items. */
class AuraSite{
    /** big arrays of the last round, every one of them is written anew before it is read */
    private static boolean[] oldFree;
    private static int[] oldBad, oldRich;
    /** whether it minds what ground it takes; only the exams switch that off, for the ways to compare with */
    static boolean tidy = true;
    /** what generators draw from the ground: heat, steam */
    private static @Nullable Seq<Attribute> warm;
    private static final Seq<short[]> oldTaken = new Seq<>();

    final int w = world.width(), h = world.height();
    /** tiles that something new may stand on */
    private final boolean[] free = oldFree != null && oldFree.length == w * h ? oldFree : new boolean[w * h];
    /** how many tiles left of and below are not free, to test a footprint at once */
    private final int[] bad = oldBad != null && oldBad.length == (w + 1) * (h + 1) ? oldBad : new int[(w + 1) * (h + 1)];
    /** the same for good ground, see {@link #rich} */
    private final int[] rich = oldRich != null && oldRich.length == (w + 1) * (h + 1) ? oldRich : new int[(w + 1) * (h + 1)];
    private final IntSet kept = new IntSet();
    /** where turrets of others hit buildings */
    private final Seq<Fire> fire;
    /** by size, whether a turret of an enemy base reaches something of that size there; painted when first asked for */
    private final boolean[][] hot = new boolean[17][];
    /** more than 0 where the middle of a building of this size can't be, by size */
    final short[][] taken = new short[8][];
    final Seq<Building> nodes = new Seq<>();
    /** power per tick that a grid can still give */
    final ObjectFloatMap<PowerGraph> spare = new ObjectFloatMap<>();
    private final ObjectFloatMap<PowerGraph> makes = new ObjectFloatMap<>();
    /** something of ours keeps wires from passing over it */
    private boolean walls;
    private final ObjectMap<Block, Dark> dark = new ObjectMap<>();
    /** links that planned projectors will take up on nodes that stand */
    final ObjectIntMap<Building> slots = new ObjectIntMap<>();
    /** by tile: who would put something into a building there */
    final IntMap<Seq<Feed>> feeds = new IntMap<>();
    final Seq<Building> stores = new Seq<>();
    /** places where a projector of a sort stands and may stay: the items it gets there, by block */
    final ObjectMap<Block, IntMap<Long>> known = new ObjectMap<>();
    /** and the grid it hangs on there */
    final ObjectMap<Block, IntMap<PowerGraph>> wired = new ObjectMap<>();
    final Seq<Block> wires = new Seq<>();
    @Nullable Block box, tap;
    /** how full a store has to be of an item to count on it */
    float enough = 0.1f;
    /** standing projectors are looked through, to ask how it would be without them */
    boolean through;

    static class Feed{
        Building from;
        long items;
        /** hands on whatever comes, and stops for good when that isn't wanted */
        boolean belt;
    }

    AuraSite(){
        this(null);
    }

    /** @param scars what was seen to be hit, see {@link #fire} */
    AuraSite(@Nullable AuraScars scars){
        fire = fire(scars);
        for(Block b : content.blocks()){
            if(Plan.available(b) != null) continue;
            if(b instanceof PowerNode p && p.autolink && !p.sameBlockConnection) wires.add(b);
            //the cheapest store that isn't a core, and the cheapest unloader
            if(b instanceof StorageBlock && !(b instanceof CoreBlock) && (box == null || b.buildTime < box.buildTime)) box = b;
            if(b instanceof Unloader && (tap == null || b.buildTime < tap.buildTime)) tap = b;
        }
        wires.sort(b -> b.buildTime);
        //until the next one hands them back
        oldFree = null;
        oldBad = oldRich = null;
        Team us = player.team();
        //the rim of the core is for belts, and so is that of the stores that belong to it
        for(Building c : us.cores()) ring(c);
        //every wave lands with a blow that breaks all that reaches into its circle; the game only checks the middle of a building
        int r = zone();
        if(r > 0) for(Tile t : spawner.getSpawns()) for(int x = -r; x <= r; x++) for(int y = -r; y <= r; y++) if(x * x + y * y <= r * r && t.x + x >= 0 && t.x + x < w) kept.add(t.x + x + (t.y + y) * w);
        for(var p : us.data().plans) keep(p.block, p.x, p.y);
        if(!player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block != null) keep(p.block, p.x, p.y);
        for(BuildPlan p : Pilot.waiting) if(!p.breaking && p.block != null) keep(p.block, p.x, p.y);
        for(BuildPlan p : Pilot.held) if(!p.breaking && p.block != null) keep(p.block, p.x, p.y);
        for(var l : Pilot.last) for(BuildPlan p : l.join) if(!p.breaking && p.block != null) keep(p.block, p.x, p.y);
        //what the other algorithms have asked for and nobody has begun, see Board.claimed
        for(Board.Need n : Auto.board.all(Board.Kind.BUILD)) if(!n.by.equals("aura")) for(BuildPlan p : n.plans) if(!p.breaking && p.block != null) keep(p.block, p.x, p.y);
    }

    /** tiles around a landing place that are blown up with every wave, 0 without one */
    private static int zone(){
        return state.hasSpawns() ? Mathf.ceil(state.rules.dropZoneRadius / tilesize) + 1 : 0;
    }

    static boolean landing(Block b, int x, int y){
        int r = zone();
        if(r > 0) for(Tile t : spawner.getSpawns()) for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++) if(Mathf.dst2(cx, cy, t.x, t.y) <= r * r) return true;
        return false;
    }

    /** Turrets of an enemy base that shoot at buildings, as far as we can see them. */
    static Seq<Building> guns(){
        Seq<Building> l = new Seq<>();
        for(var d : state.teams.present) if(d.team != player.team() && d.team != Team.derelict)
            for(Building b : d.buildings) if(b.block instanceof Turret t && t.targetGround && t.targetBlocks && !(state.rules.fog && b.inFogTo(player.team()))) l.add(b);
        return l;
    }

    /** Where they hit: everything whose edge is less than r from there. */
    static class Fire{
        final float x, y, r;

        Fire(float x, float y, float r){
            this.x = x;
            this.y = y;
            this.r = r;
        }
    }

    /**
     * What these turrets reach with the best they can be loaded with. A shot that bursts also hurts what stands beside its target,
     * but nobody shoots at the open ground further out, and a turret without ammo at nothing at all: that counts only around what
     * stands in range and was seen to be hit. What never gets hurt there says that it is quiet.
     */
    static Seq<Fire> fire(@Nullable AuraScars scars){
        Seq<Fire> l = new Seq<>();
        ObjectFloatMap<Building> near = new ObjectFloatMap<>();
        var tree = player.team().data().buildingTree;
        for(Building g : guns()){
            Slice.breathe();
            Turret t = (Turret)g.block;
            var ammo = t instanceof ItemTurret i ? i.ammoTypes.values() : t instanceof LiquidTurret i ? i.ammoTypes.values() : t instanceof ContinuousLiquidTurret i ? i.ammoTypes.values() : null;
            float more = 0f, burst = 0f;
            if(ammo != null) for(BulletType a : ammo){
                more = Math.max(more, a.rangeChange);
                if(a.splashDamage > 0f && a.collidesGround) burst = Math.max(burst, a.splashDamageRadius);
            }
            float reach = t.range + more, wide = burst;
            l.add(new Fire(g.x, g.y, reach));
            if(burst > 0f && tree != null) tree.intersect(g.x - reach, g.y - reach, reach * 2f, reach * 2f, b -> {
                if(Mathf.dst(b.x, b.y, g.x, g.y) - b.block.size * tilesize / 2f < reach && (scars == null ? b.damaged() : scars.hurt(b))) near.put(b, Math.max(near.get(b, 0f), wide));
            });
        }
        for(var e : near) l.add(new Fire(e.key.x, e.key.y, e.value + (e.key.block.size / 2f + 1f) * tilesize));
        return l;
    }

    /** the test of the game: a turret shoots at whatever has its middle less than half its own size out of reach */
    static boolean shot(Seq<Fire> fire, Block b, int x, int y){
        for(Fire f : fire) if(Mathf.dst(x * tilesize + b.offset, y * tilesize + b.offset, f.x, f.y) - b.size * tilesize / 2f < f.r) return true;
        return false;
    }

    /** Hands the big arrays back; nothing may use this one any more. */
    void done(){
        oldFree = free;
        oldBad = bad;
        oldRich = rich;
        for(short[] t : taken) if(t != null) oldTaken.add(t);
    }

    private void ring(Building c){
        for(Point2 e : Edges.getEdges(c.block.size)) kept.add(c.tile.x + e.x + (c.tile.y + e.y) * w);
    }

    private void keep(Block b, int x, int y){
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++) kept.add(cx + cy * w);
    }

    /** Takes in one building of ours. @param wanted items that projectors use */
    void look(Building b, long wanted){
        if(b.block.insulated) walls = true;
        if(b.block instanceof PowerNode) nodes.add(b);
        if(b instanceof StorageBuild s){
            if(s.linkedCore != null) ring(b);
            else stores.add(b);
        }
        long gives = gives(b);
        boolean belt = b.block instanceof Conveyor || b.block instanceof Duct || b.block instanceof StackConveyor;
        //a belt that ends in the open with something else on it would push that at whatever comes to stand there
        if(belt && (gives & ~wanted) != 0){
            int x = b.tile.x + Geometry.d4x(b.rotation), y = b.tile.y + Geometry.d4y(b.rotation);
            if(world.build(x, y) == null) kept.add(x + y * w);
        }
        if(tidy){
            //somebody goes on with a belt that ends here, or hands something to one that nothing feeds yet
            if(belt){
                if(gives == 0 && b.front() == null && (along(b) & ~wanted) != 0) lane(b, b.rotation, 1);
                if(!b.proximity.contains(o -> o != b.front() && (o.block instanceof mindustry.world.blocks.Autotiler ? o.front() == b : Flow.moves(o.block) && AuraHalo.family(o.block) < 0))) lane(b, b.rotation + 2, 1);
            }else if(b.block.rotate && b.block.outputsPayload){
                //new units come out in front and need as much room as they are big; what is made bigger comes in from behind
                lane(b, b.rotation, b.block.size);
                if(b.block.acceptsPayload) lane(b, b.rotation + 2, b.block.size);
            }
        }
        if((gives & wanted) == 0) return;
        if(belt) feed(b, b.tile.x + Geometry.d4x(b.rotation), b.tile.y + Geometry.d4y(b.rotation), gives, true);
        else for(Point2 e : Edges.getEdges(b.block.size)){
            int x = b.tile.x + e.x, y = b.tile.y + e.y;
            if(b instanceof ItemBridge.ItemBridgeBuild i){
                //a bridge end gives to every side but the one it comes from
                int side = b.relativeTo(x, y);
                boolean back = false;
                for(int k = 0; k < i.incoming.size; k++) back |= b.relativeTo(Point2.x(i.incoming.get(k)), Point2.y(i.incoming.get(k))) == side;
                if(back) continue;
            }
            feed(b, x, y, gives, false);
        }
    }

    /** What the belt that ends here brings now and then, everything when that can't be told. */
    private static long along(Building end){
        Building b = end;
        for(int i = 0; i < 100 && b != null; i++){
            long m = Flow.present(b);
            if(m != 0) return m;
            Building at = b;
            b = b.proximity.find(o -> o.block instanceof mindustry.world.blocks.Autotiler && o.front() == at);
        }
        return -1L;
    }

    /** Keeps the tiles free that lie on one side of it, as wide as it is. */
    private void lane(Building b, int side, int deep){
        int dx = Geometry.d4x(side), dy = Geometry.d4y(side), lx = Plan.lo(b.block, b.tile.x), ly = Plan.lo(b.block, b.tile.y), s = b.block.size;
        for(int d = 0; d < deep; d++) for(int i = 0; i < s; i++){
            int x = dx == 0 ? lx + i : dx > 0 ? lx + s + d : lx - 1 - d, y = dy == 0 ? ly + i : dy > 0 ? ly + s + d : ly - 1 - d;
            if(x >= 0 && y >= 0 && x < w && y < h) kept.add(x + y * w);
        }
    }

    private void feed(Building b, int x, int y, long items, boolean belt){
        if(x < 0 || y < 0 || x >= w || y >= h || world.build(x, y) != null) return;
        Feed f = new Feed();
        f.from = b;
        f.items = items;
        f.belt = belt;
        feeds.get(x + y * w, () -> new Seq<>(2)).add(f);
    }

    /** What this building would put into a neighbour that takes it, by what it makes or holds now. */
    static long gives(Building b){
        Block k = b.block;
        long m = 0;
        if(k instanceof GenericCrafter g){
            if(g.outputItems != null && b.efficiency > 0.01f) for(ItemStack s : g.outputItems) m |= Flow.bit(s.item);
            return m;
        }
        if(k instanceof ItemSource) return b.config() instanceof Item i ? Flow.bit(i) : 0;
        if(b instanceof Unloader.UnloaderBuild u){
            for(Building o : b.proximity) if(o.items != null && o.canUnload() && !Flow.carrier(o.block)) for(Item i : content.items()) if(o.items.has(i)) m |= Flow.bit(i);
            return u.sortItem == null ? m : m & Flow.bit(u.sortItem);
        }
        if(b instanceof ItemBridge.ItemBridgeBuild i) return i.link == -1 && i.incoming.size > 0 ? Flow.present(b) : 0;
        if(k instanceof MassDriver) return b instanceof MassDriver.MassDriverBuild d && d.link == -1 ? Flow.present(b) : 0;
        if(k instanceof Conveyor || k instanceof Duct || k instanceof StackConveyor || k instanceof Router) return Flow.present(b);
        return 0;
    }

    void rows(int from, int to){
        for(int y = from; y < Math.min(to, h); y++){
            int run = 0, good = 0;
            for(int x = 0; x < w; x++){
                Tile t = world.rawTile(x, y);
                boolean ok = (t.build == null && (t.block() == Blocks.air || t.block().alwaysReplace) || through && t.build != null && t.team() == player.team() && AuraHalo.family(t.block()) >= 0) && !t.floor().isDeep() && t.floor().placeableOn && !kept.contains(x + y * w) && world.getDarkness(x, y) < 3;
                if(ok && Auto.board.reserved(x,y)) ok=false;
                free[x + y * w] = ok;
                if(!ok) run++;
                bad[x + 1 + (y + 1) * (w + 1)] = bad[x + 1 + y * (w + 1)] + run;
                if(ok && tidy && rich(t)) good++;
                rich[x + 1 + (y + 1) * (w + 1)] = rich[x + 1 + y * (w + 1)] + good;
            }
        }
    }

    /** Fills in where a building of this size doesn't fit. */
    void fits(int size, int from, int to){
        if(taken[size] == null){
            oldTaken.removeAll(t -> t.length != w * h);
            taken[size] = oldTaken.isEmpty() ? new short[w * h] : oldTaken.pop();
        }
        short[] t = taken[size];
        for(int y = from; y < Math.min(to, h); y++) for(int x = 0; x < w; x++){
            int x0 = x - (size - 1) / 2, y0 = y - (size - 1) / 2, x1 = x0 + size, y1 = y0 + size;
            boolean no = x0 < 0 || y0 < 0 || x1 > w || y1 > h || bad[x1 + y1 * (w + 1)] - bad[x0 + y1 * (w + 1)] - bad[x1 + y0 * (w + 1)] + bad[x0 + y0 * (w + 1)] > 0;
            t[x + y * w] = (short)(no ? 1 : 0);
        }
        //nor where an enemy base would shoot at it, for that breaks what stands around it too
        float half = size * tilesize / 2f, off = (size + 1) % 2 * tilesize / 2f;
        for(Fire g : fire){
            float r = g.r + half;
            for(int y = Math.max(from, (int)((g.y - r - off) / tilesize)); y < Math.min(Math.min(to, h), (g.y + r - off) / tilesize + 1); y++){
                float dy = y * tilesize + off - g.y;
                if(Math.abs(dy) >= r) continue;
                float dx = Mathf.sqrt(r * r - dy * dy);
                for(int x = Math.max(0, Mathf.ceil((g.x - dx - off) / tilesize)); x <= Math.min(w - 1, (int)((g.x + dx - off) / tilesize)); x++) t[x + y * w]++;
            }
        }
    }

    /** The same for a size that isn't searched, nodes and stores. */
    boolean hot(int size, int x, int y){
        if(fire.isEmpty()) return false;
        boolean[] t = hot[size];
        if(t == null){
            t = hot[size] = new boolean[w * h];
            float half = size * tilesize / 2f, off = (size + 1) % 2 * tilesize / 2f;
            for(Fire g : fire){
                Slice.breathe();
                float r = g.r + half;
                for(int cy = Math.max(0, (int)((g.y - r - off) / tilesize)); cy < Math.min(h, (g.y + r - off) / tilesize + 1); cy++){
                    float dy = cy * tilesize + off - g.y;
                    if(Math.abs(dy) >= r) continue;
                    float dx = Mathf.sqrt(r * r - dy * dy);
                    int from = Math.max(0, Mathf.ceil((g.x - dx - off) / tilesize)), to = Math.min(w, (int)((g.x + dx - off) / tilesize) + 1);
                    //the root is rounded: the ends are asked the same way as in shot()
                    while(from < to && Mathf.dst(from * tilesize + off, cy * tilesize + off, g.x, g.y) - half >= g.r) from++;
                    while(from < to && Mathf.dst((to - 1) * tilesize + off, cy * tilesize + off, g.x, g.y) - half >= g.r) to--;
                    if(from < to) java.util.Arrays.fill(t, from + cy * w, to + cy * w, true);
                }
            }
        }
        return x >= 0 && y >= 0 && x < w && y < h && t[x + y * w];
    }

    // ---- the ground, and who else could use it ----

    /** Ore, the foot of a wall with ore, heat or steam. What can't be mined by hand, plain sand, lies everywhere and doesn't count. */
    static boolean rich(Tile t){
        if(t.overlay().itemDrop != null || t.floor().itemDrop != null && !t.floor().playerUnmineable) return true;
        if(warm == null){
            warm = new Seq<>();
            for(Block b : content.blocks()) if(b instanceof ThermalGenerator g) warm.addUnique(g.attribute);
        }
        for(Attribute a : warm) if(t.floor().attributes.get(a) > 0f) return true;
        for(Point2 d : Geometry.d4){
            Tile n = t.nearby(d);
            if(n != null && n.wallDrop() != null) return true;
        }
        return false;
    }

    /** good tiles under something of this size */
    int rich(int size, int x, int y){
        int x0 = x - (size - 1) / 2, y0 = y - (size - 1) / 2, x1 = x0 + size, y1 = y0 + size;
        return x0 < 0 || y0 < 0 || x1 > w || y1 > h ? 0 : rich[x1 + y1 * (w + 1)] - rich[x0 + y1 * (w + 1)] - rich[x1 + y0 * (w + 1)] + rich[x0 + y0 * (w + 1)];
    }

    int rich(Seq<BuildPlan> plans){
        return plans.sum(p -> rich(p.block.size, p.x, p.y));
    }

    /**
     * What a place counts for once the ground it takes is reckoned with, 1 where nobody misses that. One number and one place for
     * it, so that a better judge of the ground can take over here.
     * Good ground has to be worth it twice, all of it four times: a projector reaches far and can stand beside, a drill can't. The
     * same twice in the middle of an open field, where a whole factory would fit; one that only leaves a gap to its neighbours
     * gives way to the next that doesn't. Never 0, so where there is nothing else it may still stand, and never more than 1: the
     * search passes over what gives too little even then.
     */
    float land(int size, int x, int y){
        if(!tidy) return 1f;
        int good = rich(size, x, y), at = x + y * w;
        float f = good == 0 ? 1f : 0.5f - 0.25f * good / (size * size);
        //something a tile bigger on every side fits here as well, so it touches nothing; two tiles bigger, then it stands alone
        if(clear(size + 2, at)) f *= clear(size + 4, at) ? 0.5f : 0.9f;
        return f;
    }

    private boolean clear(int size, int at){
        return size < taken.length && taken[size] != null && taken[size][at] == 0;
    }

    /** Marks where buildings of each size no longer fit once this one stands, or do again. */
    void block(Block b, int x, int y, int by){
        for(int size = 1; size < taken.length; size++){
            short[] t = taken[size];
            if(t == null) continue;
            for(int cx = Plan.lo(b, x) - size / 2; cx <= Plan.hi(b, x) + (size - 1) / 2; cx++) for(int cy = Plan.lo(b, y) - size / 2; cy <= Plan.hi(b, y) + (size - 1) / 2; cy++)
                if(cx >= 0 && cy >= 0 && cx < w && cy < h) t[cx + cy * w] += by;
        }
    }

    boolean free(int x, int y){
        return x >= 0 && y >= 0 && x < w && y < h && free[x + y * w];
    }

    boolean free(Block b, int x, int y, Seq<BuildPlan> others){
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++) if(!free(cx, cy)) return false;
        for(BuildPlan p : others) if(Plan.overlap(b, x, y, p.block, p.x, p.y)) return false;
        return !hot(b.size, x, y);
    }

    // ---- power ----

    float spare(PowerGraph g){
        if(!spare.containsKey(g)) spare.put(g, surplus(g));
        return spare.get(g, 0f);
    }

    /** the grid that the last place asked about would have hung on, had it had enough to spare */
    @Nullable PowerGraph lean;

    /** What may be taken from a grid in a tick; a twentieth of what it makes stays as air. */
    float margin(PowerGraph g){
        return spare(g) - makes(g) * 0.05f;
    }

    /** what a grid made when somebody asked first in this round, per tick */
    float makes(PowerGraph g){
        if(!makes.containsKey(g)) makes.put(g, made(g));
        return makes.get(g, 0f);
    }

    /** what a grid makes in a tick of the plain length, however long the frames are */
    static float made(PowerGraph g){
        float old = Time.delta;
        Time.delta = 1f;
        float s = g.getPowerProduced();
        Time.delta = old;
        return s;
    }

    /** what a grid makes and doesn't need in a tick, right now; what its batteries hold isn't counted */
    static float surplus(PowerGraph g){
        return Power.surplus(g);
    }

    private static class Dark{
        ObjectSet<PowerGraph> poor;
        boolean[] at;
    }

    /**
     * Tiles where this block would be tied to a grid that can't carry it, because one of its nodes with a free slot reaches there:
     * {@link #wire} says no to all of them. Null when there are none.
     * @param air a twentieth of what the grid makes isn't touched
     */
    @Nullable boolean[] dark(Block b, float draw, boolean air){
        if(b.consPower == null) return null;
        ObjectSet<PowerGraph> poor = new ObjectSet<>();
        for(Building n : nodes) if(n.power.graph != null && (air ? margin(n.power.graph) : spare(n.power.graph)) < draw && live(n.power.graph)) poor.add(n.power.graph);
        if(poor.isEmpty()) return null;
        Dark d = dark.get(b);
        if(d != null && d.poor.equals(poor)) return d.at;
        if(d == null) dark.put(b, d = new Dark());
        d.poor = poor;
        d.at = new boolean[w * h];
        float s = b.size * tilesize;
        for(Building n : nodes){
            PowerNode k = (PowerNode)n.block;
            if(!poor.contains(n.power.graph) || !k.autolink || n.power.links.size + slots.get(n, 0) >= k.maxNodes) continue;
            Slice.breathe();
            float r = k.laserRange * tilesize;
            int far = Mathf.ceil(k.laserRange + (b.size + k.size) / 2f) + 1;
            for(int y = Math.max(0, n.tile.y - far); y <= Math.min(h - 1, n.tile.y + far); y++) for(int x = Math.max(0, n.tile.x - far); x <= Math.min(w - 1, n.tile.x + far); x++)
                if(!d.at[x + y * w] && in(n.x, n.y, r, x * tilesize + b.offset, y * tilesize + b.offset, s) && !(walls && PowerNode.insulated(x, y, n.tile.x, n.tile.y))) d.at[x + y * w] = true;
        }
        IntMap<PowerGraph> old = wired.get(b);
        if(old != null) for(var e : old) d.at[e.key] = false;
        return d.at;
    }

    /** The grid that something standing here most likely hangs on, null when no node reaches it. */
    @Nullable PowerGraph near(Block b, int x, int y){
        if(b.consPower == null) return null;
        float px = x * tilesize + b.offset, py = y * tilesize + b.offset;
        Building best = null;
        for(Building n : nodes) if(in(n.x, n.y, ((PowerNode)n.block).laserRange * tilesize, px, py, b.size * tilesize) && live(n.power.graph) && (best == null || n.dst2(px, py) < best.dst2(px, py))) best = n;
        return best == null ? null : best.power.graph;
    }

    static class Wire{
        PowerGraph grid;
        /** a node that goes up with it, when no standing one reaches */
        @Nullable BuildPlan node;
        final Seq<Building> through = new Seq<>(2);
    }

    /** a lone node is no grid that anybody would mind */
    private static boolean live(PowerGraph g){
        return g.producers.size > 0 || g.consumers.size > 0 || g.batteries.size > 0;
    }

    private static boolean passes(Block a, Block b){
        return !(a.consumesPower && b.consumesPower && !a.outputsPower && !b.outputsPower && !a.conductivePower && !b.conductivePower) && !a.insulated && !b.insulated;
    }

    /**
     * What would power a building here. The game links a new consumer by itself to a node of every grid in reach, so where two
     * grids overlap it would tie them together; such places are refused.
     * @param more grids of nodes that are planned already
     * @return null when nothing does
     */
    @Nullable Wire wire(Block b, int x, int y, Seq<BuildPlan> others, ObjectMap<BuildPlan, PowerGraph> more, float need){
        Wire l = new Wire();
        lean = null;
        if(b.consPower == null) return l;
        //one that stays where it is keeps its links, whatever else is in reach
        IntMap<PowerGraph> old = wired.get(b);
        if(old != null && old.containsKey(x + y * w)){
            l.grid = old.get(x + y * w);
            return l;
        }
        ObjectSet<PowerGraph> grids = new ObjectSet<>();
        for(Point2 e : Edges.getEdges(b.size)){
            Building o = world.build(x + e.x, y + e.y);
            if(o != null && o.team == player.team() && o.power != null && passes(b, o.block) && live(o.power.graph)) grids.add(o.power.graph);
        }
        float px = x * tilesize + b.offset, py = y * tilesize + b.offset, s = b.size * tilesize;
        for(var e : more) if(e.key.block instanceof PowerNode n && in(e.key.x * tilesize + n.offset, e.key.y * tilesize + n.offset, n.laserRange * tilesize, px, py, s)) grids.add(e.value);
        Seq<Building> close = new Seq<>();
        for(Building n : nodes){
            PowerNode k = (PowerNode)n.block;
            if(!k.autolink || n.power.links.size + slots.get(n, 0) >= k.maxNodes || !in(n.x, n.y, k.laserRange * tilesize, px, py, s) || PowerNode.insulated(x, y, n.tile.x, n.tile.y)) continue;
            close.add(n);
        }
        close.sort(n -> n.dst2(px, py));
        for(Building n : close) if(live(n.power.graph) && grids.add(n.power.graph)) l.through.add(n);
        if(grids.size > 1) return null;
        if(grids.size == 1){
            l.grid = grids.first();
            if(spare(l.grid) >= need) return l;
            lean = l.grid;
            return null;
        }

        //one node that reaches both the projector and something on a grid
        for(Block k : wires){
            PowerNode node = (PowerNode)k;
            float r = node.laserRange * tilesize;
            int reach = Mathf.ceil(node.laserRange) + b.size;
            Seq<Building> ends = new Seq<>();
            float far = r * 2 + s + 16f;
            player.team().data().buildingTree.intersect(px - far, py - far, far * 2, far * 2, o -> {
                if(o.power == null || !o.block.connectedPower || !(o.block.consumesPower || o.block.outputsPower || o.block instanceof PowerNode)) return;
                if(o.block instanceof PowerNode n && o.power.links.size + slots.get(o, 0) >= n.maxNodes) return;
                if(!live(o.power.graph)) return;
                if(spare(o.power.graph) >= need) ends.add(o);
                else if(lean == null || spare(o.power.graph) > spare(lean)) lean = o.power.graph;
            });
            if(ends.isEmpty()) continue;
            ends.sort(o -> (o.block instanceof PowerNode ? 0f : 1e6f) + o.dst2(px, py));
            BuildPlan best = null;
            Building to = null;
            float least = Float.MAX_VALUE;
            for(int nx = x - reach; nx <= x + reach; nx++) for(int ny = y - reach; ny <= y + reach; ny++){
                float mx = nx * tilesize + node.offset, my = ny * tilesize + node.offset;
                float d = Mathf.dst2(mx, my, px, py) + (tidy ? rich(node.size, nx, ny) * 1e6f : 0f);
                if(d >= least || !in(mx, my, r, px, py, s) || Plan.overlap(node, nx, ny, b, x, y) || !free(node, nx, ny, others)) continue;
                if(Neck.exposedRelay(node,nx,ny) || GunRow.why(node,nx,ny)!=null ||
                    PowerNode.insulated(nx, ny, x, y) || touches(node, nx, ny)) continue;
                for(int i = 0; i < Math.min(ends.size, 12); i++){
                    Building o = ends.get(i);
                    if(!in(mx, my, r, o.x, o.y, o.hitSize()) || PowerNode.insulated(nx, ny, o.tile.x, o.tile.y)) continue;
                    least = d;
                    to = o;
                    best = new BuildPlan(nx, ny, 0, node, new Point2[]{new Point2(x - nx, y - ny), new Point2(o.tile.x - nx, o.tile.y - ny)});
                    break;
                }
            }
            if(best == null) continue;
            l.node = best;
            l.grid = to.power.graph;
            if(to.block instanceof PowerNode) l.through.add(to);
            return l;
        }
        return null;
    }

    /** a node beside something with power is part of that grid at once, wanted or not */
    private boolean touches(Block b, int x, int y){
        for(Point2 e : Edges.getEdges(b.size)){
            Building o = world.build(x + e.x, y + e.y);
            if(o != null && o.power != null && passes(b, o.block)) return true;
        }
        return false;
    }

    private static boolean in(float nx, float ny, float range, float x, float y, float size){
        return Intersector.overlaps(Tmp.cr1.set(nx, ny, range), Tmp.r1.setCentered(x, y, size, size));
    }

    // ---- items ----

    /**
     * Whether anything here could change what the belts do. A projector hands nothing on, so that takes a belt or a bridge that
     * ends in it, or an unloader or a store that comes with it. Following all belts of a big base takes tens of milliseconds.
     */
    boolean stirs(Seq<BuildPlan> plans){
        return plans.contains(p -> {
            if(p.block instanceof PowerNode) return false;
            if(AuraHalo.family(p.block) < 0) return true;
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(feeds.containsKey(x + y * w)) return true;
            for(Point2 e : Edges.getEdges(p.block.size)){
                Building o = world.build(p.x + e.x, p.y + e.y);
                if(o instanceof ItemBridge.ItemBridgeBuild) return true;
                if(o == null || !(o.block instanceof Conveyor || o.block instanceof Duct || o.block instanceof StackConveyor)) continue;
                int fx = o.tile.x + Geometry.d4x(o.rotation), fy = o.tile.y + Geometry.d4y(o.rotation);
                if(fx >= Plan.lo(p.block, p.x) && fx <= Plan.hi(p.block, p.x) && fy >= Plan.lo(p.block, p.y) && fy <= Plan.hi(p.block, p.y)) return true;
            }
            return false;
        });
    }

    /** items a building here gets from what stands around it */
    long fed(Block b, int x, int y){
        long m = 0, takes = Flow.filter(b);
        IntMap<Long> old = known.get(b);
        if(old != null) m |= old.get(x + y * w, 0L);
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++){
            Seq<Feed> l = feeds.get(cx + cy * w);
            if(l != null) for(Feed f : l) if(!f.belt || (f.items & ~takes) == 0) m |= f.items & takes;
        }
        return m;
    }

    /**
     * Unloaders between a store and a projector, one for each item and every one of them set to it: an unset one would hand
     * silicon and phase fabric to whatever else it touches.
     * @return null when they don't fit
     */
    @Nullable Seq<BuildPlan> taps(Block b, int x, int y, Block store, int sx, int sy, Seq<Item> items, Seq<BuildPlan> others){
        if(tap == null) return null;
        Seq<BuildPlan> l = new Seq<>();
        for(Point2 e : Edges.getEdges(b.size)){
            if(l.size == items.size) break;
            int tx = x + e.x, ty = y + e.y;
            if(!free(tx, ty) || Plan.overlap(tap, tx, ty, store, sx, sy) || others.contains(p -> Plan.overlap(tap, tx, ty, p.block, p.x, p.y))) continue;
            boolean touches = false, clean = true;
            for(Point2 d : Geometry.d4){
                int cx = tx + d.x, cy = ty + d.y;
                if(cx >= Plan.lo(store, sx) && cx <= Plan.hi(store, sx) && cy >= Plan.lo(store, sy) && cy <= Plan.hi(store, sy)){
                    touches = true;
                    continue;
                }
                if(cx >= Plan.lo(b, x) && cx <= Plan.hi(b, x) && cy >= Plan.lo(b, y) && cy <= Plan.hi(b, y)) continue;
                Building o = world.build(cx, cy);
                //it would feed or empty anything else that has to do with items
                if(o != null && Flow.moves(o.block)) clean = false;
            }
            if(touches && clean) l.add(new BuildPlan(tx, ty, 0, tap, items.get(l.size)));
        }
        return l.size == items.size ? l : null;
    }

    /** nothing around it would push items in or pull them out */
    private boolean alone(Block b, int x, int y){
        for(Point2 e : Edges.getEdges(b.size)){
            Building o = world.build(x + e.x, y + e.y);
            if(o != null && Flow.moves(o.block)) return false;
        }
        return true;
    }

    /** A new store with its unloaders beside the projector, to be filled by hand. The store is the first plan. */
    @Nullable Seq<BuildPlan> larder(Block b, int x, int y, Seq<Item> items, Seq<BuildPlan> others){
        if(box == null || tap == null) return null;
        int far = 1 + b.size;
        for(int any = tidy ? 0 : 1; any < 2; any++) for(int sx = x - far - 1; sx <= x + far + 1; sx++) for(int sy = y - far - 1; sy <= y + far + 1; sy++){
            if(any == 0 && rich(box.size, sx, sy) > 0) continue;
            if(Plan.overlap(box, sx, sy, b, x, y) || !free(box, sx, sy, others) || !alone(box, sx, sy)) continue;
            Seq<BuildPlan> t = taps(b, x, y, box, sx, sy, items, others);
            if(t == null) continue;
            t.insert(0, new BuildPlan(sx, sy, 0, box));
            return t;
        }
        return null;
    }

    boolean holds(Building s, Seq<Item> items){
        return !items.contains(i -> s.items.get(i) < s.block.itemCapacity * enough);
    }

    /** What the buildings around a standing one hand it, whether it gets it right now or not. */
    static long gets(Building b){
        long m = 0;
        for(Building o : b.proximity){
            if((o.block instanceof Conveyor || o.block instanceof Duct || o.block instanceof StackConveyor) && o.front() != b) continue;
            m |= gives(o);
        }
        return m & Flow.filter(b.block);
    }

    /** A store beside an unloader that is set to this item and hands it to the building; null when nothing of the kind is there. */
    static @Nullable Building pantry(Building b, Item item){
        for(Building o : b.proximity) if(o instanceof Unloader.UnloaderBuild u && u.sortItem == item)
            for(Building s : o.proximity) if(s instanceof StorageBuild t && t.linkedCore == null && !(s.block instanceof CoreBlock)) return s;
        return null;
    }

    /** nobody but a hand brings anything to this store */
    static boolean byHand(Building s){
        return !s.proximity.contains(o -> Flow.moves(o.block) && !(o.block instanceof Unloader) && AuraHalo.family(o.block) < 0);
    }

    /** A store that already holds all of it, one tile away. */
    @Nullable Seq<BuildPlan> beside(Block b, int x, int y, Seq<Item> items, Seq<BuildPlan> others){
        for(Building s : stores){
            if(Math.max(Math.abs(s.tile.x - x), Math.abs(s.tile.y - y)) > b.size + s.block.size || !holds(s, items)) continue;
            Seq<BuildPlan> t = taps(b, x, y, s.block, s.tile.x, s.tile.y, items, others);
            if(t != null) return t;
        }
        return null;
    }
}
