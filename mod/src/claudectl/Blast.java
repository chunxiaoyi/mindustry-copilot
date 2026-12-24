package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.entities.bullet.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.entities.*;

import static mindustry.Vars.*;

/**
 * What a unit with a hold full of something explosive does when it dies on top of a building, where to come from, and the
 * program that fills the holds. The numbers follow UnitComp.destroy and Damage.dynamicExplosion of the game; everything
 * else is read from the content, so other explosives work too.
 */
public class Blast{
    /** Null when explosions do harm on this map, otherwise why not. */
    public static @Nullable String cant(Team me){
        if(!state.rules.damageExplosions) return "explosions do no damage on this map (damageExplosions is off)";
        if(state.rules.unitCrashDamage(me) <= 0) return "falling units do no damage on this map";
        return null;
    }

    static float power(UnitType t, Item i, int amount){
        return 2f + i.explosiveness * amount * 1.53f;
    }

    /** Damage to everything near, in one place, by one unit of this kind with a full hold. */
    public static float damage(UnitType t, Item i){
        float e = power(t, i, t.itemCapacity);
        return e <= 2f ? 0 : waves(e) * e / 2f;
    }

    private static int waves(float e){
        return Mathf.clamp((int)(e / 11), 1, 25);
    }

    /** Damage to a building when one of them dies right over it: a blast inside a big building hits a whole side of it. */
    public static float onto(Building b, UnitType t, Item i){
        float e = power(t, i, t.itemCapacity), sum = 0;
        if(e <= 2f) return 0;
        int n = waves(e);
        for(int f = 0; f < n; f++){
            float r = Mathf.clamp(t.hitSize / 2f + e, 0, 50f) * ((f + 1f) / n) / tilesize;
            float d = e / 2f * (b.block.size > 1 ? Math.max(1f, Math.min(b.block.size, r * 0.4f)) : 1f);
            sum += Math.max(d - b.block.armor, d * minArmorDamage);
        }
        return sum / Math.max(0.01f, state.rules.blockHealth(b.team));
    }

    /** The item that does the most in this hold and of which the core can spare enough for n of them. */
    public static @Nullable Item pick(CoreBuild core, UnitType t, int n){
        Item best = null;
        for(Item i : content.items()){
            //10 % stay: reactors and guns live on it too
            if(damage(t, i) <= 0 || core.items.get(i) - core.storageCapacity * 0.1f < n * t.itemCapacity) continue;
            if(best == null || damage(t, i) > damage(t, best)) best = i;
        }
        return best;
    }

    // ---- fire on the way ----

    /** Whether our units can be there at all: some maps let people use a part of the world only. */
    public static boolean inside(float x, float y){
        Rules r = state.rules;
        return r.limitMapArea ? x >= r.limitX * tilesize && y >= r.limitY * tilesize && x <= (r.limitX + r.limitWidth) * tilesize && y <= (r.limitY + r.limitHeight) * tilesize : x >= 0 && y >= 0 && x <= world.unitWidth() && y <= world.unitHeight();
    }

    /** Damage a second of all guns of other teams, by squares of 4 tiles. */
    public static class Fire{
        static final int cell = 4;
        final int w, h;
        /** all of it, and the part that hits everybody in one place at once */
        final float[] dps, wide;

        public Fire(Team me, UnitType t){
            w = Mathf.ceil(world.width() / (float)cell);
            h = Mathf.ceil(world.height() / (float)cell);
            dps = new float[w * h];
            wide = new float[w * h];
            //copies: the game goes on while this thinks
            for(var d : state.teams.present.copy()){
                if(d.team == me || d.team == Team.derelict) continue;
                for(Building b : d.buildings.copy()){
                    Slice.breathe();
                    if(!(b instanceof mindustry.logic.Ranged)) continue;
                    Slice.breathe();
                    float f = shot(b, t);
                    if(f <= 0) continue;
                    float all = spread(b);
                    float r = ((mindustry.logic.Ranged)b).range() + t.hitSize / 2f + cell * tilesize * 0.7f;
                    int x0 = Math.max(0, (int)((b.x - r) / tilesize / cell)), x1 = Math.min(w - 1, (int)((b.x + r) / tilesize / cell)), y0 = Math.max(0, (int)((b.y - r) / tilesize / cell)), y1 = Math.min(h - 1, (int)((b.y + r) / tilesize / cell));
                    for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) if(Mathf.within((x + 0.5f) * cell * tilesize, (y + 0.5f) * cell * tilesize, b.x, b.y, r)){
                        dps[x + y * w] += f;
                        wide[x + y * w] += f * all;
                    }
                }
            }
        }

