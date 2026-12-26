package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.*;
import static mindustry.Vars.*;

/** Independent capabilities, not one irreversible technology tier.
 * Material abundance opens a design search, never a spending permit. */
record Development(boolean reserves,int plants,int productive,float spare,int loaded,
                   boolean defended,int miners,int builders,boolean factory){
    static Development inspect(CoreBuild c){
        var team=c.team.data();
        int plants=0,productive=0,loaded=0;
        float spare=0;
        boolean factory=false;
        ObjectSet<PowerGraph> seen=new ObjectSet<>();
        for(var b:team.buildings){
            if(b.block instanceof GenericCrafter && b.block!=Blocks.cultivator && b.block!=Blocks.coalCentrifuge){
                plants++;
                if(b.enabled && b.efficiency>0) productive++;
            }
            if(b.block==Blocks.airFactory) factory=true;
            if(b.block instanceof PowerGenerator && b.power!=null && seen.add(b.power.graph))
                spare=Math.max(spare,Power.spare(b));
            if(b instanceof mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild g &&
                b.enabled && g.hasAmmo()) loaded++;
        }
        boolean funded=c.items.get(Items.titanium)>=200 && c.items.get(Items.silicon)>=200 &&
            c.items.get(Items.graphite)>=150 && c.items.get(Items.lead)>=200;
        boolean secure=c.healthf()>=.9f && (!state.rules.waves || loaded>=2 && Leaks.now==0);
        return new Development(funded,plants,productive,spare,loaded,secure,team.countType(UnitTypes.mono),
            team.countType(UnitTypes.poly)+team.countType(UnitTypes.mega),factory);
    }

    boolean blueprints(){
        return reserves || plants>0 && miners>=3 || builders>0;
    }

    boolean wantsStart(){
        return defended && spare<Blocks.airFactory.consPower.usage*1.5f &&
            (reserves || plants>productive || !factory && miners<3);
    }
}
