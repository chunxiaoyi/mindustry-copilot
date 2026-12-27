//守家
package claudectl;

import arc.math.*;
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
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Shuts every way in that who walks could take. There is no need to list the ways: the fewest tiles that lie on all of them
 * are what a minimum cut finds. Every tile costs what a wall there costs us, a little more the further out it lies; ore,
 * room and buildings that would be left outside cost as well, so the line goes out as far as that is worth it and no
 * further. What lies on the core's side of the cut is safe, what lies on the other side is theirs.
 * They walk the cheapest way, and a wall only makes it dearer: so it is known beforehand at which place they will
 * come, and the guns stand there. The other places only need the wall.
 */
class Seal{
    static final int unit = 100, never = 1_000_000, all = 1_000_000_000;

    /** Tiles that shut one way in, side by side. */
    static class Gap{
        final IntSeq tiles = new IntSeq();
        /** they come here */
        boolean gate;

        boolean near(int x, int y){
            for(int i = 0; i < tiles.size; i++) if(Mathf.dst(tiles.get(i) % w, tiles.get(i) / w, x, y) < 4) return true;
            return false;
        }
    }

    static final Seq<Gap> gaps = new Seq<>();
    private static final IntSet tiles = new IntSet();
    /** the ground on their side */
    static @Nullable Bits beyond;
    private static Object map;
    private static int w;

    /** so many times the usual for ground with this ore: what we live on and have none of on our side */
    static final ObjectFloatMap<Item> dear = new ObjectFloatMap<>();

    static void reset(){
        gaps.clear();
        tiles.clear();
        beyond = null;
        map = null;
    }

    /** A new match: nothing of the old one is of any use. */
    static void fresh(){
        reset();
        laid.clear();
        skin.clear();
    }

    /** What it takes to put that up again, in walls, for each of its tiles: a line that wanders off leaves its guns behind. */
    private static int price(Block b){
        float sum = 0;
        for(ItemStack i : b.requirements) sum += i.amount;
        return Math.max(60, (int)(sum / 6f * unit / (b.size * b.size)));
    }

    /** every tile that who walks comes over, from where they start to the core */
    private static final IntSeq path = new IntSeq(), march = new IntSeq();

    /** The tile of their way that lies closest, null when none is known. */
    static @Nullable Tile passes(int x, int y){
        if(map != world.tiles) return null;
        Tile best = null;
        float d = Float.MAX_VALUE;
        for(int i = 0; i < march.size; i++){
            int p = march.get(i);
            float o = Mathf.dst2(x, y, p % w, p / w);
            if(o >= d) continue;
            d = o;
            best = world.tile(p % w, p / w);
        }
        return best;
    }

    private static Neck asked;
    private static IntSeq stand;
    private static Object askedAt;

    /** Where they stand when the wall stops them: the first few tiles before it, all along that way in. Empty where no wall stops anybody. */
    static IntSeq front(Neck n){
        if((n.kinds & 1) == 0 && !n.approach.isEmpty()) return n.approach;
        if(map != world.tiles || beyond == null || (n.kinds & 1) == 0) return new IntSeq();
        if(asked == n && askedAt == beyond) return stand;
        IntSeq l = new IntSeq(), go = new IntSeq();
        IntIntMap away = new IntIntMap();
        for(Gap g : gaps) if(g.near(n.x, n.y)) for(int i = 0; i < g.tiles.size; i++){
            away.put(g.tiles.get(i), 0);
            go.add(g.tiles.get(i));
        }
        for(int i = 0; i < go.size; i++){
            int p = go.get(i), d = away.get(p);
            if(d >= 3) continue;
            for(int k = 0; k < 4; k++){
                int x = p % w + Geometry.d4x(k), y = p / w + Geometry.d4y(k), q = x + y * w;
                if(x < 0 || y < 0 || x >= w || y >= world.height() || away.containsKey(q) || !beyond.get(q) || !walk(world.rawTile(x, y))) continue;
                away.put(q, d + 1);
                go.add(q);
                l.add(q);
            }
        }
        asked = n;
        askedAt = beyond;
        return stand = l;
    }

    /** Whether the line runs there now. */
    static boolean lies(int x, int y){
        return map == world.tiles && gaps.contains(g -> g.near(x, y));
    }

    /** How far this piece of ground keeps from the line, at its closest end. */
    static float off(int x1, int y1, int x2, int y2){
        if(map != world.tiles) return 99;
        float d = 99;
        for(Gap g : gaps) for(int i = 0; i < g.tiles.size; i++){
            int x = g.tiles.get(i) % w, y = g.tiles.get(i) / w;
            d = Math.min(d, Mathf.dst(x, y, Mathf.clamp(x, Math.min(x1, x2), Math.max(x1, x2)), Mathf.clamp(y, Math.min(y1, y2), Math.max(y1, y2))));
        }
        return d;
    }

    /** Ground that a wall goes on. */
    static boolean holds(int x, int y){
        return map == world.tiles && tiles.size > 0 && x >= 0 && y >= 0 && x < w && tiles.contains(x + y * w);
    }

    private static boolean walk(Tile t){
        return Mobility.foot.terrain(t);
    }

    /** what a base lives on, and how many tiles of it are enough for a long time */
    private static final Object[] needs = {Items.copper, 70, Items.lead, 40, Items.coal, 60, Items.sand, 60, Items.titanium, 40};

    /**
     * The safe ground comes first and the factories go into it, so it has to hold what they live on: when too little of
     * something lies within the usual distance, the line may go further out, and that ore counts for more.
     */
    static final int most = Integer.getInteger("claudectl.far", 260);
    private static final boolean all_ = !Boolean.getBoolean("claudectl.needed");
    /** what a tile of ore is worth in hundredths of a wall */
    private static final int ore = Integer.getInteger("claudectl.ore", 20);

