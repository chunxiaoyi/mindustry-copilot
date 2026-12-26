package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;

/** Choose the next idle-crew task. Urgent interception and rebuilding an
 * actual breach run independently, including while a planner is busy. */
final class DefenseDirector{
    private double surveyAt;
    private DefenseSupply supply;
    private Building critical;
    private int reported;
    private int dry;
    private boolean liquid, threat;

    void reset(){
        surveyAt=0;
        supply=null;
        critical=null;
        reported=dry=0;
        liquid=threat=false;
    }

    private void survey(Solo solo,CoreBuild core){
        if(supply!=null && state.tick<surveyAt) return;
        surveyAt=state.tick+300;
        supply=DefenseSupply.inspect(core);
        dry=0;
        liquid=false;
        threat=false;
        for(var t:solo.defense.guns()){
            var status=supply.get(t);
            if(status==null || !t.enabled || status.ready()) continue;
            if(status.noAmmo() && !status.noPower()) dry++;
            if(t.block==Blocks.meltdown && status.noLiquid() && !status.noPower() && Deed.holds(t)) liquid=true;
        }
        for(var s:DefenseSectors.active()) if(s.failures>0 && s.mode==Mobility.ship) threat=true;
        var point=supply.critical();
        critical=point==null?null:point.building();
        if(critical!=null && reported!=critical.id){
            reported=critical.id;
            Auto.log("solo","shared supply",point.kind()+" at "+critical.tile.x+","+critical.tile.y+
                " supplies "+point.guns()+" guns");
        }
    }

    enum Task{ patch, recover, bank, feed, flank, screen, support }
    /** Only rank actual work. A rejected choice must not reserve land, delete
     * a wreck or prevent a less expensive option on the same turn. */
    static Seq<Task> options(boolean gap,boolean upgrade,boolean coolant,int dry,boolean naval,boolean damaged){
        Seq<Task> list=new Seq<>();
        if(gap) list.add(Task.patch);
        if(coolant) list.add(Task.recover);
        if(damaged || dry>=2) list.add(Task.feed);
        if(naval) list.add(Task.bank);
        list.addUnique(Task.recover);
        list.addUnique(Task.bank);
        list.addUnique(Task.feed);
        if(upgrade) list.addUnique(Task.patch);
        list.add(Task.flank);
        list.add(Task.screen);
        list.add(Task.support);
        return list;
    }

    boolean dispatch(Solo solo,FrontSupport crew,CoreBuild core){
        if(!Pilot.queueEmpty()) return false;
        survey(solo,core);
        var patch=crew.inspectWalls(solo,core);
        boolean damaged=critical!=null && critical.isValid() && critical.damaged();
        // Emergency aircraft buy time. A missing shipment accelerates the
        // permanent ammunition connection, even for a single dry battery.
        var tasks=options(patch!=null && patch.urgent(),patch!=null,liquid,dry,threat,
            damaged || dry>0 && solo.units.needsAmmo());
        for(Task task:tasks){
            var before=Auto.board.clearance.work;
            boolean accepted=switch(task){
                case patch -> crew.continuity(solo,patch);
                case recover -> crew.restore(solo,core);
                case bank -> crew.banks(core);
                case feed -> solo.feed(core);
                case flank -> crew.watch(solo,core);
                case screen -> crew.shore(solo,core);
                case support -> crew.reinforce(solo,core);
            };
            if(accepted || before!=Auto.board.clearance.work || !Pilot.queueEmpty()) return true;
        }
        return false;
    }
}
