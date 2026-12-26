package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.production.Drill.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.storage.StorageBlock.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Give an overflowing mine a second, independently connected exit. A live
 * belt cannot be replaced in place without losing its load. The old line
 * stays in service, including while testing and after a failed handover. */
final class LineUpgrade{
    private static final String by="line-upgrade", key="relief";
    private record Route(DrillBuild drill,Item item,Seq<ConveyorBuild> old,Seq<BuildPlan> lane){}
    private Route job;
    private double next,deadline;
    private boolean joined;
    private float tip;
    private int stock,cursor;

    void reset(){
        job=null;
        next=0;
        cursor=0;
    }

    private static boolean store(Building b,CoreBuild core){
        if(CoreHub.on) return CoreHub.store(core,b);
        return b==core || b instanceof StorageBuild s && s.linkedCore==core;
    }

    private static boolean untouched(Building b){
        return Deed.holds(b) && b.enabled && !Role.busy(b.block,b.tile.x,b.tile.y) &&
            Auto.board.claimed(b.block,b.tile.x,b.tile.y,by)==null;
    }

    /** Reject other inbound belts, including empty ones, and unfamiliar
     * adjacent handling equipment. Parallel belts are fine. */
    private static boolean exclusive(int x,int y,Building source,Building sink){
        for(int i=0;i<4;i++){
            Building b=world.build(x+Geometry.d4x(i),y+Geometry.d4y(i));
            // Junctions and sorters output items even without a local inventory.
            if(b==null || b==source || b==sink || !(b.block.hasItems || b.block.outputsItems())) continue;
            if(b instanceof ConveyorBuild && b.rotation!=(i+2)%4) continue;
            return false;
        }
        return true;
    }

    private static boolean clean(ConveyorBuild b,Item ore){
        return untouched(b) && b.items.total()==b.items.get(ore);
    }

    private static boolean single(DrillBuild d,Building head,Building relief){
        for(Building b:d.proximity) if(b!=head && b!=relief && (b.block.hasItems || b.block.outputsItems())) return false;
        return true;
    }

    private static float potential(DrillBuild d){
        // A full output buffer stops work, including optional coolant
        // consumption. Check the actual reserves instead of that idle frame.
        float perSecond=-Print.drinks(d.block,Liquids.water);
        if(d.items.total()>=d.block.itemCapacity && d.liquids!=null &&
            perSecond>0 && d.liquids.get(Liquids.water)>=perSecond){
            float power=d.block.consPower==null?1:d.power==null?0:d.power.status;
            return DrillFlow.capacity((Drill)d.block,d.dominantItem,d.dominantItems,1,power)*d.timeScale();
        }
        return DrillFlow.capacity(d);
    }

    /** Check the whole chain in both directions. A path found by tracing one
     * input of a shared trunk does not imply exclusive ownership. */
    private static Seq<ConveyorBuild> overloaded(DrillBuild d,CoreBuild core){
        if(!untouched(d) || d.items.total()!=d.items.get(d.dominantItem) || d.items.total()<2) return null;
        var head=d.proximity.find(b->b instanceof ConveyorBuild);
        if(head==null || !single(d,head,null)) return null;
        var line=new Seq<ConveyorBuild>();
        float limit=Float.MAX_VALUE;
        Building prev=d,b=head;
        while(b instanceof ConveyorBuild c){
            if(line.size>=64 || (b.block!=Blocks.conveyor && b.block!=Blocks.titaniumConveyor) ||
                !clean(c,d.dominantItem) || !exclusive(b.tile.x,b.tile.y,prev,c.next)) return null;
            limit=Math.min(limit,Track.speed(c.block)*c.timeScale());
            line.add(c);
            prev=c;
            b=c.next;
        }
        if(!store(b,core) || line.size<2 || limit>=Track.speed(Blocks.titaniumConveyor) ||
            potential(d)<limit*60f*1.1f || !line.contains(c->c.len>=2)) return null;
        return line;
    }

    private static boolean affordable(Seq<BuildPlan> plans){
        for(ItemStack cost:Plan.cost(plans).toSeq())
            if(Book.free(cost.item)<cost.amount+(cost.item==Items.titanium?150:0)) return false;
        return true;
    }

    private static boolean clear(BuildPlan p){
        var t=p.tile();
        return t.block()==Blocks.air && t.overlay().itemDrop==null && t.floor().attributes.get(Attribute.heat)<=0 &&
            !Role.busy(p.block,p.x,p.y) && Auto.board.claimed(p.block,p.x,p.y,by)==null &&
            (!CoreHub.on || !Auto.board.reserved(p.x,p.y)) && !DefenseSafety.blocked(DefenseSafety.Use.supply,p.x,p.y);
    }

    private static Building front(BuildPlan p){
        return world.build(p.x+Geometry.d4x(p.rotation),p.y+Geometry.d4y(p.rotation));
    }

    private static boolean wanted(CoreBuild core,Item item){
        int target=Auto.board.shortOf==item?Auto.board.target:0;
        return core.items.get(item)<Math.max(target,Math.max(Book.floor(item),core.storageCapacity/4));
    }

