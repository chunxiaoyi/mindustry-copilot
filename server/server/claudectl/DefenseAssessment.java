package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static claudectl.Seat.player;
import static mindustry.Vars.*;

/** Read-only view used for comparing routes, pricing a new gun and choosing
 * how much wall to build. No construction or terrain changes in this pass. */
final class DefenseAssessment{
    private final Solo solo;
    private Object wallMap, gunMap;
    private int changes, installedAt;
    private double tick=-1;
    private Team team;
    private Seq<Turret.TurretBuild> installed;
    private final IntMap<Wave> waves=new IntMap<>();

    DefenseAssessment(Solo solo){ this.solo=solo; }

    Seq<Turret.TurretBuild> guns(){
        if(tick!=state.tick || gunMap!=world.tiles || team!=player.team() || installedAt!=world.tileChanges){
            tick=state.tick;
            gunMap=world.tiles;
            team=player.team();
            installedAt=world.tileChanges;
            installed=Firepower.installed();
            waves.clear();
        }
        return installed;
    }

    /** Do not count the same gun at full output on multiple simultaneous
     * approaches. This is a shared time budget, not a target assignment. */
    static final class Wave{
        final Seq<Neck> routes;
        final Seq<UnitType> kinds=new Seq<>();
        final CoreBuild core;
        final IntMap<float[]> shares=new IntMap<>();
        private final IntMap<float[][]> lengths=new IntMap<>();
        Wave(CoreBuild core,Seq<Neck> routes,int wave){
            this.core=core;
            this.routes=routes.copy();
            for(SpawnGroup g:Broods.all()) if(WorldTimeline.count(g,wave)>0) kinds.addUnique(g.type);
        }

        static boolean reaches(Turret.TurretBuild t,Neck n,CoreBuild core,UnitType u){
            if(!n.takes(u)) return false;
            if(Mobility.of(u)==Mobility.ship) return n.reaches(t);
            if(Mobility.of(u)!=Mobility.foot && !n.approach.isEmpty()){
                for(int i=0;i<n.approach.size;i++){
                    int pos=n.approach.get(i);
                    if(Firepower.reaches(t,pos%world.width()*tilesize,pos/world.width()*tilesize,0)) return true;
                }
                return false;
            }
            return Firepower.reaches(t,n.x*tilesize,n.y*tilesize,0) ||
                Firepower.reaches(t,n.px*tilesize,n.py*tilesize,0) || Firepower.reaches(t,core.x,core.y,0);
        }

        // A gun can use only the time the ship is actually in range. Cap
        // each approach separately before averaging: a long shared stretch
        // affords one firing window even when many spawns converge on it.
        private float naval(Turret.TurretBuild t,int index,UnitType u,BulletType b){
            float[][] byRoute=lengths.get(t.id);
            if(byRoute==null) lengths.put(t.id,byRoute=new float[routes.size][]);
            if(byRoute[index]==null) byRoute[index]=routes.get(index).firingLengths(t);
            float speed=Math.max(0.05f,u.speed*60f);
            float full=window(((Turret)t.block).range+b.rangeChange,speed)*speed;
            float sum=0;
            for(float distance:byRoute[index]) sum+=Math.min(1f,distance/full);
            return sum/byRoute[index].length;
        }

        float against(Turret.TurretBuild t,Neck n,UnitType u,BulletType b){
            if(!n.takes(u) || !Firepower.targets((Turret)t.block,b,u.flying)) return 0;
            if(Mobility.of(u)!=Mobility.ship) return reaches(t,n,core,u)?share(t,n,false):0;
            float available=share(t,n,false);
            // The route's share already includes exposure. Only cap a faster
            // ship's own window, never multiply by the same fraction again.
            return available<=0 ? 0 : Math.min(available,naval(t,routes.indexOf(n,true),u,b));
        }

        float share(Turret.TurretBuild t,Neck n,boolean air){
            int index=n==null ? routes.size+(air?0:1) : routes.indexOf(n,true);
            if(index<0) return 0;
            float[] out=shares.get(t.id);
            if(out==null){
                lengths.remove(t.id);
                out=new float[routes.size+2];
                var b=Firepower.shot(t);
                for(var u:kinds){
                    if(!Firepower.targets((Turret)t.block,b,u.flying)) continue;
                    if(u.flying){
                        if(!Skies.on || Skies.share(t.team,u,t.x,t.y,t.range())>0) out[routes.size]=1;
                    }else{
                        boolean located=false;
                        for(int i=0;i<routes.size;i++){
                            Neck r=routes.get(i);
                            if(!r.takes(u)) continue;
                            located=true;
                            if(Mobility.of(u)==Mobility.ship) out[i]=Math.max(out[i],naval(t,i,u,b));
                            else if(reaches(t,r,core,u)) out[i]=1;
                        }
                        if(!located) out[routes.size+1]=1;
                    }
                }
                float total=0;
                for(float v:out) total+=v;
                if(total>1) for(int i=0;i<out.length;i++) out[i]/=total;
                shares.put(t.id,out);
            }
            return out[index];
        }
    }

