package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Finds places for a blueprint. Every rule is a set of bits, one for each corner position, so that all positions of a
 * map are sorted out 64 at a time; only the best of what is left gets looked at closely.
 */
public class Site{
    /** Where a line will go to or come from. The name is the item or liquid, so that it is measured to the right end. */
    static class Pull{
        final int x, y;
        /** 1 = one line of one belt */
        final float weight;
        final String name;

        Pull(int x, int y, float weight, String name){
            this.x = x;
            this.y = y;
            this.weight = weight;
            this.name = name;
        }
    }

    static class Spot{
        final Print print;
        /** lower left corner of the blueprint on the map */
        final int x, y;
        /** higher is better, about the number of belt tiles saved */
        float score;
        final Seq<String> good = new Seq<>(), bad = new Seq<>();

        Spot(Print print, int x, int y){
            this.print = print;
            this.x = x;
            this.y = y;
        }

        int cx(){
            return x + print.width / 2;
        }

        int cy(){
            return y + print.height / 2;
        }

        String text(){
            return "corner " + x + "," + y + " centre " + cx() + "," + cy() + " (" + print.width + "x" + print.height + (print.rotation > 0 ? ", turned " + print.rotation * 90 + "°" : "") + ")"
                + (good.any() ? ": " + good.toString(", ") : "") + (bad.any() ? (good.any() ? "; but " : ": ") + bad.toString(", ") : "");
        }

        @Override
        public String toString(){
            return text();
        }
    }

    // ---- what the last search did, for tests and for the log ----
    static int lastPlaces, lastLooked, lastChecked;
    static boolean lastCut;

    /** no more positions than this get their lines measured, so that one search can't hold up the game */
    static int most = 60000;

    /** milliseconds by step, when somebody wants to know */
    static @Nullable StringBuilder clocks;
    private static long since;

    private static void clock(String what){
        if(clocks == null) return;
        long t = System.nanoTime();
        if(what != null) clocks.append(what).append(' ').append((t - since) / 100000 / 10f).append(' ');
        since = System.nanoTime();
    }

    static Seq<Spot> find(Grid g, Seq<Print> turns, Seq<Pull> pulls, @Nullable int[] near, int radius, int max){
        clock(null);
        Field f = field(g, near, radius);
        Seq<Spot> l = new Search(f, turns, pulls, max, true).run();
        //rather a place right beside somebody's belt than none
        return l.any() ? l : new Search(f, turns, pulls, max, false).run();
    }

    /** What the map says stays the same while nothing gets added to the plan, only the circle to search in changes. */
    private static Field field(Grid g, @Nullable int[] near, int radius){
        Field f = g.field == null ? g.field = new Field(g) : g.field;
        f.near = near;
        f.radius = radius;
        return f;
    }

    /** Which rule leaves no place, as the second half of a sentence that says so. */
    static String whyNone(Grid g, Seq<Print> turns, @Nullable int[] near, int radius){
        for(BuildPlan p : turns.first().plans) if(Plan.available(p.block) != null) return Plan.available(p.block);
        Field f = field(g, near, radius);
        String[] names = null;
        long[] alone = null, without = null;
        long all = 0;
        for(Print p : turns){
            Turn t = new Turn(f, p, true);
            if(names == null){
                names = t.names.toArray(String.class);
                alone = new long[names.length];
                without = new long[names.length];
            }
            for(int i = 0; i < names.length; i++){
                alone[i] += count(t.rules.get(i));
                long[] rest = f.full();
                for(int k = 0; k < names.length; k++) if(k != i) both(rest, t.rules.get(k));
                without[i] += count(rest);
            }
            long[] every = f.full();
            for(long[] r : t.rules) both(every, r);
            all += count(every);
        }
        if(all > 0) return places(all) + (all == 1 ? " fits, but there not" : " fit, but in none of them") + " every way in and out gets a free tile of its own";
        Seq<String> l = new Seq<>();
        int worst = -1;
        for(int i = 0; i < names.length; i++) if(alone[i] == 0) return "none has " + names[i];
        for(int i = 0; i < names.length; i++) if(worst < 0 || without[i] > without[worst]) worst = i;
        if(without[worst] > 0 && worst == 0) return places(without[worst]) + (without[worst] == 1 ? " fits" : " fit") + ", but further away than that";
        if(without[worst] > 0) return places(without[worst]) + (without[worst] == 1 ? " has" : " have") + " everything but " + names[worst];
        Integer[] order = new Integer[names.length];
        for(int i = 0; i < order.length; i++) order[i] = i;
        long[] a = alone;
        Arrays.sort(order, (i, k) -> Long.compare(a[i], a[k]));
        for(int i = 0; i < Math.min(2, order.length); i++) l.add(names[order[i]] + " (" + places(a[order[i]]) + ")");
        return "several things are missing at once, the rarest are " + l.toString(" and ");
    }

    private static String places(long n){
        return n + (n == 1 ? " place" : " places");
    }

    // ---- sets of tiles and positions ----

    static long count(long[] b){
        long n = 0;
        for(long l : b) n += Long.bitCount(l);
        return n;
    }

    static void both(long[] a, long[] b){
        for(int i = 0; i < a.length; i++) a[i] &= b[i];
    }

    interface Tiles{
        boolean at(int x, int y);
    }

    /** What the map says, the same for every rotation. */
    static class Field{
        final Grid g;
        final int w, h, words;
        @Nullable int[] near;
        int radius;
        /** free for things on the ground, for pipes, and for larger things that swim */
        final long[] land, floats, swims, danger;
        private long[] lined, upright, stores, liquidTakers;
        private long[][] pushed = new long[5][], spilled = new long[5][];
        /** things that would take an item that is handed to them: with stores, without, and everything an unloader could trade with */
        private long[][] takers = new long[3][];
        private final ObjectMap<Block, byte[][]> dug = new ObjectMap<>();
        private final ObjectMap<String, long[]> digging = new ObjectMap<>();
        private final ObjectMap<Block, byte[]> special = new ObjectMap<>();
        private final ObjectMap<Liquid, long[]> wet = new ObjectMap<>();

        final boolean dangerous;
        /** turrets of ours that reach a tile */
        final byte[] ground, air;
        final boolean turrets;
        /** tiles to the next node of a grid that makes power */
        final @Nullable short[] power;
        /** sum over everything below and left: tiles near the enemy's ground route */
        final @Nullable int[] road;
        /** tiles where something stands, and those beside them; everything else has no neighbours to mind */
        private final int[] full, beside;

