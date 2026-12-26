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
        // A demolition placeholder occupies the same footprint as its original wreck.
        return q.breaking ? !Plan.clearing(q,b) && world.build(q.x,q.y)==world.build(b.tile.x,b.tile.y) :
            q.block!=null && Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y);
    }

    private static boolean claimed(Player p,Building b){
        if(!p.dead()){
            var queue=p.unit().plans;
            for(int i=0;i<queue.size;i++) if(conflicts(queue.get(i),b)) return true;
        }
        if(p.previewPlansCurrent!=null) for(BuildPlan q:p.previewPlansCurrent) if(conflicts(q,b)) return true;
        return false;
    }

    /** The sole exception to surveying neutral buildings as bare ground. */
    static boolean repairable(Building b){
        return b!=null && b.team==Team.derelict &&
            (b.block==Blocks.meltdown || b.block==Blocks.spectre || b.block==Blocks.foreshadow);
    }

    /** All automatic surveys use the same footprint. Live flow, payment
     * and construction must still query the real world. */
    static Building standing(Building b){
        return Auto.board.managed && b!=null && Auto.board.clearance.blocker(b)!=null ? null : b;
    }

    static boolean space(Tile t){
        return t!=null && (t.build==null ? t.block()==Blocks.air || t.block().alwaysReplace : standing(t.build)==null);
    }

    boolean removable(Building b){
        return !repairable(b) && unclaimed(b);
    }

    /** Never treat a teammate's claim as bare ground or repair it for them. */
    boolean unclaimed(Building b){
        if(b==null || b.team!=Team.derelict) return false;
        CoreBuild c=player.team().core();
        // The contents of a derelict are not a claim. The game decides
        // what can be dismantled, irrespective of ammunition or inventory.
        if(c==null || !b.isValid() || world.build(b.tile.x,b.tile.y)!=b || b.block.privileged ||
            b.block instanceof CoreBlock || b.block instanceof ConstructBlock ||
            !Build.validBreak(c.team,b.tile.x,b.tile.y)) return false;
        return noClaims(b,c.team);
    }

    /** The exact original must still be under demolition. activeDeconstruct is cleared
     * every building update, so use the saved building and the direction of work. */
    boolean continuing(Building original, ConstructBlock.ConstructBuild site){
        if(site.team!=player.team() || site.wasConstructing || site.previous!=original.block ||
            site.current!=original.block || site.prevBuild==null || !site.prevBuild.contains(original,true) ||
            original.team!=Team.derelict || repairable(original) || !site.isValid() ||
            site.tile!=original.tile || site.team.core()==null) return false;
        Player last=site.lastBuilder==null ? null : site.lastBuilder.getPlayer();
        if(last!=null && last.isAdded() && !People.ours(last)) return false;
        return noClaims(original,site.team);
    }

    private boolean noClaims(Building b, Team team){
        if(claimed(player,b)) return false;
        for(Player p:Groups.player) if(p!=player && p.team()==team && claimed(p,b)) return false;
        for(var q:team.data().plans) if(Plan.overlap(q.block,q.x,q.y,b.block,b.tile.x,b.tile.y)) return false;
        for(BuildPlan q:Pilot.waiting) if(conflicts(q,b)) return false;
        for(BuildPlan q:Pilot.held) if(conflicts(q,b)) return false;
        return Auto.board.claimed(b.block,b.tile.x,b.tile.y,"salvage")==null;
    }

    boolean eligible(Building b){
        return removable(b) && !Plan.clearing(b) && (needed(b) || !Neck.exposed(b.tile.x,b.tile.y,0));
    }

    /** During deconstruction the engine swaps the wreck for a construction
     * tile. Only a former neutral building may still count as removable. */
    Building blocker(Building b){
        if(b==null) return null;
        // activeDeconstruct is still false on the first demolition tick.
        if(b instanceof ConstructBlock.ConstructBuild c && c.team==player.team() && c.prevBuild!=null)
            return c.prevBuild.find(old -> Plan.clearing(old) && continuing(old,c));
        return removable(b) ? b : null;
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
        return inspect(plans,found,"econ");
    }

    String inspect(Seq<BuildPlan> plans,Seq<Building> found,String by){
        Seq<BuildPlan> seen=new Seq<>();
        for(BuildPlan p:plans){
            if(p.breaking || p.block==null || Role.busy(p.block,p.x,p.y) ||
                Auto.board.claimed(p.block,p.x,p.y,by)!=null) return "claimed site at "+p.x+","+p.y;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                    if(world.tile(x,y)==null || Auto.board.reserved(p.block,x,y)) return "reserved or outside at "+x+","+y;
                }
            String why=Plan.whyNot(p.block,p.x,p.y,p.rotation,seen,by,found);
            if(why!=null) return why;
            seen.add(p);
        }
        return null;
    }

    /** Only a selected order can request clearance. Replan on a later turn,
     * never queue a route with a hole or automatically reclaim its first belt. */
    boolean defer(Seq<BuildPlan> plans){
        if(!Auto.board.managed || plans.isEmpty()) return false;
        Seq<Building> found=new Seq<>();
        for(BuildPlan p:plans){
            if(p.breaking || p.block==null) continue;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                    Building b=world.build(x,y);
                    if(b==null) continue;
                    Building old=blocker(b);
                    if(old!=null) found.addUnique(old);
                    else if(b.team==Team.derelict && !(repairable(b) && b.block==p.block &&
                        b.tile.x==p.x && b.tile.y==p.y && p.isDerelictRepair() && unclaimed(b))) return true;
                }
        }
        if(found.isEmpty()) return false;
        for(BuildPlan p:plans) if(!p.breaking && p.block!=null &&
            Plan.survey(p.block,p.x,p.y,p.rotation,null)!=null) return true;
        schedule(plans,found);
        return true;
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