        public float at(float x, float y){
            int cx = (int)(x / tilesize / cell), cy = (int)(y / tilesize / cell);
            return cx < 0 || cy < 0 || cx >= w || cy >= h ? 0 : dps[cx + cy * w];
        }

        /** Damage taken on a straight line, for one unit that draws all of it. */
        public float line(float x, float y, float tx, float ty, float speed){
            return sum(dps, x, y, tx, ty, speed);
        }

        /** The part of it that every one in the group takes. */
        public float wide(float x, float y, float tx, float ty, float speed){
            return sum(wide, x, y, tx, ty, speed);
        }

        private float sum(float[] of, float x, float y, float tx, float ty, float speed){
            float d = Mathf.dst(x, y, tx, ty), sum = 0;
            for(float s = 0; s < d; s += 16){
                int cx = (int)(Mathf.lerp(x, tx, s / d) / tilesize / cell), cy = (int)(Mathf.lerp(y, ty, s / d) / tilesize / cell);
                if(cx >= 0 && cy >= 0 && cx < w && cy < h) sum += of[cx + cy * w] * Math.min(16f, d - s) / speed / 60f;
            }
            return sum;
        }

        /** The ways with the least fire from one place to everywhere, for things that fly. */
        public class Flood{
            final int from;
            final float x, y, speed;
            final float[] cost = new float[w * h];
            /** the fire on the way to each square */
            final float[] fire = new float[w * h], all = new float[w * h];
            final int[] prev = new int[w * h];

            Flood(float x, float y, float speed){
                this.x = x;
                this.y = y;
                this.speed = speed;
                from = cell(x, y);
                java.util.Arrays.fill(cost, Float.MAX_VALUE);
                java.util.Arrays.fill(prev, -1);
                var open = new java.util.PriorityQueue<float[]>((a, b) -> Float.compare(a[0], b[0]));
                cost[from] = 0;
                open.add(new float[]{0, from});
                float step = cell * tilesize / speed / 60f;
                while(!open.isEmpty()){
                    Slice.breathe();
                    float[] q = open.poll();
                    int c = (int)q[1];
                    if(q[0] > cost[c]) continue;
                    int cx = c % w, cy = c / w;
                    for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++){
                        int ax = cx + dx, ay = cy + dy;
                        if(dx == 0 && dy == 0 || ax < 0 || ay < 0 || ax >= w || ay >= h) continue;
                        int o = ax + ay * w;
                        if(!inside((ax + 0.5f) * cell * tilesize, (ay + 0.5f) * cell * tilesize)) continue;
                        float far = dx != 0 && dy != 0 ? 1.414f : 1f, n = q[0] + far * (1f + dps[o] * 0.5f);
                        if(n < cost[o]){
                            cost[o] = n;
                            prev[o] = c;
                            fire[o] = fire[c] + far * step * dps[o];
                            all[o] = all[c] + far * step * wide[o];
                            open.add(new float[]{n, o});
                        }
                    }
                }
            }

            public float fire(float x, float y){
                return fire[cell(x, y)];
            }

            public float wide(float x, float y){
                return all[cell(x, y)];
            }