    static int far(CoreBuild c, int usual){
        int w = world.width(), h = world.height(), far = usual;
        int[] dist = new int[w * h];
        Arrays.fill(dist, -1);
        IntSeq go = new IntSeq();
        dist[c.tile.x + c.tile.y * w] = 0;
        go.add(c.tile.x + c.tile.y * w);
        ObjectMap<Item, IntSeq> lies = new ObjectMap<>();
        for(int i = 0; i < go.size; i++){
            int p = go.get(i), x = p % w, y = p / w;
            if((i & 4095) == 0) Slice.breathe();
            Tile t = world.rawTile(x, y);
            Item o = SiteClearance.space(t) ? t.drop() : null;
            if(o != null) lies.get(o, IntSeq::new).add(dist[p]);
            for(int k = 0; k < 4; k++){
                int nx = x + Geometry.d4x(k), ny = y + Geometry.d4y(k), q = nx + ny * w;
                if(nx < 0 || ny < 0 || nx >= w || ny >= h || dist[q] >= 0 || dist[p] > 400 || !walk(world.rawTile(nx, ny))) continue;
                dist[q] = dist[p] + 1;
                go.add(q);
            }
        }
        for(int i = 0; i < needs.length; i += 2){
            IntSeq l = lies.get((Item)needs[i]);
            int enough = (int)needs[i + 1];
            //straight steps count more than the slanting ones the line is measured in
            if(l == null || l.size > enough && l.get(enough) <= usual * 1.2f) continue;
            dear.put((Item)needs[i], 4f);
            far = Math.max(far, Math.min(most, (int)(l.get(Math.min(enough, l.size - 1)) / 1.2f) + 15));
        }
        //more room is more ore, and that pays for a longer way: how far it goes is for the cut to say
        return all_ ? most : far;
    }

    /** The places where they come in, worked out anew. @param limit no further out than so many steps from the core */
    static Seq<Neck> look(CoreBuild c, int limit){
        Seq<Neck> found = foot(c, limit);
        pending = false;
        if(waysOn) for(Mobility mode : new Mobility[]{Mobility.legs,Mobility.ship,Mobility.hover}) others(c, mode, found);
        return found;
    }

    static final boolean waysOn = !Boolean.getBoolean("claudectl.noways");
    /** the ways of legs and ships aren't known yet */
    static boolean pending;
    private static int[] steps;
    static SpawnContainment.Assessment containment(CoreBuild c){
        return SpawnContainment.inspect(c,steps);
    }

    /**
     * Where those come who don't walk: on legs they step over walls and rocks, ships come by water. Nothing shuts their way,
     * so there the guns alone have to do it: they stand as far out as there is safe ground beside that way. When it leads
     * past guns that hold a gate anyway, these are the ones.
     */
    private static void others(CoreBuild c, Mobility mode, Seq<Neck> found){
        int kind=mode.bit;
        Seq<Tile> starts = new Seq<>();
        for(SpawnGroup g : Broods.all()){
            if(g.type.flying || Neck.kind(g.type) != kind) continue;
            boolean comes = false;
            for(int k = state.wave; k < state.wave + 25 && !comes; k++) comes = WorldTimeline.count(g,k) > 0;
            if(comes) for(Tile t : spawner.getSpawns()) if((g.spawn == -1 || g.spawn == t.pos()) && (kind != 4 || t.floor().isLiquid)) starts.addUnique(t);
        }
        if(starts.isEmpty() || steps == null || net.client()) return;
        Pathfinder.Flowfield f = pathfinder.getField(state.rules.waveTeam, mode.cost, Pathfinder.fieldCore);
        for(Tile s : starts){
            Slice.breathe();
            Seq<Tile> way = new Seq<>();
            Tile t = s;
            for(int i = 0; i < 6000; i++){
                Tile o = pathfinder.getTargetTile(t, f);
                //ships go as far as the water does
                if(o == null || o == t || !mode.terrain(o) || kind == 4 && o.build instanceof CoreBuild) break;
                way.add(o);
                t = o;
            }
            if(way.size < 20){
                pending |= !s.within(c, 60 * tilesize);
                continue;
            }
            int end = way.size - 1;
            Neck by = found.find(n -> {
                if((n.kinds & kind)==0) return false;
                if(mode==Mobility.ship) return n.joins(way);
                for(int i = Math.max(0, end - 200); i <= end - 6; i++) if(Mathf.dst(way.get(i).x, way.get(i).y, n.px, n.py) < 10) return true;
                return false;
            });
            if(by != null){
                if((by.kinds & 1) == 0) by.crowd++;
                by.kinds |= kind;
                if(kind == 4) by.shippingLane(way);
                continue;
            }
            for(int r = kind == 2 ? 42 : 48; r >= (kind == 2 ? 10 : 0); r -= 2){
                if(end - r < 0) continue;
                Tile p = way.get(end - r), q = ground(p, kind == 2 ? 7 : 13, c);
                if(q == null) continue;
                Tile o = way.get(Math.max(0, end - r - 10));
                Neck n = new Neck();
                n.kinds = kind;
                if(kind == 4) n.shippingLane(way);
                n.x = o.x;
                n.y = o.y;
                n.px = q.x;
                n.py = q.y;
                //A bank can be on either side. Aim at actual approach tiles, not an arbitrary square inland.
                for(int j = Math.max(0, end - r - 12); j <= Math.min(end, end - r + 3); j++){
                    Tile z = way.get(j);
                    n.approach.add(z.x + z.y * world.width());
                }
                n.width = 12;
                n.steps = steps[q.x + q.y * world.width()];
                found.add(n);
                break;
            }
        }
    }

    /** The closest tile of ours with room for a row of guns. */
    private static @Nullable Tile ground(Tile p, int far, CoreBuild c){
        int w = world.width(), h = world.height();
        for(int r = 0; r <= far; r++) for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            if(Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
            int x = p.x + dx, y = p.y + dy;
            if(x < 5 || y < 5 || x >= w - 5 || y >= h - 5 || steps[x + y * w] < 8 || steps[x + y * w] > 120 || beyond != null && beyond.get(x + y * w)) continue;
            int free = 0;
            for(int a = -4; a <= 4; a++) for(int b = -4; b <= 4; b++){
                Tile t = world.rawTile(x + a, y + b);
                if(steps[t.x + t.y * w] >= 0 && t.floor().placeableOn && !t.floor().isDeep() && (SiteClearance.space(t) || t.build instanceof Turret.TurretBuild && t.team() == c.team)) free++;
            }
            if(free >= (far > 7 ? 30 : 55) && !world.rawTile(x, y).floor().isDeep()) return world.rawTile(x, y);
        }
        return null;
    }

