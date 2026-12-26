package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/** A removable building is free only on the survey. Construction always
 * waits for the actual demolition and another check of the real world. */
final class SiteClearance{
    // Only the footprint blocks construction. Clear the surroundings in
    // parallel, including when the actual order needs no demolition.
    private final ObjectSet<Building> district=new ObjectSet<>();
    private final ObjectFloatMap<Building> planned=new ObjectFloatMap<>();

    /** A stale preview must not authorise work. Keep the identities and
     * original footprints so a takeover or replacement is not a success. */
    static final class Clearing{
        final Seq<Building> ruins;
        final double deadline;
        Clearing(Seq<Building> ruins){
            this.ruins=ruins;
            deadline=state.tick+Math.max(3600,ruins.size*90);
        }
        boolean clear(){
            for(Building b:ruins)
                for(int x=Plan.lo(b.block,b.tile.x);x<=Plan.hi(b.block,b.tile.x);x++)
                    for(int y=Plan.lo(b.block,b.tile.y);y<=Plan.hi(b.block,b.tile.y);y++)
                        if(world.build(x,y)!=null) return false;
            return true;
        }
    }
    Clearing work;

    void reset(){
        district.clear();
        planned.clear();
        work=null;
    }

    /** Distance from the edge, not the centre. A machine needs room for
     * extensions and feeding, a trunk only for neighbouring lanes. */
    private static int margin(Block block){
        if(block instanceof GenericCrafter || block instanceof UnitFactory || block instanceof Reconstructor ||
            block instanceof PowerGenerator || block instanceof CoreBlock) return 7;
        if(block instanceof Drill || block instanceof Pump || block instanceof StorageBlock) return 5;
        if(EconFlow.carrier(block) || block instanceof LiquidBlock) return 5;
        return 0;
    }

    private static void collect(Block block,int x,int y,ObjectSet<Building> out){
        int d=margin(block);
        if(d==0) return;
        int right=Plan.hi(block,x)+d, top=Plan.hi(block,y)+d;
        for(int i=Plan.lo(block,x)-d;i<=right;i++) for(int j=Plan.lo(block,y)-d;j<=top;j++){
            Building b=world.build(i,j);
            if(b!=null && b.team==Team.derelict) out.add(b);
        }
    }

    boolean nearby(Building b){
        return district.contains(b) || planned.get(b,-1)>=state.tick;
    }

    private void remember(Seq<BuildPlan> plans){
        ObjectSet<Building> around=new ObjectSet<>();
        for(BuildPlan p:plans) collect(p.block,p.x,p.y,around);
        for(Building b:around) planned.put(b,(float)state.tick+60*180);
    }

