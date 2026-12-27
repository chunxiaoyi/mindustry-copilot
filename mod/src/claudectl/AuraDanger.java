package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Where buildings are likely to be hit, 0 to 1 on squares of a few tiles: along the way enemies walk from their spawns until
 * well inside the base, around what their planes go for, and where buildings were lost lately. Works on a client too, it
 * doesn't ask the server's pathfinder.
 */
class AuraDanger{
    static final int cell = 4;
    /** nothing is ever quite safe: a fire, a stray shot */
    static final float base = 0.02f;
    final int w = Mathf.ceil(world.width() / (float)cell), h = Mathf.ceil(world.height() / (float)cell);
    final float[] risk = new float[w * h];
    /** damage per second of a typical attacker in the coming waves, 0 when none come */
    float hit;
    /** damage per second of all of them together, over the time between two waves, spread over what stands in the way */
    float share;
    private final int[] mine = new int[w * h];
    final AuraScars scars;

    /** the ways in for what walks, climbs and swims; they change slowly, so the next rounds take them over */
    private static final Mobility[] surface = {Mobility.foot,Mobility.legs,Mobility.ship,Mobility.hover};
    private final Field[] ways = new Field[surface.length];
    private String cores = "";
    private final ObjectSet<UnitType> kinds = new ObjectSet<>();
    private final Seq<int[]> from = new Seq<>();
    private final Seq<UnitType> planes = new Seq<>();
    /** health of each kind in an average wave, all of them together */
    private final ObjectFloatMap<UnitType> health = new ObjectFloatMap<>();
    private final Seq<Building> turrets = new Seq<>();
    /** damage per second that our turrets deal over a square, to what walks and to what flies */
    private final float[][] guard = new float[2][w * h];
    /** Live units and fifteen future waves are separate scenarios. */
    private final int[] fronts=new int[16];
    /** part of their shots that hits something */
    private static final float hits = 0.3f;
    private float all, open;
    private int stage, next;

    /** All at once, for tests. */
    AuraDanger(AuraScars scars){
        this(scars, null);
        while(!step(Long.MAX_VALUE)) ;
    }

    /** @param last the map of the round before, null for none; the work itself is done by {@link #step} */
    AuraDanger(AuraScars scars, @Nullable AuraDanger last){
        this.scars = scars;
        for(Building c : player.team().cores()) cores += c.pos() + " ";
        if(last != null && last.w == w && last.h == h && last.cores.equals(cores)) for(int i = 0; i < ways.length; i++)
            if(last.ways[i] != null && state.tick - last.ways[i].made < 60 * 60 * 5) ways[i] = last.ways[i];
    }

    /** One slice. @param until nano time at which it should stop @return whether the map is complete */
    boolean step(long until){
        Team us = player.team();
        Seq<Building> ours = us.data().buildings;
        if(stage == 0){
            Arrays.fill(risk, base);
            who();
            stage = 1;
        }else if(stage == 1){
            for(int end = Math.min(ours.size, next + 3000); next < end; next++){
                Building b = ours.get(next);
                mine[at(b.tile.x, b.tile.y)]++;
                if(b.block instanceof Turret) turrets.add(b);
            }
            if(next >= ours.size) go(2);
        }else if(stage == 2){
            for(int end = Math.min(turrets.size, next + 10); next < end; next++) guard(turrets.get(next));
            if(next >= turrets.size) go(3);
        }else if(stage < 3+surface.length){
            int way = stage - 3;
            float reach = 0, hp = 0, speed = 0;
            int n = 0;
            for(UnitType t : kinds) if(Mobility.of(t) == surface[way]){
                reach = Math.max(reach, t.maxRange);
                hp += health.get(t, 0f);
                speed += t.speed;
                n++;
            }
            if(reach <= 0 || next >= from.size) go(stage + 1);
            else{
                if(ways[way] == null) ways[way] = new Field(surface[way]);
                if(!ways[way].step(until)) return false;
                int[] s=from.get(next);
                if(surface[way].terrain(world.tile(s[0],s[1])))
                    walk(ways[way].dist, s[0], s[1], Math.max(3f, reach / tilesize), hp, speed / n);
                next++;
            }
        }else if(stage == 3+surface.length){
            if(next < planes.size){
                for(int[] s : from) fly(planes.get(next), s);
                next++;
            }else{
                for(Watch.Loss l : Watch.losses) spot(l.x, l.y, 10f, 0.3f);
                for(int i = 0; i < risk.length; i++) risk[i] = Mathf.clamp(risk[i], base, 1f);
                go(stage+1);
            }
        }else if(stage == 4+surface.length){
            for(int end = Math.min(ours.size, next + 3000); next < end; next++) open += at(ours.get(next)) * ours.get(next).block.size * ours.get(next).block.size;
            if(next >= ours.size){
                //they live for a part of the time only
                share = open <= 0f ? 0f : all * AuraWorth.fight / open;
                go(stage+1);
            }
        }
        return stage > 4+surface.length;
    }

