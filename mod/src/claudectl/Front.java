package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Where our base ends, where enemies come in, and where our fighters should stand. The game's own flow fields don't run
 * on a client, so the ground way is worked out here, a slice per round. World units, 8 per tile.
 */
class Front{
    /** tiles per square of the coarse grid that knows how far the base is */
    private static final int cell = 4;
    static final int far = 99;
    /** how far outside the buildings somebody counts as coming in, tiles */
    private static final int rim = 10;
    private static final int slice = 25000, costs = 64;

    /** a place where enemies come in */
    static class Gate{
        /** where they come from */
        float sx, sy;
        /** where they are met: still under our turrets, before the buildings */
        float x, y;
        boolean air;
        /** share of the enemies that come this way; learns from what is seen */
        float weight;
        /** free ground there, null until it was looked for */
        @Nullable Vec2 spot;
    }

    final Seq<Gate> gates = new Seq<>();
    /** where idle fighters stand, null until the base is known */
    @Nullable Vec2 rally;
    String why = "";
    private int w, h, cw, ch;
    private byte[] near = {};
    /** ground cost of the way to our core, -1 unknown */
    private int[] dist = {}, work = {};
    private final IntSeq[] buckets = new IntSeq[costs];
    private int cost, open;
    private boolean growing;
    private long nearAt = -100000, fieldAt = -100000, rallyAt = -100000;
    private final IntSet seen = new IntSet();

    void reset(){
        gates.clear();
        rally = null;
        seen.clear();
        growing = false;
        near = new byte[0];
        dist = new int[0];
        nearAt = fieldAt = rallyAt = -100000;
    }

    /** @param group how many will stand there */
    void tick(int group){
        CoreBuild core = player.team().core();
        if(core == null) return;
        long now = (long)state.tick;
        if(now - nearAt > 300 || now < nearAt){
            nearAt = now;
            measure();
            return;
        }
        if(growing) grow();
        else if(now - fieldAt > 7200 || dist.length != world.width() * world.height()) begin(core);
        else if(now - rallyAt > 1200 || rally == null){
            rallyAt = now;
            findGates(core);
            choose(core, group);
        }else{
            Gate g = gates.find(q -> q.spot == null);
            if(g != null) g.spot = place(g.x, g.y, group, core);
        }
    }

    /** Tiles to the closest building of ours, roughly; {@link #far} when there is none for a long way. */
    int away(float x, float y){
        int cx = (int)(x / 8f / cell), cy = (int)(y / 8f / cell);
        if(near.length == 0 || cx < 0 || cy < 0 || cx >= cw || cy >= ch) return far;
        int d = near[cx + cy * cw];
        return d >= 24 ? far : d * cell;
    }

    /** Whether ground units can stand there and get there from our core. */
    boolean stands(int x, int y){
        if(x < 0 || y < 0 || x >= w || y >= h || dist.length == 0) return false;
        Tile t = world.tile(x, y);
        return dist[x + y * w] >= 0 && t != null && !t.solid() && !t.floor().isDeep();
    }

    /** An enemy came into reach: this side counts for more from now on. */
    void seen(Unit u){
        if(seen.size > 2000) seen.clear();
        if(!seen.add(u.id)) return;
        Gate g = gates.min(q -> q.air == u.isFlying(), q -> Mathf.dst2(q.x, q.y, u.x, u.y));
        for(Gate o : gates) o.weight *= 0.98f;
        if(g != null) g.weight += 0.1f;
    }

    // ---- the parts ----

    private void measure(){
        w = world.width();
        h = world.height();
        cw = w / cell + 1;
        ch = h / cell + 1;
        byte[] n = near.length == cw * ch ? near : new byte[cw * ch];
        java.util.Arrays.fill(n, (byte)24);
        for(Building b : player.team().data().buildings) n[b.tile.x / cell + b.tile.y / cell * cw] = 0;
        //two sweeps give the distance in squares, diagonals count one
        for(int y = 0; y < ch; y++) for(int x = 0; x < cw; x++){
            int i = x + y * cw, v = n[i];
            if(x > 0) v = Math.min(v, n[i - 1] + 1);
            if(y > 0){
                v = Math.min(v, n[i - cw] + 1);
                if(x > 0) v = Math.min(v, n[i - cw - 1] + 1);
                if(x < cw - 1) v = Math.min(v, n[i - cw + 1] + 1);
            }
            n[i] = (byte)v;
        }
        for(int y = ch - 1; y >= 0; y--) for(int x = cw - 1; x >= 0; x--){
            int i = x + y * cw, v = n[i];
            if(x < cw - 1) v = Math.min(v, n[i + 1] + 1);
            if(y < ch - 1){
                v = Math.min(v, n[i + cw] + 1);
                if(x > 0) v = Math.min(v, n[i + cw - 1] + 1);
                if(x < cw - 1) v = Math.min(v, n[i + cw + 1] + 1);
            }
            n[i] = (byte)v;
        }
        near = n;
    }