    /** The places where they come in on foot. */
    private static Seq<Neck> foot(CoreBuild c, int limit){
        Seq<Neck> found = new Seq<>();
        IntSet before = new IntSet();
        if(map == world.tiles) before.addAll(tiles);
        else reset();
        //the game goes on while this thinks: what the others see stays as it is until all of it is known
        Seq<Gap> gaps = new Seq<>();
        IntSet tiles = new IntSet();
        path.clear();
        int w = world.width(), h = world.height(), n = w * h, near = c.block.size / 2 + 12, zone = SpawnContainment.radius();

        // ---- steps from the core: straight ones cost 5, slanting ones 7 ----
        int[] dist = new int[n];
        Arrays.fill(dist, -1);
        IntSeq[] open = new IntSeq[8];
        for(int i = 0; i < open.length; i++) open[i] = new IntSeq();
        for(int x = c.tile.x - c.block.size / 2; x <= c.tile.x + c.block.size / 2; x++) for(int y = c.tile.y - c.block.size / 2; y <= c.tile.y + c.block.size / 2; y++) if(x >= 0 && y >= 0 && x < w && y < h){
            dist[x + y * w] = 0;
            open[0].add(x + y * w);
        }
        int seen = 0;
        for(int cost = 0, idle = 0; idle < 8; cost++){
            IntSeq now = open[cost & 7];
            idle = now.isEmpty() ? idle + 1 : 0;
            for(int i = 0; i < now.size; i++){
                int p = now.get(i), x = p % w, y = p / w;
                if(dist[p] != cost) continue;
                if((++seen & 4095) == 0) Slice.breathe();
                for(int d = 0; d < 8; d++){
                    int nx = x + Geometry.d8[d].x, ny = y + Geometry.d8[d].y, q = nx + ny * w, to = cost + (nx == x || ny == y ? 5 : 7);
                    if(nx < 0 || ny < 0 || nx >= w || ny >= h || dist[q] >= 0 && dist[q] <= to || !walk(world.rawTile(nx, ny))) continue;
                    if(nx != x && ny != y && (!walk(world.rawTile(nx, y)) || !walk(world.rawTile(x, ny)))) continue;
                    dist[q] = to;
                    open[to & 7].add(q);
                }
            }
            now.clear();
        }
        for(int i = 0; i < n; i++) if(dist[i] > 0) dist[i] /= 5;
        steps = dist;

        // ---- theirs from the start: the circles they come out of, and all that they reach without coming close ----
        Seq<Tile> from = new Seq<>();
        for(Tile s : spawner.getSpawns()) if(dist[s.x + s.y * w] > near + zone) from.add(s);
        if(from.isEmpty()) return put(found, gaps, tiles, null);
        Bits theirs = new Bits(n);
        IntSeq go = new IntSeq();
        for(Tile s : from) for(int x = Math.max(0, s.x - zone); x <= Math.min(w - 1, s.x + zone); x++) for(int y = Math.max(0, s.y - zone); y <= Math.min(h - 1, s.y + zone); y++){
            int q = x + y * w;
            if(dist[q] > near && Mathf.dst2(x, y, s.x, s.y) <= zone * zone && !theirs.getAndSet(q)) go.add(q);
        }
        while(go.size > 0){
            int p = go.pop(), x = p % w, y = p / w;
            if((++seen & 4095) == 0) Slice.breathe();
            for(int k = 0; k < 4; k++){
                int nx = x + Geometry.d4x(k), ny = y + Geometry.d4y(k), q = nx + ny * w;
                if(nx >= 0 && ny >= 0 && nx < w && ny < h && dist[q] > limit && !theirs.getAndSet(q)) go.add(q);
            }
        }

        // ---- the ground in between, with what a wall costs there and what is lost when it falls to them ----
        int[] id = new int[n];
        Arrays.fill(id, -1);
        IntSeq at = new IntSeq();
        for(int i = 0; i < n; i++) if(dist[i] >= 0 && dist[i] <= limit && !theirs.get(i)){
            id[i] = at.size;
            at.add(i);
        }
        int m = at.size;
        TerritoryPlan land=Auto.board.managed?Auto.board.territory:null;
        byte[] lots=land==null?null:land.plots(id);
        int[] nb = new int[m * 4], cap = new int[m], worth = new int[m];
        boolean[] first = new boolean[m];
        for(int v = 0; v < m; v++){
            int p = at.get(v), x = p % w, y = p / w;
            if((v & 1023) == 0) Slice.breathe();
            Tile t = world.rawTile(x, y);
            for(int k = 0; k < 4; k++){
                int nx = x + Geometry.d4x(k), ny = y + Geometry.d4y(k), q = nx + ny * w;
                nb[v * 4 + k] = nx < 0 || ny < 0 || nx >= w || ny >= h ? -1 : id[q];
                if(nx >= 0 && ny >= 0 && nx < w && ny < h && theirs.get(q)) first[v] = true;
            }
            worth[v] = dist[p] <= near ? all : 1;
            Building b = t.build;
            boolean mine = b != null && b.team == c.team;
            if(mine && (b.block instanceof Wall || b.block instanceof Turret)) cap[v] = 5;
            else if(mine && !t.solid()) cap[v] = 12 * unit;
            else if(mine || Shelled.reached(x, y) || !t.floor().placeableOn) cap[v] = never;
            else cap[v] = land==null ? (int)(unit * (1f + dist[p] / 60f) * (before.contains(p) ? 0.35f : 1f))
                : land.shortFront(p) ? unit/4 : land.wallCost(dist[p],before.contains(p));
            if(worth[v] == all) continue;
            if(mine && !(b.block instanceof Wall)) worth[v] = b.block instanceof Turret ? price(b.block) : t.solid() ? 4 * unit : unit / 2;
            else if(!mine && land!=null)
                worth[v]=lots[p]+land.value(t,ore,t.overlay().itemDrop==null?1:dear.get(t.overlay().itemDrop,1f));
            else if(SiteClearance.space(t) && t.overlay().itemDrop != null) worth[v] = (int)((t.overlay().itemDrop.hardness > 3 || t.overlay().itemDrop == Items.scrap ? 5 : ore) * dear.get(t.overlay().itemDrop, 1f));
        }

        // ---- the cut ----
        Cut cut = new Cut(m, nb, cap, worth, first);
        if(cut.flow >= never) return put(found, gaps, tiles, null);
        int[] on = new int[n];
        for(int v = 0; v < m; v++) if(cut.level[v * 2] >= 0 && cut.level[v * 2 + 1] < 0) on[at.get(v)] = 1;

        // ---- which way they come: the game's own prices, as it is now and with a wall in every gap ----
        int[] next = new int[n], shut = new int[n];
        IntSeq come = arrive(from, dist, on, false, next, null), after = arrive(from, dist, on, true, shut, come);
        if(come.isEmpty()) return put(found, gaps, tiles, null);
        //the guns stand where they come today. When walls everywhere would send them somewhere else, this way in stays ajar:
        //an open one is always the cheapest
        boolean ajar = false;
        for(int i = 0; i < after.size; i++){
            int p = after.get(i);
            boolean near_ = false;
            for(int k = 0; k < come.size; k++) near_ |= Math.abs(come.get(k) % w - p % w) + Math.abs(come.get(k) / w - p / w) < 12;
            ajar |= !near_;
        }

        // ---- tiles side by side are one gap ----
        for(int i = 0; i < n; i++) if(on[i] == 1){
            Gap g = new Gap();
            go.clear();
            go.add(i);
            on[i] = 2;
            while(go.size > 0){
                int p = go.pop(), x = p % w, y = p / w;
                g.tiles.add(p);
                tiles.add(p);
                if(come.contains(p)) g.gate = true;
                for(int dx = -2; dx <= 2; dx++) for(int dy = -2; dy <= 2; dy++){
                    int o = x + dx + (y + dy) * w;
                    if(x + dx < 0 || y + dy < 0 || x + dx >= w || y + dy >= h || on[o] != 1) continue;
                    on[o] = 2;
                    go.add(o);
                }
            }
            gaps.add(g);
        }
        for(int i = 0; i < come.size; i++){
            int p = come.get(i), x = p % w, y = p / w;
            Neck same = found.find(o -> Mathf.dst(o.x, o.y, x, y) < 16);
            if(same != null){
                same.crowd++;
                continue;
            }
            Neck b = new Neck();
            b.x = x;
            b.y = y;
            b.steps = dist[p];
            b.ajar = ajar;
            b.width = gaps.find(g -> g.tiles.contains(p)).tiles.size;
            int in = p;
            for(int k = 0; k < (squares ? 9 : 6); k++) in = next[in];
            b.px = in % w;
            b.py = in / w;
            found.add(b);
        }
        for(int v = 0; v < m; v++) if(cut.level[v * 2 + 1] >= 0) theirs.set(at.get(v));
        return put(found, gaps, tiles, theirs);
    }

