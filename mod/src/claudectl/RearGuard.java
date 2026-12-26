package claudectl;

import arc.math.geom.*;
import mindustry.entities.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** An unguarded industrial site under fire can call one armed seat back.
 * This is independent of the counts used for sizing walls at ground gates. */
final class RearGuard{
    private static Unit enemy, responder;
    private static Building site;
    private static double scan, until, lastAttack;
    private static Object map;
    record Alarm(Building site,Unit attacker,double first,double seen){}
    private static Alarm alarm;

    static Alarm alarm(){
        return alarm!=null && state.tick-alarm.seen<600 ? alarm : null;
    }

    static void reset(){
        enemy=responder=null;
        alarm=null;
        site=null;
        scan=until=lastAttack=0;
        map=world.tiles;
    }

    static boolean assigned(Unit u){
        return u!=null && u==responder && enemy!=null && enemy.isValid() && state.tick<until;
    }

    static boolean engaged(){
        return assigned(responder);
    }

    private static void release(){
        enemy=responder=null;
        site=null;
        scan=state.tick+30;
    }

    private static void alert(Building b,Unit u){
        double first=alarm()!=null && alarm.site.within(b,16*tilesize)?alarm.first:state.tick;
        alarm=new Alarm(b,u,first,state.tick);
    }

    private static boolean available(Player p){
        if(p==null || p.dead() || !People.ours(p) || p.team()!=player.team()) return false;
        Unit u=p.unit();
        if(!u.isValid() || !u.isFlying() || !u.type.hasWeapons() || u.healthf()<.55f) return false;
        if(p!=player) return u.plans.isEmpty();
        if(Pilot.goal!=null || Pilot.friend!=null || Pilot.shootAt!=null || Pilot.jobs.any()) return false;
        for(var plan:u.plans) if(plan.breaking || Plan.owner(plan)==null ||
            Plan.isFor(plan,"cmd","storage") || Plan.isFor(plan,"cmd","drill-upgrade")) return false;
        return true;
    }

    private static boolean foe(Unit u){
        return u!=null && u.isValid() && !u.isPlayer() && u.team==state.rules.waveTeam && u.team!=player.team() &&
            !u.inFogTo(player.team()) && u.targetable(player.team()) && u.type.canAttack;
    }

    private static Building victim(Unit u){
        if(!u.isShooting) return null;
        Building b=world.buildWorld(u.aimX,u.aimY);
        if(b==null || b.team!=player.team() || !b.isValid() || b.block instanceof BaseTurret ||
            b.block instanceof mindustry.world.blocks.defense.Wall || Neck.outside(b.tile.x,b.tile.y) ||
            !u.within(b,u.range()+b.hitSize()/2+2*tilesize)) return null;
        return b;
    }

    private static boolean covered(Unit u){
        for(Building b:indexer.getFlagged(player.team(),BlockFlag.turret)){
            if(!(b instanceof Turret.TurretBuild gun) || !b.enabled || !gun.hasAmmo() || !gun.within(u,gun.range())) continue;
            Turret t=(Turret)b.block;
            var shot=gun.peekAmmo();
            if(shot!=null && u.checkTarget(t.targetAir && shot.collidesAir,t.targetGround && shot.collidesGround) &&
                !u.within(gun,t.minRange) && Fight.dps(b,u.armor)>0) return true;
        }
        return false;
    }

    private static boolean safe(Unit u,Unit target){
        if(!target.checkTarget(u.type.targetAir,u.type.targetGround)) return false;
        var shot=u.type.weapons.first().bullet;
        if(!target.checkTarget(shot.collidesAir,shot.collidesGround)) return false;
        float dps=Fight.dps(u.type,target.armor);
        if(dps<=0) return false;
        float time=(target.health+target.shield)/dps;
        if(time>7 || u.dst(target)>u.speed()*60*8+u.range()) return false;
        float dx=target.x-u.x,dy=target.y-u.y;
        float distance=Math.max(0,u.dst(target)-u.range()*.78f);
        float f=distance/Math.max(1,u.dst(target));
        int n=Math.max(1,(int)Math.ceil(distance/(6*tilesize)));
        for(int i=0;i<=n;i++){
            float x=u.x+dx*f*i/n, y=u.y+dy*f*i/n;
            float danger=Fight.danger(u.type,x,y);
            if(danger>0 && danger*(time+1)>.45f*u.health) return false;
        }
        return true;
    }

    private static void select(){
        Unit pick=null, target=null;
        Building at=null;
        float best=Float.MAX_VALUE;
        for(Unit u:Groups.unit){
            if(!foe(u)) continue;
            Building b=victim(u);
            if(b==null || covered(u)) continue;
            if(alarm()==null || alarm.attacker==u || !alarm.attacker.isValid()) alert(b,u);
            for(int i=-1;i<People.crew.size;i++){
                Player p=i<0?player:People.crew.get(i);
                if(!available(p)) continue;
                Unit body=p.unit();
                float cost=Math.max(0,body.dst(u)-body.range())/Math.max(.1f,body.speed())+
                    (i<0 ? 120:0)+60*b.healthf();
                if(cost>=best || !safe(body,u)) continue;
                best=cost;
                pick=body;
                target=u;
                at=b;
            }
        }
        if(pick!=null){
            alert(at,target);
            enemy=target;
            site=at;
            responder=pick;
            until=state.tick+60*15;
            lastAttack=state.tick;
            Auto.log("solo","intercept",target.type.name+" at "+at.block.name+" by "+pick.type.name);
        }
    }

    /** The normal mining and construction queues stay intact and resume
     * as soon as the intruder dies, leaves the site or becomes too dangerous. */
    static boolean respond(Player p){
        if(map!=world.tiles || state.tick<scan-16) reset();
        if(!Auto.board.managed || !Role.handed || Role.now!=Role.ALONE || !Auto.on ||
            Auto.halted!=null || !Pilot.autoShoot || state.gameOver){
            if(enemy!=null || alarm!=null) reset();
            return false;
        }
        if(enemy!=null && (!foe(enemy) || !responder.isValid() || state.tick>=until)){
            release();
        }
        if(state.tick>=scan){
            scan=state.tick+15;
            if(enemy==null) select();
            else{
                Building b=victim(enemy);
                if(b!=null){
                    site=b;
                    alert(b,enemy);
                    lastAttack=state.tick;
                }
                if(state.tick-lastAttack>120 || !enemy.within(site,enemy.range()+10*tilesize) ||
                    covered(enemy) || !safe(responder,enemy)){
                    release();
                }
            }
        }
        if(responder==null || p.unit()!=responder) return false;
        if(!available(p)){
            release();
            return false;
        }
        Unit u=responder;
        u.updateBuilding(false);
        u.mineTile=null;
        float d=u.dst(enemy)-u.range()*.78f;
        if(d>0) u.movePref(new Vec2(enemy.x-u.x,enemy.y-u.y).setLength(Math.min(u.speed(),Math.max(d/10,.1f))));
        Pilot.shoot(p,u,u.within(enemy,u.range())?Predict.intercept(u,enemy,u.type.weapons.first().bullet.speed):null);
        return true;
    }
}
