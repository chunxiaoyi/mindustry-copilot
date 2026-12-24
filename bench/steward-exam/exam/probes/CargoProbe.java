package claudectl;
import exam.*;
import java.util.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.ai.types.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.storage.CoreBlock.*;
/** Real generated mlog, no human or network. Compare flagged and unflagged carriers. */
public class CargoProbe implements Scene{
    LogicBuild proc;Unit u;int grabbed=-1,changed=-1;boolean flagged;int initial=6,first=0;
    public void setup(Exam e){
        e.field(70,45,Blocks.coreShard,40,23);
        mindustry.Vars.state.rules.coreIncinerates=e.v.getOrDefault("burn","0").equals("1");
        flagged=e.v.getOrDefault("flag","0").equals("1");
        proc=(LogicBuild)e.put(Blocks.logicProcessor,35,23,0);
        Building need=e.put(Blocks.duo,32,23,0);
        e.core.items.set(Items.graphite,500);
        e.core.items.set(Items.lead,((CoreBuild)e.core).storageCapacity);
        u=UnitTypes.flare.spawn(Team.sharded,e.core.x+24,e.core.y);
        u.addItem(Items.lead,initial);u.flag=flagged?1:0;u.lastCommanded="friend";
        Haul.Job j=new Haul.Job(); j.core=(CoreBuild)e.core;j.cores.add(j.core);j.at=proc;
        j.slots=1;j.type=UnitTypes.flare;j.wants.add(Haul.supply(need,Items.graphite,90));
        proc.configureAny(Haul.code(j).config());
        if(proc.executor.instructions.length==0)throw new IllegalStateException("empty mlog");
        first=e.core.items.get(Items.lead);
    }
    public void tick(Exam e){
        if(u.controller() instanceof LogicAI l && l.controller==proc && grabbed<0)grabbed=e.tick;
        if(changed<0 && (u.item()!=Items.lead||u.stack.amount!=initial))changed=e.tick;
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<2400)return null;
        boolean pass=grabbed<0&&changed<0;
        return new Exam.Mark(pass,pass?"untouched":"cargo or command changed",Map.of("flag",flagged,"burn",mindustry.Vars.state.rules.coreIncinerates,"claimedAt",grabbed,"changedAt",changed,"carriedLead",u.item()==Items.lead?u.stack.amount:0,"coreStart",first,"coreEnd",e.core.items.get(Items.lead)));
    }
}