    private void begin(CoreBuild core){
        fieldAt = (long)state.tick;
        work = new int[w * h];
        java.util.Arrays.fill(work, -1);
        for(int i = 0; i < costs; i++) if(buckets[i] == null) buckets[i] = new IntSeq();
        else buckets[i].clear();
        cost = 0;
        open = 1;
        buckets[0].add(core.tile.array());
        work[core.tile.array()] = 0;
        growing = true;
    }

    /** Dijkstra with buckets, from our core outwards, the way ground enemies weigh their steps. */
    private void grow(){
        int n = 0;
        while(open > 0 && n < slice){
            IntSeq b = buckets[cost % costs];
            if(b.isEmpty()){
                cost++;
                continue;
            }
            int p = b.pop();
            open--;
            if(work[p] != cost) continue;
            if((++n & 255) == 0) Slice.breathe();
            int x = p % w, y = p / w;
            for(Point2 d : Geometry.d4){
                int ox = x + d.x, oy = y + d.y;
                if(ox < 0 || oy < 0 || ox >= w || oy >= h) continue;
                int q = ox + oy * w, c = step(world.tiles.geti(q));
                if(c < 0 || work[q] >= 0 && work[q] <= cost + c) continue;
                work[q] = cost + c;
                buckets[(cost + c) % costs].add(q);
                open++;
            }
        }
        if(open > 0) return;
        growing = false;
        dist = work;
        rallyAt = -100000;
    }

    private static int step(Tile t){
        if(t.floor().isDeep()) return -1;
        if(!t.solid()) return 1;
        return t.build == null || t.team() == Team.derelict ? -1 : 1 + Math.min(60, (int)(t.build.health / 40) * 5);
    }

    /** The ground way from a place to our core, empty when there is none. */
    private IntSeq path(int x, int y){
        IntSeq l = new IntSeq();
        if(x < 0 || y < 0 || x >= w || y >= h || dist.length == 0) return l;
        int p = x + y * w;
        while(dist[p] > 0 && l.size < 4000){
            l.add(p);
            int best = -1;
            for(Point2 d : Geometry.d8){
                int ox = p % w + d.x, oy = p / w + d.y;
                if(ox < 0 || oy < 0 || ox >= w || oy >= h) continue;
                int q = ox + oy * w;
                if(dist[q] >= 0 && dist[q] < dist[p] && (best < 0 || dist[q] < dist[best])) best = q;
            }
            if(best < 0) break;
            p = best;
        }
        return l;
    }

    private void findGates(CoreBuild core){
        Seq<Gate> old = gates.copy();
        gates.clear();
        Seq<Vec2> from = new Seq<>();
        for(Tile t : spawner.getSpawns()) from.add(new Vec2(t.worldx(), t.worldy()));
        for(var d : state.teams.active) if(d.team != player.team() && d.team != Team.derelict) for(CoreBuild c : d.cores) from.add(new Vec2(c.x, c.y));
        Seq<Building> guns = player.team().data().buildings.select(b -> b.block instanceof Turret);
        for(Vec2 s : from){
            Slice.breathe();
            IntSeq p = open(s);
            if(p.size > 0) add(old, s, p, false, core, guns);
            IntSeq line = new IntSeq();
            float len = s.dst(core);
            for(float d = 0; d < len; d += 8f){
                int x = Mathf.clamp((int)(Mathf.lerp(s.x, core.x, d / len) / 8f), 0, w - 1), y = Mathf.clamp((int)(Mathf.lerp(s.y, core.y, d / len) / 8f), 0, h - 1);
                line.add(x + y * w);
            }
            add(old, s, line, true, core, guns);
        }
    }

