package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class PlanWire extends Game{
    static void build(int x,int y,int r){
        if(Plan.whyNot(Blocks.conveyor,x,y,r,null)==null)
            Plan.commit(Seq.with(new BuildPlan(x,y,r,Blocks.conveyor)),true);
    }
    static Seq<BuildPlan> route(){
        try{return Plan.route(Blocks.conveyor,26,22,34,22,new Seq<>(),Items.copper).plans;}
        catch(CmdError rejected){return new Seq<>();}
    }
    static void commit(Seq<BuildPlan> plans){Plan.commit(plans,true);}
}