            Seq<Vec2> to(float tx, float ty){
                return trace(prev, from, cell(tx, ty), x, y, tx, ty, speed);
            }
        }

        int cell(float x, float y){
            return cl((int)(x / tilesize / cell), w) + cl((int)(y / tilesize / cell), h) * w;
        }

        public Flood flood(float x, float y, float speed){
            return new Flood(x, y, speed);
        }

        /** Way points in world units; for things that fly. */
        private Seq<Vec2> trace(int[] prev, int from, int to, float x, float y, float tx, float ty, float speed){
            Seq<Vec2> p = new Seq<>();
            for(int c = to; c >= 0 && c != from; c = prev[c]) p.add(new Vec2((c % w + 0.5f) * cell * tilesize, (c / w + 0.5f) * cell * tilesize));
            p.reverse();
            if(p.any()) p.peek().set(tx, ty);
            else p.add(new Vec2(tx, ty));
            //leave out what a straight line does just as well
            Seq<Vec2> s = new Seq<>();
            Vec2 a = new Vec2(x, y);
            for(int i = 0; i < p.size; ){
                Slice.breathe();
                int j = p.size - 1;
                for(; j > i; j--){
                    float round = 0;
                    Vec2 l = a;
                    for(int k = i; k <= j; k++){
                        round += line(l.x, l.y, p.get(k).x, p.get(k).y, speed);
                        l = p.get(k);
                    }
                    if(line(a.x, a.y, p.get(j).x, p.get(j).y, speed) <= round + 1f) break;
                }
                a = p.get(j);
                s.add(a);
                i = j + 1;
            }
            return s;
        }

        private static int cl(int v, int n){
            return Mathf.clamp(v, 0, n - 1);
        }
    }

    /** Damage a second of this gun to things of this kind, 0 for whatever is no gun or can't shoot now. */
    public static float shot(Building g, UnitType t){
        if(g instanceof TractorBeamTurret.TractorBeamBuild){
            //little damage, but far, never misses, and drags light things into the other guns
            TractorBeamTurret b = (TractorBeamTurret)g.block;
            if(t.flying ? !b.targetAir : !b.targetGround) return 0;
            //what it does to the way counts for more than what it does to the hull
            float pull = (b.force + b.scaledForce / 2f) / (t.hitSize * t.hitSize * Mathf.pi * t.accel * t.speed);
            return g.potentialEfficiency > 0.02f ? b.damage * 60f * state.rules.blockDamage(g.team) * (2.2f + 22f * pull) : 0;
        }
        if(!(g instanceof TurretBuild k)) return 0;
        Turret b = (Turret)k.block;
        if(t.flying ? !b.targetAir : !b.targetGround) return 0;
        BulletType a = k.hasAmmo() ? k.peekAmmo() : null;
        //an empty gun is empty only until the next belt load; a gun without power or water shoots nothing for now
        if(a == null) return 0;
        return Math.min(3000, a.estimateDPS() * b.shoot.shots * 60f / b.reload * a.reloadMultiplier) * state.rules.blockDamage(g.team);
    }

    /** How much of what this gun does is done to everybody near the one it aims at, 0 to 1. */
    public static float spread(Building g){
        BulletType a = g instanceof TurretBuild k && k.hasAmmo() ? k.peekAmmo() : null;
        if(a == null) return 0;
        if(a.pierce || a instanceof LaserBulletType || a instanceof ContinuousBulletType || a instanceof RailBulletType || a instanceof ShrapnelBulletType) return 1;
        float frag = a.fragBullet == null ? 0 : a.fragBullet.splashDamage * a.fragBullets / 2f;
        return (a.splashDamage + frag) / Math.max(1, a.damage + a.splashDamage + frag);
    }

    /** The run-in with the least fire: where to wait, out of everybody's reach, and what it costs from there. */
    public static class Approach{
        public float x, y, fire, wide;
        public int from;
        /** points between the waiting place and the goal, without either */
        public final Seq<Vec2> path = new Seq<>();
    }

    /**
     * The way from here to there on which guns do the least, cut at the last place that nothing reaches: that is where to
     * wait for the others.
     */
    public static Approach way(Fire f, UnitType t, Fire.Flood fl, float gx, float gy){
        float x = fl.x, y = fl.y;
        Seq<Vec2> p = fl.to(gx, gy);
        Approach a = new Approach();
        //walk it backwards to the last quiet place
        Vec2 last = p.peek();
        float wx = x, wy = y;
        int cut = 0;
        boolean found = false;
        for(int k = p.size - 1; k >= 0 && !found; k--){
            float ax = k == 0 ? x : p.get(k - 1).x, ay = k == 0 ? y : p.get(k - 1).y, bx = p.get(k).x, by = p.get(k).y, d = Mathf.dst(ax, ay, bx, by);
            for(float s = 0; s < d; s += 16){
                float qx = Mathf.lerp(bx, ax, s / d), qy = Mathf.lerp(by, ay, s / d);
                if(f.at(qx, qy) > 0) continue;
                //really the last one: nothing quiet further on counts, so stop at the first from the back that is followed by fire
                float s2 = Math.min(d, s + 48);
                wx = Mathf.lerp(bx, ax, s2 / d);
                wy = Mathf.lerp(by, ay, s2 / d);
                cut = k;
                found = true;
                break;
            }
        }
        a.x = wx;
        a.y = wy;
        for(int k = cut; k < p.size - 1; k++) a.path.add(p.get(k));
        float lx = wx, ly = wy;
        for(Vec2 q : a.path){
            a.fire += f.line(lx, ly, q.x, q.y, t.speed);
            a.wide += f.wide(lx, ly, q.x, q.y, t.speed);
            lx = q.x;
            ly = q.y;
        }
        a.fire += f.line(lx, ly, gx, gy, t.speed);
        a.wide += f.wide(lx, ly, gx, gy, t.speed);
        //a straight run-in keeps them together and is over sooner
        Approach s = approach(f, t, gx, gy);
        return s != null && s.fire <= a.fire * 1.1f ? s : a;
    }

    /** What to go for, and how to get there. */
    public static class Aim{
        public Building target;
        public Approach way;
        /** how many to send, and how many of them have to arrive */
        public int need, hits;
        /** what it destroys, what it costs if none comes back, both in the price of the materials */
        public float value, price;
        /** the last core of that team: that ends it */
        public boolean win;
        public String why;

        public float gain(){
            return value - price;
        }
    }

    /** What a unit costs in materials with all its upgrades; the cheapest way when there are several. */
    public static float price(UnitType t){
        float best = Float.MAX_VALUE;
        for(Block b : content.blocks()){
            if(b instanceof mindustry.world.blocks.units.UnitFactory f) for(var p : f.plans) if(p.unit == t){
                float v = 0;
                for(ItemStack q : p.requirements) v += q.amount * q.item.cost;
                best = Math.min(best, v);
            }
            if(b instanceof mindustry.world.blocks.units.Reconstructor r) for(var u : r.upgrades) if(u[1] == t){
                float v = price(u[0]);
                for(var c : r.consumers) if(c instanceof mindustry.world.consumers.ConsumeItems q) for(ItemStack z : q.items) v += z.amount * z.item.cost;
                best = Math.min(best, v);
            }
        }
        //one that is made in some other way: by its health
        return best == Float.MAX_VALUE ? t.health / 2f : best;
    }

    public static float worth(Block b){
        float v = 0;
        for(ItemStack q : b.requirements) v += q.amount * q.item.cost;
        return v;
    }

    /**
     * The target that n of them get the most out of, or null when each would cost more than it destroys. "each" is what one unit
     * costs, with its cargo.
     */
    public static @Nullable Aim best(Fire f, UnitType t, Item i, float x, float y, Team me, int n, float each){
        Fire.Flood fl = f.flood(x, y, t.speed);
        Seq<Building> l = new Seq<>();
        float all = 0;
        for(var d : state.teams.present.copy()){
            if(d.team == me || d.team == Team.derelict) continue;
            //the dearest thing of each square, and whatever goes off by itself
            int cell = 6, w = world.width() / cell + 1;
            IntMap<Building> top = new IntMap<>();
            for(Building b : d.buildings.copy()){
                Slice.breathe();
                if(!inside(b.x, b.y) || b.tile == null) continue;
                int k = b.tile.x / cell + b.tile.y / cell * w;
                Building o = top.get(k);
                if(o == null || worth(b.block) > worth(o.block)) top.put(k, b);
                if(b instanceof CoreBuild || bang(b) > 0) l.addUnique(b);
                all += worth(b.block);
            }
            Seq<Building> s = top.values().toArray();
            s.sort(b -> -worth(b.block) / send(t, 1, fl.fire(b.x, b.y), fl.wide(b.x, b.y)));
            s.truncate(60);
            for(Building b : s) l.addUnique(b);
        }
        Aim best = null;
        float e = power(t, i, t.itemCapacity), one = waves(e) * e / 2f;
        for(Building b : l){
            Slice.breathe();
            if(!b.isValid()) continue;
            float in = fl.fire(b.x, b.y), wide = fl.wide(b.x, b.y);
            if(e <= 2f || send(t, 1, in, wide) > n) continue;
            Seq<Building> near = new Seq<>();
            float r = Mathf.clamp(t.hitSize / 2f + e, 0, 50f);
            Units.nearbyBuildings(b.x, b.y, r + 20, o -> {
                if(o.team != me && o.team != Team.derelict) near.add(o);
            });
            float big = bang(b);
            float boom = 0;
            if(big > 0){
                float[] sum = {0};
                Units.nearbyBuildings(b.x, b.y, ((PowerGenerator)b.block).explosionRadius * tilesize, o -> {
                    if(o != b && o.team != me && o.team != Team.derelict && o.health < big * (1f - o.dst(b) / ((PowerGenerator)b.block).explosionRadius / tilesize)) sum[0] += worth(o.block);
                });
                boom = sum[0];
            }
            boolean win = b instanceof CoreBuild c && c.team.data().cores.size == 1;
            for(int m = 1; send(t, m, in, wide) <= n; m++){
                int go = send(t, m, in, wide);
                float v = 0;
                for(Building o : near){
                    Slice.breathe();
                    float d = Math.max(0, o.dst(b) - o.block.size * tilesize / 2f), hit = o == b ? onto(b, t, i) : one * (1f - d / r);
                    if(m * hit >= o.health * 1.15f) v += o == b ? worth(o.block) + boom + (win ? all : 0) : worth(o.block);
                }
                float price = go * each;
                if(v - price <= (best == null ? 0 : best.gain())) continue;
                best = new Aim();
                best.target = b;
                best.hits = m;
                best.need = go;
                best.value = v;
                best.price = price;
                best.win = win;
            }
        }
        if(best != null){
            best.way = way(f, t, fl, best.target.x, best.target.y);
            best.need = Math.min(n, Math.max(best.need, send(t, best.hits, best.way.fire, best.way.wide)));
        }
        return best;
    }

    /** One target that somebody picked, whether it pays or not. {@link Aim#need} may be more than there are, 9999 when none would arrive. */
    public static Aim at(Fire f, UnitType t, Item i, float x, float y, Building b, float each){
        Aim a = new Aim();
        a.target = b;
        a.way = way(f, t, f.flood(x, y, t.speed), b.x, b.y);
        float one = onto(b, t, i);
        a.hits = one <= 0 ? 9999 : Mathf.ceil(b.health / one * 1.15f);
        a.need = one <= 0 ? 9999 : send(t, a.hits, a.way.fire, a.way.wide);
        a.value = worth(b.block);
        a.price = a.need * each;
        a.win = b instanceof CoreBuild c && c.team.data().cores.size == 1;
        return a;
    }

    /** The damage a thing does around it when it is shot down, 0 if none. */
    static float bang(Building b){
        return state.rules.reactorExplosions && b.block instanceof PowerGenerator g && g.explosionDamage > 0 && b instanceof PowerGenerator.GeneratorBuild k && k.shouldExplode() ? g.explosionDamage : 0;
    }

    /** Null when guns reach every place around it. */
    public static @Nullable Approach approach(Fire f, UnitType t, float gx, float gy){
        Approach best = null;
        for(int a = 0; a < 360; a += 5){
            float sum = 0, last = 0;
            for(float d = 0; d < 120 * tilesize; d += 16){
                float x = gx + Angles.trnsx(a, d), y = gy + Angles.trnsy(a, d);
                if(!inside(x, y)) break;
                float v = f.at(x, y);
                if(v > 0) last = d;
                sum += v * 16f / t.speed / 60f;
            }
            float x = gx + Angles.trnsx(a, last + 64), y = gy + Angles.trnsy(a, last + 64);
            //a waiting place off the map is none, unless it is only just outside
            if(!inside(x, y)){
                float r = last + 64;
                while(r > 0 && !inside(gx + Angles.trnsx(a, r), gy + Angles.trnsy(a, r))) r -= 8;
                if(last + 64 - r > 100) sum *= 1.5f;
                x = gx + Angles.trnsx(a, r);
                y = gy + Angles.trnsy(a, r);
            }
            if(f.at(x, y) > 0) continue;
            if(best == null || sum < best.fire){
                best = new Approach();
                best.x = x;
                best.y = y;
                best.fire = sum;
                best.from = a;
                best.wide = f.wide(x, y, gx, gy, t.speed);
            }
        }
        return best;
    }

    /**
     * How many have to set out so that this many arrive, or a very large number when none would. Measured with 545 dives at
     * random places of 23 bases: single shots cost units one by one, whatever hits a whole group costs a share of it, however
     * many there are.
     */
    public static int send(UnitType t, int hits, float fire, float wide){
        float body = (t.health + 60f * Math.min(t.armor, 10)) * state.rules.unitHealth(player == null ? state.rules.defaultTeam : player.team());
        float left = 1f - 0.062f * wide / body;
        if(left < 0.1f) return 9999;
        float n = (hits + (0.6f * (fire - wide) + 0.14f * wide) / body) / left;
        //and a few more, luck has a hand in it
        return fire <= 0 ? hits : Mathf.ceil(n + 0.5f * Mathf.sqrt(n));
    }

    /** How many should go so that enough of them get there. */
    public static int need(Building b, UnitType t, Item i, Approach way){
        float one = onto(b, t, i);
        return one <= 0 ? 9999 : send(t, Mathf.ceil(b.health / one * 1.15f), way.fire, way.wide);
    }

    // ---- filling the holds ----

    /**
     * A program that fills (or empties) the holds of all idle units of these kinds around a place beside the core, and gives
     * each back when it is done. It never touches one that has an order, a player, a mark or another processor.
     */
    public static Haul.Made arm(LogicBuild at, CoreBuild core, Seq<UnitType> types, Item item, boolean load, float x, float y, float tiles){
        Haul.Made m = new Haul.Made();
        Haul.Asm c = new Haul.Asm();
        String name = LogicBlockName(core) + 1;
        m.links.add(new mindustry.world.blocks.logic.LogicBlock.LogicLink(core.tile.x - at.tile.x, core.tile.y - at.tile.y, name, true));
        String cx = Haul.num(core.x / tilesize), cy = Haul.num(core.y / tilesize);
        String reach = Haul.num((logicItemTransferRange + core.block.size * tilesize / 2f - 3f) / tilesize);
        c.a("op add until @time 120000");
        int begin = c.lines.size;
        for(int k = 0; k < types.size; k++){
            Slice.breathe();
            UnitType t = types.get(k);
            String n = "{n" + k + "}";
            c.a("ubind @" + t.name);
            c.a("jump " + n + " strictEqual @unit null");
            c.a("sensor a @unit @totalItems");
            c.a("sensor it @unit @firstItem");
            c.a("sensor c @unit @controller");
            c.a("jump {mine" + k + "} strictEqual c @this");
            c.a("sensor c @unit @controlled");
            c.a("jump " + n + " notEqual c 0");
            c.a("sensor c @unit @flag");
            c.a("jump " + n + " notEqual c 0");
            c.a("sensor ux @unit @x");
            c.a("sensor uy @unit @y");
            c.a("op sub ux ux " + Haul.num(x / tilesize));
            c.a("op sub uy uy " + Haul.num(y / tilesize));
            c.a("op len c ux uy");
            c.a("jump " + n + " greaterThan c " + Haul.num(tiles));
            c.l("mine" + k);
            if(load){
                c.a("jump {some" + k + "} greaterThan a 0");
                c.a("sensor s " + name + " @" + item.name);
                c.a("jump {free" + k + "} lessThan s " + t.itemCapacity);
                c.a("jump {go" + k + "} always 0 0");
                c.l("some" + k);
                //something else in the hold is somebody's
                c.a("jump {free" + k + "} notEqual it @" + item.name);
                c.a("jump {free" + k + "} greaterThanEq a " + t.itemCapacity);
                c.l("go" + k);
                c.a("ucontrol " + (t.flying ? "approach " + cx + " " + cy + " " + reach : "pathfind " + cx + " " + cy + " 0") + " 0 0");
                c.a("ucontrol itemTake " + name + " @" + item.name + " " + t.itemCapacity + " 0 0");
                c.a("jump " + n + " always 0 0");
            }else{
                c.a("jump {free" + k + "} equal a 0");
                c.a("jump {free" + k + "} notEqual it @" + item.name);
            }
            c.l("drop" + k);
            c.a("ucontrol " + (t.flying ? "approach " + cx + " " + cy + " " + reach : "pathfind " + cx + " " + cy + " 0") + " 0 0");
            c.a("ucontrol itemDrop " + name + " " + t.itemCapacity + " 0 0 0");
            c.a("jump " + n + " always 0 0");
            c.l("free" + k);
            c.a("sensor c @unit @controller");
            c.a("jump " + n + " notEqual c @this");
            c.a("ucontrol unbind 0 0 0 0 0");
            c.l("n" + k);
        }
        //nobody may be there to switch it off
        c.a("jump {end} greaterThan @time until");
        c.a("set @counter " + begin);
        c.l("end");
        c.a("stop");
        m.lines = c.lines.size;
        m.code = Haul.sign + " " + (load ? "arm" : "disarm") + "\n" + c.text();
        return m;
    }

    private static String LogicBlockName(Building b){
        return mindustry.world.blocks.logic.LogicBlock.getLinkName(b.block);
    }
}
