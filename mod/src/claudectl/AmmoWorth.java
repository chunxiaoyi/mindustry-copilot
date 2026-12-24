package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;

/**
 * How much an ammo is worth in a turret against the enemies that are really coming, from the game's own numbers.
 * The panel's damage per second counts one target without armor; this counts armor per hit, how many a burst reaches, homing shells and longer range.
 * It ranked 115 of 118 pairs of ammo like the staged fights it was tuned on, and 10 of 10 in fights it had not seen (弹药和水冷.md, 交接.md).
 */
public class AmmoWorth{
    /** A burst of this radius reaches about one more unit of a wave than the one it hits. */
    static final float crowd = 40f;

    /** Damage per second against a wave: unit type to amount. */
    public static float worth(Turret t, BulletType b, ObjectIntMap<UnitType> wave){
        float sum = 0, all = 0;
        for(var e : wave){
            UnitType u = e.key;
            if(u.flying ? !t.targetAir || !b.collidesAir : !t.targetGround || !b.collidesGround) continue;
            float w = e.value * u.health;
            all += w;
            sum += w / Math.max(0.01f, against(t, b, u)); //time to work through all of them
        }
        return all <= 0 ? 0 : all / sum;
    }

    static float against(Turret t, BulletType b, UnitType u){
        float d = hit(b, u), rate = 60f / t.reload * t.shoot.shots * b.reloadMultiplier;
        if(b.fragBullet != null) d += b.fragBullets * hit(b.fragBullet, u) * 0.25f; //most fragments miss
        if(b.lightning > 0) d += b.lightning * armor(b.lightningDamage < 0 ? b.damage : b.lightningDamage, u, 1f) * b.lightningLength * 0.25f;
        //a shell that lands where the target was a second ago; homing makes up for it, the more the smaller the target
        if(b.homingPower > 0f) d *= 1f + 0.5f * Mathf.clamp((b instanceof ArtilleryBulletType ? 24f : 12f) / u.hitSize);
        float reach = (t.range + b.rangeChange) / t.range;
        return d * rate * reach * reach;
    }

    private static float hit(BulletType b, UnitType u){
        boolean burst = b.splashDamage > 0 && b.splashDamageRadius > 0;
        float d = burst ? armor(b.splashDamage, u, b.armorMultiplier) * (1f + (b.splashDamageRadius * b.splashDamageRadius) / (crowd * crowd)) : 0f;
        //flak and shells never touch, they only burst
        if(!(b instanceof FlakBulletType) && !(b instanceof ArtilleryBulletType) || !burst) d += (b.pierceArmor ? b.damage : armor(b.damage, u, b.armorMultiplier)) * Math.max(1, b.pierceCap > 0 ? Math.min(b.pierceCap, 2) : 1);
        return d;
    }

    private static float armor(float damage, UnitType u, float multiplier){
        return Math.max(damage - u.armor * multiplier, damage * Vars.minArmorDamage);
    }

    /** What comes next as far as the rules tell: the coming waves and the enemies that are here already. Empty when nothing is known. */
    public static ObjectIntMap<UnitType> foes(Team team, int waves){
        ObjectIntMap<UnitType> l = new ObjectIntMap<>();
        if(Vars.state.rules.waves) for(int w = Vars.state.wave; w < Vars.state.wave + waves; w++) for(SpawnGroup g : Vars.state.rules.spawns){
            int n = g.getSpawned(w);
            if(n > 0) l.increment(g.type, 0, n);
        }
        for(Unit u : Groups.unit) if(u.team != team && !u.spawnedByCore && u.type.canAttack) l.increment(u.type, 0, 1);
        return l;
    }

    /** How much faster it fires with this coolant, 0.4 for 40%. Same sum as ReloadTurret.updateCooling. */
    public static float cooled(BaseTurret t, Liquid l){
        return t.coolant == null || !t.coolant.optional || !t.coolant.consumes(l) ? 0f : t.coolant.amount * l.heatCapacity * t.coolantMultiplier;
    }

    /** The best ammo of those the core can spare, null when the one in the turret is within a fifth of it. */
    public static Item better(ItemTurret t, Item now, ObjectIntMap<UnitType> wave, arc.func.Boolf<Item> spare){
        Item best = null;
        float bw = 0;
        for(var e : t.ammoTypes){
            if(e.key != now && !spare.get(e.key)) continue;
            float w = worth(t, e.value, wave);
            if(w > bw){
                bw = w;
                best = e.key;
            }
        }
        BulletType cur = now == null ? null : t.ammoTypes.get(now);
        return best == null || best == now || cur != null && bw < worth(t, cur, wave) * 1.2f ? null : best;
    }
}
