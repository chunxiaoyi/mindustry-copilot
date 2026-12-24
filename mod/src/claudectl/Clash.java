package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.*;
import mindustry.entities.*;
import mindustry.entities.Units.*;
import mindustry.entities.bullet.*;
import mindustry.entities.pattern.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** A fight in fast motion: the game's own guns, bullets, armor and way of flying in steps of three ticks, on a copy, so nothing in the match changes. */
class Clash{
    static final float dt = 3f;
    /** a bullet that flies and hits · a ray that is there at once · lightning that jumps · something that only bursts at its end */
    static final int BULLET = 0, BEAM = 1, CHAIN = 2, BURST = 3;

    /** What one bullet type does. */
    static class Shot{
        final BulletType t;
        final int kind;
        final boolean tiles;
        final int pierce;
        /** how often its damage strikes in one shot */
        final float hits;
        final float length;

        Shot(BulletType t){
            this.t = t;
            float h = 1f, len = t.range;
            int p = t.pierceCap > 0 ? t.pierceCap : t.pierce ? 99 : 1;
            if(t instanceof LightningBulletType){
                kind = CHAIN;
                len = t.lightningLength * 15f;
            }else if(t instanceof LaserBulletType || t instanceof ShrapnelBulletType || t instanceof RailBulletType || t instanceof SapBulletType || t instanceof PointBulletType){
                kind = BEAM;
                p = t instanceof SapBulletType || t instanceof PointBulletType ? 1 : t.pierceCap > 0 ? t.pierceCap : 99;
            }else if(t instanceof ContinuousBulletType c){
                kind = BEAM;
                p = 99;
                if(c.continuous) h = Math.max(1f, t.lifetime / c.damageInterval);
            }else kind = !t.collides && t.splashDamageRadius > 0 ? BURST : BULLET;
            hits = h;
            pierce = p;
            length = len;
            tiles = t.collidesTiles && t.collidesGround;
        }
    }

    private static final ObjectMap<BulletType, Shot> shots = new ObjectMap<>();

    static Shot shot(BulletType t){
        return shots.get(t, () -> new Shot(t));
    }

    /** A unit in the fight. */
    static class Man{
        Unit u;
        UnitType type;
        int side, leg;
        float x, y, ox, oy, vx, vy, rot, hp, armor, mult, speed, size, look, burn, burnUntil;
        boolean air, legs, dead;
        float[] wait;
        Man foe;
        Building prey;
    }

    /** A turret in the fight. */
    static class Gun{
        Building b;
        Turret t;
        Shot s;
        int side, shots;
        float rot, have, need, rate, range, look, mult, life;
        Man foe;
    }

    static class Ball{
        Shot s;
        int side, left, last;
        float x, y, vx, vy, life, wait, mult, ang, len;
        Building aim;
        Man foe;
        String from;
        int id;
    }

    static class Dome{
        float x, y, r, hp, full;
        boolean broken;
        int side;
    }

    final Seq<Man>[] men = new Seq[]{new Seq<Man>(), new Seq<Man>()};
    final Seq<Gun> guns = new Seq<>();
    final Seq<Ball> balls = new Seq<>();
    final Seq<Dome> domes = new Seq<>();
    final Seq<Building> menders = new Seq<>();
    /** damage taken by buildings so far */
    final IntFloatMap hurt = new IntFloatMap();
    final ObjectFloatMap<String> blame = new ObjectFloatMap<>();
    final ObjectMap<String, IntSet> blamed = new ObjectMap<>();
    final Rand rand;
    final Team[] team = {null, null};
    @Nullable Seq<Vec2> way;
    @Nullable Building target;
    /** where both sides head for when nobody is in sight */
    float px, py;
    /** our turrets stand there: our units wait for them instead of running out of their cover */
    boolean hold;
    float time, quiet, reached, full0, full1;

    Clash(long seed, Team ours, Team theirs){
        rand = new Rand(seed);
        team[0] = ours;
        team[1] = theirs;
    }

    // ---- who takes part ----

    void join(Unit u, int side){
        if(u.type.weapons.isEmpty() && side == 1) return;
        Man m = new Man();
        m.u = u;
        m.type = u.type;
        m.side = side;
        m.x = u.x;
        m.y = u.y;
        m.rot = u.rotation;
        m.hp = (u.health + Math.max(0, u.shield)) * u.healthMultiplier * state.rules.unitHealth(u.team);
        m.armor = u.armor;
        m.mult = u.damageMultiplier * state.rules.unitDamage(u.team);
        m.speed = u.type.speed * u.speedMultiplier;
        m.size = u.hitSize;
        m.air = u.isFlying();
        m.legs = u instanceof Legsc;
        m.look = rand.random(20f);
        m.wait = new float[u.type.weapons.size];
        for(int i = 0; i < m.wait.length; i++) m.wait[i] = u.type.weapons.get(i).reload * (u.type.weapons.get(i).flipSprite ? 0.5f : 0f) + rand.random(6f);
        men[side].add(m);
        if(side == 0) full0 += m.hp;
        else full1 += m.hp;
    }

