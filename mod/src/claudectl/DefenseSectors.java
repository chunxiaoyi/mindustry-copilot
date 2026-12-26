package claudectl;

import arc.Events;
import arc.struct.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.meta.BlockGroup;

import static mindustry.Vars.*;

/** Per-match evidence, independent of the transient gates, with no authority
 * to post jobs. One formation is one failed defence, not dozens of orders. */
final class DefenseSectors{
    static final class Sector{
        final Mobility mode;
        final Tile breach;
        Tile entry, firstHit;
        int failures, clean, lastFailed=-1, stopped=-1;

        Sector(Mobility mode,Tile breach,Tile entry){
            this.mode=mode;
            this.breach=breach;
            this.entry=entry;
        }

        void advance(int wave){
            if(stopped<0 || stopped>=wave) return;
            if(stopped>lastFailed && ++clean>=2){
                failures=Math.max(0,failures-1);
                clean=0;
            }
            stopped=-1;
        }
    }

    private static Object map;
    private static final Seq<Sector> areas=new Seq<>();
    private static boolean listening;

    static void reset(){
        map=world.tiles;
        areas.clear();
    }

    static void listen(){
        if(listening) return;
        listening=true;
        Events.on(WorldLoadEvent.class,e->reset());
        Events.on(UnitDestroyEvent.class,e->{
            Unit u=e.unit;
            if(u.team!=state.rules.waveTeam || map!=world.tiles) return;
            for(Sector s:areas) if(s.mode==Mobility.of(u.type) && s.failures>0 &&
                u.within(s.entry,9*tilesize) && !u.within(s.breach,5*tilesize)){
                s.advance(state.wave);
                s.stopped=state.wave;
            }
        });
        Events.on(BuildDamageEvent.class,e->{
            if(e.source==null || !(e.source.owner instanceof Unit u) || u.team!=state.rules.waveTeam ||
                e.build==null || e.build.team!=state.rules.defaultTeam || e.build.tile==null) return;
            // Inner assets can be bombarded without the attacker ever crossing a gate.
            CoreBuild c=e.build.team.core();
            if(c==null || !e.build.within(c,32*tilesize) || e.build.block instanceof Turret ||
                e.build.block.group==BlockGroup.walls || Neck.outside(e.build.tile.x,e.build.tile.y)) return;
            if(!(e.build instanceof CoreBuild) && !e.build.block.hasPower) return;
            Tile t=world.tileWorld(u.x,u.y);
            if(t!=null) fail(Mobility.of(u.type),t,Leaks.entry(u),e.build.tile);
        });
    }

    static Sector fail(Mobility mode,Tile point,Tile entry,Tile hit){
        if(map!=world.tiles) reset();
        Sector s=areas.find(a->a.mode==mode && a.breach.within(point,12*tilesize));
        if(s==null){
            if(areas.size>=64) areas.remove(areas.min(a->a.failures*100000f+a.lastFailed));
            areas.add(s=new Sector(mode,point,entry==null?point:entry));
        }
        s.advance(state.wave);
        if(s.lastFailed!=state.wave){
            s.failures=Math.min(3,s.failures+1);
            s.lastFailed=state.wave;
            s.clean=0;
            s.firstHit=null;
            if(entry!=null) s.entry=entry;
        }
        if(s.firstHit==null && hit!=null) s.firstHit=hit;
        return s;
    }

    static Seq<Sector> active(){
        if(map!=world.tiles) reset();
        for(Sector s:areas) s.advance(state.wave);
        return areas;
    }

    static int pressure(Mobility mode,Tile t){
        int count=0;
        for(Sector s:active()) if(s.mode==mode && (s.breach.within(t,12*tilesize) ||
            s.entry.within(t,10*tilesize))) count=Math.max(count,s.failures);
        return count;
    }

    static int pressure(Neck n){
        int count=0;
        for(Sector s:active()) if((s.mode.bit&n.kinds)!=0 && s.failures>count &&
            n.from(s.breach.x,s.breach.y,s.mode.bit).distance2()<=16*16) count=s.failures;
        return count;
    }

    static int priority(Building b){
        int count=0;
        for(Sector s:active()) if(b.block instanceof Turret t && (s.mode==Mobility.air?t.targetAir:t.targetGround)
            && (b.within(s.breach,t.range) || b.within(s.entry,t.range))) count=Math.max(count,s.failures);
        return count;
    }
}