    private void go(int to){
        stage = to;
        next = 0;
    }

    /** who comes in the next waves, from where, and what they deal */
    private void who(){
        Team us = player.team();
        Seq<Tile> spawns = spawner.getSpawns();
        if(state.rules.waves) for(SpawnGroup g : state.rules.spawns) if(g.type != null) for(int n = 0; n < 15; n++){
            int c = WorldTimeline.count(g,state.wave + n);
            if(c <= 0) continue;
            fronts[n+1]|=Mobility.of(g.type).bit;
            kinds.add(g.type);
            all += c * Math.max(0f, g.type.estimateDps()) / 15f * (g.spawn == -1 && !g.type.flying ? Math.max(1, spawns.size) : 1);
            health.increment(g.type, 0f, c * (g.type.health + WorldTimeline.shield(g,state.wave + n)) / 15f);
        }
        for(Unit u : Groups.unit) if(u.team != us && u.team != Team.derelict && u.type.weapons.size > 0 && !u.spawnedByCore){
            fronts[0]|=Mobility.of(u.type).bit;
            kinds.add(u.type);
            all += Math.max(0f, u.type.estimateDps());
            health.increment(u.type, 0f, u.health + u.shield);
        }
        FloatSeq dps = new FloatSeq();
        for(UnitType t : kinds){
            dps.add(Math.max(0f, t.estimateDps()));
            health.put(t, Math.max(health.get(t, 0f), t.health));
            if(t.flying) planes.add(t);
        }
        if(dps.size > 0){
            dps.sort();
            hit = dps.get(dps.size / 2);
        }
        for(Tile t : spawns) from.add(new int[]{t.x, t.y, 0});
        for(var d : state.teams.active) if(d.team != us && d.team != Team.derelict) for(Building c : d.cores) from.add(new int[]{c.tile.x, c.tile.y, 1});
    }

    int at(int x, int y){
        return Mathf.clamp(x / cell, 0, w - 1) + Mathf.clamp(y / cell, 0, h - 1) * w;
    }

    float at(Building b){
        return risk[at(b.tile.x, b.tile.y)];
    }

    /** Lives a second it loses while it is being hurt. */
    float peak(Building b){
        //what is seen is an average, and damage comes in bursts
        return Math.max(at(b) * hit / b.maxHealth(), scars.rate(b) * 3f);
    }

    /** How many times it would be lost in ten minutes if nobody repairs it, what burns down is put up and burns again. @param shot only by what a shield stops */
    float gone(Building b, boolean shot){
        //the longer nothing happened, the less the guess counts; waves grow, so it never goes away
        float l = at(b) * b.block.size * b.block.size * share / b.maxHealth() * Math.max(0.25f, 600f / (600f + scars.watched));
        if(!shot) l = Math.max(l, scars.rate(b));
        return l * 600f;
    }

    /** Seconds it lives while it is being hurt, so long has a repair to help. */
    float lasts(Building b){
        return Mathf.clamp(1f / Math.max(peak(b), 1e-6f), 2f, 600f);
    }

    /** two dangers in one place add up like chances do */
    private void spot(float x, float y, float r, float p){
        int cr = Mathf.ceil(r / cell), cx = (int)(x / cell), cy = (int)(y / cell);
        for(int i = Math.max(0, cx - cr); i <= Math.min(w - 1, cx + cr); i++) for(int j = Math.max(0, cy - cr); j <= Math.min(h - 1, cy + cr); j++){
            float d = Mathf.dst(i * cell + cell / 2f, j * cell + cell / 2f, x, y) / r;
            if(d < 1f) risk[i + j * w] = 1f - (1f - risk[i + j * w]) * (1f - p * (1f - d * 0.5f));
        }
    }

    /** Each movement class is traced separately. Distinct spawns are
     * alternative paths here: this grid has no per-gun route geometry. */
    static float share(int[] fronts,int targets,int layer){
        int count=0;
        float time=0;
        for(int mask:fronts){
            int reached=targets&mask;
            int onLayer=Integer.bitCount(reached&layer);
            if(onLayer==0) continue;
            count+=onLayer;
            time+=(float)onLayer/Integer.bitCount(reached);
        }
        return count==0 ? 0 : time/count;
    }