    /** The tight circle that the game puts a commanded group into; everybody keeps his place in it on the whole way. */
    void form(){
        Seq<Man> l = men[0];
        if(l.size < 2) return;
        float cx = l.sumf(m -> m.x) / l.size, cy = l.sumf(m -> m.y) / l.size, area = l.sumf(m -> m.size * m.size) * 0.36f, far = 1f;
        for(Man m : l) far = Math.max(far, Mathf.dst(m.x, m.y, cx, cy) + m.size * 0.6f);
        float f = Math.min(1f, Mathf.sqrt(area / 0.7f) / far);
        for(Man m : l){
            m.ox = (m.x - cx) * f;
            m.oy = (m.y - cy) * f;
        }
        for(int k = 0; k < 4; k++) for(Man a : l) for(Man b : l) if(a != b){
            float r = (a.size + b.size) * 0.6f, dx = a.ox - b.ox, dy = a.oy - b.oy, d = Mathf.len(dx, dy);
            if(d >= r || d < 0.01f) continue;
            float p = (r - d) / d * 0.5f;
            a.ox += dx * p;
            a.oy += dy * p;
            b.ox -= dx * p;
            b.oy -= dy * p;
        }
    }

    void arm(Building b, int side){
        Turret t = (Turret)b.block;
        BulletType a = Fight.ammo(b);
        if(a == null || a.damage <= 0 && a.splashDamage <= 0) return;
        Gun g = new Gun();
        g.b = b;
        g.t = t;
        g.s = shot(a);
        g.side = side;
        g.shots = (a.shootPattern != null ? a.shootPattern : t.shoot).shots;
        g.need = g.have = t.reload;
        g.rate = Fight.rate(b, a);
        //a group that stands at the very edge loses its luck with one step, so theirs reach a bit further here
        g.range = t.range + a.rangeChange + (side == 1 ? 6f : 0f);
        g.rot = ((Turret.TurretBuild)b).rotation;
        g.look = rand.random(20f);
        g.mult = state.rules.blockDamage(b.team);
        g.life = t instanceof ItemTurret && side == 0 ? ((Turret.TurretBuild)b).totalAmmo / (float)Math.max(1, t.ammoPerShot) : Float.MAX_VALUE;
        guns.add(g);
    }

    void cover(Building b, int side){
        if(b instanceof ForceProjector.ForceBuild f && !f.broken && f.realRadius() > 1f){
            Dome d = new Dome();
            d.x = b.x;
            d.y = b.y;
            d.r = f.realRadius() * 0.93f;
            d.full = ((ForceProjector)b.block).shieldHealth;
            d.hp = d.full - f.buildup;
            d.side = side;
            domes.add(d);
        }else if(b.block instanceof MendProjector && b.efficiency > 0.1f) menders.add(b);
    }

    // ---- damage ----

    float hp(Building b){
        return b.health - hurt.get(b.id, 0f);
    }

    boolean hostile(@Nullable Building b, int side){
        return b != null && b.team != team[side] && b.team != Team.derelict && hp(b) > 0;
    }

    void hit(Building b, float d){
        hurt.increment(b.id, 0f, d / Math.max(0.0001f, state.rules.blockHealth(b.team)));
        if(b.team != team[0]) quiet = 0;
    }

    void hit(Man m, float d, BulletType t, float mult, String from, int id){
        if(m.dead) return;
        float a = (t.pierceArmor ? d * mult : Damage.applyArmor(d * mult, m.armor * t.armorMultiplier));
        a = Math.min(a, m.hp);
        m.hp -= a;
        quiet = 0;
        if(t.status != null && t.status.damage > 0 && !m.type.immunities.contains(t.status)){
            m.burn = t.status.damage;
            m.burnUntil = time + t.statusDuration;
        }
        if(m.side == 0){
            blame.increment(from, 0f, a);
            blamed.get(from, IntSet::new).add(id);
        }
        if(m.hp <= 0) die(m);
    }

    void die(Man m){
        if(m.dead) return;
        m.dead = true;
        m.hp = 0;
        for(Weapon w : m.type.weapons) if(w.shootOnDeath) burst(m.x, m.y, shot(w.bullet), m.mult, m.side, m.type.name, m.u.id);
    }

