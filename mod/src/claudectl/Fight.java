package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.Pathfinder.*;
import mindustry.core.*;
import mindustry.entities.*;

import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.consumers.*;
import mindustry.world.meta.*;

import java.util.*;

import static mindustry.Vars.*;

/** How a fight would end, before anybody is sent into it. Positions are world units (8 per tile). */
public class Fight{
    public static class Odds{
        /** share of the group's health that is left at the end, 0 when it dies */
        public float left;
        /** seconds until the target is gone */
        public float seconds;
        /** the target falls and at least a quarter of the group's health is left; an attack that costs more isn't worth it */
        public boolean win;
        /** one short English line for people: what decides it */
        public String why = "";
    }

    // ---- what a turret or unit deals ----

    /** What it shoots now; null without ammunition or power. */
    static @Nullable BulletType ammo(Building b){
        if(!(b instanceof Turret.TurretBuild t) || !b.enabled) return null;
        if(t.hasAmmo()) return t.peekAmmo();
        //a team with free resources fills its turrets by itself
        return b.cheating() && b.block instanceof ItemTurret i && i.ammoTypes.size > 0 ? i.ammoTypes.values().next() : null;
    }

    /** How much of a reload it does in one tick, with its power and cooling. */
    static float rate(Building b, BulletType a){
        Turret t = (Turret)b.block;
        float r = b.cheating() ? 1f : Mathf.clamp(b.potentialEfficiency);
        if(t.coolant != null && !(t instanceof LaserTurret) && b.liquids != null && b.liquids.currentAmount() > 0.5f){
            boolean fits = t.coolant instanceof ConsumeLiquidFilter f ? f.filter.get(b.liquids.current()) : true;
            if(fits) r *= 1f + t.coolant.amount * b.liquids.current().heatCapacity * t.coolantMultiplier;
        }
        return r * a.reloadMultiplier * b.timeScale();
    }

    /** Damage of one volley to one unit with this armor, everything hitting. */
    private static float volley(BulletType a, int shots, float armor){
        Clash.Shot s = Clash.shot(a);
        float d = a.damage <= 0 ? 0 : a.pierceArmor ? a.damage : Damage.applyArmor(a.damage, armor * a.armorMultiplier);
        if(a.splashDamage > 0) d += Damage.applyArmor(a.splashDamage * 0.8f, armor * a.armorMultiplier);
        return d * s.hits * shots;
    }

    static float dps(Building b, float armor){
        BulletType a = ammo(b);
        if(a == null) return 0;
        Turret t = (Turret)b.block;
        return volley(a, (a.shootPattern != null ? a.shootPattern : t.shoot).shots, armor) * 60f / t.reload * rate(b, a) * state.rules.blockDamage(b.team);
    }

    /** Damage per second a turret deals with what it holds now; 0 without ammunition or power. */
    public static float dps(Building t){
        return dps(t, 0f);
    }

    /** Damage per second of one unit of this type against such armor. */
    public static float dps(UnitType t, float armor){
        float d = 0;
        for(Weapon w : t.weapons) if(!w.bullet.killShooter && !w.noAttack) d += volley(w.bullet, w.shoot.shots, armor) * 60f / w.reload;
        return d;
    }

    private static boolean foe(Team t){
        return t != player.team() && t != Team.derelict;
    }

    static Seq<Building> turrets(){
        Seq<Building> l = new Seq<>();
        for(Building b : indexer.getEnemy(player.team(), BlockFlag.turret)) if(b.block instanceof Turret && ammo(b) != null) l.add(b);
        return l;
    }

    /** Damage per second that enemies can deal at a place to such a unit. */
    public static float danger(UnitType type, float x, float y){
        float sum = 0;
        for(Building b : turrets()) if((type.flying ? ((Turret)b.block).targetAir : ((Turret)b.block).targetGround) && b.within(x, y, ((Turret.TurretBuild)b).range() + type.hitSize / 2f)) sum += dps(b, type.armor);
        for(Unit u : Groups.unit) if(foe(u.team) && u.within(x, y, u.range() + type.hitSize / 2f) && (type.flying ? u.type.targetAir : u.type.targetGround)) sum += dps(u.type, type.armor);
        return sum;
    }

    // ---- the way ----

    /** tiles of detour that one lost unit's worth of health is worth */
    static final float worth = 250f;
    private static final int[] dx = {1, 0, -1, 0, 1, -1, -1, 1}, dy = {0, 1, 0, -1, 1, 1, -1, -1};

