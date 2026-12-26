package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

import static mindustry.Vars.*;

/** Live weapons only. Construction, reserves and delivery orders are separate.
 * All ranges are world units and rates refer to one second of game time. */
final class Firepower{
    static Seq<TurretBuild> installed(){
        Seq<TurretBuild> guns=new Seq<>();
        for(Building b:player.team().data().buildings) if(b instanceof TurretBuild t && t.isValid()) guns.add(t);
        return guns;
    }

    static boolean targets(Turret gun,BulletType shot,boolean air){
        return shot!=null && (air ? gun.targetAir && shot.collidesAir : gun.targetGround && shot.collidesGround);
    }

    static boolean reaches(TurretBuild gun,float x,float y,float margin){
        float min=((Turret)gun.block).minRange, max=gun.range()-margin, d=gun.dst2(x,y);
        return max>=min && d>=min*min && d<=max*max;
    }

    /** PowerTurret.hasAmmo() is always true, even on a disconnected grid.
     * LaserTurret needs compatible liquid to finish its reload. */
    static BulletType shot(TurretBuild gun){
        if(!gun.enabled || gun.dead || gun.team!=player.team() || !gun.isValid()) return null;
        Turret kind=(Turret)gun.block;
        if(!gun.cheating()){
            if(kind.consPower!=null && (gun.power==null || gun.power.status<=0.001f)) return null;
            if(kind.coolant!=null && (!kind.coolant.optional || kind instanceof LaserTurret) &&
                (gun.liquids==null || gun.liquids.currentAmount()<=0 || !kind.coolant.consumes(gun.liquids.current()))) return null;
        }
        if(kind instanceof ItemTurret){
            // TurretBuild.hasAmmo swaps the top stack. An assessment should
            // never reorder ammunition just by looking at a battery.
            if(!gun.canConsume() || gun.ammo.isEmpty()) return null;
            if(gun.cheating() || gun.ammo.peek().amount>=kind.ammoPerShot) return gun.ammo.peek().type();
            for(var e:gun.ammo) if(e.amount>=kind.ammoPerShot) return e.type();
            return null;
        }
        return gun.hasAmmo()?gun.peekAmmo():null;
    }

    static boolean ground(TurretBuild gun){
        return targets((Turret)gun.block,shot(gun),false);
    }

    /** Relative to the one-projectile-per-reload basis used by AmmoWorth.
     * A beam deals repeated hits during its burst, then spends time cooling. */
    static float factor(TurretBuild gun,BulletType shot){
        Turret kind=(Turret)gun.block;
        float factor=gun.timeScale()*state.rules.blockDamage(gun.team);
        if(kind.consPower!=null && !gun.cheating()) factor*=Mathf.clamp(gun.power.status);
        if(kind instanceof LaserTurret laser && shot instanceof ContinuousBulletType beam){
            float cooling=1;
            if(kind.coolant!=null && !gun.cheating()){
                Liquid liquid=gun.liquids.current();
                cooling=Math.min(gun.liquids.currentAmount(),kind.coolant.amount)*liquid.heatCapacity*kind.coolantMultiplier;
            }
            float hits=laser.shootDuration/Math.max(1f,beam.damageInterval);
            return factor*hits*kind.reload/(laser.shootDuration+kind.reload/Math.max(0.001f,cooling));
        }
        if(kind.coolant!=null && gun.liquids!=null && gun.liquids.currentAmount()>=kind.coolant.amount)
            factor*=1+AmmoWorth.cooled(kind,gun.liquids.current());
        return factor;
    }

    static float dps(TurretBuild gun,UnitType foe){
        BulletType b=shot(gun);
        Turret k=(Turret)gun.block;
        return targets(k,b,foe.flying) ? AmmoWorth.against(k,b,foe)*factor(gun,b) : 0;
    }
}