        Field(Grid g){
            this.g = g;
            w = g.w;
            h = g.h;
            words = (w + 63) / 64;
            land = new long[words * h];
            floats = new long[words * h];
            swims = new long[words * h];
            IntSeq on = new IntSeq(), by = new IntSeq();
            boolean[] seen = new boolean[w * h];
            for(int y = 0, i = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++, i++){
                if(g.block[i] != null){
                    on.add(i);
                    for(int d = 0; d < 4; d++){
                        int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d), n = nx + ny * w;
                        if(!g.in(nx, ny) || seen[n]) continue;
                        seen[n] = true;
                        by.add(n);
                    }
                }else if((g.ground[i] & (Grid.wall | Grid.slot)) == 0){
                    swims[x / 64 + y * words] |= 1L << x;
                    if((g.ground[i] & Grid.offshore) == 0) floats[x / 64 + y * words] |= 1L << x;
                    if((g.ground[i] & Grid.deep) == 0) land[x / 64 + y * words] |= 1L << x;
                }
            }
            full = on.toArray();
            beside = by.toArray();
            danger = new long[words * h];
            for(var d : state.teams.active) if(d.team != g.team) for(Building b : d.buildings){
                Slice.tick();
                if(b.block instanceof Turret t && t.targetGround && !b.inFogTo(g.team)) disc(b.x / 8f, b.y / 8f, t.range / 8f + 1f, danger);
            }
            if(state.rules.waves && state.hasSpawns()) spawner.eachGroundSpawn((x, y) -> disc(x, y, state.rules.dropZoneRadius / 8f + 1f, danger));

            dangerous = count(danger) > 0;
            clock("ground");
            ground = new byte[w * h];
            air = new byte[w * h];
            Seq<Building> own = View.turrets(g.team.data());
            turrets = own.any();
            for(Building b : own){
                Turret t = (Turret)b.block;
                disc(b.x / 8f, b.y / 8f, t.range / 8f, (x, y) -> {
                    int i = x + y * w;
                    if(t.targetGround && ground[i] < 100) ground[i]++;
                    if(t.targetAir && air[i] < 100) air[i]++;
                });
            }
            clock("turrets");
            IntSeq from = new IntSeq();
            for(Building b : g.team.data().buildings) if(b.block instanceof PowerNode && b.power != null && b.power.graph.producers.size > 0) from.add(b.tile.x + b.tile.y * w);
            power = from.isEmpty() ? null : far(from);
            clock("power");
            byte[] route = null;
            try{
                route = route();
            }catch(RuntimeException e){
                Log.err("[claude-control] enemy route", e);
            }
            if(route == null) road = null;
            else{
                road = new int[(w + 1) * (h + 1)];
                for(int y = 0; y < h; y++, Slice.check()) for(int x = 0, row = 0; x < w; x++){
                    row += route[x + y * w];
                    road[x + 1 + (y + 1) * (w + 1)] = road[x + 1 + y * (w + 1)] + row;
                }
            }
            clock("road");
        }

        /** Steps to the nearest of these, straight or slanting, whatever lies between. */
        private short[] far(IntSeq from){
            short[] d = new short[w * h];
            Arrays.fill(d, (short)10000);
            for(int i = 0; i < from.size; i++) d[from.get(i)] = 0;
            //once down and once up is enough for a distance that doesn't care about walls
            for(int y = 0, i = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++, i++){
                int v = d[i];
                if(x > 0) v = Math.min(v, d[i - 1] + 1);
                if(y > 0){
                    v = Math.min(v, d[i - w] + 1);
                    if(x > 0) v = Math.min(v, d[i - w - 1] + 1);
                    if(x < w - 1) v = Math.min(v, d[i - w + 1] + 1);
                }
                d[i] = (short)v;
            }
            for(int y = h - 1, i = w * h - 1; y >= 0; y--, Slice.check()) for(int x = w - 1; x >= 0; x--, i--){
                int v = d[i];
                if(x < w - 1) v = Math.min(v, d[i + 1] + 1);
                if(y < h - 1){
                    v = Math.min(v, d[i + w] + 1);
                    if(x > 0) v = Math.min(v, d[i + w - 1] + 1);
                    if(x < w - 1) v = Math.min(v, d[i + w + 1] + 1);
                }
                d[i] = (short)v;
            }
            return d;
        }

        interface Spread{
            void at(int x, int y);
        }

        private void disc(float cx, float cy, float r, Spread s){
            for(int y = Math.max(0, (int)Math.ceil(cy - r)); y <= Math.min(h - 1, (int)(cy + r)); y++){
                Slice.check();
                float half = (float)Math.sqrt(Math.max(0, r * r - (y - cy) * (y - cy)));
                for(int x = Math.max(0, (int)Math.ceil(cx - half)); x <= Math.min(w - 1, (int)(cx + half)); x++) s.at(x, y);
            }
        }

        /** the same into a set, whole words at a time */
        private void disc(float cx, float cy, float r, long[] set){
            Slice.check();
            for(int y = Math.max(0, (int)Math.ceil(cy - r)); y <= Math.min(h - 1, (int)(cy + r)); y++){
                float half = (float)Math.sqrt(Math.max(0, r * r - (y - cy) * (y - cy)));
                int from = Math.max(0, (int)Math.ceil(cx - half)), to = Math.min(w - 1, (int)(cx + half));
                if(from > to) continue;
                int a = from >> 6, b = to >> 6, row = y * words;
                long first = -1L << from, last = -1L >>> 63 - (to & 63);
                if(a == b) set[row + a] |= first & last;
                else{
                    set[row + a] |= first;
                    for(int k = a + 1; k < b; k++) set[row + k] = -1L;
                    set[row + b] |= last;
                }
            }
        }

        /** Tiles near the ways that ground enemies take to the core, from the game's own flow field. Ways that meet are walked once from there. */
        private @Nullable byte[] route(){
            if(!state.hasSpawns() && !state.rules.attackMode) return null;
            Seq<Tile> starts = new Seq<>();
            spawner.eachGroundSpawn((x, y) -> {
                Tile t = world.tile(x, y);
                if(t != null) starts.add(t);
            });
            if(starts.isEmpty()) return null;
            Slice.check();
            var field = pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
            IntSet seen = new IntSet();
            byte[] on = new byte[w * h];
            for(Tile t : starts) for(int i = 0; i < 3000 && t != null && seen.add(t.pos()); i++){
                Slice.tick();
                for(int x = Math.max(0, t.x - 2); x <= Math.min(w - 1, t.x + 2); x++) for(int y = Math.max(0, t.y - 2); y <= Math.min(h - 1, t.y + 2); y++) on[x + y * w] = 1;
                Tile n = pathfinder.getTargetTile(t, field);
                if(n == null || n == t || n.build instanceof CoreBlock.CoreBuild) break;
                t = n;
            }
            return on;
        }