    /** A coarse map: what it costs to stand somewhere, and between which cells one can go. */
    private static class Grid{
        final int g, w, h;
        final UnitType type;
        final PathCost cost;
        final int team;
        /** share of one unit's health lost per tile that is walked here */
        final float[] fire;
        /** per cell the tile that stands for it, and which of the eight links were looked at and are open */
        final int[] rep;
        final short[] open;

        Grid(int g, UnitType type){
            this.g = g;
            this.type = type;
            w = Mathf.ceil(world.width() / (float)g);
            h = Mathf.ceil(world.height() / (float)g);
            cost = type.flying ? null : type.pathCost;
            team = player.team().id;
            fire = new float[w * h];
            rep = new int[w * h];
            Arrays.fill(rep, -2);
            open = new short[w * h];
            float perTile = tilesize / Math.max(0.1f, type.speed * 60f) / Math.max(1f, type.health);
            for(Building b : turrets()){
                Slice.breathe();
                Turret t = (Turret)b.block;
                if(type.flying ? t.targetAir : t.targetGround) stamp(b.x, b.y, ((Turret.TurretBuild)b).range() + type.hitSize / 2f, dps(b, type.armor) * perTile);
            }
            for(Unit u : Groups.unit) if(foe(u.team) && !u.spawnedByCore && (type.flying ? u.type.targetAir : u.type.targetGround)) stamp(u.x, u.y, u.range() + type.hitSize / 2f, dps(u.type, type.armor) * perTile);
        }

        void stamp(float x, float y, float r, float v){
            float s = g * tilesize;
            if(v <= 0) return;
            //a group is some tiles wide
            r += 24f;
            for(int cy = Math.max(0, (int)((y - r) / s)); cy <= Math.min(h - 1, (int)((y + r) / s)); cy++)
                for(int cx = Math.max(0, (int)((x - r) / s)); cx <= Math.min(w - 1, (int)((x + r) / s)); cx++)
                    if(Mathf.within(x, y, (cx + 0.5f) * s, (cy + 0.5f) * s, r)) fire[cx + cy * w] += v;
        }

        /** 0 can't go there, 1 free, 2 an enemy building has to be shot away first, 3 free, but the game doesn't walk straight over it (walls or water beside it) */
        int tile(int x, int y){
            if(x < 0 || y < 0 || x >= world.width() || y >= world.height()) return 0;
            int c = cost.getCost(team, pathfinder.get(x, y));
            return c < 0 || c % 1_000_000 >= 6000 ? 0 : c >= 1_000_000 ? 2 : c > 1 ? 3 : 1;
        }

        /** Whether {@link #between} met such a tile. */
        boolean rough;

        int rep(int c){
            if(rep[c] != -2) return rep[c];
            int x0 = c % w * g, y0 = c / w * g, best = -1;
            float bd = 99;
            for(int x = x0; x < x0 + g; x++) for(int y = y0; y < y0 + g; y++){
                float d = Mathf.dst2(x + 0.5f, y + 0.5f, x0 + g / 2f, y0 + g / 2f);
                if(d < bd && x < world.width() && y < world.height() && (cost == null || tile(x, y) > 0)){
                    bd = d;
                    best = Point2.pack(x, y);
                }
            }
            return rep[c] = best;
        }

