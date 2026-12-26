package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.Units;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.UnitFactory;
import mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild;

import static mindustry.Vars.*;

/** Borrow only a completed, idle Mono factory. Each request funds one
 * Flare. Re-evaluate actual units and remaining demand before reordering. */
final class FlightOrder{
    private UnitFactoryBuild factory;
    private ItemSeq quota;
    private boolean started;
    private double since,recheck;
    private String phase="idle";
    Item shortage;
    boolean invested(){ return factory!=null && factory.isValid() && (started || !factory.items.empty()); }
    void stop(){
        withdraw();
        if(factory!=null && factory.isValid() && !invested()) restore();
    }
    String state(){ return phase; }
    boolean owns(Building b){ return factory!=null && b==factory; }

    private void withdraw(){
        if(factory!=null && quota!=null && Pilot.targets.get(factory)==quota){
            Pilot.targets.remove(factory);
            Pilot.supplies.remove(factory);
        }
    }
    void reset(){
        withdraw();
        shortage=null;
        factory=null;
        quota=null;
        started=false;
        recheck=0;
        phase="idle";
    }

    static boolean usable(UnitFactoryBuild f,LocalIndustry industry){
        if(f.block!=Blocks.airFactory || !Deed.holds(f) || !f.enabled ||
            industry!=null && industry.dedicated(f)) return false;
        Building out=f.front();
        return out==null || !out.tile.solid() && !out.block.acceptsPayload && !out.block.outputsPayload;
    }

    private void restore(){
        withdraw();
        if(factory.unit()==UnitTypes.flare && factory.payload==null && factory.progress==0 && Deed.holds(factory)){
            if(!Gate.pass(true)) return;
            Call.tileConfig(Seat.player,factory,UnitTypes.mono);
            if(factory.unit()!=UnitTypes.mono) return;
        }
        reset();
        // Give the newly deployed aircraft and the logistics processor
        // time to meet before deciding whether another is missing.
        recheck=mindustry.Vars.state.tick+600;
    }

    void tick(CoreBuild core,LocalIndustry industry,boolean authorized,boolean needed,boolean emergency,boolean needsPost){
        shortage=null;
        double now=mindustry.Vars.state.tick;
        var type=UnitTypes.flare;
        if(factory!=null){
            if(!Deed.holds(factory) || factory.unit()!=type || factory.team!=core.team){
                reset();
                return;
            }
            if(factory.progress>0 || factory.payload!=null) started=true;
            if(started && factory.progress==0 && factory.payload==null){
                Auto.log("units","flare","factory discharged, verifying service");
                restore();
                return;
            }
            if(!authorized || !usable(factory,industry) || !Units.canCreate(core.team,type)){
                withdraw();
                phase="paused";
                if(!started && factory.items.empty()) restore();
                return;
            }
            if(!started && factory.items.empty() && (!needed || now-since>3600)){
                restore();
                return;
            }
            if(started){
                withdraw();
                phase=factory.payload==null?"in production":"at outlet";
                return;
            }
            supply();
            return;
        }
        phase="idle";
        if(!authorized || !needed || now<recheck) return;
        if(type.isBanned() || !type.unlockedNowHost() || !Units.canCreate(core.team,type) || !Haul.carrier(type)) return;
        var plan=((UnitFactory)Blocks.airFactory).plans.find(p->p.unit==type);
        if(plan==null || mindustry.Vars.state.rules.unitBuildSpeed(core.team)<=0) return;
        if(!emergency && core.team.data().countType(UnitTypes.mono)<3) return;
        ItemSeq bill=new ItemSeq();
        for(var s:plan.requirements){
            int n=Math.round(s.amount*mindustry.Vars.state.rules.unitCost(core.team));
            if(Book.free(s.item)<n){ shortage=s.item; phase="short of "+s.item.name; return; }
            bill.add(s.item,n);
        }
        if(needsPost){
            var chip=Haul.processor(core);
            if(chip==null) return;
            for(var s:chip.requirements){
                int n=Math.round(s.amount*mindustry.Vars.state.rules.buildCostMultiplier)+bill.get(s.item);
                if(Book.free(s.item)<n){ shortage=s.item; phase="processor lacks "+s.item.name; return; }
            }
        }
        phase="waiting for idle powered factory";
        for(var b:core.team.data().buildings){
            if(!(b instanceof UnitFactoryBuild f) || !usable(f,industry) || f.unit()!=UnitTypes.mono ||
                f.payload!=null || f.progress!=0 || !f.items.empty() || f.power==null ||
                f.power.graph.getLastPowerProduced()<=0 || Pilot.targets.containsKey(f) ||
                Pilot.jobs.contains(j->j instanceof Pilot.Errand e && e.to==f)) continue;
            if(!Gate.pass(true)) return;
            Call.tileConfig(Seat.player,f,type);
            if(f.unit()!=type) continue;
            factory=f;
            quota=bill;
            since=now;
            Auto.log("units","flare","one sortie requested at "+f.tileX()+","+f.tileY());
            supply();
            return;
        }
    }

    private void supply(){
        phase="awaiting delivery";
        var items=new Seq<Item>();
        for(var s:quota.toSeq()) if(factory.items.get(s.item)<s.amount && Book.free(s.item)>0) items.add(s.item);
        Pilot.targets.put(factory,quota);
        Pilot.supplies.put(factory,items);
    }
}