        long[] bits(Tiles t){
            long[] b = new long[words * h];
            for(int y = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++) if(t.at(x, y)) b[x / 64 + y * words] |= 1L << x;
            return b;
        }

        /** the same, asking only about some tiles */
        private long[] bits(int[] of, Tiles t){
            long[] b = new long[words * h];
            for(int i : of) if(t.at(i % w, i / w)) b[i % w / 64 + i / w * words] |= 1L << i % w;
            return b;
        }

        long[] full(){
            long[] b = new long[words * h];
            for(int y = 0; y < h; y++) for(int k = 0; k < words; k++) b[k + y * words] = k == words - 1 && w % 64 != 0 ? (1L << w % 64) - 1 : -1L;
            return b;
        }

        /** 64 positions of a row, moved so that bit x tells about tile x + dx */
        private long moved(long[] src, int row, int k, int dx){
            int s = Math.floorDiv(dx, 64), b = dx - s * 64, i = k + s;
            long v = i >= 0 && i < words ? src[row + i] >>> b : 0;
            if(b != 0 && i + 1 >= 0 && i + 1 < words) v |= src[row + i + 1] << 64 - b;
            return v;
        }

        /** keeps the positions where tile (dx,dy) from the corner is in the set */
        void must(long[] dst, long[] src, int dx, int dy){
            Slice.check();
            for(int y = 0; y < h; y++){
                int row = y * words, from = (y + dy) * words;
                boolean out = y + dy < 0 || y + dy >= h;
                for(int k = 0; k < words; k++) if(dst[row + k] != 0) dst[row + k] &= out ? 0 : moved(src, from, k, dx);
            }
        }

        void mustNot(long[] dst, long[] src, int dx, int dy){
            Slice.check();
            for(int y = Math.max(0, -dy); y < Math.min(h, h - dy); y++){
                int row = y * words, from = (y + dy) * words;
                for(int k = 0; k < words; k++) if(dst[row + k] != 0) dst[row + k] &= ~moved(src, from, k, dx);
            }
        }

        void or(long[] dst, long[] src, int dx, int dy){
            Slice.check();
            for(int y = Math.max(0, -dy); y < Math.min(h, h - dy); y++){
                int row = y * words, from = (y + dy) * words;
                for(int k = 0; k < words; k++) dst[row + k] |= moved(src, from, k, dx);
            }
        }

        long[] belts(boolean up){
            if(lined == null){
                lined = bits(full, (x, y) -> belt(g.block[x + y * w]) && g.rot[x + y * w] % 2 == 0);
                upright = bits(full, (x, y) -> belt(g.block[x + y * w]) && g.rot[x + y * w] % 2 != 0);
            }
            return up ? upright : lined;
        }

        /** @param ahead the side a belt leaves to, 4 for blocks that take from every side */
        long[] pushed(int ahead){
            return pushed[ahead] == null ? pushed[ahead] = bits(beside, (x, y) -> g.push(x, y, ahead) != 0) : pushed[ahead];
        }

        long[] spilled(int ahead){
            return spilled[ahead] == null ? spilled[ahead] = bits(beside, (x, y) -> g.spill(x, y, ahead) != 0) : spilled[ahead];
        }

        /** @param kind 0 whatever takes items, 1 without stores, 2 whatever holds items except stores */
        long[] takers(int kind){
            return takers[kind] == null ? takers[kind] = bits(full, (x, y) -> {
                Block b = g.block[x + y * w];
                if(b == null || !Flow.moves(b)) return false;
                if(kind == 2) return !(b instanceof StorageBlock) && !(b instanceof Unloader);
                if(b instanceof StorageBlock) return kind == 0;
                return Flow.carrier(b) || Flow.burns(b) || b instanceof ItemTurret || b.acceptsItems && !(b instanceof Unloader || b instanceof Drill);
            }) : takers[kind];
        }

        long[] liquidTakers(){
            return liquidTakers == null ? liquidTakers = bits(full, (x, y) -> {
                Block b = g.block[x + y * w];
                return b != null && b.hasLiquids && (Drip.carrier(b) || Drip.uses(b) != 0);
            }) : liquidTakers;
        }

        /** stores that share the core's stock, the core itself, and others that hold something */
        long[] stores(){
            return stores == null ? stores = bits(full, (x, y) -> {
                Block b = g.block[x + y * w];
                if(!(b instanceof StorageBlock)) return false;
                Building o = world.build(x, y);
                return o != null && o.team == g.team && (o instanceof CoreBlock.CoreBuild || o instanceof StorageBlock.StorageBuild s && (s.linkedCore != null || s.items.any()));
            }) : stores;
        }

        long[] wet(Liquid l){
            return wet.get(l, () -> bits((x, y) -> world.tiles.geti(x + y * w).floor().liquidDrop == l));
        }

        /** For blocks that only stand on certain ground: asks the game about every position that is still in question. */
        void special(long[] dst, long[] open, Block b, int dx, int dy){
            byte[] known = special.get(b, () -> new byte[w * h]);
            for(int y = 0; y < h; y++, Slice.check()) for(int k = 0; k < words; k++) for(long r = open[k + y * words]; r != 0; r &= r - 1){
                int x = k * 64 + Long.numberOfTrailingZeros(r), at = x + dx + (y + dy) * w;
                if(known[at] == 0) known[at] = (byte)(b.canPlaceOn(world.tiles.geti(at), g.team, 0) ? 1 : 2);
                if(known[at] == 2) dst[k + y * words] &= ~(1L << x);
            }
        }

        /** Tiles where this drill would dig one of these items. */
        long[] digging(Drill d, long items){
            return digging.get(d.name + items, () -> {
                byte[] item = dug(d)[0];
                long[] b = new long[words * h];
                for(int y = 0, i = 0; y < h; y++, Slice.check()) for(int x = 0; x < w; x++, i++) if(item[i] != 0 && (items & 1L << item[i] - 1) != 0) b[x / 64 + y * words] |= 1L << x;
                return b;
            });
        }

