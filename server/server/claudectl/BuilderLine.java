package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.*;
import mindustry.world.blocks.units.UnitBlock.UnitBuild;
import mindustry.world.consumers.*;
import static mindustry.Vars.*;

/** One dedicated builder line, funded through the next payload only.
 * Never fill two batches of silicon at every stage during commissioning. */
final class BuilderLine{
    private final Seq<Building> supplied=new Seq<>();
    private Item shortage;
    private int target;
    private double demandUntil;
    private String status="";
    private double pendingUntil=-1;
    boolean pending(){ return pendingUntil>=0 && state.tick<pendingUntil; }

    static ItemSeq[] recipe(Team team){
        var mono=((UnitFactory)Blocks.airFactory).plans.find(p->p.unit==UnitTypes.mono);
        ItemSeq[] bill={new ItemSeq(),new ItemSeq(),new ItemSeq()};
        float scale=state.rules.unitCost(team);
        for(ItemStack s:mono.requirements) bill[0].add(s.item,Math.round(s.amount*scale));
        int stage=1;
        for(var block:new mindustry.world.Block[]{Blocks.additiveReconstructor,Blocks.multiplicativeReconstructor}){
            for(Consume c:block.consumers) if(c instanceof ConsumeItems items)
                for(ItemStack s:items.items) bill[stage].add(s.item,Math.round(s.amount*scale));
            stage++;
        }
        return bill;
    }

    /** Current delivered goods and the unit already in transit are credit.
     * A finished payload waiting at an output does not consume twice. */
    static ItemSeq outstanding(ItemSeq[] bill,UnitBuild[] line){
        ItemSeq need=new ItemSeq();
        int start=0;
        if(line!=null) for(UnitBuild b:line) if(b.payload!=null){
            var type=b.payload.unit.type;
            if(type==UnitTypes.mono) start=Math.max(start,1);
            if(type==UnitTypes.poly) start=Math.max(start,2);
            if(type==UnitTypes.mega) start=3;
        }
        for(int k=0;k<bill.length;k++){
            if(k<start){ bill[k].clear(); continue; }
            for(ItemStack s:bill[k].toSeq()){
                int have=line==null?0:line[k].items.get(s.item);
                need.add(s.item,Math.max(0,s.amount-have));
            }
        }
        return need;
    }

    Item missing(){ return state.tick<=demandUntil ? shortage : null; }
    int target(CoreBuild c){ return Math.min(c.storageCapacity,target); }

    private boolean budget(CoreBuild core,ItemSeq need){
        shortage=null;
        for(ItemStack s:need.toSeq()){
            int lack=s.amount-Book.forProduction(s.item);
            if(lack<=0) continue;
            shortage=s.item;
            target=core.items.get(s.item)+lack;
            demandUntil=state.tick+1800;
            if(s.item==Items.silicon) break;
        }
        return shortage==null;
    }

    static ItemSeq startup(CoreBuild core,ItemSeq construction){
        var need=outstanding(recipe(core.team),null);
        // Keep the incremental repair reserve once these buildings stand.
        for(ItemStack s:construction.toSeq()) need.add(s.item,s.amount+(int)Math.ceil(s.amount*.05));
        return need;
    }

    boolean affordable(CoreBuild core,ItemSeq construction){
        return budget(core,startup(core,construction));
    }

    void ordered(CoreBuild core){
        Book.commissioning.clear();
        Book.commissioning.add(outstanding(recipe(core.team),null));
        pendingUntil=state.tick+60*180;
    }

    void stop(){
        for(Building b:supplied){
            Pilot.targets.remove(b);
            Pilot.supplies.remove(b);
        }
        supplied.clear();
        Book.commissioning.clear();
    }

    private void report(String next){
        if(!next.equals(status)){ status=next; Auto.log("solo","builders",next); }
    }

    void supply(CoreBuild core,Building f,Building a,Building m){
        if((f==null || a==null || m==null) && state.tick<pendingUntil && !Pilot.queueEmpty()) return;
        pendingUntil=-1;
        stop();
        if(!(f instanceof UnitFactory.UnitFactoryBuild first) || !(a instanceof UnitBuild mid) ||
            !(m instanceof UnitBuild end) || f.front()!=a || a.front()!=m){
            report("missing, edited or misaligned machine");
            return;
        }
        if(core.team.data().countType(UnitTypes.mega)>0 && first.payload==null && mid.payload==null && end.payload==null){
            shortage=null;
            report("Mega on field");
            return;
        }
        if(first.unit()!=UnitTypes.mono || !Units.canCreate(core.team,UnitTypes.mega)){
            report("waiting for factory configuration or unit cap");
            return;
        }
        var line=new UnitBuild[]{first,mid,end};
        for(var b:line) if(!b.enabled || b.power==null || b.power.graph.getLastPowerProduced()<=0){
            report("waiting for grid");
            return;
        }
        var bill=recipe(core.team);
        var need=outstanding(bill,line);
        for(var s:need.toSeq()) Book.commissioning.add(s.item,s.amount);
        boolean funded=budget(core,need);
        // Do not strand a fresh unit at the first machine. For an existing
        // payload, finish its remaining stages as material becomes available.
        if(!funded && first.payload==null && mid.payload==null && end.payload==null && first.progress<=0){
            Book.commissioning.clear(); // do not block construction of the missing supply
            report("waiting for "+shortage.name+" stock "+target);
            return;
        }
        for(int k=0;k<line.length;k++){
            var b=line[k];
            var items=new Seq<Item>();
            for(var s:bill[k].toSeq()) if(b.items.get(s.item)<s.amount && Book.forProduction(s.item)>0) items.add(s.item);
            if(items.isEmpty()) continue;
            Pilot.targets.put(b,bill[k]);
            Pilot.supplies.put(b,items);
            supplied.add(b);
        }
        var outlet=end.front();
        String stage=end.payload!=null?end.payload.unit.type.name+" at final stage":
            mid.payload!=null?mid.payload.unit.type.name+" at additive":
            first.payload!=null?"factory output":"factory input";
        if(outlet!=null && (outlet.tile.solid() || outlet.block.outputsPayload || outlet.block.acceptsPayload))
            stage+=" blocked by "+outlet.block.name;
        report(stage+", stages awaiting delivery "+supplied.size);
    }
}
