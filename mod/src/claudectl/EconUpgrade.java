package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Building;
import mindustry.type.*;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** Part of Econ's blueprint search. Only a standalone starter line can be
 * superseded. Mines, power plants, ammunition and shared lines stay in service. */
final class EconUpgrade{
    record Quote(Building old,Item item,float observed,float capacity,float output,
                 float watts,float seconds,ItemSeq cost){
        float gain(){ return output-capacity; }
        String report(){
            return item.name+" /min running "+Math.round(observed)+", old cap "+Math.round(capacity)+
                ", design "+Math.round(output)+", net +"+Math.round(gain())+", grid "+Math.round(watts)+
                "/s, build and startup "+Math.round(seconds)+"s, "+cost.toString().replace("\n"," ");
        }
    }

    /** Compare against what the old workshop could deliver with inputs restored.
     * A temporary blackout or an empty conveyor is not a reason to demolish. */
    static boolean pays(float old,float output,float grid,float draw,float seconds){
        return old>0 && output>=old*1.25f && output-old>=20 && draw<=Math.max(0,grid)
            && Float.isFinite(seconds) && seconds>=0 && seconds*old <= 600f*(output-old);
    }

    private static boolean dedicated(EconBooks.Line l){
        return l.into.any() && l.outof.isEmpty() && !l.ammo && !l.mixed && l.eaters.isEmpty() &&
            l.makers.size==1 && l.makers.first().n>=EconBooks.enough;
    }

    private static boolean workshop(Building b,Item item){
        return Deed.holds(b) && b.block instanceof GenericCrafter g && g.outputItems!=null &&
            g.outputItems.length==1 && g.outputItems[0].item==item &&
            (g.outputLiquids==null || g.outputLiquids.length==0) && !g.hasLiquids &&
            !g.outputsPower && b.healthf()>=0.99f;
    }

    static boolean replacement(EconBooks.Line l,float output){
        return dedicated(l) && workshop(l.makers.first().b,l.item) &&
            output>=Math.max(l.brings()*1.25f,l.brings()+20f);
    }

    static @Nullable Quote compare(Econ e,EconStep.Make step){
        if(step.item==null || step.loose || step.rate<=0 || !state.rules.schematicsAllowed) return null;
        if(!state.rules.infiniteResources) for(ItemStack s:step.cost) if(s.amount>e.free(s.item)) return null;
        float seconds=EconRate.effort(step.plans)/Math.max(0.01f,e.speed())/60f+step.delay;
        Quote best=null;
        for(EconBooks.Line l:e.books.lines){
            if(l.item!=step.item || !dedicated(l) || l==step.joinedLine()) continue;
            Building old=l.makers.first().b;
            if(!workshop(old,step.item) || !pays(l.brings(),step.rate,e.spare,step.needs,seconds)) continue;
            float observed=Math.min(l.cap(),Math.max(0,l.gives-l.over));
            Quote q=new Quote(old,step.item,observed,l.brings(),step.rate,step.needs,seconds,step.cost);
            if(best==null || q.gain()>best.gain()) best=q;
        }
        return best;
    }

    /** Compare candidates on the same planning horizon after the initial order
     * has been supplied. A larger nameplate with a slow input has no advantage. */
    static float extra(Quote q,float horizon){
        return q.gain()*Math.max(0,horizon-q.seconds)/60f;
    }

    private final Quote quote;
    private final Seq<Building> successors=new Seq<>();
    private final double laid;
    private final int before;

    EconUpgrade(Quote quote,Seq<BuildPlan> plans,CoreBuild core){
        this.quote=quote;
        before=core.items.get(quote.item);
        laid=state.tick;
        for(BuildPlan p:plans) if(p.block instanceof GenericCrafter g && g.outputItems!=null &&
            arc.util.Structs.contains(g.outputItems,s->s.item==quote.item)){
            Building b=world.build(p.x,p.y);
            if(b!=null && b.block==p.block && b.team==core.team) successors.addUnique(b);
        }
    }

    /** Re-read the real flow graph after construction. No dismantling credit
     * goes into the construction budget. A strong buffered line needs a shorter
     * observation window, never permission to sever another consumer. */
    boolean finish(EconBooks books,CoreBuild core,Board board){
        Building old=quote.old;
        if(!workshop(old,quote.item) || successors.isEmpty() || state.tick-laid>60*300) return true;
        if(!board.managed || !board.canExpand() || Role.now!=Role.ALONE || !Role.handed ||
           state.enemies>0 || !Pilot.queueEmpty() || player.dead() || player.unit().plans.size>0) return false;
        int stock=core.items.get(quote.item);
        double elapsed=(state.tick-laid)/60d;
        boolean rush=quote.output>=2*quote.capacity && stock>=2*quote.capacity;
        if(elapsed<(rush?30:75) || stock>=core.storageCapacity) return false;
        EconBooks.Line prior=books.lines.find(l->l.item==quote.item && l.makers.contains(m->m.b==old));
        if(prior==null || !dedicated(prior) || prior.brings()>quote.capacity*1.05f) return true;
        float delivered=0;
        for(EconBooks.Line l:books.lines){
            if(l==prior || l.item!=quote.item || l.mixed || l.ammo || l.into.isEmpty() ||
               l.outof.any() || l.eaters.any() || l.makers.isEmpty() ||
               l.makers.contains(m->!successors.contains(m.b,true) || !m.b.isValid() ||
                   !m.b.enabled || m.n<EconBooks.enough || m.b.efficiency<=0)) continue;
            delivered+=Math.min(l.cap(),Math.max(0,l.gives-l.over));
        }
        // Use both the new machines' recorded work and the core counter.
        // Ignore a rise due solely to the starter through the same period.
        double net=(stock-before)*60d/elapsed-quote.capacity;
        if(delivered<quote.capacity*1.2f || net<quote.capacity*1.1f) return false;
        if(old.power!=null && old.power.links.size>1 || old.proximity.contains(b->b.team!=core.team ||
            b.block instanceof mindustry.world.blocks.storage.Unloader)) return true;
        if(board.claimed(old.block,old.tile.x,old.tile.y,"econ")!=null) return false;
        String no=Deed.remove(old,"econ","retire");
        if(no==null) Auto.log("econ","retire "+old.block.name+" @ "+old.tile.x+","+old.tile.y,quote.report()+", new line "+
            Math.round(delivered)+"/min, core net after old capacity "+Math.round(net)+"/min");
        return no==null;
    }
}