        /** Item id + 1 and number of ore tiles for a drill on every tile, by the game's own order of items. */
        byte[][] dug(Drill d){
            return dug.get(d, () -> {
                int s = d.size, lo = (s - 1) / 2;
                byte[] ore = new byte[w * h];
                Seq<Item> kinds = new Seq<>();
                for(int i = 0; i < w * h; i++){
                    if((i & 1023) == 0) Slice.check();
                    Tile t = world.tiles.geti(i);
                    if(!d.canMine(t)) continue;
                    Item it = d.getDrop(t);
                    int k = kinds.indexOf(it);
                    if(k < 0){
                        k = kinds.size;
                        kinds.add(it);
                    }
                    ore[i] = (byte)(k + 1);
                }
                byte[] best = new byte[w * h], much = new byte[w * h];
                //one kind after the other: tiles of it in the square below and left of each tile, then the square is moved to its middle
                int[] col = new int[w];
                for(int k = 0; k < kinds.size; k++){
                    Item it = kinds.get(k);
                    Arrays.fill(col, 0);
                    for(int y = 0; y < h; y++, Slice.check()){
                        int row = y * w, old = (y - s) * w, sum = 0;
                        for(int x = 0; x < w; x++){
                            if(ore[row + x] == k + 1) col[x]++;
                            if(old >= 0 && ore[old + x] == k + 1) col[x]--;
                            sum += col[x];
                            if(x >= s) sum -= col[x - s];
                            if(sum == 0 || x < s - 1 || y < s - 1) continue;
                            int at = x - s + 1 + lo + (y - s + 1 + lo) * w;
                            Item now = best[at] == 0 ? null : content.item(best[at] - 1);
                            if(now != null){
                                if(now.lowPriority != it.lowPriority ? it.lowPriority : much[at] != sum ? much[at] > sum : now.id > it.id) continue;
                            }
                            best[at] = (byte)(it.id + 1);
                            much[at] = (byte)sum;
                        }
                    }
                }
                return new byte[][]{best, much};
            });
        }
    }

    static boolean belt(@Nullable Block b){
        return b instanceof Conveyor || b instanceof Duct || b instanceof StackConveyor;
    }

    /** Blocks with their own idea of where they may stand. */
    private static boolean picky(Block b){
        if(b instanceof Drill || b instanceof Pump && !(b instanceof SolidPump)) return false;
        try{
            return b.getClass().getMethod("canPlaceOn", Tile.class, Team.class, int.class).getDeclaringClass() != Block.class;
        }catch(NoSuchMethodException e){
            return false;
        }
    }

    // ---- one rotation ----

    static class Turn{
        final Field f;
        final Print p;
        final Seq<String> names = new Seq<>();
        final Seq<long[]> rules = new Seq<>();
        /** tiles of the blueprint from its corner, x in the low half */
        final int[] tiles;
        /** the same without drills */
        final int[] idle;
        final boolean[] taken;
        final int bw, bh;
        final Seq<BuildPlan> drills;

        private static final int m = Print.margin;

        boolean own(int x, int y){
            return x >= 0 && y >= 0 && x < bw && y < bh && taken[x + y * bw];
        }

        /** @param alone keeps every rule by itself, to tell later which one is the trouble; otherwise each only looks at what the others left */
        Turn(Field f, Print p, boolean alone){
            this.f = f;
            this.p = p;
            bw = p.width;
            bh = p.height;
            taken = new boolean[bw * bh];
            IntSeq all = new IntSeq(), rest = new IntSeq();
            long[] fit = f.full(), reach = alone ? f.full() : fit;
            if(f.near != null && f.radius > 0){
                int nx = f.near[0] - bw / 2, ny = f.near[1] - bh / 2, r = f.radius;
                long[] in = new long[f.words * f.h];
                for(int y = Math.max(0, ny - r); y <= Math.min(f.h - 1, ny + r); y++) for(int x = Math.max(0, nx - r); x <= Math.min(f.w - 1, nx + r); x++)
                    if((x - nx) * (x - nx) + (y - ny) * (y - ny) <= r * r) in[x / 64 + y * f.words] |= 1L << x;
                both(reach, in);
            }
            long[] safe = alone ? f.full() : fit, ore = alone ? f.full() : fit, pump = alone ? f.full() : fit, store = alone ? f.full() : fit, odd = alone ? f.full() : fit, ports = alone ? f.full() : fit, clean = alone ? f.full() : fit;
            drills = p.plans.select(b -> b.block instanceof Drill);
            for(BuildPlan b : p.plans) for(int x = Plan.lo(b.block, b.x) - m; x <= Plan.hi(b.block, b.x) - m; x++) for(int y = Plan.lo(b.block, b.y) - m; y <= Plan.hi(b.block, b.y) - m; y++){
                taken[x + y * bw] = true;
                all.add(x | y << 16);
                if(!(b.block instanceof Drill)) rest.add(x | y << 16);
                f.must(fit, !(b.block.floating || b.block.placeableLiquid) ? f.land : b.block.size == 1 ? f.floats : f.swims, x, y);
            }
            //a blueprint can have empty rows at its edge, those have to lie on the map too
            f.must(fit, f.full(), bw - 1, bh - 1);
            tiles = all.toArray();
            idle = rest.toArray();
            if(f.dangerous) for(int t : tiles) f.mustNot(safe, f.danger, t & 0xffff, t >> 16);

            for(BuildPlan b : p.plans){
                int x = b.x - m, y = b.y - m;
                if(b.block instanceof Drill d){
                    f.must(ore, f.digging(d, p.digs.get(Point2.pack(b.x, b.y), -1L)), x, y);
                }else if(b.block instanceof Pump && !(b.block instanceof SolidPump)){
                    long[] some = new long[f.words * f.h];
                    Long may = p.pumps.get(Point2.pack(b.x, b.y));
                    for(Liquid l : content.liquids()) if(may == null ? new Seq<>(content.blocks()).contains(o -> o.isFloor() && o.asFloor().liquidDrop == l) : (may & Grid.bit(l)) != 0){
                        long[] one = f.full();
                        for(int tx = Plan.lo(b.block, x); tx <= Plan.hi(b.block, x); tx++) for(int ty = Plan.lo(b.block, y); ty <= Plan.hi(b.block, y); ty++) f.must(one, f.wet(l), tx, ty);
                        for(int i = 0; i < some.length; i++) some[i] |= one[i];
                    }
                    both(pump, some);
                }else if(picky(b.block)) f.special(odd, fit, b.block, x, y);
            }
            if(alone && p.plans.contains(b -> picky(b.block))) both(odd, fit);
            clock("fit+ground");
            for(BuildPlan b : p.stores){
                long[] some = new long[f.words * f.h];
                for(int d = 0; d < 4; d++) if(!own(b.x - m + Geometry.d4x(d), b.y - m + Geometry.d4y(d))) f.or(some, f.stores(), b.x - m + Geometry.d4x(d), b.y - m + Geometry.d4y(d));
                both(store, some);
            }
            for(Seq<Port> l : Seq.with(p.in, p.out)) for(Port q : l) if(!q.optional){
                long[] some = new long[f.words * f.h];
                IntSet seen = new IntSet();
                for(Port.End e : q.ends) if(seen.add(Point2.pack(e.x, e.y))) f.or(some, q.liquid != null ? f.floats : f.land, e.x - m, e.y - m);
                both(ports, some);
            }
            clock("ports");
            borders(clean);
            long[] gap = alone ? f.full() : fit.clone();
            gaps(gap);
            clock("borders");
            rule("a place inside the radius", reach);
            rule("free ground of " + bw + "x" + bh, fit);
            rule("ground outside the range of enemy turrets and landing zones", safe);
            rule("the right ore under every drill", ore);
            rule("the right liquid under every pump", pump);
            rule("one of your stores beside its unloaders", store);
            rule("the special ground its machines need", odd);
            rule("a free tile at every way in and out", ports);
            rule("neighbours that neither get nor give anything by touching", clean);
            rule("a gap to belts that run alongside", gap);
        }

        private void rule(String name, long[] b){
            names.add(name);
            rules.add(b);
        }

        /** Where the blueprint hands something to its outside or takes something from there. */
        private void borders(long[] clean){
            IntMap<Item> digs = new IntMap<>();
            for(var e : p.digs) digs.put(e.key, content.item(Long.numberOfTrailingZeros(e.value)));
            Flow flow = new Flow(p.plans, p.w(), p.h(), digs);
            IntSet[] give = {new IntSet(), new IntSet(), new IntSet()};
            for(Flow.Node n : flow.nodes){
                Block k = n.block;
                if(k instanceof Conveyor || k instanceof Duct){
                    give(give[0], n.x + Geometry.d4x(n.rot), n.y + Geometry.d4y(n.rot));
                }else if(k instanceof ItemBridge){
                    if(k.hasItems && n.link < 0) for(int d = 0; d < 4; d++){
                        int x = n.x + Geometry.d4x(d), y = n.y + Geometry.d4y(d);
                        if(flow.spills(n, new Flow.Node(Blocks.conveyor, x, y, d, null, null, true))) give(give[0], x, y);
                    }
                }else if(k instanceof Unloader) around(n, give[2]);
                else if(k instanceof Drill || k instanceof Router || k instanceof Sorter || k instanceof OverflowGate || k instanceof Junction || k instanceof StackConveyor || k instanceof MassDriver && (n.link < 0 || n.incoming != null)) around(n, give[0]);
                //a blueprint made for the core may hand its product straight in
                else if(k instanceof GenericCrafter c && c.outputItems != null || k instanceof Separator) around(n, give[p.stores.any() ? 1 : 0]);

                if(k instanceof Unloader || k instanceof Drill || k instanceof ItemBridge && n.link < 0) continue;
                if(!Flow.carrier(k) && !(k instanceof StorageBlock) && !(k instanceof ItemTurret) && !k.acceptsItems) continue;
                int ahead = belt(k) ? n.rot : 4;
                edge(n.block, n.x, n.y, (x, y) -> f.mustNot(clean, f.pushed(ahead), x - m, y - m));
            }
            for(int k = 0; k < 3; k++) for(var it = give[k].iterator(); it.hasNext; ){
                int c = it.next();
                f.mustNot(clean, f.takers(k), Point2.x(c) - m, Point2.y(c) - m);
            }
            Drip drip = new Drip(p.plans, p.w(), p.h(), false, p.pumps);
            IntSet pour = new IntSet();
            for(Drip.Pipe n : drip.pipes){
                Block k = n.block;
                if(k instanceof Conduit) give(pour, n.x + Geometry.d4x(n.rot), n.y + Geometry.d4y(n.rot));
                else if(k instanceof ItemBridge){
                    if(n.link < 0) for(int d = 0; d < 4; d++) if((n.back & 1 << d) == 0) give(pour, n.x + Geometry.d4x(d), n.y + Geometry.d4y(d));
                }else if(k instanceof LiquidRouter || k instanceof LiquidJunction || k instanceof Pump || k instanceof GenericCrafter c && c.outputLiquids != null || k instanceof ConsumeGenerator g && g.outputLiquid != null)
                    Drip.edges(n, (x, y, d) -> give(pour, x + Geometry.d4x(d), y + Geometry.d4y(d)));
                if(k instanceof ItemBridge && n.link < 0 || !Drip.carrier(k) && Drip.uses(k) == 0) continue;
                edge(k, n.x, n.y, (x, y) -> f.mustNot(clean, f.spilled(k instanceof Conduit ? n.rot : 4), x - m, y - m));
            }
            for(var it = pour.iterator(); it.hasNext; ){
                int c = it.next();
                f.mustNot(clean, f.liquidTakers(), Point2.x(c) - m, Point2.y(c) - m);
            }
        }

        private void gaps(long[] gap){
            for(BuildPlan b : p.plans) if(belt(b.block)) for(int s = 1; s <= 3; s += 2){
                int x = b.x - m + Geometry.d4x((b.rotation + s) % 4), y = b.y - m + Geometry.d4y((b.rotation + s) % 4);
                if(!own(x, y)) f.mustNot(gap, f.belts(b.rotation % 2 != 0), x, y);
            }
        }

        private void give(IntSet to, int x, int y){
            if(!own(x - m, y - m)) to.add(Point2.pack(x, y));
        }

        private void around(Flow.Node n, IntSet to){
            for(Point2 e : Edges.getEdges(n.block.size)) give(to, n.x + e.x, n.y + e.y);
        }

        /** the block's own tiles that have an outside beside them */
        private void edge(Block b, int bx, int by, Field.Spread s){
            for(int x = Plan.lo(b, bx); x <= Plan.hi(b, bx); x++) for(int y = Plan.lo(b, by); y <= Plan.hi(b, by); y++){
                boolean out = false;
                for(int d = 0; d < 4; d++) out |= !own(x - m + Geometry.d4x(d), y - m + Geometry.d4y(d));
                if(out) s.at(x, y);
            }
        }
    }

    // ---- how far it is from a place, found only as far as somebody asks ----

    /** Tiles a line needs from a place to anywhere: 1 on free ground, more where it has to cross something. */
    static class Reach{
        final Grid g;
        final int w, h;
        final int[] dist;
        private final IntSeq[] open = new IntSeq[5];
        private int now;

        Reach(Grid g, int x, int y){
            this.g = g;
            w = g.w;
            h = g.h;
            dist = new int[w * h];
            Arrays.fill(dist, Integer.MAX_VALUE);
            for(int i = 0; i < open.length; i++) open[i] = new IntSeq();
            x = arc.math.Mathf.clamp(x, 0, w - 1);
            y = arc.math.Mathf.clamp(y, 0, h - 1);
            dist[x + y * w] = 0;
            open[0].add(x + y * w);
        }

        int to(int x, int y){
            if(x < 0 || y < 0 || x >= w || y >= h) return 100000;
            int i = x + y * w, idle = 0;
            while(dist[i] >= now && idle < open.length){
                IntSeq l = open[now % open.length];
                if(l.isEmpty()) idle++;
                else idle = 0;
                Slice.check();
                for(int k = 0; k < l.size; k++){
                    int p = l.items[k];
                    if(dist[p] != now) continue;
                    int px = p % w, py = p / w;
                    if(px > 0) go(p - 1);
                    if(px < w - 1) go(p + 1);
                    if(py > 0) go(p - w);
                    if(py < h - 1) go(p + w);
                }
                l.clear();
                now++;
            }
            return dist[i];
        }

        private void go(int p){
            int c = now + ((g.ground[p] & (Grid.wall | Grid.deep)) != 0 ? 4 : g.block[p] != null ? 2 : 1);
            if(c >= dist[p]) return;
            dist[p] = c;
            open[c % open.length].add(p);
        }
    }

    /** Ways in and out with so few ends that they can get into each other's way. */
    private static Seq<Port> few(Print p){
        Seq<Port> l = new Seq<>();
        for(Port q : p.in) if(!q.optional && q.ends.size <= 16) l.add(q);
        for(Port q : p.out) if(q.ends.size <= 16) l.add(q);
        return l;
    }

    /** @param g null when every tile around the blueprint counts as free */
    private static boolean claim(@Nullable Grid g, Seq<Port> l, int i, IntIntMap owner, IntSet tried, int dx, int dy){
        for(Port.End e : l.get(i).ends){
            int k = Point2.pack(e.x, e.y);
            if(g != null && !g.free(e.x + dx, e.y + dy, l.get(i).liquid != null) || !tried.add(k)) continue;
            int o = owner.get(k, -1);
            if(o < 0 || claim(g, l, o, owner, tried, dx, dy)){
                owner.put(k, i);
                return true;
            }
        }
        return false;
    }

    /** What is wrong with a blueprint whose ways in and out don't even find a tile each on empty ground. */
    static @Nullable String crowded(Print p){
        Seq<Port> l = few(p);
        IntIntMap owner = new IntIntMap();
        for(int i = 0; i < l.size; i++){
            IntSet tried = new IntSet();
            if(claim(null, l, i, owner, tried, 0, 0)) continue;
            Seq<String> who = Seq.with(l.get(i).what());
            for(int k = 0; k < i; k++) if(l.get(k).ends.contains(e -> tried.contains(Point2.pack(e.x, e.y)))) who.addUnique(l.get(k).what());
            int n = tried.size;
            return who.toString(", ") + " would have to share " + (n == 1 ? "one tile" : n + " tiles") + " to get in or out, this blueprint wants a mixed belt there";
        }
        return null;
    }

    // ---- the search ----

    /** A pull and the end of the blueprint it belongs to. */
    private static class Pair{
        Pull pull;
        Reach reach;
        float weight;
        /** offsets from the corner */
        int[] ex, ey;
        float[] cost;
        int mx, my, spread;
    }

    static class Search{
        final Field f;
        final Grid g;
        final Seq<Print> turns;
        final Seq<Pull> pulls;
        final int max, w, h;
        final boolean strict;
        final Seq<Turn> turn = new Seq<>();
        final ArrayList<Pair[]> pairs = new ArrayList<>();
        final Seq<long[]> legal = new Seq<>();
        /** what the lines cost at least, for a column and for a row */
        final Seq<float[]> costX = new Seq<>(), costY = new Seq<>();
        private int looked;

        private static final int cell = 8;

        Search(Field f, Seq<Print> turns, Seq<Pull> pulls, int max, boolean strict){
            this.f = f;
            g = f.g;
            this.turns = turns;
            this.pulls = pulls;
            this.max = max;
            this.strict = strict;
            w = g.w;
            h = g.h;
            Reach[] reach = new Reach[pulls.size];
            for(int i = 0; i < pulls.size; i++){
                for(int k = 0; k < i; k++) if(pulls.get(k).x == pulls.get(i).x && pulls.get(k).y == pulls.get(i).y) reach[i] = reach[k];
                if(reach[i] == null) reach[i] = new Reach(g, pulls.get(i).x, pulls.get(i).y);
            }
            for(Print p : turns){
                Turn t = new Turn(f, p, false);
                long[] ok = f.full();
                for(int i = 0; i < t.rules.size - (strict ? 0 : 1); i++) both(ok, t.rules.get(i));
                turn.add(t);
                legal.add(ok);
                Seq<Pair> l = new Seq<>();
                for(int i = 0; i < pulls.size; i++){
                    Pull q = pulls.get(i);
                    Seq<Port> to = new Seq<>();
                    for(Port o : p.in) if(o.what().equals(q.name)) to.add(o);
                    for(Port o : p.out) if(o.what().equals(q.name)) to.add(o);
                    if(to.isEmpty()) to.add(new Port("middle").end(p.width / 2 + Print.margin, p.height / 2 + Print.margin, 0));
                    for(Port o : to) l.add(pair(q, reach[i], q.weight / to.size, o));
                }
                pairs.add(l.toArray(Pair.class));
                float[] cx = new float[w], cy = new float[h];
                for(Pair a : l){
                    for(int x = 0; x < w; x++) cx[x] += a.weight * (Math.abs(x + a.mx - a.pull.x) - a.spread);
                    for(int y = 0; y < h; y++) cy[y] += a.weight * Math.abs(y + a.my - a.pull.y);
                }
                costX.add(cx);
                costY.add(cy);
            }
        }

        private Pair pair(Pull q, Reach r, float weight, Port o){
            Pair a = new Pair();
            a.pull = q;
            a.reach = r;
            a.weight = weight;
            int n = o.ends.size;
            a.ex = new int[n];
            a.ey = new int[n];
            a.cost = new float[n];
            Point2 mid = o.middle();
            a.mx = mid.x - Print.margin;
            a.my = mid.y - Print.margin;
            for(int i = 0; i < n; i++){
                Port.End e = o.ends.get(i);
                a.ex[i] = e.x - Print.margin;
                a.ey[i] = e.y - Print.margin;
                a.cost[i] = e.cost;
                a.spread = Math.max(a.spread, Math.abs(a.ex[i] - a.mx) + Math.abs(a.ey[i] - a.my));
            }
            return a;
        }

        /** What a position costs at least; everything that needs a closer look can only add to it. */
        float least(int r, int x, int y){
            Print p = turns.get(r);
            int cx = x + p.width / 2, cy = y + p.height / 2, i = cx + cy * w;
            float c = costX.get(r)[x] + costY.get(r)[y];
            if(f.turrets) c += 12f - 3f * Math.min(2, f.ground[i]) - 3f * Math.min(2, f.air[i]);
            if(f.power != null && p.uses > 0) c += wire(p, i);
            if(f.near != null) c += 0.5f * (float)Math.sqrt((cx - f.near[0]) * (cx - f.near[0]) + (cy - f.near[1]) * (cy - f.near[1]));
            return c;
        }

        private float wire(Print p, int i){
            return 0.5f * Math.max(0, f.power[i] - 6 - Math.max(p.width, p.height) / 2);
        }

        /** Lines as they really have to go, ore, drills, the enemy's road. Infinite when two ways in fight for one free tile. */
        float lines(int r, int x, int y){
            Print p = turns.get(r);
            Turn t = turn.get(r);
            float c = least(r, x, y) - costX.get(r)[x] - costY.get(r)[y];
            for(Pair a : pairs.get(r)) c += a.weight * way(a, x, y);
            c += 0.4f * wasted(t, x, y);
            if(t.drills.any()) c += 40f * (1f - share(t, x, y));
            if(onRoad(p, x, y)) c += 25f;
            return apart(p, x, y) ? c : Float.POSITIVE_INFINITY;
        }

        private float way(Pair a, int x, int y){
            float best = 100000;
            for(int i = 0; i < a.ex.length; i++){
                int ex = x + a.ex[i], ey = y + a.ey[i];
                if(a.ex.length > 1 && !g.free(ex, ey, true)) continue;
                //the bird's way first, most ends are out of the question by that alone
                if(Math.abs(ex - a.pull.x) + Math.abs(ey - a.pull.y) + a.cost[i] >= best) continue;
                best = Math.min(best, a.reach.to(ex, ey) + a.cost[i]);
            }
            return best;
        }

        int wasted(Turn t, int x, int y){
            int n = 0;
            for(int o : t.idle) if((g.ground[x + (o & 0xffff) + (y + (o >> 16)) * w] & Grid.ore) != 0) n++;
            return n;
        }

        /** ore tiles under the drills out of all their tiles */
        float share(Turn t, int x, int y){
            float n = 0, all = 0;
            for(BuildPlan b : t.drills){
                n += f.dug((Drill)b.block)[1][x + b.x - Print.margin + (y + b.y - Print.margin) * w];
                all += b.block.size * b.block.size;
            }
            return all == 0 ? 1 : n / all;
        }

        boolean onRoad(Print p, int x, int y){
            if(f.road == null) return false;
            int s = w + 1, x1 = x + p.width, y1 = y + p.height;
            return f.road[x1 + y1 * s] - f.road[x + y1 * s] - f.road[x1 + y * s] + f.road[x + y * s] > 0;
        }

        /** Whether every way in and out gets a free tile of its own. */
        private boolean apart(Print p, int x, int y){
            Seq<Port> l = few(p);
            if(l.size < 2) return true;
            IntIntMap owner = new IntIntMap();
            for(int i = 0; i < l.size; i++) if(!claim(g, l, i, owner, new IntSet(), x - Print.margin, y - Print.margin)) return false;
            return true;
        }

        // ---- the room around it ----

        private static final int room = 8;
        private int[] mark = {}, todo = {};
        private int ww, wh, wx, wy;

        /** @return bits: 1 it cuts free ground in two that hung together, 2 a way in lies in a closed corner */
        int narrows(int r, int x, int y){
            Print p = turns.get(r);
            Turn t = turn.get(r);
            wx = Math.max(0, x - room);
            wy = Math.max(0, y - room);
            ww = Math.min(w, x + p.width + room) - wx;
            wh = Math.min(h, y + p.height + room) - wy;
            if(mark.length < ww * wh * 2){
                mark = new int[ww * wh * 2];
                todo = new int[ww * wh];
            }
            int n = ww * wh;
            Arrays.fill(mark, 0, n * 2, 0);
            for(int i = 0; i < n; i++) if(!g.free(wx + i % ww, wy + i / ww, false)) mark[i] = mark[i + n] = -1;
            for(int o : t.tiles) mark[x + (o & 0xffff) - wx + (y + (o >> 16) - wy) * ww + n] = -1;
            int before = areas(0, n), after = areas(n, n);
            int[] size = new int[after + 1];
            boolean[] out = new boolean[after + 1];
            for(int i = 0; i < n; i++) if(mark[i + n] > 0){
                size[mark[i + n]]++;
                int ax = i % ww, ay = i / ww;
                if(ax == 0 && wx > 0 || ay == 0 && wy > 0 || ax == ww - 1 && wx + ww < w || ay == wh - 1 && wy + wh < h) out[mark[i + n]] = true;
            }
            int bad = 0;
            //one old area that now has two parts, each more than a niche and each leading on
            int[] part = new int[before + 1];
            for(int i = 0; i < n; i++) if(mark[i + n] > 0 && out[mark[i + n]] && size[mark[i + n]] >= 16){
                int old = mark[i];
                if(part[old] == 0) part[old] = mark[i + n];
                else if(part[old] != mark[i + n]) bad |= 1;
            }
            for(Seq<Port> l : Seq.with(p.in, p.out)) for(Port q : l) if(!q.optional){
                boolean open = false;
                for(Port.End e : q.ends){
                    int ax = x + e.x - Print.margin - wx, ay = y + e.y - Print.margin - wy;
                    if(ax < 0 || ay < 0 || ax >= ww || ay >= wh) continue;
                    int a = mark[ax + ay * ww + n];
                    open |= a > 0 && (out[a] || size[a] >= 200) || q.liquid != null && g.free(x + e.x - Print.margin, y + e.y - Print.margin, true) && a <= 0;
                }
                if(!open) bad |= 2;
            }
            return bad;
        }

        private int areas(int from, int n){
            int k = 0;
            for(int i = 0; i < n; i++) if(mark[from + i] == 0){
                k++;
                int size = 0;
                mark[from + i] = k;
                todo[size++] = i;
                while(size > 0){
                    int p = todo[--size], x = p % ww, y = p / ww;
                    if(x > 0 && mark[from + p - 1] == 0){
                        mark[from + p - 1] = k;
                        todo[size++] = p - 1;
                    }
                    if(x < ww - 1 && mark[from + p + 1] == 0){
                        mark[from + p + 1] = k;
                        todo[size++] = p + 1;
                    }
                    if(y > 0 && mark[from + p - ww] == 0){
                        mark[from + p - ww] = k;
                        todo[size++] = p - ww;
                    }
                    if(y < wh - 1 && mark[from + p + ww] == 0){
                        mark[from + p + ww] = k;
                        todo[size++] = p + ww;
                    }
                }
            }
            return k;
        }

        /** Everything, the slow way. The search itself comes to the same number step by step. */
        float cost(int r, int x, int y){
            float c = lines(r, x, y);
            return c == Float.POSITIVE_INFINITY ? c : c + tight(narrows(r, x, y));
        }

        private static float tight(int bad){
            return ((bad & 1) != 0 ? 20f : 0f) + ((bad & 2) != 0 ? 25f : 0f);
        }

        // ---- best first ----

        private static final int done = 0, line = 1, raw = 2, block = 3;
        private long[] heap = new long[4096];
        private int size;

        private void push(float cost, int level, int r, int pos){
            if(size == heap.length) heap = Arrays.copyOf(heap, size * 2);
            //a cost can fall below zero where the ends of a blueprint spread wide, so everything is moved up
            long k = (long)(int)Math.floor((cost + 1000f) * 64f) << 32 | (long)level << 30 | (long)r << 28 | pos;
            int i = size++;
            while(i > 0 && heap[(i - 1) / 2] > k){
                heap[i] = heap[(i - 1) / 2];
                i = (i - 1) / 2;
            }
            heap[i] = k;
        }

        private long pop(){
            long top = heap[0], k = heap[--size];
            int i = 0;
            while(true){
                int c = i * 2 + 1;
                if(c >= size) break;
                if(c + 1 < size && heap[c + 1] < heap[c]) c++;
                if(heap[c] >= k) break;
                heap[i] = heap[c];
                i = c;
            }
            heap[i] = k;
            return top;
        }

        Seq<Spot> run(){
            Seq<Spot> l = new Seq<>();
            clock("pulls");
            lastPlaces = lastLooked = lastChecked = 0;
            lastCut = false;
            for(BuildPlan p : turns.first().plans) if(Plan.available(p.block) != null) return l;
            int cw = (w + cell - 1) / cell, ch = (h + cell - 1) / cell;
            for(int r = 0; r < turns.size; r++){
                float[] top = new float[cw * ch];
                Arrays.fill(top, Float.POSITIVE_INFINITY);
                long[] ok = legal.get(r);
                for(int y = 0; y < h; y++, Slice.check()) for(int k = 0; k < f.words; k++) for(long b = ok[k + y * f.words]; b != 0; b &= b - 1){
                    int x = k * 64 + Long.numberOfTrailingZeros(b), c = x / cell + y / cell * cw;
                    top[c] = Math.min(top[c], least(r, x, y));
                    lastPlaces++;
                }
                for(int c = 0; c < top.length; c++) if(top[c] < Float.POSITIVE_INFINITY) push(top[c], block, r, c);
            }
            clock("cells");
            while(size > 0 && l.size < max){
                Slice.check();
                long k = pop();
                int pos = (int)(k & (1 << 28) - 1), r = (int)(k >> 28 & 3), level = (int)(k >> 30 & 3);
                float cost = (k >> 32) / 64f - 1000f;
                if(level == block){
                    int cx = pos % cw * cell, cy = pos / cw * cell;
                    for(int y = cy; y < Math.min(h, cy + cell); y++) for(int x = cx; x < Math.min(w, cx + cell); x++)
                        if((legal.get(r)[x / 64 + y * f.words] >>> x & 1) != 0) push(least(r, x, y), raw, r, x + y * w);
                    continue;
                }
                int x = pos % w, y = pos / w;
                Print p = turns.get(r);
                if(l.contains(s -> same(s, p, x, y))) continue;
                if(level == raw){
                    if(lastLooked++ > most){
                        //too many to look at every one: from here on the first good one will do
                        lastCut = true;
                        if(l.any() || lastLooked > most * 3) break;
                    }
                    float c = lines(r, x, y);
                    if(c < Float.POSITIVE_INFINITY) push(c, line, r, pos);
                    continue;
                }
                if(level == line){
                    push(cost + tight(narrows(r, x, y)), done, r, pos);
                    continue;
                }
                lastChecked++;
                if(whyNot(p, x, y) != null) continue;
                l.add(tell(r, x, y));
            }
            clock("best");
            return l;
        }

        /** Two places a few steps apart are one and the same choice. */
        static boolean same(Spot s, Print p, int x, int y){
            if(Math.max(Math.abs(s.cx() - x - p.width / 2), Math.abs(s.cy() - y - p.height / 2)) < 6) return true;
            int ox = Math.min(s.x + s.print.width, x + p.width) - Math.max(s.x, x), oy = Math.min(s.y + s.print.height, y + p.height) - Math.max(s.y, y);
            return ox > 0 && oy > 0 && ox * oy * 3 > Math.min(s.print.width * s.print.height, p.width * p.height);
        }

        private Spot tell(int r, int x, int y){
            Print p = turns.get(r);
            Turn t = turn.get(r);
            Spot s = new Spot(p, x, y);
            s.score = -cost(r, x, y);
            float sum = 0;
            for(Pair a : pairs.get(r)) sum += way(a, x, y);
            if(pairs.get(r).length > 0) s.good.add("about " + Math.round(sum) + " tiles of lines");
            int i = s.cx() + s.cy() * w;
            if(f.turrets){
                if(f.ground[i] + f.air[i] == 0) s.bad.add("no turret of yours reaches it");
                else s.good.add(f.ground[i] + " turrets against ground and " + f.air[i] + " against air reach it");
            }
            if(p.uses > 0){
                if(f.power == null) s.bad.add("no power grid anywhere yet");
                else (wire(p, i) > 0 ? s.bad : s.good).add("power " + f.power[i] + " tiles away");
            }
            if(t.drills.any()){
                float share = share(t, x, y);
                (share < 0.8f ? s.bad : s.good).add(Math.round(share * 100) + "% ore under the drills");
            }
            int waste = wasted(t, x, y);
            if(waste > 0) s.bad.add("covers " + waste + " ore tiles");
            if(onRoad(p, x, y)) s.bad.add("on the enemy's ground route");
            int tight = narrows(r, x, y);
            if((tight & 1) != 0) s.bad.add("closes a passage");
            if((tight & 2) != 0) s.bad.add("a way in lies in a closed corner, only a bridge gets there");
            if(!strict) s.bad.add("lies right beside a belt that runs along");
            return s;
        }

        /** The game has the last word. */
        @Nullable String whyNot(Print p, int x, int y){
            for(BuildPlan b : p.at(x, y, true)){
                String no = Plan.whyNot(b.block, b.x, b.y, b.rotation, null);
                if(no != null) return no;
            }
            return null;
        }
    }
}