    /** Where in the line each of them comes through. @param next gets the way: from each tile the one after it */
    private static IntSeq arrive(Seq<Tile> from, int[] dist, int[] on, boolean walls, int[] next, @Nullable IntSeq gates){
        int w = world.width(), h = world.height(), n = w * h, seen = 0;
        int[] price = new int[n];
        Arrays.fill(price, Integer.MAX_VALUE);
        PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        for(int i = 0; i < n; i++) if(dist[i] == 0){
            price[i] = 0;
            next[i] = i;
            q.add(new long[]{0, i});
        }
        while(!q.isEmpty()){
            long[] top = q.poll();
            int p = (int)top[1], x = p % w, y = p / w;
            if(top[0] != price[p]) continue;
            if((++seen & 1023) == 0) Slice.breathe();
            for(int k = 0; k < 4; k++){
                int nx = x + Geometry.d4x(k), ny = y + Geometry.d4y(k), o = nx + ny * w;
                if(nx < 0 || ny < 0 || nx >= w || ny >= h || dist[o] < 0) continue;
                int to = price[p] + step(nx, ny, walls && on[o] == 1);
                //where no guns stand the wall will be thicker
                if(walls && thickOn && gates != null && on[o] == 1 && !by(gates, nx, ny, w)) to += 40 * spareRows;
                if(to >= price[o]) continue;
                price[o] = to;
                next[o] = p;
                q.add(new long[]{to, o});
            }
        }
        IntSeq come = new IntSeq();
        for(Tile s : from){
            int p = s.x + s.y * w;
            //the game has worked it out itself, and of several ways that cost the same only it knows which one it takes
            int own = walls || net.client() ? -1 : walked(s, on, next);
            if(own >= 0){
                come.add(own);
                continue;
            }
            if(price[p] == Integer.MAX_VALUE) continue;
            for(int i = 0; i < n && on[p] == 0 && next[p] != p; i++){
                if(!walls) path.add(p);
                p = next[p];
            }
            if(on[p] == 1) come.add(p);
        }
        return come;
    }

    private static boolean by(IntSeq gates, int x, int y, int w){
        for(int i = 0; i < gates.size; i++) if(Math.abs(gates.get(i) % w - x) + Math.abs(gates.get(i) / w - y) < 14) return true;
        return false;
    }

    /** The game's own way from there, null-safe while it is still thinking: the tile of the line it crosses, -1 when unknown. */
    private static int walked(Tile s, int[] on, int[] next){
        int w = world.width(), hit = -1;
        Pathfinder.Flowfield f = pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
        IntSeq way = new IntSeq();
        Tile t = s;
        for(int i = 0; i < 6000; i++){
            Tile o = pathfinder.getTargetTile(t, f);
            if(o == null || o == t) break;
            if(hit < 0){
                if(on[o.x + o.y * w] == 1) hit = way.size;
                //across a corner
                else if(on[t.x + o.y * w] == 1 || on[o.x + t.y * w] == 1) hit = way.size;
            }
            way.add(o.x + o.y * w);
            t = o;
        }
        if(hit < 0 || !(t.build instanceof CoreBuild) && !nearCore(t)) return -1;
        int p = way.get(hit);
        path.addAll(way);
        if(on[p] != 1){
            //the one of the two beside the corner that belongs to the line
            int q = hit == 0 ? s.x + s.y * w : way.get(hit - 1), a = q % w + p / w * w, b = p % w + q / w * w;
            int c = on[a] == 1 ? a : b;
            next[c] = p;
            p = c;
        }
        for(int i = hit; i + 1 < way.size; i++) next[way.get(i)] = way.get(i + 1);
        next[way.peek()] = way.peek();
        return p;
    }

    private static boolean nearCore(Tile t){
        for(Point2 e : Geometry.d8) if(world.build(t.x + e.x, t.y + e.y) instanceof CoreBuild) return true;
        return false;
    }

    private static Seq<Neck> put(Seq<Neck> found, Seq<Gap> g, IntSet t, @Nullable Bits theirs){
        reset();
        map = world.tiles;
        w = world.width();
        gaps.addAll(g);
        march.clear();
        march.addAll(path);
        tiles.addAll(t);
        beyond = theirs;
        return found;
    }

    /** What the game counts for a step onto this tile. */
    private static int step(int x, int y, boolean wall){
        Tile t = world.rawTile(x, y);
        int c = 1;
        for(int k = 0; k < 4; k++){
            Tile o = t.nearby(k);
            if(o == null) continue;
            if(o.solid() && !o.block().teamPassable && !SiteClearance.space(o)) c |= 2;
            if(o.floor().isLiquid && o.floor().isDeep()) c |= 8;
        }
        c = 1 + ((c & 2) != 0 ? 2 : 0) + ((c & 8) != 0 ? 6 : 0);
        if(t.build != null && t.solid() && !(t.build instanceof CoreBuild) && !SiteClearance.space(t)) c += Math.min((int)(t.build.health / 40), 80) * 5;
        else if(wall) c += 40;
        return c;
    }

