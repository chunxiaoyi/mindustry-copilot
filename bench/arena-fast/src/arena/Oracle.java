package arena;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.logic.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

/** 上帝视角的打法：看得见所有敌人，每 tick 都能下令。只用来找「哪条规则值得写进处理器」。 */
public class Oracle implements Policy{
    Seq<TurretBuild> ts; Battle b;
    final String mode; final float overkill, stick; final boolean airSplit, minRange;
    ObjectMap<TurretBuild, Unit> cur = new ObjectMap<>();
    ObjectFloatMap<Unit> committed = new ObjectFloatMap<>();
    ObjectMap<TurretBuild, Unit> seen = new ObjectMap<>();
    int every = 10, aim = 1, late = 0; boolean exact, stop, nolan, all; float lead = 0; ObjectMap<TurretBuild, Integer> lostAt = new ObjectMap<>();

    /** 规则名：oracle:分数[:选项+选项]，选项有 air（防空炮先打飞机）、min（够不着的近处不打）、okN（重复打的惩罚）、stN（换目标的惩罚）、evN（几 tick 选一次） */
    public Oracle(String spec){
        String[] p = spec.split(":");
        mode = p[1]; float ok = 0, st = 0; boolean a = false, m = false;
        if(p.length > 2) for(String o : p[2].split("\\+")){
            if(o.equals("air")) a = true; if(o.equals("min")) m = true;
            if(o.startsWith("ok")) ok = Float.parseFloat(o.substring(2)); if(o.startsWith("st")) st = Float.parseFloat(o.substring(2)); if(o.startsWith("aim")) aim = Integer.parseInt(o.substring(3)); if(o.startsWith("late")) late = Integer.parseInt(o.substring(4)); if(o.equals("exact")) exact = true; if(o.equals("halt")) stop = true; if(o.equals("nolan")) nolan = true; if(o.equals("all")) all = true; if(o.startsWith("lead")) lead = Float.parseFloat(o.substring(4));
            if(o.startsWith("ev")) every = Integer.parseInt(o.substring(2));
        }
        overkill = ok; stick = st; airSplit = a; minRange = m;
    }
    public void start(Seq<TurretBuild> t, Battle b){ ts = all ? t : t.select(q -> !q.block.name.equals("ripple") && !q.block.name.equals("foreshadow") && (!nolan || !q.block.name.equals("lancer"))); this.b = b; }

    static float hit(BulletType t, float armor){ //一发打在这只身上的伤害
        float d = Math.max(t.damage - armor * t.armorMultiplier, t.damage * mindustry.Vars.minArmorDamage);
        if(t.splashDamage > 0 && t.splashDamageRadius > 0) d += Math.max(t.splashDamage - armor * t.armorMultiplier, t.splashDamage * mindustry.Vars.minArmorDamage);
        if(t instanceof FlakBulletType) d = Math.max(t.splashDamage - armor, t.splashDamage * mindustry.Vars.minArmorDamage);
        return Math.max(d, 0.1f);
    }

    float score(TurretBuild t, Turret tb, BulletType bt, Unit u){
        float d = u.dst(t), hp = Math.max(1, u.health + u.shield), dps = u.type.dpsEstimate;
        float raw = bt.damage + bt.splashDamage, eff = hp * raw / hit(bt, u.armor);
        return switch(mode){
            case "closest" -> -d;
            case "low" -> -hp - d * 0.001f;
            case "eff" -> -eff - d * 0.001f;
            case "smith" -> 1000f * (dps + 3f) / eff - d * 0.0001f;
            case "smithd" -> 1000f * (dps + 3f) / eff * (1.5f - d / t.range());
            case "smithsq" -> 1000f * (dps + 3f) / Mathf.sqrt(eff) * (1.5f - d / t.range());
            case "threat" -> dps - d * 0.001f;
            case "strong" -> u.maxHealth - d * 0.01f;
            case "group" -> u.team.data().getClustered(u.x, u.y) - d * 0.003f;
            case "closelow" -> -(d + 40f * hp / u.maxHealth);
            default -> throw new RuntimeException(mode);
        };
    }

    public void tick(){
        if(b.tick % 2 == 0) committed.clear();
        for(int i = 0; i < ts.size; i++){
            TurretBuild t = ts.get(i); if(!t.isValid() || !t.hasAmmo()) continue;
            Turret tb = (Turret)t.block; BulletType bt = t.peekAmmo();
            Unit now = cur.get(t);
            if(now != null && (now.dead || !now.isAdded() || !now.within(t, t.range() + (exact ? 0 : now.hitSize / 2f)))){ if(!lostAt.containsKey(t)) lostAt.put(t, b.tick); if(b.tick - lostAt.get(t) < late) continue; now = null; }
            lostAt.remove(t);
            if(now == null || (b.tick + i * 3) % every == 0){
                final Unit was = now; Unit best = null; float bs = 0;
                float r = t.range();
                boolean airMode = false;
                if(airSplit && tb.targetAir && tb.targetGround) airMode = Units.closestEnemy(Team.sharded, t.x, t.y, r, u -> u.isFlying()) != null;
                for(Unit u : Groups.unit){
                    if(u.team != Team.crux || u.dead || !u.within(t, r + (exact ? 0 : u.hitSize / 2f)) || !u.targetable(Team.sharded)) continue;
                    if(u.isGrounded() ? !tb.targetGround : !tb.targetAir) continue;
                    if(airMode && !u.isFlying()) continue;
                    if(minRange && tb.minRange > 0 && u.within(t, tb.minRange)) continue;
                    float s = score(t, tb, bt, u);
                    if(overkill > 0){ float c = committed.get(u, 0f); if(c >= u.health + u.shield) s -= overkill * (1f + Math.abs(s)); }
                    if(u == was) s += stick * Math.abs(s);
                    if(best == null || s > bs){ best = u; bs = s; }
                }
                now = best; 
                if(best == null){ if(stop && cur.containsKey(t)) t.control(LAccess.shootp, null, 0, 0, 0); cur.remove(t); }else cur.put(t, best);
            }
            if(now != null){
                if(overkill > 0) committed.increment(now, 0, shotDamage(tb, bt, now));
                if((b.tick + i) % aim == 0 || cur.get(t) != seen.get(t)) { if(lead > 0) t.control(LAccess.shoot, (now.x + now.deltaX() * lead) / 8f, (now.y + now.deltaY() * lead) / 8f, 1, 0); else t.control(LAccess.shootp, now, 1, 0, 0); }
                seen.put(t, now);
            }
        }
    }
    static float shotDamage(Turret tb, BulletType bt, Unit u){ return hit(bt, u.armor) * tb.shoot.shots; }
}
