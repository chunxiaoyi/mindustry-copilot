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
    private double until=-1,quoted=-1,nextLog;
    private final ItemSeq defense=new ItemSeq();
    private float response;
    private int gap;
    private String reason="unrated";

    void reset(){
        until=quoted=-1;
        nextLog=0;
        defense.clear();
        reason="unrated";
    }

    // Keep the most recent real, non-accelerated reinforcement bid. Its
    // material wait is meaningful only for the wave it was priced for.
    void bid(int wave,float seconds,arc.struct.ObjectFloatMap<mindustry.type.Item> bill){
        gap=wave;
        quoted=state.tick;
        response=seconds;
        defense.clear();
        if(wave>0) for(var e:bill) defense.add(e.key,(int)Math.ceil(e.value));
    }

    static float budget(float seconds,float reinforce){
        // MainLine's one-gun arrival + first load, and the same 30s due margin.
        return Math.max(0,seconds-Math.max(54,reinforce)-30);
    }

    boolean assess(int wave,float seconds,String why){
        if(quoted>state.tick || state.tick-quoted>1800 || gap!=wave || wave<=0){
            defense.clear();
            response=0;
        }
        float left=budget(seconds,response);
        until=left>0?state.tick+60*left:-1;
        reason=why+" wave="+wave+" horizon="+Math.round(seconds)+"s usable="+Math.round(left)+"s";
        return left>0;
    }

    boolean open(){return until>=state.tick && until>=0;}
    String status(){return reason;}

    boolean fits(CoreBuild core,Seq<BuildPlan> plans,boolean pausable){
        if(!enabled || !state.rules.waves || !state.rules.waveTimer || !Auto.board.managed) return true;
        if(!open() || Leaks.now>0 || core.healthf()<.9f || plans.isEmpty()) return false;
        var pilot=player.unit();
        if(pilot==null || player.dead()) return false;
        float speed=Math.max(.1f,pilot.type.buildSpeed*state.rules.buildSpeed(core.team));
        float leg=0,back=0,biggest=0;
        for(var p:plans){
            leg=Math.max(leg,Mathf.dst(p.drawx(),p.drawy(),pilot.x,pilot.y));
            back=Math.max(back,Mathf.dst(p.drawx(),p.drawy(),core.x,core.y));
            if(!p.breaking && p.block!=null) biggest=Math.max(biggest,p.block.buildTime*state.rules.buildCostMultiplier);
        }
        // Only the economic queue yields between pieces. Count one real
        // builder, not the nominal number of seats or future aircraft.
        float seconds=(leg+back)/Math.max(.1f,pilot.type.speed)/60+
            (pausable?biggest:EconRate.effort(plans))/speed/60;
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