    Wave battle(CoreBuild core,int wave){
        guns();
        Wave w=waves.get(wave);
        if(w==null) waves.put(wave,w=new Wave(core,Solo.each ? Neck.found() : new Seq<>(),wave));
        return w;
    }

    record Front(Neck route, int wave, float load, float holdSeconds, int failures){}

    Front evaluate(Neck route,CoreBuild core,int wave){
        return new Front(route,wave,need(route,core,wave)*asked(route),held(route,wave),DefenseSectors.pressure(route));
    }

    /** What one turret takes off such a unit while it walks through its range. */
    static float bite(Turret t, BulletType b, UnitType u){
        float seconds=contact(t,b,u,false);
        return seconds>0 ? AmmoWorth.against(t,b,u)*seconds : 0;
    }

    private static float window(float range,float speed){
        return Mathf.clamp(range*1.2f/speed,2f,15f);
    }

    private static float contact(Turret t,BulletType b,UnitType u,boolean measured){
        if(!Firepower.targets(t,b,u.flying)) return 0;
        float range = t.range + b.rangeChange, seconds = window(range,Math.max(0.05f,u.speed*60f));
        //who shoots further stays outside, only what stands in front of it gets hurt
        if(u.maxRange > range) seconds *= 0.4f;
        //shells land where the target was, and nothing hits what has come too close
        if(b instanceof ArtilleryBulletType) seconds *= Mathf.clamp(0.4f / Math.max(0.05f, u.speed), 0.2f, 1f) * (t.shoot.shots > 1 ? 1f : 0.35f);
        if(t.minRange > 0 && !measured) seconds *= 0.8f;
        return seconds;
    }

    static float hardness(SpawnGroup g, int wave){
        return (g.type.health * (g.effect == null ? 1f : Math.max(1f, g.effect.healthMultiplier)) + WorldTimeline.shield(g,wave)) * WorldTimeline.count(g,wave);
    }

    /** What a wave has at one way in, over what the guns there take off it on its way. */
    float need(Neck n, CoreBuild core, int w){
        float need = 0;
        for(SpawnGroup g : Broods.all()) if(!g.type.flying && n.takes(g.type)){
            float hp = hardness(g, w);
            if(hp > 0) need += hp * (g.spawn == -1 ? n.crowd : 1) / Math.max(1f, taken(n, g.type, core, w));
        }
        return need;
    }

    float asked(Neck n){
        float memory=1f+0.35f*DefenseSectors.pressure(n);
        return (Leaks.on ? Math.max(memory,Math.max(n.step, Math.min(n.extra, (n.kinds & 1) != 0 ? 1.25f : 2f))) : 1f) * (1f + Solo.cushion);
    }

    /** What the turrets at one way in take off one kind that walks, with the ones at home that everybody has to pass. */
    float taken(Neck n, UnitType u, CoreBuild core, int wave){
        float take = 0, held = Neck.kind(u) == 1 ? held(n, wave) : 0;
        Wave budget=battle(core,wave);
        for(var t : guns()){
            BulletType b=Firepower.shot(t);
            if(b==null) continue;
            Turret kind=(Turret)t.block;
            float share=budget.against(t,n,u,b);
            if(share<=0) continue;
            float seconds=contact(kind,b,u,Mobility.of(u)==Mobility.ship);
            if(seconds<=0) continue;
            float dps=AmmoWorth.against(kind,b,u), does=dps*seconds;
            //as long as the wall stands they stand before it, and whatever reaches that far goes on shooting
            if(held>0 && does>0 && Firepower.reaches(t,n.x*tilesize,n.y*tilesize,0)){
                float reach=u.maxRange>t.range()?0.4f:1f;
                does+=dps*held*reach;
                seconds+=held*reach;
            }
            take+=share*volley(t,b,u,seconds,does);
        }
        return take;
    }