    private void guard(Building b){
        if(!(b instanceof Turret.TurretBuild gun)) return;
        Turret t = (Turret)b.block;
        var shot=Firepower.shot(gun);
        if(shot==null) return;
        int mask=(Firepower.targets(t,shot,false)?Mobility.surface:0) |
            (Firepower.targets(t,shot,true)?Mobility.air.bit:0);
        float dps=Fight.dps(b);
        if(dps <= 0f) return;
        float ground=dps*share(fronts,mask,Mobility.surface),air=dps*share(fronts,mask,Mobility.air.bit);
        float r = gun.range() / tilesize / cell;
        int cr = Mathf.ceil(r), x = b.tile.x / cell, y = b.tile.y / cell;
        for(int i = Math.max(0, x - cr); i <= Math.min(w - 1, x + cr); i++) for(int j = Math.max(0, y - cr); j <= Math.min(h - 1, y + cr); j++) if(Mathf.dst2(i, j, x, y) <= r * r){
            guard[0][i + j * w] += ground;
            guard[1][i + j * w] += air;
        }
    }

    /** health they lose on the way over a stretch of this many tiles */
    private float shot(int air, int x, int y, float tiles, float speed){
        return guard[air][x + y * w] * hits * tiles * tilesize / Math.max(speed, 0.05f) / 60f;
    }

    /** two tiles to a square */
    private static final int fine = 2;

    /**
     * What it costs to get to our nearest core, by the prices the game's own pathfinder has: what walks goes round our buildings,
     * the sturdier the further.
     */
    private class Field{
        final int fw = Mathf.ceil(world.width() / (float)fine), fh = Mathf.ceil(world.height() / (float)fine);
        final Mobility way;
        final int[] dist = new int[fw * fh];
        final double made = state.tick;
        /** price of a square, 0 when nobody gets through */
        private final short[] cost = new short[fw * fh];
        private final PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        private final float[] c = new float[fine * fine];
        private int row;
        private boolean begun;

        Field(Mobility way){
            this.way = way;
            Arrays.fill(dist, Integer.MAX_VALUE);
        }

        private float cost(Tile t){
            if(!way.terrain(t)) return -1;
            boolean solid = t.solid();
            if(way == Mobility.legs) return solid ? 6f : 1f;
            float walls = solid && t.build != null && !(t.build instanceof CoreBuild) ? Math.min(t.build.health / 40f, 80f) * 5f : 0f;
            return 1f + walls + (way==Mobility.foot && t.floor().damageTaken > 0 ? 30f : 0f);
        }