    boolean begin(CoreBuild core){
        if(job!=null || state.tick<next || !Role.handed || !Auto.board.managed || !Auto.board.canExpand() ||
            !Pilot.queueEmpty() || player.dead() || !player.unit().canBuild() ||
            Auto.board.clearance.pending() || Plan.available(Blocks.titaniumConveyor)!=null ||
            Book.free(Items.titanium)<=150) return false;
        next=state.tick+240;
        // One full map search per pass. An inaccessible mine must not
        // indefinitely starve another, accessible one.
        var base=core.team.data().buildings;
        for(int n=0;n<base.size;n++){
            if(cursor>=base.size) cursor=0;
            Building b=base.get(cursor++);
            if(!(b instanceof DrillBuild d) || d.dominantItem==null || !wanted(core,d.dominantItem)) continue;
            Item ore=d.dominantItem;
            if(Auto.board.recovery.waiting(ore)) continue;
            var old=overloaded(d,core);
            if(old==null || Auto.board.supply.keepIntakes(core,ore)) continue;
            try{
                Grid g=new Grid();
                var src=Ends.source(g,ore,new int[]{d.tile.x,d.tile.y},false);
                var dst=Ends.sink(g,ore,null,true);
                if(CoreHub.on){
                    var open=CoreHub.intakes(core,ore,null);
                    dst.ends.removeAll(e->!open.contains(p->p.x()==e.x && p.y()==e.y && p.direction()==e.d));
                    if(dst.ends.isEmpty()) return false;
                }
                var l=Track.find(g,src,dst,Blocks.titaniumConveyor);
                // Track returns plans from the receiving end backwards.
                var lane=l.plans;
                if(lane.size<2 || lane.size>old.size+3 || l.bridges!=0 || l.drivers!=0 ||
                    !store(front(lane.first()),core) || !affordable(lane)) return false;
                boolean safe=true;
                for(BuildPlan p:lane){
                    if(p.block!=Blocks.titaniumConveyor || !clear(p) ||
                        !exclusive(p.x,p.y,p==lane.peek()?d:null,p==lane.first()?front(p):null)){
                        safe=false;
                        break;
                    }
                }
                if(!safe || Gives.meets(lane,true)!=null) return false;
                var body=lane.copy();
                body.pop();
                if(Plan.order(body,false,by,key)!=null) return false;
                job=new Route(d,ore,old,lane);
                joined=false;
                deadline=state.tick+3600;
                Auto.log(by,"relieve "+ore.name,"downstream first, "+lane.size+" tiles");
                return true;
            }catch(CmdError unavailable){
                // No extra intake, free route, or safe destination here.
                return false;
            }
        }
        return false;
    }

    private boolean original(CoreBuild core){
        DrillBuild d=job.drill;
        var old=job.old;
        if(!untouched(d) || d.dominantItem!=job.item ||
            !single(d,old.first(),joined?job.lane.peek().tile().build:null)) return false;
        Building prev=d;
        for(int i=0;i<old.size;i++){
            var c=old.get(i);
            if(!clean(c,job.item) || !exclusive(c.tile.x,c.tile.y,prev,c.next) ||
                !(i+1==old.size?store(c.next,core):c.next==old.get(i+1))) return false;
            prev=c;
        }
        return true;
    }

    private boolean verified(CoreBuild core){
        var lane=job.lane;
        Building sink=front(lane.first());
        if(!store(sink,core)) return false;
        for(int i=0;i<lane.size-(joined?0:1);i++){
            var p=lane.get(i);
            Building src=p==lane.peek()?job.drill:lane.get(i+1).tile().build;
            if(!(p.tile().build instanceof ConveyorBuild c) || !Deed.holds(c,by) ||
                c.block!=p.block || c.rotation!=p.rotation || c.next!=sink || !clean(c,job.item) ||
                !exclusive(p.x,p.y,src,sink)) return false;
            sink=c;
        }
        return true;
    }

    private boolean abort(CoreBuild core,String why){
        Plan.retract(by,key);
        // Only a disconnected, still empty and independently re-verified
        // spur can be reclaimed. Never queue a cut after opening the intake.
        boolean cleanup=false;
        if(!joined && Role.handed && Role.now==Role.ALONE && Auto.board.managed && !player.dead() &&
            Pilot.queueEmpty() && job.lane.peek().tile().build==null && verified(core) &&
            !job.lane.contains(p->p.tile().build instanceof ConveyorBuild c && c.len>0)){
            for(int i=0;i<job.lane.size-1;i++){
                if(Deed.remove(job.lane.get(i).tile().build,by,key)!=null) break;
                cleanup=true;
            }
        }
        Auto.log(by,"kept original "+job.item.name,why);
        job=null;
        next=state.tick+900;
        return cleanup;
    }

    /** Run even when other jobs are waiting. Only report actual new orders. */
    boolean resume(CoreBuild core){
        if(job==null) return false;
        if(state.tick>deadline || !Role.handed || !Auto.board.managed || Role.now!=Role.ALONE || !original(core))
            return abort(core,"timeout, takeover or changed supply");
        if(!Pilot.queueEmpty() || player.dead() || !player.unit().canBuild()) return false;
        if(!verified(core)) return abort(core,"incomplete or changed bypass");
        if(!joined){
            var p=job.lane.peek();
            var head=Seq.with(p);
            if(!Auto.board.canExpand() || Auto.board.recovery.waiting(job.item) ||
                !wanted(core,job.item) || overloaded(job.drill,core)==null || !clear(p) ||
                !exclusive(p.x,p.y,job.drill,front(p)) || !affordable(head) || Gives.meets(head,true)!=null ||
                Plan.order(head,false,by,key)!=null) return abort(core,"no safe intake");
            joined=true;
            tip=-1;
            deadline=state.tick+1800;
            return true;
        }
        // Stock can rise on the old belt alone. Also require the leading
        // packet to leave the new terminal in the same sample interval.
        var last=(ConveyorBuild)job.lane.first().tile().build;
        float pos=last.len==0?-1:last.ys[last.len-1];
        int amount=core.items.get(job.item);
        if(pos<tip && amount>stock){
            Auto.log(by,"relief carrying "+job.item.name,"terminal discharged and stock rising, original kept live");
            job=null;
            next=state.tick+240;
        }
        tip=pos;
        stock=amount;
        return false;
    }

    boolean pending(){return job!=null;}
}