    /** Price additional, already loaded stacks only for the unused part of
     * this contact. A shorter-range round may not reach the same approach. */
    float volley(Turret.TurretBuild t,BulletType first,UnitType foe,float seconds,float full){
        float damage=full*Firepower.factor(t,first);
        if(!(t instanceof ItemTurret.ItemTurretBuild gun)) return damage;
        float used=lasts(gun,first,seconds);
        damage*=used;
        if(!AmmoEndurance.enabled || used>=1 || gun.ammo.size<2) return damage;
        ItemTurret kind=(ItemTurret)t.block;
        for(int i=gun.ammo.size-1;i>=0 && used<1;i--){
            var entry=gun.ammo.get(i);
            BulletType next=entry.type();
            if(next==first || entry.amount<kind.ammoPerShot) continue;
            if(next.rangeChange<first.rangeChange || !Firepower.targets(kind,next,foe.flying)) break;
            float part=Math.min(1-used,AmmoEndurance.lasting(gun,next,seconds));
            damage+=seconds*part*AmmoWorth.against(kind,next,foe)*Firepower.factor(t,next);
            used+=part;
        }
        return damage;
    }

    /** Credit ammunition already in the magazine plus deliveries during combat. */
    float lasts(ItemTurret.ItemTurretBuild t, BulletType b){
        return lasts(t,b,AmmoEndurance.fight);
    }

    private float lasts(ItemTurret.ItemTurretBuild t, BulletType b, float seconds){
        if(!GunRow.fed) return 1f;
        if(AmmoEndurance.enabled) return AmmoEndurance.lasting(t,b,seconds);
        ItemTurret k = (ItemTurret)t.block;
        GunRow r = GunRow.of(t);
        //hands bring a dozen rounds twenty times a minute, whoever they go to
        float each = r != null && r.item != null ? r.supply() * b.ammoMultiplier / Math.max(1, r.many()) : 250f / Math.max(1, solo.byHand());
        float fight = 25f, uses = 60f / k.reload * b.reloadMultiplier * k.ammoPerShot;
        return Mathf.clamp((t.totalAmmo + each / 60f * fight) / Math.max(0.1f, uses * fight));
    }

    /** What all turrets together take off one kind. */
    float taken(boolean air,UnitType u,CoreBuild core,int wave){
        boolean outside=Neck.all(core).any();
        Wave budget=battle(core,wave);
        float take = 0;
        for(var t:guns()){
            BulletType b=Firepower.shot(t);
            if(b == null || air && !Skies.on && outside && !t.within(core, 35 * tilesize)) continue;
            float share=budget.share(t,null,air);
            if(share<=0) continue;
            Turret kind=(Turret)t.block;
            float seconds=contact(kind,b,u,false);
            if(seconds<=0) continue;
            float does=AmmoWorth.against(kind,b,u)*seconds;
            take+=share*volley(t,b,u,seconds,does)*
                (air && Skies.on ? Skies.share(t.team,u,t.x,t.y,t.range()) : 1f);
        }
        return take;
    }

    /** seconds that the walls at that place hold up such a wave, with everything shooting at them that finds room to */
    float held(Neck n, int wave){
        if(!Seal.thickOn || (n.kinds&1)==0) return 0;
        return held(standing(n), wave, n);
    }

    private float held(float health, int wave, Neck n){
        float dps = 0, many = 0;
        for(SpawnGroup g : Broods.all()) if(Neck.kind(g.type)==1 && n.takes(g.type)){
            float k = WorldTimeline.count(g,wave) * (g.spawn == -1 ? n.crowd : 1);
            dps += k * g.type.dpsEstimate;
            many += k;
        }
        //they shoot at two or three places at once, and no more than a dozen of them have room to
        return dps <= 0 ? 0 : Math.min(45f, health * 1.5f / (dps * Math.min(1f, 12f / many)));
    }

    private final ObjectFloatMap<Neck> stood = new ObjectFloatMap<>();
    private double stoodAt = -1e9;

    private float standing(Neck n){
        if(wallMap!=world.tiles || changes!=world.tileChanges || state.tick < stoodAt || state.tick - stoodAt > 60){
            wallMap=world.tiles;
            changes=world.tileChanges;
            stoodAt = state.tick;
            stood.clear();
        }
        if(!stood.containsKey(n)) stood.put(n, Seal.standing(n));
        return stood.get(n, 0f);
    }

    int watched(Neck n){
        return guns().count(t->Firepower.ground(t) && (Firepower.reaches(t,n.px*tilesize,n.py*tilesize,0) || Firepower.reaches(t,n.x*tilesize,n.y*tilesize,0)));
    }

}