    void burst(float x, float y, Shot s, float mult, int side, String from, int id){
        BulletType t = s.t;
        float r = t.splashDamageRadius;
        //flak did about a sixth more in 20 measured fights than this burst alone explains
        if(t instanceof FlakBulletType) mult *= 1.15f;
        if(r > 0 && t.splashDamage > 0){
            for(Man m : men[1 - side]){
                if(m.dead || !(m.air ? t.collidesAir : t.collidesGround)) continue;
                float d = Mathf.dst(x, y, m.x, m.y);
                if(d > r + (t.scaledSplashDamage ? m.size / 2f : 0f)) continue;
                if(t.scaledSplashDamage) d = Math.max(0, d - m.size / 2f);
                hit(m, t.splashDamage * Mathf.lerp(1f - d / r, 1f, 0.4f), t, mult, from, id);
            }
            if(t.collidesGround) crater(x, y, r / tilesize, t.splashDamage * mult * t.buildingDamageMultiplier, side);
        }
        if(t.fragBullet != null && t.fragBullets > 0){
            BulletType f = t.fragBullet;
            float reach = Math.max(8f, f.range);
            for(Man m : men[1 - side]){
                if(m.dead || !(m.air ? f.collidesAir : f.collidesGround)) continue;
                float d = Mathf.dst(x, y, m.x, m.y);
                if(d > reach) continue;
                //the share of the circle that the unit fills
                float n = t.fragBullets * Math.min(0.5f, m.size / (Mathf.PI2 * Math.max(d, 1f)));
                for(int i = 0; i < n; i++) if(rand.chance(Math.min(1f, n - i))) hit(m, f.damage + f.splashDamage * 0.7f, f, mult, from, id);
            }
        }
    }