        /** How many enemy building tiles lie between two places, -1 when something can't be passed. */
        int between(int a, int b){
            int x0 = Point2.x(a), y0 = Point2.y(a), x1 = Point2.x(b), y1 = Point2.y(b), n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)), walls = 0;
            rough = false;
            for(int i = 0; i <= n; i++){
                float f = n == 0 ? 0 : i / (float)n;
                int x = Math.round(Mathf.lerp(x0, x1, f)), y = Math.round(Mathf.lerp(y0, y1, f)), t = tile(x, y);
                //a line that squeezes through a corner isn't one for a unit
                if(t == 0 || i > 0 && i < n && x0 != x1 && y0 != y1 && (tile(x + 1, y) == 0 && tile(x - 1, y) == 0 || tile(x, y + 1) == 0 && tile(x, y - 1) == 0)) return -1;
                if(t == 2) walls++;
                rough |= t == 3;
            }
            return walls;
        }

        /** Extra tiles for going from a cell to its neighbour, -1 when that isn't possible. */
        float link(int c, int k, int to){
            if(cost == null) return 0;
            //4 bits per cell would do for open or not, enemy walls are rare enough to look again
            if((open[c] >> k & 1) != 0) return (open[c] >> k + 8 & 1) != 0 ? 0 : Math.max(-1, between(rep(c), rep(to)) * 15f);
            int n = rep(c) < 0 || rep(to) < 0 ? -1 : between(rep(c), rep(to));
            open[c] |= 1 << k;
            if(n == 0) open[c] |= 1 << k + 8;
            return n < 0 ? -1 : n * 15f;
        }

        float x(int c){
            int r = rep(c);
            return cost == null || r < 0 ? (c % w + 0.5f) * g * tilesize : Point2.x(r) * tilesize;
        }

        float y(int c){
            int r = rep(c);
            return cost == null || r < 0 ? (c / w + 0.5f) * g * tilesize : Point2.y(r) * tilesize;
        }

        int cell(float x, float y){
            return Mathf.clamp(World.toTile(x) / g, 0, w - 1) + Mathf.clamp(World.toTile(y) / g, 0, h - 1) * w;
        }

        /** What a straight line costs, in tiles; infinite when a ground unit can't go it. */
        float line(float x0, float y0, float x1, float y1){
            float len = Mathf.dst(x0, y0, x1, y1), sum = 0;
            if(cost != null && between(Point2.pack(World.toTile(x0), World.toTile(y0)), Point2.pack(World.toTile(x1), World.toTile(y1))) != 0) return Float.POSITIVE_INFINITY;
            //between two points further apart the game would take a way of its own there, maybe through the fire
            if(cost != null && rough && len > 12 * tilesize) return Float.POSITIVE_INFINITY;
            int n = Math.max(1, Mathf.ceil(len / (g * tilesize / 2f)));
            for(int i = 0; i < n; i++) sum += fire[cell(Mathf.lerp(x0, x1, (i + 0.5f) / n), Mathf.lerp(y0, y1, (i + 0.5f) / n))];
            return len / tilesize * (1f + sum / n * worth);
        }
    }

    private static final ObjectMap<UnitType, Grid> grids = new ObjectMap<>();
    private static double gridsAt = -1;
    private static int gridsMap;

    private static Grid grid(int g, UnitType type){
        int map = System.identityHashCode(world.tiles);
        if(gridsMap != map || state.tick - gridsAt > 300 || state.tick < gridsAt){
            grids.clear();
            gridsAt = state.tick;
            gridsMap = map;
        }
        return g != 4 ? new Grid(g, type) : grids.get(type, () -> new Grid(g, type));
    }

    /** The way with the least fire on it, end included; null when there is none. */
    public static @Nullable Seq<Vec2> route(UnitType type, float x0, float y0, float x1, float y1){
        Seq<Vec2> r = search(grid(4, type), x0, y0, x1, y1);
        //passages of one tile get lost on the coarse map
        return r == null && !type.flying ? search(grid(2, type), x0, y0, x1, y1) : r;
    }

    private static @Nullable Seq<Vec2> search(Grid q, float x0, float y0, float x1, float y1){
        Building goal = world.buildWorld(x1, y1);
        if(goal != null && !foe(goal.team)) goal = null;
        float reach = goal == null ? 0 : q.type.circleTarget ? 0 : Math.max(8f, q.type.range - 12f), s = q.g * tilesize;
        int from = q.cell(x0, y0), to = q.cell(x1, y1), n = q.w * q.h;
        float[] cost = new float[n];
        int[] came = new int[n];
        Arrays.fill(cost, Float.MAX_VALUE);
        PathfindQueue queue = new PathfindQueue();
        cost[from] = 0;
        came[from] = -1;
        queue.add(from, 0);
        int end = -1;
        float best = Float.MAX_VALUE;
        int looked = 0;
        while(!queue.empty()){
            if((++looked & 127) == 0) Slice.breathe();
            int c = queue.poll();
            float have = cost[c];
            if(have >= best) break;
            float d = Mathf.dst(q.x(c), q.y(c), x1, y1);
            //the place to shoot from counts for as long as the shooting takes, about eight seconds
            if(reach > 0 ? d <= reach && (d > reach - s * 1.5f || c == from) : c == to || q.cost != null && q.rep(to) < 0 && d < s * 1.5f){
                float all = have + (reach > 0 ? q.fire[c] * worth * q.type.speed * 60f : 0);
                if(all < best){
                    best = all;
                    end = c;
                }
                if(reach == 0) break;
            }
            for(int k = 0; k < 8; k++){
                int cx = c % q.w + dx[k], cy = c / q.w + dy[k];
                if(cx < 0 || cy < 0 || cx >= q.w || cy >= q.h) continue;
                int o = cx + cy * q.w;
                float l = q.link(c, k, o);
                if(l < 0) continue;
                float to2 = have + l + (k < 4 ? 1f : 1.4142f) * q.g * (1f + (q.fire[c] + q.fire[o]) * 0.5f * worth);
                if(to2 < cost[o] - 0.001f){
                    cost[o] = to2;
                    came[o] = c;
                    queue.add(o, to2);
                }
            }
        }
        if(end < 0) return null;
        Seq<Vec2> cells = new Seq<>();
        for(int c = end; c >= 0; c = came[c]) cells.add(new Vec2(q.x(c), q.y(c)));
        cells.reverse();
        cells.first().set(x0, y0);
        if(reach == 0 && (q.cost == null || q.rep(to) >= 0 && q.tile(World.toTile(x1), World.toTile(y1)) > 0)) cells.add(new Vec2(x1, y1));
        //pull it straight as long as that costs no more
        float[] sum = new float[cells.size];
        for(int i = 1; i < cells.size; i++){
            Vec2 a = cells.get(i - 1), b = cells.get(i);
            float l = q.line(a.x, a.y, b.x, b.y);
            sum[i] = sum[i - 1] + (l == Float.POSITIVE_INFINITY ? a.dst(b) / tilesize * 1000 : l);
        }
        Seq<Vec2> out = new Seq<>();
        for(int i = 0; i < cells.size - 1; ){
            Slice.breathe();
            int far = i + 1;
            Vec2 a = cells.get(i);
            Slice.breathe();
            for(int k = cells.size - 1; k > i + 1; k -= Math.max(1, (k - i) / 12)){
                Vec2 b = cells.get(k);
                if(q.line(a.x, a.y, b.x, b.y) <= (sum[k] - sum[i]) * 1.06f + 1f){
                    far = k;
                    break;
                }
            }
            out.add(cells.get(far));
            i = far;
        }
        if(out.isEmpty()) out.add(cells.peek());
        if(goal != null && q.type.circleTarget){
            //planes that fly circles only fight for the target after the last point, so it lies a bit before
            Vec2 b = out.pop(), a = out.isEmpty() ? cells.first() : out.peek();
            float d = a.dst(b);
            if(d > 100f) out.add(new Vec2(b).lerp(a, 90f / d));
            else if(out.isEmpty()) out.add(new Vec2(b).lerp(a, 0.5f));
        }
        return out;
    }

    // ---- the fight ----

    /** how often a fight is played */
    private static final int rounds = 3;
    /** a quarter of the health has to be left; the rest is the margin for a guess that is too rosy */
    static final float keep = 0.3f;

    private static float off(Seq<Vec2> way, float x0, float y0, float x, float y){
        float best = Float.MAX_VALUE, ax = x0, ay = y0;
        for(Vec2 b : way){
            best = Math.min(best, Intersector.distanceSegmentPoint(ax, ay, b.x, b.y, x, y));
            ax = b.x;
            ay = b.y;
        }
        return best;
    }

    /** A group goes along the way and takes a building down. */
    public static Odds strike(Seq<Unit> group, @Nullable Seq<Vec2> way, Building target){
        Odds o = new Odds();
        if(group.isEmpty()){
            o.why = "nobody there";
            return o;
        }
        if(!group.contains(u -> u.type.targetGround && dpsGround(u.type))){
            o.left = 1f;
            o.why = "these units can't shoot at buildings";
            return o;
        }
        float cx = group.sumf(Unit::x) / group.size, cy = group.sumf(Unit::y) / group.size;
        Seq<Vec2> path = new Seq<>();
        if(way != null) path.addAll(way);
        Seq<Vec2> full = path.copy().add(new Vec2(target.x, target.y));
        Seq<Building> guns = turrets().select(b -> off(full, cx, cy, b.x, b.y) < ((Turret.TurretBuild)b).range() + 80f), aids = new Seq<>();
        for(Building b : indexer.getEnemy(player.team(), BlockFlag.shield)) if(off(full, cx, cy, b.x, b.y) < 300f) aids.add(b);
        if(target.team.data().buildingTree != null) target.team.data().buildingTree.intersect(target.x - 200f, target.y - 200f, 400f, 400f, b -> {
            if(b.block instanceof MendProjector) aids.add(b);
        });
        Seq<Unit> foes = new Seq<>();
        for(Unit u : Groups.unit) if(foe(u.team) && !u.spawnedByCore && off(full, cx, cy, u.x, u.y) < u.range() + 200f) foes.add(u);
        return judge(o, group, target, seed -> {
            Clash c = new Clash(seed, player.team(), target.team);
            for(Unit u : group) c.join(u, 0);
            for(Unit u : foes) c.join(u, 1);
            c.form();
            for(Building b : guns) c.arm(b, 1);
            for(Building b : aids) c.cover(b, 1);
            c.way = path;
            c.target = target;
            return c;
        });
    }

    private static boolean dpsGround(UnitType t){
        return t.weapons.contains(w -> w.bullet.collidesGround && !w.noAttack && (w.bullet.damage > 0 || w.bullet.splashDamage > 0));
    }

    private interface Setup{
        Clash get(long seed);
    }

    /** Plays it a few times with other luck; it only counts as won when none of them is lost. */
    private static Odds judge(Odds o, Seq<Unit> group, @Nullable Building target, Setup setup){
        //a core with goods blows up like dice: sometimes nobody is hurt, sometimes nobody comes back
        boolean dice = target instanceof CoreBlock.CoreBuild;
        int won = 0, n = 0, tries = dice ? rounds + 1 : rounds;
        float left = 0, worst = 1f, seconds = 0;
        Clash c = null;
        while(n < tries){
            Slice.breathe();
            c = setup.get(++n * 7919L);
            boolean w = c.run();
            float l = group.isEmpty() ? w ? 1f : 0f : c.health(0) / Math.max(1f, c.full0);
            if(w) won++;
            left += l;
            worst = Math.min(worst, l);
            seconds += c.time / 60f;
            //a clear case needs no second look
            if(n == 1 && (w ? l > 0.65f && !dice : l <= 0 && (target == null ? c.health(1) > c.full1 * 0.4f : c.hp(target) > target.maxHealth * 0.5f))) break;
            if(n == 2 && left < 0.2f) break;
        }
        left /= n;
        if(dice) left = (left + worst) / 2f;
        seconds /= n;
        //with other luck it can end worse than on average
        o.win = won == n && left >= keep && worst >= 0.15f;
        o.left = won == n ? left : Math.min(left, worst + 0.1f);
        o.seconds = seconds;
        String by = c.blame(), goal = target == null ? "they" : target.block.name;
        int lost = Math.round((1 - o.left) * 100);
        if(won == n) o.why = by.isEmpty() ? "nothing shoots back" : by + " cost " + lost + "% of " + Math.round(c.full0) + " health" + (o.win ? "" : ", too dear");
        else if(o.left <= 0.05f || won > 0) o.why = by + " stop them" + (won > 0 ? ", " + (n - won) + " of " + n + " tries fail" : target == null ? "" : ", " + goal + " keeps " + Math.max(0, Math.round(100 * c.hp(target) / target.maxHealth)) + "%");
        else o.why = goal + (target == null ? " don't" : " doesn't") + " fall, too little damage";
        return o;
    }

    /** A group meets enemy units at a place, with our own turrets there helping; with turrets it waits beside them, without it goes for the enemy. */
    public static Odds meet(Seq<Unit> group, Seq<Unit> enemies, float x, float y){
        Odds o = new Odds();
        if(enemies.isEmpty()){
            o.win = true;
            o.left = 1f;
            o.why = "no enemies";
            return o;
        }
        Seq<Building> guns = new Seq<>();
        for(Building b : indexer.getFlagged(player.team(), BlockFlag.turret)) if(b.block instanceof Turret && b.within(x, y, ((Turret.TurretBuild)b).range() + 160f)) guns.add(b);
        if(group.isEmpty() && guns.isEmpty()){
            o.why = "nobody there";
            return o;
        }
        Team theirs = enemies.first().team;
        return judge(o, group, null, seed -> {
            Clash c = new Clash(seed, player.team(), theirs);
            for(Unit u : group) c.join(u, 0);
            for(Unit u : enemies) c.join(u, 1);
            for(Building b : guns) c.arm(b, 0);
            c.px = x;
            c.py = y;
            c.hold = guns.any();
            gather(c.men[0], x, y, 120f);
            gather(c.men[1], x, y, 360f);
            return c;
        });
    }

    /** Brings those who are further off than this to that distance; the way there isn't part of the fight. */
    private static void gather(Seq<Clash.Man> l, float x, float y, float far){
        if(l.isEmpty()) return;
        float cx = l.sumf(m -> m.x) / l.size, cy = l.sumf(m -> m.y) / l.size, d = Mathf.dst(cx, cy, x, y);
        float mx = 0, my = 0;
        if(d > far){
            mx = (x - cx) * (1f - far / d);
            my = (y - cy) * (1f - far / d);
        }
        for(Clash.Man m : l){
            float ox = m.x - cx, oy = m.y - cy, r = Mathf.len(ox, oy), keep = r > 100f ? 100f / r : 1f;
            m.x = cx + ox * keep + mx;
            m.y = cy + oy * keep + my;
        }
    }
}
