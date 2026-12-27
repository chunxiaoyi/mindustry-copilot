package claudectl;

import arc.math.Mathf;
import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.type.ItemSeq;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;

/** 01 lends time to new industrial starts only. Times are in game seconds.
 * Never change the admission rules for wave skips or urgent repairs. */
final class IndustryWindow{
    static final boolean enabled=Boolean.parseBoolean(System.getProperty("claudectl.industrialWindow","true"));
    static final boolean trace=Boolean.getBoolean("claudectl.strategyTrace");
    private double until=-1,nextLog;
    private final ItemSeq defense=new ItemSeq();
    private int wave;
    private String reason="unrated";

    void reset(){
        nextLog=0;
        close("unrated");
    }

    boolean close(String why){
        until=-1;
        reason=why;
        defense.clear();
        return false;
    }

    // A unit conversion and a snapshot, never another threat estimate.
    boolean update(int gap,float horizon,float slack,String why,arc.struct.ObjectFloatMap<mindustry.type.Item> bill){
        defense.clear();
        if(gap>0) for(var e:bill) defense.add(e.key,(int)Math.ceil(e.value));
        wave=state.wave;
        until=slack>0?state.tick+60*slack:-1;
        reason=why+" wave="+gap+" horizon="+Math.round(horizon)+"s usable="+Math.round(Math.max(0,slack))+"s";
        return slack>0;
    }

    boolean open(){return until>state.tick && wave==state.wave;}
    String status(){return reason;}
    double returnSeconds(){return open()?(until-state.tick)/WorldTimeline.ticks:Double.NaN;}

    static float releaseSeconds(CoreBuild core,Seq<BuildPlan> plans,boolean pausable){
        var pilot=player.unit();
        if(pilot==null || player.dead()) return Float.NaN;
        float speed=Math.max(.1f,pilot.type.buildSpeed*state.rules.buildSpeed(core.team));
        float leg=0,back=0,biggest=0;
        for(var p:plans){
            leg=Math.max(leg,Mathf.dst(p.drawx(),p.drawy(),pilot.x,pilot.y));
            back=Math.max(back,Mathf.dst(p.drawx(),p.drawy(),core.x,core.y));
            if(!p.breaking && p.block!=null) biggest=Math.max(biggest,p.block.buildTime*state.rules.buildCostMultiplier);
        }
        // Only the economic queue yields between pieces. Count one real
        // builder, not the nominal number of seats or future aircraft.
        return (leg+back)/Math.max(.1f,pilot.type.speed)/60+
            (pausable?biggest:EconRate.effort(plans))/speed/60;
    }

    boolean fits(CoreBuild core,Seq<BuildPlan> plans,boolean pausable){
        if(!enabled || !state.rules.waves || !state.rules.waveTimer || !Auto.board.managed) return true;
        if(!open() || Leaks.now>0 || core.healthf()<.9f || plans.isEmpty()) return false;
        float seconds=releaseSeconds(core,plans,pausable);
        if(!Float.isFinite(seconds)) return false;
        String reject=state.tick+seconds*60>until?"time":null;
        if(reject==null && !state.rules.infiniteResources && defense.total>0){
            var cost=Plan.cost(plans);
            for(var price:defense) if(cost.get(price.item)>0 &&
                Book.free(price.item)<price.amount+cost.get(price.item)){
                reject="reserve-"+price.item.name;
                break;
            }
        }
        if(trace && reject!=null && state.tick>=nextLog){
            nextLog=state.tick+300;
            Auto.log("strategy","window",reject+" project="+Math.round(seconds)+"s "+reason);
        }
        return reject==null;
    }
}