    /** The way starts beside a core or a spawn that may itself stand on something solid. */
    private IntSeq open(Vec2 s){
        int sx = (int)(s.x / 8f), sy = (int)(s.y / 8f);
        for(int r = 0; r < 8; r++) for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            if(Math.max(Math.abs(dx), Math.abs(dy)) == r && stands(sx + dx, sy + dy)) return path(sx + dx, sy + dy);
        }
        return new IntSeq();
    }

    private void add(Seq<Gate> old, Vec2 s, IntSeq way, boolean air, CoreBuild core, Seq<Building> guns){
        int in = -1;
        for(int i = 0; i < way.size && in < 0; i++) if(away(way.get(i) % w * 8f, way.get(i) / w * 8f) <= rim) in = i;
        if(in < 0) return;
        //the outermost place that still has at least half of the best cover on the way, and room for the enemy to walk into it
        float best = 0;
        int n = Math.min(way.size, in + 60);
        float[] cover = new float[n - in];
        for(int i = in; i < n; i++){
            float x = way.get(i) % w * 8f, y = way.get(i) / w * 8f;
            for(Building b : guns) if((air ? ((Turret)b.block).targetAir : ((Turret)b.block).targetGround) && b.within(x, y, ((Turret)b.block).range)) cover[i - in] += Math.max(1f, Fight.dps(b));
            best = Math.max(best, cover[i - in]);
        }
        int at = -1;
        for(int i = in; i < n && at < 0; i++){
            if(best > 0 ? cover[i - in] >= best * 0.5f : away(way.get(i) % w * 8f, way.get(i) / w * 8f) <= cell) at = Math.min(way.size - 1, i + 4);
        }
        if(at < 0) at = Math.min(way.size - 1, in + rim);
        Gate g = new Gate();
        g.sx = s.x;
        g.sy = s.y;
        g.air = air;
        g.x = way.get(at) % w * 8f;
        g.y = way.get(at) / w * 8f;
        Gate o = old.find(q -> q.air == air && q.sx == s.x && q.sy == s.y);
        g.weight = o != null ? o.weight : air ? 0.3f : 1f;
        if(o != null && o.spot != null && Mathf.dst(o.x, o.y, g.x, g.y) < 40f && crowded((int)(o.spot.x / 8), (int)(o.spot.y / 8), 3) < 4) g.spot = o.spot;
        gates.add(g);
    }

    /** Between the ways in, closest to the one that sees most; beside the core when they lie around it. */
    private void choose(CoreBuild core, int group){
        float sum = gates.sumf(g -> g.weight), x = core.x, y = core.y;
        why = "beside the core";
        if(sum > 0){
            x = gates.sumf(g -> g.x * g.weight) / sum;
            y = gates.sumf(g -> g.y * g.weight) / sum;
            why = "between the ways enemies come in";
        }
        Vec2 p = place(x, y, group, core);
        if(rally == null || !p.within(rally, 80f) || crowded((int)(rally.x / 8), (int)(rally.y / 8), radius(group)) > 6) rally = p;
    }

    private Vec2 place(float x, float y, int group, CoreBuild core){
        Vec2 p = room((int)(x / 8f), (int)(y / 8f), group, core);
        return p == null ? new Vec2(core.x, core.y) : p;
    }

    /** Where to wait for somebody who comes from there. */
    Vec2 against(float x, float y, boolean air){
        Gate g = gates.min(q -> q.spot != null && q.air == air, q -> Mathf.dst2(q.x, q.y, x, y));
        return g == null || g.spot.dst(x, y) > 60 * 8f ? rally : g.spot;
    }

    static int radius(int group){
        return Mathf.clamp(1 + Mathf.ceil(Mathf.sqrt(group) * 0.8f), 2, 8);
    }

    private int crowded(int x, int y, int r){
        int n = 0;
        for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            if(dx * dx + dy * dy > r * r) continue;
            Tile t = world.tile(x + dx, y + dy);
            if(t == null || t.build != null || !stands(x + dx, y + dy)) n++;
        }
        return n;
    }

    /** Free ground close to a place, so that nobody stands on belts or in somebody's way. */
    @Nullable Vec2 room(int x, int y, int group, CoreBuild core){
        int r = radius(group);
        float best = Float.MAX_VALUE;
        Vec2 p = null;
        for(int dx = -16; dx <= 16; dx += 2) for(int dy = -16; dy <= 16; dy += 2){
            int cx = x + dx, cy = y + dy;
            if(!stands(cx, cy)) continue;
            //rather towards the core than out into the field
            float s = Mathf.len(dx, dy) + Mathf.dst(cx, cy, core.tile.x, core.tile.y) * 0.3f + crowded(cx, cy, r) * 1.5f;
            for(Tile t : spawner.getSpawns()) if(t.within(cx * 8f, cy * 8f, state.rules.dropZoneRadius + 40f)) s += 100;
            if(s < best){
                best = s;
                p = new Vec2(cx * 8f, cy * 8f);
            }
        }
        return p;
    }

    String text(){
        StringBuilder s = new StringBuilder("rally place ").append(rally == null ? "not known yet" : (int)(rally.x / 8) + "," + (int)(rally.y / 8) + ", " + why).append('\n');
        for(Gate g : gates) s.append("  ").append(g.air ? "air" : "ground").append(" from ").append((int)(g.sx / 8)).append(',').append((int)(g.sy / 8)).append(" met at ").append((int)(g.x / 8)).append(',').append((int)(g.y / 8)).append(", weight ").append(Strings.autoFixed(g.weight, 2)).append('\n');
        return s.toString();
    }
}
