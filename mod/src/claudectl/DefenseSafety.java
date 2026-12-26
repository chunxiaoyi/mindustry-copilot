package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.Team;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;

import static mindustry.Vars.*;

/** Read existing defences only. Never discover gates, plan a gun row or
 * ask the board for land while answering a tile query. */
final class DefenseSafety{
    enum Use{industry,relay,supply,pump,transit}

    static Use use(Block b){
        if(b instanceof PowerNode) return Use.relay;
        if(b instanceof Pump && !(b instanceof SolidPump)) return Use.pump;
        if(b instanceof Turret || b instanceof Wall || Flow.carrier(b) || Drip.carrier(b)) return Use.supply;
        return Use.industry;
    }

    /** One cell, including reservations. Transit is a temporary waypoint,
     * never permission to put a building in a reserved defence slot. */
    static boolean blocked(Use use,int x,int y){
        if(world.tile(x,y)==null || Shelled.reached(x,y)) return true;
        if(use==Use.transit) return false;
        if(GunRow.holds(x,y) || (use==Use.relay ? Neck.outside(x,y) : Neck.exposed(x,y))) return true;
        return restricted(use,x,y);
    }

    /** Grid already checked the common restrictions when it was made. */
    static boolean restricted(Use use,int x,int y){
        if(use==Use.supply || use==Use.transit) return false;
        if(use==Use.industry && Auto.board.managed && Auto.board.territory.waiting(x,y)) return true;
        if(use!=Use.pump && SeaLanes.exposed(x,y) && (use!=Use.relay || !behindBattery(x,y))) return true;
        if(Shelled.sore(x,y) || Shelled.raided(x,y)) return true;
        refresh();
        int p=x+y*world.width();
        if(hits.contains(p)) return true;
        if(use==Use.pump) return false;
        if(breaches.contains(p)) return true;
        return use==Use.relay && (Neck.outside(x,y) || inFront(x,y));
    }

    /** A shore reservation is for defence. Its own power may occupy the
     * protected rear of a battery. Never grant this exception to a factory.
     * Actual hits, repeat breaches and an exposed second face still veto it. */
    private static boolean behindBattery(int x,int y){
        for(Point2 d:Geometry.d4){
            boolean gun=false,wall=false;
            for(int r=1;r<=10;r++){
                int cx=x+d.x*r,cy=y+d.y*r;
                Tile t=world.tile(cx,cy);
                if(t==null) break;
                if(SeaLanes.connected(cx,cy) && t.floor().isDeep()){
                    if(gun && wall) return true;
                    break;
                }
                var b=t.build;
                if(b==null || b.team!=player.team()) continue;
                if(b.block instanceof Turret k && k.targetGround) gun=true;
                if(gun && b.block instanceof Wall) wall=true;
            }
        }
        return false;
    }

    /** A wall between the relay and the gun means the relay sits out front.
     * An unloaded gun still defines the intended orientation of the wall. */
    private static boolean inFront(int x,int y){
        for(Point2 d:Geometry.d4){
            boolean screen=false;
            for(int r=1;r<=10;r++){
                var b=world.build(x+d.x*r,y+d.y*r);
                if(b==null || b.team!=player.team()) continue;
                if(b.block instanceof Wall) screen=true;
                if(b.block instanceof Turret){
                    if(screen) return true;
                    break;
                }
            }
        }
        return false;
    }

    private static final IntSet hits=new IntSet(), breaches=new IntSet();
    private static Object map;
    private static Team team;
    private static double at;
    private static int wave;

    /** At most one sector pass per game tick, no full-map raster. A fresh
     * impact remains unsafe even under covering fire. A repeated entry
     * closes a wider patch only while the attacker cannot be engaged. */
    private static void refresh(){
        if(map==world.tiles && team==player.team() && wave==state.wave && at==state.tick) return;
        map=world.tiles;
        team=player.team();
        wave=state.wave;
        at=state.tick;
        hits.clear();
        breaches.clear();
        Seq<TurretBuild> guns=null;
        for(var s:DefenseSectors.active()){
            if(s.lastFailed==wave && s.firstHit!=null) mark(hits,s.firstHit,3);
            if(s.failures<2) continue;
            if(guns==null) guns=Firepower.installed();
            avoid(s.mode,s.breach,guns);
            if(s.entry!=s.breach) avoid(s.mode,s.entry,guns);
        }
    }

    private static void avoid(Mobility mode,Tile t,Seq<TurretBuild> guns){
        if(t==null) return;
        int radius=5;
        for(var gun:guns) if(Firepower.reaches(gun,t.worldx(),t.worldy(),tilesize) &&
            Firepower.targets((Turret)gun.block,Firepower.shot(gun),mode==Mobility.air)){
            radius=2;
            break;
        }
        mark(breaches,t,radius);
    }

    private static void mark(IntSet set,Tile t,int r){
        for(int dx=-r;dx<=r;dx++) for(int dy=-r;dy<=r;dy++)
            if(dx*dx+dy*dy<=r*r && world.tile(t.x+dx,t.y+dy)!=null)
                set.add(t.x+dx+(t.y+dy)*world.width());
    }
}