        boolean step(long until){
            for(; row < fh; row++){
                if((row & 3) == 3 && System.nanoTime() > until) return false;
                for(int i = 0; i < fw; i++){
                    int n = 0;
                    for(int k = 0; k < fine * fine; k++){
                        Tile t = world.tile(i * fine + k % fine, row * fine + k / fine);
                        float p = t == null ? -1f : cost(t);
                        if(p >= 0) c[n++] = p;
                    }
                    if(n < 2) continue;
                    //they take the cheaper side of it
                    Arrays.sort(c, 0, n);
                    cost[i + row * fw] = (short)Math.max(1f, (c[0] + c[1]) / 2f + (n < fine * fine ? 1f : 0f));
                }
            }
            if(!begun){
                begun = true;
                // The core is usually inland. Starting a naval search there
                // leaves every water cell at infinity.
                if(way==Mobility.ship){
                    if(player.team().core()!=null) SeaLanes.survey(player.team().core());
                    for(Tile t:SeaLanes.approaches()){
                        int at=t.x/fine+t.y/fine*fw;
                        if(cost[at]==0 || dist[at]==0) continue;
                        dist[at]=0;
                        q.add(new long[]{0,at});
                    }
                }else for(Building b : player.team().cores()) for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                    int at = x / fine + y / fine * fw;
                    dist[at] = 0;
                    q.add(new long[]{0, at});
                }
            }
            for(int n = 1; !q.isEmpty(); n++){
                if((n & 127) == 0 && System.nanoTime() > until) return false;
                long[] top = q.poll();
                int at = (int)top[1], x = at % fw, y = at / fw;
                if(top[0] > dist[at]) continue;
                for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++){
                    int nx = x + dx, ny = y + dy, to = nx + ny * fw;
                    if(dx == 0 && dy == 0 || nx < 0 || ny < 0 || nx >= fw || ny >= fh || cost[to] == 0) continue;
                    int d = dist[at] + cost[to] * (dx != 0 && dy != 0 ? 14 : 10);
                    if(d < dist[to]){
                        dist[to] = d;
                        q.add(new long[]{d, to});
                    }
                }
            }
            return true;
        }
    }

    /** Follows the way in, for as long as our turrets leave anybody alive. */
    private void walk(int[] dist, int sx, int sy, float reach, float hp, float speed){
        int fw = Mathf.ceil(world.width() / (float)fine), fh = dist.length / fw, c = Mathf.clamp(sx / fine, 0, fw - 1) + Mathf.clamp(sy / fine, 0, fh - 1) * fw;
        float left = 1f;
        float[] got = new float[w * h];
        int cr = Math.max(1, Mathf.ceil(reach / cell));
        for(int step = 0; step < dist.length && left > 0.02f; step++){
            int fx = c % fw, fy = c / fw, x = fx * fine / cell, y = fy * fine / cell;
            if(step % 2 == 0 && near(x, y, cr)) mark(got, x, y, cr, reach, 0.8f * left);
            left -= shot(0, x, y, fine, speed) / hp;
            if(dist[c] <= 0) break;
            int next = -1;
            for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++){
                int nx = fx + dx, ny = fy + dy, n = nx + ny * fw;
                if(nx < 0 || ny < 0 || nx >= fw || ny >= fh || dist[n] == Integer.MAX_VALUE) continue;
                if(dist[n] < (next < 0 ? dist[c] : dist[next])) next = n;
            }
            if(next < 0) break;
            c = next;
        }
        add(got);
    }

    /** whether anything of ours stands within reach of a square */
    private boolean near(int x, int y, int cr){
        for(int i = Math.max(0, x - cr); i <= Math.min(w - 1, x + cr); i++) for(int j = Math.max(0, y - cr); j <= Math.min(h - 1, y + cr); j++) if(mine[i + j * w] > 0) return true;
        return false;
    }

    private void mark(float[] got, int x, int y, int cr, float reach, float p){
        for(int i = Math.max(0, x - cr); i <= Math.min(w - 1, x + cr); i++) for(int j = Math.max(0, y - cr); j <= Math.min(h - 1, y + cr); j++){
            float d = Mathf.dst(i, j, x, y) * cell / reach;
            if(d <= 1f) got[i + j * w] = Math.max(got[i + j * w], p * (1f - d * 0.5f));
        }
    }

    private void add(float[] got){
        for(int i = 0; i < risk.length; i++) if(got[i] > 0) risk[i] = 1f - (1f - risk[i]) * (1f - got[i]);
    }

    /** Planes fly straight at the first kind of building on their list that exists. */
    private void fly(UnitType t, int[] s){
        float x = s[0], y = s[1];
        if(s[2] == 0 && !state.rules.airUseSpawns){
            //the same edge of the map the game lets them come from
            float a = Mathf.atan2(s[0] - world.width() / 2f, s[1] - world.height() / 2f), l = Math.max(world.width(), world.height()) * 1.4143f;
            x = Mathf.clamp(world.width() / 2f + Mathf.cos(a) * l, 0, world.width());
            y = Mathf.clamp(world.height() / 2f + Mathf.sin(a) * l, 0, world.height());
        }
        Seq<Building> to = new Seq<>();
        for(BlockFlag f : t.targetFlags) if(f != null && to.isEmpty()){
            to.addAll(indexer.getFlagged(player.team(), f));
            float px = x * tilesize, py = y * tilesize;
            to.sort(b -> b.dst2(px, py));
        }
        if(to.isEmpty() && player.team().core() != null) to.add(player.team().core());
        float reach = Math.max(8f, t.maxRange / tilesize + 4f), left = 1f, hp = health.get(t, t.health);
        float[] got = new float[w * h];
        int cr = Math.max(1, Mathf.ceil(reach / cell));
        //when the first is gone they go for the next, and shoot at what stands under their way
        for(int i = 0; i < Math.min(6, to.size) && left > 0.02f; i++){
            float tx = to.get(i).tile.x, ty = to.get(i).tile.y, len = Mathf.dst(x, y, tx, ty);
            for(float l = 0; l < len && left > 0.02f; l += cell){
                int cx = Mathf.clamp((int)(Mathf.lerp(x, tx, l / len) / cell), 0, w - 1), cy = Mathf.clamp((int)(Mathf.lerp(y, ty, l / len) / cell), 0, h - 1);
                if(near(cx, cy, cr)) mark(got, cx, cy, cr, reach, 0.5f * left);
                left -= shot(1, cx, cy, cell, t.speed) / hp;
            }
            if(left > 0.02f) mark(got, (int)(tx / cell), (int)(ty / cell), cr, reach, 0.8f * left);
            //it takes them a while to bring it down
            left -= shot(1, Mathf.clamp((int)(tx / cell), 0, w - 1), Mathf.clamp((int)(ty / cell), 0, h - 1), 20f, t.speed) / hp;
            x = tx;
            y = ty;
        }
        add(got);
    }
}