    private static boolean conflicts(BuildPlan q,Building b){
        return q.breaking ? world.build(q.x,q.y)==b :
            q.block!=null && Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y);
    }

    /** Buildability is independent of whether the crew can leave the front
     * this turn. Never treat a teammate's claim as bare ground. */
    boolean removable(Building b){
        if(b==null || b.team!=Team.derelict) return false;
        CoreBuild c=player.team().core();
        if(c==null || !b.isValid() || b.block.privileged ||
            b.block instanceof CoreBlock || b.block instanceof ConstructBlock ||
            b instanceof ItemTurret.ItemTurretBuild turret && turret.totalAmmo>0 ||
            b.items!=null && b.items.total()>0 || b.liquids!=null && b.liquids.currentAmount()>0 ||
            !Build.validBreak(c.team,b.tile.x,b.tile.y)) return false;
        for(Player p:Groups.player) if(p.team()==c.team && !p.dead()){
            for(BuildPlan q:p.unit().plans) if(conflicts(q,b)) return false;
            if(p.previewPlansCurrent!=null) for(BuildPlan q:p.previewPlansCurrent) if(conflicts(q,b)) return false;
        }
        for(var q:c.team.data().plans) if(Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y)) return false;
        for(BuildPlan q:Pilot.waiting) if(conflicts(q,b)) return false;
        for(BuildPlan q:Pilot.held) if(conflicts(q,b)) return false;
        return Auto.board.claimed(b.block,b.tile.x,b.tile.y,"salvage")==null;
    }

    boolean eligible(Building b){
        if(!removable(b) || Neck.exposed(b.tile.x,b.tile.y,0)) return false;
        // Reclaim usable drills and emplacements outside industrial land.
        return nearby(b) || needed(b) || !(b.block instanceof Turret || b.block==Blocks.rtgGenerator ||
            b instanceof Drill.DrillBuild d && d.dominantItem!=null);
    }

    /** During deconstruction the engine swaps the wreck for a construction
     * tile. Only a former neutral building may still count as removable. */
    Building blocker(Building b){
        if(b==null) return null;
        // activeDeconstruct is still false on the first demolition tick.
        if(b instanceof ConstructBlock.ConstructBuild c && c.team==player.team() && c.prevBuild!=null)
            return c.prevBuild.find(old -> old.team==Team.derelict && c.previous==old.block &&
                c.current==old.block && (c.activeDeconstruct || needed(old) || Plan.clearing(old)));
        return b.team==Team.derelict && (removable(b) || Plan.clearing(b)) ? b : null;
    }

    /** The combat planner authorises the next short work interval. */
    Seq<Building> survey(CoreBuild core){
        if(work!=null && state.tick>work.deadline) work=null;
        district.clear();
        for(var it=planned.entries();it.hasNext;){
            var entry=it.next();
            if(entry.value<state.tick || !entry.key.isValid() || entry.key.team!=Team.derelict) it.remove();
        }
        for(Building b:core.team.data().buildings) collect(b.block,b.tile.x,b.tile.y,district);
        for(Player p:Groups.player) if(p.team()==core.team && !p.dead())
            for(BuildPlan q:p.unit().plans) if(!q.breaking && q.block!=null && Plan.owner(q)!=null)
                collect(q.block,q.x,q.y,district);
        Seq<Building> sites=new Seq<>();
        for(Building b:Team.derelict.data().buildings){
            if((needed(b) || nearby(b) || b.within(core,32*tilesize)) && eligible(b)) sites.add(b);
        }
        return sites;
    }

    boolean needed(Building b){
        return work!=null && state.tick<=work.deadline && work.ruins.contains(b,true);
    }

    /** Stay on one patch until it is open, even across survey refreshes. */
    float rank(Building b,Unit u,float lastX,float lastY){
        float lane=needed(b) ? 0 : planned.get(b,-1)>=state.tick ? 1 : nearby(b) ? 2 : 3;
        return lane*1e6f + b.dst(u) + b.dst(lastX,lastY)*2;
    }

    /** Do not let a fresh search discard a site while the crew is
     * still en route. Release it on timeout or a change of ownership. */
    boolean pending(){
        if(work==null || state.tick>work.deadline) return false;
        for(Building b:work.ruins){
            Building here=world.build(b.tile.x,b.tile.y);
            if(here==b && b.team==Team.derelict) return true;
            if(here instanceof ConstructBlock.ConstructBuild && blocker(here)==b) return true;
        }
        return false;
    }

    String inspect(Seq<BuildPlan> plans,Seq<Building> found){
        Seq<BuildPlan> seen=new Seq<>();
        for(BuildPlan p:plans){
            if(p.breaking || p.block==null || Role.busy(p.block,p.x,p.y) ||
                Auto.board.claimed(p.block,p.x,p.y,"econ")!=null) return "claimed site at "+p.x+","+p.y;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                    if(world.tile(x,y)==null || Auto.board.reserved(x,y)) return "reserved or outside at "+x+","+y;
                }
            String why=Plan.whyNot(p.block,p.x,p.y,p.rotation,seen,"econ",found);
            if(why!=null) return why;
            seen.add(p);
        }
        return null;
    }

    /** No fragment of a rejected footprint may become a demolition order. */
    boolean request(Seq<BuildPlan> plans,CoreBuild core){
        Seq<Building> found=new Seq<>();
        return core!=null && core.team==player.team() && inspect(plans,found)==null && schedule(plans,found);
    }

    boolean schedule(Seq<BuildPlan> plans,Seq<Building> found){
        if(found.any() && pending()) return true;
        remember(plans);
        if(found.isEmpty()) return false;
        work=new Clearing(found);
        return true;
    }
}