    /** What is still missing of the wall. First where they don't come, so that nobody goes there because the gate is shut already. */
    static Seq<BuildPlan> missing(CoreBuild core, boolean gates){
        Seq<BuildPlan> l = new Seq<>();
        if(map != world.tiles) return l;
        Block k = GunRow.wallOf(core);
        for(Gap g : gaps) if(g.gate == gates){
            IntSeq need = new IntSeq();
            for(int i = 0; i < g.tiles.size; i++){
                int x = g.tiles.get(i) % w, y = g.tiles.get(i) / w;
                if(SiteClearance.space(world.tile(x, y)) && GunRow.mine(() -> Plan.survey(k, x, y, 0, null)) == null) need.add(g.tiles.get(i));
            }
            if(need.isEmpty()) continue;
            if(squares) cover(g, need, k, l);
            else for(int i = 0; i < need.size; i++) l.add(new BuildPlan(need.get(i) % w, need.get(i) / w, 0, k));
        }
        //half a wall is none: the short ones first
        if(!gates) l.sort(p -> {
            Gap g = gaps.find(o -> o.tiles.contains(p.x + p.y * w) || o.near(p.x, p.y));
            return g == null ? 999 : g.tiles.size;
        });
        return l;
    }

    static final boolean squares = !Boolean.getBoolean("claudectl.nosquares");

    /** where the squares of the large walls lie, per way in: once chosen it stays, or no two of them would ever fit */
    private static final Seq<int[]> laid = new Seq<>();
    /** ground that is wanted for wall besides the line itself */
    private static final IntSet skin = new IntSet();

