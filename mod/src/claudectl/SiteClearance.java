package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** A removable building is free only on the survey. Construction always
 * waits for the actual demolition and another check of the real world. */
final class SiteClearance{
    private final ObjectSet<Building> surveyed=new ObjectSet<>();
    private final Seq<Building> priority=new Seq<>();
    private double expires=-1, requested=-1;

    void reset(){
        surveyed.clear();
        priority.clear();
        expires=requested=-1;
    }

    private static boolean conflicts(BuildPlan q,Building b){
        return q.breaking ? world.build(q.x,q.y)==b :
            q.block!=null && Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y);
    }

    static boolean eligible(Building b,CoreBuild c){
        if(b==null || b.team!=Team.derelict || !b.isValid() || b.block.privileged ||
            b.block instanceof CoreBlock || b.block instanceof ConstructBlock ||
            b.block instanceof Turret || b.block==Blocks.rtgGenerator ||
            b.items!=null && b.items.total()>0 || b.liquids!=null && b.liquids.currentAmount()>0 ||
            Neck.exposed(b.tile.x,b.tile.y,0) || !Build.validBreak(c.team,b.tile.x,b.tile.y)) return false;
        // Preserve a free working mine. An empty drill on bare ground is rubble.
        if(b instanceof Drill.DrillBuild d && d.dominantItem!=null) return false;
        for(Player p:Groups.player) if(p.team()==c.team && !p.dead()){
            for(BuildPlan q:p.unit().plans) if(conflicts(q,b)) return false;
            if(p.previewPlansCurrent!=null) for(BuildPlan q:p.previewPlansCurrent) if(conflicts(q,b)) return false;
        }
        for(var q:c.team.data().plans) if(Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y)) return false;
        for(BuildPlan q:Pilot.waiting) if(conflicts(q,b)) return false;
        for(BuildPlan q:Pilot.held) if(conflicts(q,b)) return false;
        return Auto.board.claimed(b.block,b.tile.x,b.tile.y,"salvage")==null;
    }

    /** The combat planner authorises the next short work interval. */
    Seq<Building> survey(CoreBuild core){
        surveyed.clear();
        expires=state.tick+600;
        if(state.tick>requested) priority.clear();
        Seq<Building> sites=new Seq<>();
        for(Building b:Team.derelict.data().buildings){
            if(!eligible(b,core)) continue;
            surveyed.add(b);
            if(b.within(core,32*tilesize) || priority.contains(b,true)) sites.add(b);
        }
        return sites;
    }

    boolean removable(Building b){
        return b!=null && state.tick<=expires && b.team==Team.derelict && surveyed.contains(b);
    }

    boolean needed(Building b){
        return state.tick<=requested && priority.contains(b,true);
    }

    /** Do not let a fresh search discard a site while the crew is
     * still en route. Release it on timeout or a change of ownership. */
    boolean pending(){
        if(state.tick>requested) return false;
        for(Building b:priority){
            Building here=world.build(b.tile.x,b.tile.y);
            if(here==b && b.team==Team.derelict) return true;
            if(here instanceof ConstructBlock.ConstructBuild c && c.activeDeconstruct &&
                c.prevBuild!=null && c.prevBuild.contains(b,true)) return true;
        }
        return false;
    }

    /** No fragment of a rejected footprint may become a demolition order. */
    boolean request(Seq<BuildPlan> plans,CoreBuild core){
        Seq<Building> found=new Seq<>();
        for(BuildPlan p:plans){
            if(p.breaking || p.block==null || Role.busy(p.block,p.x,p.y) ||
                Auto.board.claimed(p.block,p.x,p.y,"econ")!=null) return false;
            boolean occupied=false;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                    Tile t=world.tile(x,y);
                    if(t==null || Auto.board.reserved(x,y)) return false;
                    if(t.build==null || t.team()!=Team.derelict) continue;
                    if(!Plan.clearing(t.build) && (!removable(t.build) || !eligible(t.build,core))) return false;
                    found.addUnique(t.build);
                    occupied=true;
                }
            if(!occupied && Plan.whyNot(p.block,p.x,p.y,p.rotation,null,"econ")!=null) return false;
        }
        if(found.isEmpty()) return false;
        if(pending()) return true;
        priority.clear();
        priority.addAll(found);
        requested=state.tick+3600;
        return true;
    }
}