    /** Splash on buildings: only what stands free gets it, a building in the middle keeps it from the others. */
    void crater(float x, float y, float rad, float damage, int side){
        int cx = World.toTile(x), cy = World.toTile(y);
        Building in = world.build(cx, cy);
        if(hostile(in, side)){
            boolean strong = hp(in) > damage;
            hit(in, damage * (in.block.size > 1 && strong ? Math.min(in.block.size, rad * 0.4f) : 1f));
            if(strong) return;
        }
        int r = (int)rad;
        for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            if(dx == 0 && dy == 0 || dx * dx + dy * dy > rad * rad) continue;
            Building b = world.build(cx + dx, cy + dy);
            if(!hostile(b, side)) continue;
            Building before = world.build(cx + dx - Mathf.sign(dx) * (Math.abs(dx) >= Math.abs(dy) ? 1 : 0), cy + dy - Mathf.sign(dy) * (Math.abs(dy) >= Math.abs(dx) ? 1 : 0));
            if(before != null && hostile(before, side)) continue;
            hit(b, damage * (1.6f - (dx * dx + dy * dy) / (rad * rad)) / 1.6f);
        }
    }

    void direct(Building b, Shot s, float mult){
        float d = s.t.damage * mult * s.t.buildingDamageMultiplier;
        hit(b, (s.t.pierceArmor ? d : Damage.applyArmor(d, b.block.armor * s.t.armorMultiplier * s.t.blockArmorMultiplier)) * s.hits);
    }

    // ---- shots ----

    void fire(float x, float y, float ang, float ax, float ay, Shot s, int n, ShootPattern p, float spread, float vrnd, float mult, int side, Building aim, Man foe, String from, int id, float min, float max, float later){
        for(int i = 0; i < n; i++){
            Ball b = new Ball();
            b.s = s;
            b.side = side;
            b.x = x;
            b.y = y;
            b.wait = p.firstShotDelay + p.shotDelay * i;
            b.mult = mult;
            b.ang = ang + rand.range(spread + s.t.inaccuracy) + (p instanceof ShootSpread sp ? (i - (n - 1) / 2f) * sp.spread : 0f);
            float v = s.t.speed * (1f - rand.random(vrnd));
            b.vx = Mathf.cosDeg(b.ang) * v;
            b.vy = Mathf.sinDeg(b.ang) * v;
            b.life = s.t.lifetime;
            if(s.t.scaleLife && s.t.range > 0) b.life *= Mathf.clamp((1f + later) * Mathf.dst(x, y, ax, ay) / s.t.range, min / s.t.range, max / s.t.range);
            if(s.t.instantDisappear) b.life = 0;
            b.left = s.pierce;
            b.last = -1;
            b.aim = aim;
            b.foe = foe;
            b.from = from;
            b.id = id;
            balls.add(b);
        }
    }

    private static final Vec2 v = new Vec2();

    /** Where to aim so that a bullet meets something that moves on like this. */
    static Vec2 lead(float x, float y, Man m, float speed){
        float t = 0;
        if(speed > 0.01f) for(int i = 0; i < 3; i++) t = Mathf.dst(x, y, m.x + m.vx * t, m.y + m.vy * t) / speed;
        return v.set(m.x + m.vx * t, m.y + m.vy * t);
    }

    boolean fly(Ball b){
        if((b.wait -= dt) > 0) return true;
        Shot s = b.s;
        if(s.kind == BEAM){
            beam(b);
            return false;
        }
        if(s.kind == CHAIN){
            chain(b);
            return false;
        }
        BulletType t = s.t;
        if(b.life <= 0 && s.kind == BURST){
            burst(b.x, b.y, s, b.mult, b.side, b.from, b.id);
            return false;
        }
        if(t.homingPower > 0.001f && b.foe != null && !b.foe.dead && Mathf.within(b.x, b.y, b.foe.x, b.foe.y, t.homingRange + 20f)){
            float len = Mathf.len(b.vx, b.vy);
            b.ang = Angles.moveToward(b.ang, Angles.angle(b.x, b.y, b.foe.x, b.foe.y), t.homingPower * dt * 50f);
            b.vx = Mathf.cosDeg(b.ang) * len;
            b.vy = Mathf.sinDeg(b.ang) * len;
        }
        float step = Math.min(dt, b.life), nx = b.x + b.vx * step, ny = b.y + b.vy * step;
        for(Dome d : domes) if(d.side != b.side && !d.broken && t.absorbable && Mathf.within(nx, ny, d.x, d.y, d.r)){
            d.hp -= t.damage * b.mult * t.shieldDamageMultiplier;
            if(d.hp <= 0) d.broken = true;
            return false;
        }
        if(s.kind == BULLET){
            float reach = t.hitSize / 2f, dx = nx - b.x, dy = ny - b.y, len2 = Math.max(0.01f, dx * dx + dy * dy);
            for(int round = 0; round < 3; round++){
                Man best = null;
                float at = 2f;
                for(Man m : men[1 - b.side]){
                    if(m.dead || m.u.id == b.last || !(m.air ? t.collidesAir : t.collidesGround)) continue;
                    float ox = m.x - b.x, oy = m.y - b.y, rr = (m.size / 2f + reach) * 1.12f;
                    float f = Mathf.clamp((ox * dx + oy * dy) / len2);
                    float ex = ox - dx * f, ey = oy - dy * f;
                    if(ex * ex + ey * ey < rr * rr && f < at){
                        at = f;
                        best = m;
                    }
                }
                Building wall = null;
                if(s.tiles){
                    float len = Mathf.sqrt(len2);
                    for(float f = 0; f < len; f += 6f){
                        if(f / len > at) break;
                        Building w = world.buildWorld(b.x + dx * f / len, b.y + dy * f / len);
                        if(hostile(w, b.side) && w.id != b.last && (!w.block.underBullets || w == b.aim)){
                            wall = w;
                            at = f / len;
                            break;
                        }
                    }
                }
                if(best == null && wall == null) break;
                float hx = b.x + dx * at, hy = b.y + dy * at;
                if(wall != null){
                    direct(wall, s, b.mult);
                    b.last = wall.id;
                }else{
                    hit(best, t.damage, t, b.mult, b.from, b.id);
                    b.last = best.u.id;
                    if(t.lightning > 0) hit(best, t.lightningDamage < 0 ? t.damage : t.lightningDamage, t, b.mult, b.from, b.id);
                }
                burst(hx, hy, s, b.mult, b.side, b.from, b.id);
                if(--b.left <= 0 || wall != null && !t.pierceBuilding && !t.pierce) return false;
            }
        }
        if(t instanceof FlakBulletType f && b.life > f.explodeDelay + dt) for(Man m : men[1 - b.side]) if(!m.dead && (m.air ? t.collidesAir : t.collidesGround) && Mathf.within(nx, ny, m.x, m.y, f.explodeRange + m.size / 2f)){
            b.life = f.explodeDelay + dt / 2f;
            break;
        }
        b.x = nx;
        b.y = ny;
        float keep = Mathf.pow(1f - t.drag, dt);
        b.vx *= keep;
        b.vy *= keep;
        b.life -= dt;
        if(b.life > 0) return true;
        if(s.kind == BURST || t.despawnHit || t instanceof FlakBulletType) burst(b.x, b.y, s, b.mult, b.side, b.from, b.id);
        return false;
    }

    void beam(Ball b){
        Shot s = b.s;
        BulletType t = s.t;
        float dx = Mathf.cosDeg(b.ang), dy = Mathf.sinDeg(b.ang), len = s.length, d = t.damage;
        int left = s.pierce;
        Building last = null;
        if(s.tiles) for(float f = 0; f < len; f += 6f){
            Building w = world.buildWorld(b.x + dx * f, b.y + dy * f);
            if(w == last || !hostile(w, b.side) || w.block.underBullets && w != b.aim) continue;
            last = w;
            direct(w, s, b.mult);
            if(--left <= 0 || w.absorbLasers() && t.laserAbsorb) len = f;
        }
        Seq<Man> on = new Seq<>();
        for(Man m : men[1 - b.side]){
            if(m.dead || !(m.air ? t.collidesAir : t.collidesGround)) continue;
            float along = (m.x - b.x) * dx + (m.y - b.y) * dy;
            if(along > -m.size / 2f && along < len + m.size / 2f && Math.abs((m.x - b.x) * dy - (m.y - b.y) * dx) < (m.size / 2f + 3f) * 1.12f) on.add(m);
        }
        on.sort(m -> Mathf.dst2(m.x, m.y, b.x, b.y));
        for(int i = 0; i < Math.min(on.size, left) && d > 0; i++){
            Man m = on.get(i);
            float had = m.hp;
            for(int k = 0; k < s.hits && !m.dead; k++) hit(m, d, t, b.mult, b.from, b.id);
            if(t instanceof RailBulletType) d -= had * t.pierceDamageFactor;
        }
    }

    void chain(Ball b){
        BulletType t = b.s.t;
        if(b.aim != null){
            if(hostile(b.aim, b.side)) for(int i = 0; i < Math.min(3, 1 + b.aim.block.size); i++) hit(b.aim, t.damage * b.mult * t.buildingDamageMultiplier);
        }else bolt(b.x, b.y, b.ang, t.lightningLength, t.damage, t, b.mult, b.side, t.pierceCap > 0 ? t.pierceCap : 8, b.from, b.id);
    }

    /** One flash of lightning: it wanders on and jumps to the furthest unit near it, each only once. */
    void bolt(float x, float y, float ang, int length, float damage, BulletType t, float mult, int side, int cap, String from, int id){
        IntSet done = new IntSet();
        for(int i = 0; i < length / 2 && done.size < cap; i++){
            Man far = null;
            float best = -1;
            for(Man m : men[1 - side]) if(!m.dead && !done.contains(m.u.id) && (m.air ? t.collidesAir : t.collidesGround) && Math.abs(m.x - x) < 15f + m.size / 2f && Math.abs(m.y - y) < 15f + m.size / 2f){
                float d = Mathf.dst2(x, y, m.x, m.y);
                if(d > best){
                    best = d;
                    far = m;
                }
            }
            if(far != null){
                done.add(far.u.id);
                hit(far, damage, t, mult, from, id);
                x = far.x;
                y = far.y;
            }else{
                ang += rand.range(20f);
                x += Mathf.cosDeg(ang) * 15f;
                y += Mathf.sinDeg(ang) * 15f;
            }
        }
    }

    /** What a building with its goods does to those around it when it blows up; a full core kills a whole group that way. */
    void explode(Building b){
        if(!state.rules.damageExplosions) return;
        float blast = b.block.baseExplosiveness, power = 0;
        if(b.items != null) for(Item i : content.items()){
            int n = Math.min(b.items.get(i), b.explosionItemCap());
            blast += i.explosiveness * n;
            power += i.charge * Mathf.pow(n, 1.1f) * 150f;
        }
        if(b.block.consPower != null && b.block.consPower.buffered && b.power != null) power += b.power.status * b.block.consPower.capacity;
        blast *= 3.5f * b.block.explosivenessScale;
        int length = 5 + Mathf.clamp((int)(Mathf.pow(power, 0.98f) / 500), 1, 18), waves = blast <= 2 ? 0 : Mathf.clamp((int)(blast / 11), 1, 25);
        String from = "the explosion of the " + b.block.name;
        for(int i = 0; i < Mathf.clamp(power / 700, 0, 8); i++) bolt(b.x, b.y, rand.random(360f), length, 3 + Mathf.pow(power, 0.35f), mindustry.content.Bullets.damageLightning, 1f, 1, 8, from, b.id);
        for(int i = 0; i < waves; i++){
            //it takes almost a second, and planes drift on into it meanwhile
            for(Man m : men[0]) if(m.air){
                m.x += m.vx * 2f;
                m.y += m.vy * 2f;
                m.vx *= 1f - 2f * m.type.drag;
                m.vy *= 1f - 2f * m.type.drag;
            }
            float r = Mathf.clamp(b.block.size * 4f + blast, 0, 50f) * (i + 1f) / waves;
            for(Man m : men[0]) if(!m.dead && Mathf.within(m.x, m.y, b.x, b.y, r)) hit(m, blast / 2f * Mathf.lerp(1f - Mathf.dst(m.x, m.y, b.x, b.y) / r, 1f, 0.4f), mindustry.content.Bullets.damageLightning, 1f, from, b.id);
        }
    }

    // ---- turrets ----

    @Nullable Man pick(int side, float x, float y, float range, boolean air, boolean ground, @Nullable Sortf sort){
        Man best = null;
        float cost = 0;
        for(Man m : men[1 - side]){
            if(m.dead || !(m.air ? air : ground)) continue;
            float d2 = Mathf.dst2(x, y, m.x, m.y), r = range + m.size / 2f;
            if(d2 > r * r) continue;
            float c = d2;
            if(sort == UnitSorts.strongest) c = -m.type.health + d2 / 6400f;
            else if(sort == UnitSorts.grouped){
                c = Mathf.sqrt(d2) * 0.003f;
                for(Man o : men[1 - side]) if(!o.dead && !o.air && Mathf.within(o.x, o.y, m.x, m.y, 24f)) c--;
            }
            if(best == null || c < cost && m.type.targetPriority >= best.type.targetPriority || m.type.targetPriority > best.type.targetPriority){
                best = m;
                cost = c;
            }
        }
        return best;
    }

    void shoot(Gun g){
        if(g.have < g.need) g.have += g.rate * dt;
        if((g.look -= dt) <= 0){
            g.look = g.t.targetInterval;
            Sortf sort = g.s.t.unitSort != UnitSorts.closest ? g.s.t.unitSort : g.t.unitSort;
            g.foe = pick(g.side, g.b.x, g.b.y, g.range, g.t.targetAir, g.t.targetGround, sort);
        }
        Man m = g.foe;
        if(m == null || m.dead || !Mathf.within(g.b.x, g.b.y, m.x, m.y, g.range + m.size / 1.9f)) return;
        Vec2 a = g.t.predictTarget ? lead(g.b.x, g.b.y, m, g.s.t.speed) : v.set(m.x, m.y);
        float ax = a.x, ay = a.y, ang = Angles.angle(g.b.x, g.b.y, ax, ay);
        g.rot = Angles.moveToward(g.rot, ang, g.t.rotateSpeed * dt);
        if(g.have < g.need || g.life <= 0 || Angles.angleDist(g.rot, ang) > g.t.shootCone) return;
        g.have %= g.need;
        g.life--;
        fire(g.b.x + Mathf.cosDeg(g.rot) * g.t.size * 4f, g.b.y + Mathf.sinDeg(g.rot) * g.t.size * 4f, g.rot, ax, ay, g.s, g.shots, g.s.t.shootPattern != null ? g.s.t.shootPattern : g.t.shoot, g.t.inaccuracy, g.t.velocityRnd,
            g.mult, g.side, null, m, g.b.block.name, g.b.id, g.t.minRange + g.s.t.minRangeChange, g.range, g.t.scaleLifetimeOffset);
    }

    // ---- units ----

    void aim(Man m){
        if((m.look -= dt) > 0) return;
        UnitType t = m.type;
        boolean order = m.side == 0 && target != null && m.leg >= way.size;
        m.look = order ? 10f : 20f;
        m.foe = null;
        m.prey = null;
        float r = t.maxRange > 0 ? t.maxRange : t.range;
        if(t.circleTarget && t.autoDropBombs) r = t.weapons.first().bullet.range;
        if(order && t.targetGround && hp(target) > 0 && Mathf.within(m.x, m.y, target.x, target.y, r + 3f + target.hitSize() / 2f)){
            m.prey = target;
            return;
        }
        m.foe = pick(m.side, m.x, m.y, r, t.targetAir, t.targetGround, null);
        if(m.foe == null && t.targetGround) m.prey = indexer.findEnemyTile(team[m.side], m.x, m.y, r, UnitSorts.buildingDefault, b -> hp(b) > 0 && (t.targetUnderBlocks || !b.block.underBullets));
    }

    /** Whether a ground unit can't go on there because an enemy building stands in the way. */
    boolean shut(Man m, float x, float y){
        Building b = world.buildWorld(x, y);
        return b != null && b.tile.solid() && hostile(b, m.side);
    }

    void walk(Man m, float step){
        UnitType t = m.type;
        float gx = px, gy = py, stop = 40f;
        boolean circle = false;
        if(m.side == 0 && way != null){
            while(m.leg < way.size && Mathf.within(m.x, m.y, way.get(m.leg).x + m.ox, way.get(m.leg).y + m.oy, Math.max(5f, m.size / 2f) + (t.omniMovement ? 0f : 12f))) m.leg++;
            stop = 0f;
            if(m.leg < way.size){
                gx = way.get(m.leg).x + m.ox;
                gy = way.get(m.leg).y + m.oy;
            }else{
                gx = target.x;
                gy = target.y;
                circle = t.circleTarget;
                if(!circle){
                    stop = t.range - 10f;
                    if(m.air || !Mathf.within(m.x, m.y, gx, gy, stop)){
                        gx += m.ox;
                        gy += m.oy;
                    }
                }
            }
        }else{
            //units against units: go for the nearest one, or wait for them
            Man near = null;
            float best = Float.MAX_VALUE;
            for(Man o : men[1 - m.side]) if(!o.dead && (o.air ? t.targetAir : t.targetGround)){
                float d = Mathf.dst2(m.x, m.y, o.x, o.y);
                if(d < best){
                    best = d;
                    near = o;
                }
            }
            if(target != null){
                //builders of a core stay with their work
                float see = t.isEnemy ? t.maxRange + 100f : 0f;
                if(near == null || best > see * see) return;
            }
            if(near != null && !(hold && m.side == 0 && best > t.maxRange * t.maxRange)){
                gx = near.x;
                gy = near.y;
                stop = t.range * 0.8f;
                circle = t.circleTarget;
            }
        }
        float dx = gx - m.x, dy = gy - m.y, len = Math.max(0.01f, Mathf.len(dx, dy)), sp = m.speed;
        if(t.circleTarget || !t.omniMovement && m.air){
            float to = Angles.angle(dx, dy);
            if(circle && Angles.angleDist(to, m.rot) > 70f && len < t.circleTargetRadius) to = Angles.angle(m.vx, m.vy);
            thrust(m, Mathf.cosDeg(m.rot) * sp, Mathf.sinDeg(m.rot) * sp, step);
            m.rot = Angles.moveToward(m.rot, to, t.rotateSpeed * step);
        }else{
            float f = Mathf.clamp((len - stop) / (m.air ? 40f : 20f));
            thrust(m, dx / len * sp * f, dy / len * sp * f, step);
        }
        float nx = m.x + m.vx * step, ny = m.y + m.vy * step;
        if(!m.air && !m.legs){
            float s = tilesize / 2f;
            if(shut(m, nx + Mathf.sign(m.vx) * s, m.y)){
                nx = m.x;
                m.vx = 0;
            }
            if(shut(m, m.x, ny + Mathf.sign(m.vy) * s)){
                ny = m.y;
                m.vy = 0;
            }
        }
        m.x = nx;
        m.y = ny;
        if(m.air){
            float keep = Mathf.pow(1f - m.type.drag, step);
            m.vx *= keep;
            m.vy *= keep;
        }
    }

    private static void thrust(Man m, float tx, float ty, float step){
        float dx = tx - m.vx, dy = ty - m.vy, max = m.type.accel * Mathf.len(tx, ty) * step, len = Mathf.len(dx, dy);
        if(len > max && len > 0){
            dx *= max / len;
            dy *= max / len;
        }
        m.vx += dx;
        m.vy += dy;
        if(!m.air && max == 0){
            m.vx = 0;
            m.vy = 0;
        }
    }

    void shoot(Man m){
        float pace = Mathf.len(m.vx, m.vy);
        for(int i = 0; i < m.wait.length; i++){
            Weapon w = m.type.weapons.get(i);
            BulletType t = w.bullet;
            if((m.wait[i] = Math.max(-dt, m.wait[i] - dt * m.u.reloadMultiplier)) > 0) continue;
            if(!w.aiControllable && w.controllable || w.noAttack || t.damage <= 0 && t.splashDamage <= 0) continue;
            if(m.type.autoDropBombs && w.minShootVelocity > 0){
                if(pace < w.minShootVelocity) continue;
                float h = m.size;
                if(!hostile(world.buildWorld(m.x, m.y), m.side) && !hostile(world.buildWorld(m.x + h, m.y), m.side) && !hostile(world.buildWorld(m.x - h, m.y), m.side) && !hostile(world.buildWorld(m.x, m.y + h), m.side) && !hostile(world.buildWorld(m.x, m.y - h), m.side)) continue;
                fire(m.x, m.y, m.rot, m.x, m.y, shot(t), w.shoot.shots, w.shoot, w.inaccuracy, w.velocityRnd, m.mult, m.side, m.prey, null, m.type.name, m.u.id, 0f, t.range, 0f);
                m.wait[i] += w.reload;
                continue;
            }
            float x, y, r = w.range(), size;
            if(m.foe != null && !m.foe.dead && (m.foe.air ? t.collidesAir : t.collidesGround)){
                Vec2 a = lead(m.x, m.y, m.foe, t.speed);
                x = a.x;
                y = a.y;
                size = m.foe.size;
                if(!Mathf.within(m.x, m.y, m.foe.x, m.foe.y, r + size / 2f)) continue;
            }else if(m.prey != null && hp(m.prey) > 0 && t.collidesGround){
                x = m.prey.x;
                y = m.prey.y;
                if(!Mathf.within(m.x, m.y, x, y, r + m.prey.hitSize() / 2f)) continue;
            }else continue;
            float ang = Angles.angle(m.x, m.y, x, y);
            //fixed guns of planes shoot where the nose points
            boolean nose = !w.rotate && !m.type.omniMovement;
            if(nose && Angles.angleDist(ang, m.rot) > w.shootCone || pace < w.minShootVelocity) continue;
            if(nose) ang = m.rot;
            int first = balls.size;
            fire(m.x, m.y, ang, x, y, shot(t), (t.shootPattern != null ? t.shootPattern : w.shoot).shots, w.shoot, w.inaccuracy, w.velocityRnd, m.mult, m.side, m.foe == null ? m.prey : null, m.foe, m.type.name, m.u.id, 0f, t.range, 0f);
            if(nose && t.keepVelocity) for(int k = first; k < balls.size; k++){
                balls.get(k).vx += m.vx;
                balls.get(k).vy += m.vy;
            }
            m.wait[i] += w.reload;
            if(t.killShooter){
                m.dead = true;
                m.hp = 0;
                return;
            }
        }
    }

    /** Units don't stand in each other. */
    void push(Seq<Man> l){
        for(int i = 0; i < l.size; i++){
            Man a = l.get(i);
            if(a.dead) continue;
            for(int k = i + 1; k < l.size; k++){
                Man b = l.get(k);
                if(b.dead || a.air != b.air) continue;
                float dx = a.x - b.x, dy = a.y - b.y, r = (a.size + b.size) * unitCollisionRadiusScale, d2 = dx * dx + dy * dy;
                if(d2 >= r * r) continue;
                float d = Mathf.sqrt(d2);
                if(d < 0.01f){
                    dx = rand.range(1f);
                    dy = rand.range(1f);
                    d = 1f;
                }
                float f = (r - d) / d * 0.5f;
                a.x += dx * f;
                a.y += dy * f;
                b.x -= dx * f;
                b.y -= dy * f;
            }
        }
    }

    // ---- the run ----

    float health(int side){
        return men[side].sumf(m -> m.hp);
    }

    /** Nobody can reach anybody yet. */
    private boolean calm(){
        if(balls.any()) return false;
        for(Man m : men[0]){
            if(m.dead) continue;
            for(Gun g : guns) if(g.side == 1 && Mathf.within(m.x, m.y, g.b.x, g.b.y, g.range + 90f)) return false;
            for(Man o : men[1]) if(!o.dead && Mathf.within(m.x, m.y, o.x, o.y, Math.max(o.type.maxRange, m.type.maxRange) + 130f)) return false;
            if(target != null && Mathf.within(m.x, m.y, target.x, target.y, m.type.maxRange + 90f)) return false;
        }
        return true;
    }

    /** @return true when the target is gone or all enemy units are, false when ours are or nothing changes any more */
    boolean run(){
        float mended = 0;
        int n = 0;
        while(time < 60f * 300f){
            Slice.breathe();
            boolean calm = calm();
            float step = calm ? 6f : dt;
            time += step;
            for(Seq<Man> l : men) for(Man m : l) if(!m.dead) walk(m, step);
            //big crowds are only sorted out every third step
            if(n++ % (men[0].size + men[1].size > 60 ? 3 : 1) == 0) for(Seq<Man> l : men) push(l);
            if(calm) continue;
            quiet += dt;
            if(target != null && n % 20 == 0){
                float far = 0;
                for(Man m : men[0]) if(!m.dead) far += m.leg < way.size ? 1e5f * (way.size - m.leg) + Mathf.dst(m.x, m.y, way.get(m.leg).x, way.get(m.leg).y) : Mathf.dst(m.x, m.y, target.x, target.y);
                if(Math.abs(far - reached) > 8f * men[0].size) quiet = 0;
                reached = far;
            }
            for(Seq<Man> l : men) for(Man m : l) if(!m.dead){
                if(m.burnUntil > time){
                    float a = Math.min(m.hp, m.burn * dt);
                    m.hp -= a;
                    if(m.side == 0) blame.increment("burning", 0f, a);
                    if(m.hp <= 0){
                        die(m);
                        continue;
                    }
                }
                aim(m);
                shoot(m);
            }
            for(int i = guns.size - 1; i >= 0; i--){
                Gun g = guns.get(i);
                if(hp(g.b) <= 0) guns.remove(i);
                else shoot(g);
            }
            for(int i = balls.size - 1; i >= 0; i--) if(!fly(balls.get(i))) balls.remove(i);
            for(Dome d : domes){
                d.hp = Math.min(d.full, d.hp + dt * (d.broken ? 0.35f : 1.5f));
                if(d.broken && d.hp >= d.full) d.broken = false;
            }
            if((mended += dt) >= 200f && hurt.size > 0){
                mended = 0;
                for(Building b : menders) if(hp(b) > 0) mend(b);
            }
            if(target != null ? hp(target) <= 0 : !men[1].contains(m -> !m.dead)){
                if(target != null) explode(target);
                return true;
            }
            if(!men[0].contains(m -> !m.dead) && (men[0].any() || !guns.contains(g -> g.side == 0))) return false;
            if(quiet > 60f * 25f) return false;
        }
        return false;
    }

    private void mend(Building by){
        MendProjector p = (MendProjector)by.block;
        float share = p.healPercent / 100f * 200f / p.reload;
        if(target != null && target != by && target.within(by, p.range + target.hitSize() / 2f)) heal(target, share);
        for(Gun g : guns) if(g.b.team == by.team && g.b.within(by, p.range + g.b.hitSize() / 2f)) heal(g.b, share);
    }

    private void heal(Building b, float share){
        float h = hurt.get(b.id, 0f);
        if(h > 0 && h < b.health) hurt.put(b.id, Math.max(b.health - b.maxHealth, h - b.maxHealth * share));
    }

    /** The two or three that did most of the harm: "ripple×4 and salvo×2". */
    String blame(){
        Seq<String> l = new Seq<>();
        for(String s : blame.keys()) l.add(s);
        l.sort(s -> -blame.get(s, 0f));
        float sum = 0, all = 0;
        for(String s : l) all += blame.get(s, 0f);
        StringBuilder t = new StringBuilder();
        for(int i = 0; i < Math.min(3, l.size); i++){
            String s = l.get(i);
            if(sum > all * 0.85f) break;
            sum += blame.get(s, 0f);
            IntSet who = blamed.get(s);
            t.append(i > 0 ? ", " : "").append(who == null || s.startsWith("the ") ? "" : who.size + " ").append(s);
        }
        return t.toString();
    }
}