    /** Whether a wall there belongs to the line. */
    static boolean wall(Block k, int x, int y){
        if(map != world.tiles) return false;
        for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++) if(holds(cx, cy) || skin.contains(cx + cy * w)) return true;
        return false;
    }

    /** A wall can stand there, or does. */
    private static boolean fits(int x, int y){
        if(x < 1 || y < 1 || x >= w - 1 || y >= world.height() - 1) return false;
        Tile t = world.rawTile(x, y);
        if(!walk(t) || !t.floor().placeableOn || t.build == null && t.solid() || open(x, y)) return false;
        if(!tiles.contains(x + y * w) && (GunRow.holds(x, y) || GunRow.crowds(x, y))) return false;
        return SiteClearance.space(t) || t.build != null && t.team() == player.team() && t.build.block instanceof Wall;
    }

    /** How the squares lie in this way in: so that as many of them as possible are whole. */
    private static int[] squares(Gap g){
        int cx = 0, cy = 0;
        for(int i = 0; i < g.tiles.size; i++){
            cx += g.tiles.get(i) % w;
            cy += g.tiles.get(i) / w;
        }
        int mx = cx / g.tiles.size, my = cy / g.tiles.size;
        int[] was = laid.find(o -> Math.abs(o[0] - mx) + Math.abs(o[1] - my) < 18);
        if(was != null) return was;
        IntSeq l = new IntSeq();
        for(IntSeq r : rows(g, 6)) l.addAll(r);
        int[] best = null;
        int most = -1;
        for(int c = 0; c < 4; c++){
            IntSet seen = new IntSet();
            int whole = 0;
            for(int i = 0; i < l.size; i++){
                int x = l.get(i) % w, y = l.get(i) / w, ax = x - (x + c & 1), ay = y - (y + (c >> 1) & 1);
                if(!seen.add(ax + ay * w)) continue;
                boolean all = true;
                for(int o = 0; o < 4 && all; o++) all = fits(ax + (o & 1), ay + (o >> 1));
                if(all) whole++;
            }
            if(whole > most){
                most = whole;
                best = new int[]{mx, my, c & 1, c >> 1};
            }
        }
        laid.add(best);
        return best;
    }

    /**
     * Walls over these tiles, as large ones wherever all four squares are free: whoever wants through has to shoot down the
     * whole of a large one, four times as much as a small one. Only what is left at the rocks gets small ones.
     */
    private static void cover(Gap g, IntSeq want, Block k, Seq<BuildPlan> to){
        Block big = large(k);
        int[] at = squares(g);
        IntSet seen = new IntSet();
        for(int i = 0; i < want.size; i++){
            int x = want.get(i) % w, y = want.get(i) / w, ax = x - (x + at[2] & 1), ay = y - (y + at[3] & 1);
            if(!seen.add(ax + ay * w)) continue;
            boolean all = big != null, there = false;
            for(int o = 0; o < 4; o++){
                all &= fits(ax + (o & 1), ay + (o >> 1));
                Building b = SiteClearance.standing(world.build(ax + (o & 1), ay + (o >> 1)));
                //a large one that lies across, from before: then the rest is filled up with small ones
                there |= b != null && b.block.size > 1;
            }
            if(all && !there){
                for(int o = 0; o < 4; o++) skin.add(ax + (o & 1) + (ay + (o >> 1)) * w);
                if(GunRow.mine(() -> Plan.survey(big, ax, ay, 0, null)) == null){
                    to.add(new BuildPlan(ax, ay, 0, big));
                    continue;
                }
            }
            for(int o = 0; o < 4; o++){
                int cx = ax + (o & 1), cy = ay + (o >> 1);
                if(!want.contains(cx + cy * w) || !SiteClearance.space(world.tile(cx, cy))) continue;
                skin.add(cx + cy * w);
                if(GunRow.mine(() -> Plan.survey(k, cx, cy, 0, null)) == null) to.add(new BuildPlan(cx, cy, 0, k));
            }
        }
    }

    static final boolean thickOn = !Boolean.getBoolean("claudectl.nothick");

    /** so many rows more than where the guns stand: a wall that nobody watches has to be the dearer one, or they go there */
    static final int spareRows = 2;

    /** what their coming waves shoot lightning and lasers with, as a part of all that walks */
    private static float sparks;
    private static double sparksAt = -1e9;

    static float sparks(){
        if(state.tick < sparksAt || state.tick - sparksAt > 60 * 60){
            sparksAt = state.tick;
            float all = 0, some = 0;
            for(SpawnGroup g : Broods.all()) if(!g.type.flying) for(int k = state.wave; k < state.wave + 10; k++){
                float hp = WorldTimeline.count(g,k) * (g.type.health + WorldTimeline.shield(g,k));
                all += hp;
                if(g.type.weapons.contains(o -> o.bullet instanceof mindustry.entities.bullet.LightningBulletType || o.bullet instanceof mindustry.entities.bullet.LaserBulletType || o.bullet instanceof mindustry.entities.bullet.ContinuousLaserBulletType || o.bullet.lightning > 0)) some += hp;
            }
            sparks = all <= 0 ? 0 : some / all;
        }
        return sparks;
    }

    private static boolean lies(CoreBuild core, Block k, int keep){
        if(Plan.available(k) != null) return false;
        for(ItemStack i : k.requirements) if(core.items.get(i.item) < Math.min(keep, core.storageCapacity * 0.4f) + i.amount * 8) return false;
        return true;
    }

    /** guns are missing too: walls have to stand soon */
    static boolean hurry;

    /** Existing dispatch rule. Reused verbatim to price the next competing order. */
    static int batchSize(int size,int stock,int firstUnit){
        return Math.min(size,Math.max(3,(stock-120)/Math.max(1,firstUnit)));
    }

    /** What a layer is made of now: plastanium outermost where they come with lightning, behind it the hardest there is plenty of. */
    static Block wallAt(CoreBuild core, int layer){
        if(layer < (sparks() > 0.5f ? 2 : 1) && sparks() > 0.12f && lies(core, Blocks.plastaniumWall, 300)) return Blocks.plastaniumWall;
        if(lies(core, Blocks.surgeWall, 500)) return Blocks.surgeWall;
        if(lies(core, Blocks.thoriumWall, 1200)) return Blocks.thoriumWall;
        //two of copper stand as soon as one of titanium and take more
        if((!hurry || core.items.get(Items.copper) < 800) && lies(core, Blocks.titaniumWall, 1200)) return Blocks.titaniumWall;
        return Blocks.copperWall;
    }

    static @Nullable Block large(Block k){
        Block b = content.block(k.name + "-large");
        return b == null || Plan.available(b) != null ? null : b;
    }

    /**
     * What is missing of so many rows of wall, the first of them in the line itself, the others behind it. Walls are there to
     * be shot at: as long as they stand the guns behind them go on. Two rows are one layer of large ones. The way that has
     * to stay open stays open.
     */
    static Seq<BuildPlan> layers(CoreBuild core, boolean gates, int rows, boolean weak){
        Seq<BuildPlan> l = new Seq<>();
        if(map != world.tiles) return l;
        if(squares){
            for(Gap g : gaps){
                if(g.gate != gates || weak && !Neck.found().contains(n -> n.extra > 1.15f && g.near(n.x, n.y))) continue;
                Seq<IntSeq> all = rows(g, rows);
                IntSet had = new IntSet();
                for(int layer = 0; layer * 2 < all.size; layer++){
                    IntSeq need = new IntSeq();
                    for(int r = layer * 2; r < Math.min(all.size, layer * 2 + 2); r++) for(int i = 0; i < all.get(r).size; i++){
                        int p = all.get(r).get(i);
                        Building b = SiteClearance.standing(world.build(p % w, p / w));
                        if((b == null || b.block.size == 1 && !(b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)) && !open(p % w, p / w) && fits(p % w, p / w)) need.add(p);
                    }
                    Seq<BuildPlan> more = new Seq<>();
                    cover(g, need, wallAt(core, layer), more);
                    //squares of the layer before reach into this one
                    for(BuildPlan p : more){
                        boolean twice = false;
                        for(int o = 0; o < p.block.size * p.block.size; o++) twice |= !had.add(p.x + o % p.block.size + (p.y + o / p.block.size) * w);
                        if(!twice) l.add(p);
                    }
                }
            }
            return l;
        }
        for(Gap g : gaps){
            if(g.gate != gates || weak && !Neck.found().contains(n -> n.extra > 1.15f && g.near(n.x, n.y))) continue;
            Seq<IntSeq> all = rows(g, rows);
            for(int layer = 0; layer * 2 < all.size; layer++){
                Block k = wallAt(core, layer), big = rows < 2 ? null : large(k);
                IntSet free = new IntSet(), small = new IntSet();
                IntSeq order = new IntSeq();
                for(int r = layer * 2; r < Math.min(all.size, layer * 2 + 2); r++){
                    boolean first = r == 0;
                    for(int i = 0; i < all.get(r).size; i++){
                        int p = all.get(r).get(i), x = p % w, y = p / w;
                        Building b = SiteClearance.standing(world.build(x, y));
                        //a single one goes into a large one with those beside it
                        if(b != null && b.team == core.team && b.block instanceof Wall && b.block.size == 1) small.add(p);
                        if(b != null || open(x, y)) continue;
                        String no = first ? GunRow.mine(() -> Plan.survey(k, x, y, 0, null)) : Plan.survey(k, x, y, 0, null);
                        if(no != null) continue;
                        free.add(p);
                        order.add(p);
                    }
                }
                for(int i = 0; i < order.size; i++){
                    int p = order.get(i);
                    if(!free.contains(p)) continue;
                    if(big != null) for(int c = 0; c < 4 && free.contains(p); c++){
                        //the four squares that this tile can be a corner of
                        int x = p % w - (c & 1), y = p / w - (c >> 1), n = 0;
                        if(x < 1 || y < 1) continue;
                        for(int o = 0; o < 4; o++){
                            int q = x + (o & 1) + (y + (o >> 1)) * w;
                            n += free.contains(q) ? 1 : small.contains(q) ? 0 : -9;
                        }
                        if(n < 2 || GunRow.mine(() -> Plan.survey(big, x, y, 0, null)) != null) continue;
                        l.add(new BuildPlan(x, y, 0, big));
                        for(int o = 0; o < 4; o++){
                            free.remove(x + (o & 1) + (y + (o >> 1)) * w);
                            small.remove(x + (o & 1) + (y + (o >> 1)) * w);
                        }
                    }
                    if(free.remove(p)) l.add(new BuildPlan(p % w, p / w, 0, k));
                }
            }
        }
        return l;
    }

    /** Walls that stand and could be better ones, a few at a time, the outermost first. Only while nobody is there to come through meanwhile. */
    static Seq<BuildPlan> better(CoreBuild core, int most){
        Seq<BuildPlan> l = new Seq<>();
        if(!thickOn || map != world.tiles) return l;
        for(boolean gates : new boolean[]{false, true}) for(Gap g : gaps){
            if(g.gate != gates) continue;
            Seq<IntSeq> all = rows(g, 12);
            IntSet seen = new IntSet();
            for(int r = 0; r < all.size; r++) for(int i = 0; i < all.get(r).size && l.size < most; i++){
                Building b = world.build(all.get(r).get(i) % w, all.get(r).get(i) / w);
                if(b == null || b.team != core.team || !(b.block instanceof Wall) || !seen.add(b.pos())) continue;
                Block k = wallAt(core, r / 2), to = b.block.size == 1 ? k : large(k);
                if(to == null || b.block.size > 2 || to == b.block || k != Blocks.plastaniumWall && to.health < b.block.health * 1.25f || b.block == Blocks.plastaniumWall || b.block == Blocks.plastaniumWallLarge) continue;
                if(units(b)) continue;
                Building at = b;
                if(GunRow.mine(() -> Plan.survey(to, at.tile.x, at.tile.y, 0, null)) == null) l.add(new BuildPlan(at.tile.x, at.tile.y, 0, to));
            }
        }
        return l;
    }

    private static boolean units(Building b){
        return mindustry.entities.Units.closestEnemy(b.team, b.x, b.y, 45 * tilesize, u -> !u.type.flying) != null;
    }

    /** How many tiles of wall are in the way of whoever comes through there where it is thinnest. */
    static int stands(Neck n, int most){
        if(map != world.tiles) return 99;
        for(Gap g : gaps) if(g.near(n.x, n.y)) return Math.min(most, (int)thinnest(g, false));
        return 99;
    }

    /**
     * The easiest way through the wall, from their side to ours: in tiles of wall, or in health. A large one has to come down
     * as a whole, whichever of its squares is in the way.
     */
    private static float thinnest(Gap g, boolean health){
        int far = 14, h = world.height();
        IntIntMap away = new IntIntMap();
        IntSeq go = new IntSeq();
        for(int i = 0; i < g.tiles.size; i++){
            away.put(g.tiles.get(i), 0);
            go.add(g.tiles.get(i));
        }
        int out = 0, in = 0;
        for(int i = 0; i < go.size; i++){
            int p = go.get(i), d = away.get(p);
            boolean theirs = beyond != null && beyond.get(p);
            if(theirs) out = Math.max(out, d);
            else in = Math.max(in, d);
            if(d >= far) continue;
            for(int k = 0; k < 4; k++){
                int x = p % w + Geometry.d4x(k), y = p / w + Geometry.d4y(k), q = x + y * w;
                if(x < 0 || y < 0 || x >= w || y >= h || away.containsKey(q) || !walk(world.rawTile(x, y))) continue;
                //the line itself is the only place where one goes over into the other
                boolean other = beyond != null && beyond.get(q);
                if(d > 0 && other != theirs) continue;
                away.put(q, d + 1);
                go.add(q);
            }
        }
        IntFloatMap cost = new IntFloatMap();
        PriorityQueue<float[]> line = new PriorityQueue<>((a, b) -> Float.compare(a[0], b[0]));
        for(int i = 0; i < go.size; i++) if(beyond != null && beyond.get(go.get(i)) && away.get(go.get(i)) == out){
            cost.put(go.get(i), 0);
            line.add(new float[]{0, go.get(i)});
        }
        while(!line.isEmpty()){
            float[] t = line.poll();
            int p = (int)t[1];
            if(t[0] > cost.get(p, Float.MAX_VALUE)) continue;
            if(!(beyond != null && beyond.get(p)) && away.get(p) == in) return t[0];
            Building from = world.build(p % w, p / w);
            for(int k = 0; k < 4; k++){
                int x = p % w + Geometry.d4x(k), y = p / w + Geometry.d4y(k), q = x + y * w;
                if(x < 0 || y < 0 || x >= w || y >= h || !away.containsKey(q)) continue;
                Building b = world.build(x, y);
                boolean stands = b != null && b.team == player.team() && b.block instanceof Wall;
                float c = t[0] + (!stands ? 0 : !health ? 1 : b == from ? 0 : b.health);
                if(c >= cost.get(q, Float.MAX_VALUE)) continue;
                cost.put(q, c);
                line.add(new float[]{c, q});
            }
        }
        return 0;
    }

    /** The tiles of the line at one place and those behind them, row by row. */
    private static Seq<IntSeq> rows(Gap g, int rows){
        IntSet have = new IntSet();
        have.addAll(tiles);
        Seq<IntSeq> all = Seq.with(g.tiles);
        //which tile of the line each of them stands behind, and how many stand behind that one
        IntIntMap root = new IntIntMap(), deep = new IntIntMap();
        for(int i = 0; i < g.tiles.size; i++) root.put(g.tiles.get(i), g.tiles.get(i));
        //behind it the guns need room, and they have to reach whoever stands before it
        for(int r = 1; r < (squares ? Math.min(rows, 6) : rows); r++){
            IntSeq last = all.peek(), more = new IntSeq();
            for(int i = 0; i < last.size; i++) for(int d = 0; d < 4; d++){
                int x = last.get(i) % w + Geometry.d4x(d), y = last.get(i) / w + Geometry.d4y(d), q = x + y * w;
                if(x < 0 || y < 0 || x >= w || y >= world.height() || have.contains(q) || beyond != null && beyond.get(q)) continue;
                if(!walk(world.rawTile(x, y)) || GunRow.holds(x, y) || GunRow.crowds(x, y) || !(SiteClearance.space(world.tile(x, y)) || world.build(x, y) != null && world.build(x,y).team == player.team() && world.build(x, y).block instanceof Wall)) continue;
                have.add(q);
                more.add(q);
                int t = root.get(last.get(i));
                root.put(q, t);
                deep.put(t, r);
            }
            if(more.isEmpty()) break;
            all.add(more);
        }
        if(!squares || beyond == null || rows < 2) return all;
        //something else stands right behind it there: then the wall gets thicker towards them
        IntSeq now = new IntSeq();
        IntIntMap at = new IntIntMap();
        for(int i = 0; i < g.tiles.size; i++){
            int p = g.tiles.get(i), d = deep.get(p, 0);
            //a tile in the second line of a slanting cut has another one before it
            if(d >= rows - 1) continue;
            boolean back = false;
            for(int k = 0; k < 4 && !back; k++) back = have.contains(p + Geometry.d4x(k) + Geometry.d4y(k) * w) && deep.get(root.get(p + Geometry.d4x(k) + Geometry.d4y(k) * w, p), 0) >= rows - 1;
            if(back) continue;
            now.add(p);
            at.put(p, d);
        }
        for(int i = 0; i < now.size; i++){
            int p = now.get(i), d = at.get(p);
            if(d >= rows - 1) continue;
            for(int k = 0; k < 4; k++){
                int x = p % w + Geometry.d4x(k), y = p / w + Geometry.d4y(k), q = x + y * w;
                if(x < 0 || y < 0 || x >= w || y >= world.height() || have.contains(q) || !beyond.get(q) || !fits(x, y)) continue;
                have.add(q);
                at.put(q, d + 1);
                now.add(q);
                while(all.size <= d + 1) all.add(new IntSeq());
                all.get(d + 1).add(q);
            }
        }
        return all;
    }

    /** The next row where they come in; where nobody watches comes first, and stays ahead of it. */
    static Seq<BuildPlan> thick(CoreBuild core, int rows, boolean weak){
        if(!thickOn || map != world.tiles) return new Seq<>();
        Seq<BuildPlan> l = layers(core, false, rows + spareRows, false);
        return l.any() ? l : layers(core, true, rows, weak);
    }

    /** What stands in the way of somebody who comes through there, in health: nothing as long as there is a hole. */
    static float standing(Neck n){
        if(map != world.tiles) return 0;
        for(Gap g : gaps) if(g.near(n.x, n.y)){
            if(squares) return thinnest(g, true);
            float sum = 0;
            for(int i = 0; i < g.tiles.size; i++){
                Building b = world.build(g.tiles.get(i) % w, g.tiles.get(i) / w);
                if(b == null || b.team != player.team() || !b.tile.solid()) return 0;
            }
            for(IntSeq r : rows(g, 8)) for(int i = 0; i < r.size; i++){
                Building b = world.build(r.get(i) % w, r.get(i) / w);
                if(b != null && b.team == player.team() && b.block instanceof Wall) sum += b.health / (b.block.size * b.block.size);
            }
            return sum / g.tiles.size;
        }
        return 0;
    }

    /** On the way through a place that stays ajar. */
    private static boolean open(int x, int y){
        for(Neck n : Neck.found()) if(n.ajar && Mathf.dst(x, y, n.x, n.y) < 6) for(int i = 0; i < march.size; i++){
            int p = march.get(i);
            if(Math.abs(p % w - x) + Math.abs(p / w - y) <= 1) return true;
        }
        return false;
    }

    static String text(){
        return gaps.isEmpty() ? "nothing to shut" : gaps.toString("\n", g -> (g.gate ? "gate" : "gap") + " of " + g.tiles.size + " tiles round " + g.tiles.get(g.tiles.size / 2) % w + "," + g.tiles.get(g.tiles.size / 2) / w);
    }

    /**
     * The smallest cut between them and us through the tiles, after Dinic. A tile is two nodes with its price in between;
     * walking from tile to tile is free. What a tile is worth is an edge to our side: leaving it to them costs that much.
     */
    static final class Cut{
        final int m;
        final int[] nb, cap, worth, used, home, step, level, it;
        final boolean[] first;
        long flow;

        Cut(int m, int[] nb, int[] cap, int[] worth, boolean[] first){
            this.m = m;
            this.nb = nb;
            this.cap = cap;
            this.worth = worth;
            this.first = first;
            used = new int[m];
            home = new int[m];
            step = new int[m * 4];
            level = new int[m * 2];
            it = new int[m * 2];
            int[] path = new int[m * 2 + 1], edge = new int[m * 2 + 1];
            while(flow < never && levels()){
                Arrays.fill(it, 0);
                for(int s = 0; s < m && flow < never; s++) if(first[s]) push(s * 2, path, edge);
            }
            if(flow < never) levels();
        }

        /** in: 0 through the tile, 1 to 4 back to where something came from. out: 0 home, 1 to 4 on, 5 back through the tile. */
        private int to(int a, int e){
            int v = a >> 1;
            if((a & 1) == 0) return e == 0 ? a + 1 : nb[v * 4 + e - 1] < 0 ? -1 : nb[v * 4 + e - 1] * 2 + 1;
            return e == 5 ? a - 1 : nb[v * 4 + e - 1] < 0 ? -1 : nb[v * 4 + e - 1] * 2;
        }

        private int room(int a, int e){
            int v = a >> 1;
            if((a & 1) == 0) return e == 0 ? cap[v] - used[v] : nb[v * 4 + e - 1] < 0 ? 0 : step[nb[v * 4 + e - 1] * 4 + (e + 1) % 4];
            return e == 0 ? worth[v] - home[v] : e == 5 ? used[v] : nb[v * 4 + e - 1] < 0 ? 0 : all;
        }

        private void take(int a, int e, int f){
            int v = a >> 1;
            if((a & 1) == 0){
                if(e == 0) used[v] += f;
                else step[nb[v * 4 + e - 1] * 4 + (e + 1) % 4] -= f;
            }else if(e == 0) home[v] += f;
            else if(e == 5) used[v] -= f;
            else step[v * 4 + e - 1] += f;
        }

        private boolean levels(){
            Arrays.fill(level, -1);
            int[] line = new int[m * 2];
            int head = 0, tail = 0;
            boolean there = false;
            for(int s = 0; s < m; s++) if(first[s]){
                level[s * 2] = 0;
                line[tail++] = s * 2;
            }
            while(head < tail){
                int a = line[head++];
                if((head & 4095) == 0) Slice.breathe();
                for(int e = 0; e < ((a & 1) == 0 ? 5 : 6); e++){
                    if(room(a, e) <= 0) continue;
                    if((a & 1) == 1 && e == 0){
                        there = true;
                        continue;
                    }
                    int b = to(a, e);
                    if(level[b] >= 0) continue;
                    level[b] = level[a] + 1;
                    line[tail++] = b;
                }
            }
            return there;
        }

        private void push(int from, int[] path, int[] edge){
            int d = 0, count = 0;
            path[0] = from;
            while(true){
                int a = path[d], last = (a & 1) == 0 ? 5 : 6;
                if((++count & 8191) == 0) Slice.breathe();
                boolean on = false;
                for(; it[a] < last; it[a]++){
                    int e = it[a];
                    if(room(a, e) <= 0) continue;
                    if((a & 1) == 1 && e == 0){
                        //home: as much as the narrowest step of the way lets through
                        edge[d] = 0;
                        int f = room(a, 0), back = d;
                        for(int i = 0; i < d; i++) if(room(path[i], edge[i]) < f){
                            f = room(path[i], edge[i]);
                            back = i;
                        }
                        for(int i = 0; i <= d; i++) take(path[i], edge[i], f);
                        flow += f;
                        if(flow >= never) return;
                        d = back;
                        on = true;
                        break;
                    }
                    int b = to(a, e);
                    if(level[b] != level[a] + 1) continue;
                    edge[d] = e;
                    path[++d] = b;
                    on = true;
                    break;
                }
                if(on) continue;
                if(d == 0) return;
                level[a] = -2;
                d--;
                it[path[d]]++;
            }
        }
    }
}
