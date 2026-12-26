package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.ItemBridge.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** A second sender directly into an existing terminal. Never redirect an old
 * link or merge at an intermediate sender. Rates are per game minute. */
final class BridgeIntake{
    private static final ItemBridge bridge = (ItemBridge)Blocks.phaseConveyor;
    final Econ.Ends ends = new Econ.Ends();
    private final IntMap<Lane> choices = new IntMap<>();

    record Lane(ItemBridgeBuild dock, ItemBridgeBuild old, Building sink, int x, int y){
        BuildPlan plan(){
            return new BuildPlan(x,y,0,bridge,new Point2(dock.tileX()-x,dock.tileY()-y));
        }

        /** A powered sender sends once per transportTime. A terminal dumps once
         * per tick. Reserve an entire old sender even if it is presently idle. */
        float room(){
            float send = EconBooks.carries(bridge);
            return Math.min(send,3600f * Math.min(1f,dock.timeScale()) - send * Math.max(1f,old.timeScale()));
        }

        boolean conflict(BuildPlan p){
            if(p.breaking) return p.x==x && p.y==y || p.tile()!=null &&
                (p.tile().build==sink || p.tile().build==dock || p.tile().build==old);
            if(p.block==null) return false;
            if(Plan.overlap(bridge,x,y,p.block,p.x,p.y)) return true;
            if(p.block!=bridge) return false;
            int to = p.config instanceof Point2 off ? Point2.pack(p.x+off.x,p.y+off.y) :
                p.config instanceof Integer absolute ? absolute : -1;
            return to==dock.pos() || to==Point2.pack(x,y);
        }

        boolean busy(){
            if(Pilot.waiting.contains(this::conflict) || Pilot.held.contains(this::conflict)) return true;
            for(var group : Pilot.last) if(group.join.contains(this::conflict)) return true;
            for(Unit u : dock.team.data().units) for(BuildPlan p : u.plans) if(conflict(p)) return true;
            for(Board.Need n : Auto.board.all(Board.Kind.BUILD)) if(n.plans.contains(this::conflict)) return true;
            return false;
        }

        boolean open(){
            if(world.tile(x,y)==null || world.tile(x,y).block()!=Blocks.air || !bridge.positionsValid(x,y,dock.tileX(),dock.tileY()) ||
                Auto.board.reserved(x,y) || CoreSide.holds(x,y) || Depot.holds(x,y) || Role.busy(bridge,x,y)) return false;
            // Placing a phase bridge can turn the last unconfigured bridge
            // towards it. An unrelated end is never ours to reconfigure.
            var last=bridge.lastBuild;
            if(last!=null && last!=dock && last.isValid() && world.build(last.pos())==last && last.link==-1 &&
                bridge.positionsValid(x,y,last.tileX(),last.tileY())) return false;
            for(Point2 d : Geometry.d4){
                var b=world.build(x+d.x,y+d.y);
                if(b!=null && (b.block.outputsItems() || b.block.acceptsItems || b.block.hasItems)) return false;
            }
            return Plan.whyNot(bridge,x,y,0,null,"econ")==null;
        }
    }

    private static boolean owned(ItemBridgeBuild b,Item item){
        return b!=null && b.isValid() && b.block==bridge && b.enabled && Deed.holds(b) &&
            b.items.get(item)==b.items.total() && !Role.busy(bridge,b.tileX(),b.tileY());
    }

    private static boolean live(Econ e,Item item,Lane l){
        CoreBuild c=player.team().core();
        var dock=l.dock;
        var old=l.old;
        if(!CoreHub.on || !Auto.board.managed || !CoreHub.store(c,l.sink) || !owned(dock,item) || !owned(old,item) ||
            dock.link!=-1 || dock.incoming.size!=1 || dock.incoming.first()!=old.pos() || old.link!=dock.pos() ||
            !bridge.linkValid(old.tile,dock.tile) || !dock.proximity.contains(l.sink,true) || !dock.canDump(l.sink,item) ||
            !l.sink.acceptItem(dock,item) || c.items.get(item)>=c.storageCapacity ||
            e.main()==null || old.power.graph!=e.main() || dock.power.graph!=e.main() ||
            old.power.status<.99f || old.warmup<.9f || old.timeScale()>1f || dock.timeScale()<1f ||
            !(old.wasMoved || old.moved || old.items.has(item)) ||
            Auto.board.reserved(dock.tileX(),dock.tileY()) || !funded(e)) return false;
        for(Building b : dock.proximity) if(b!=l.sink &&
            (b.block.outputsItems() || b.block.acceptsItems || b.block.hasItems)) return false;
        return true;
    }

    private static boolean funded(Econ e){
        if(Plan.available(bridge)!=null || e.main()==null || EconSite.spare(e.main()) < bridge.consPower.usage*60f) return false;
        if(!state.rules.infiniteResources) for(var s : bridge.requirements)
            if(e.free(s.item)<Math.round(s.amount*state.rules.buildCostMultiplier)) return false;
        return true;
    }

    static BridgeIntake find(Econ e,Item item,Conveyor belt){
        if(!CoreHub.on || !Auto.board.managed || item==null || !funded(e)) return null;
        CoreBuild c=player.team().core();
        var result=new BridgeIntake();
        EconFlow flow=e.books.flow;
        for(Building sink : CoreHub.stores(c)) for(Building b : sink.proximity){
            if(!(b instanceof ItemBridgeBuild dock) || dock.block!=bridge || dock.incoming.size!=1 ||
                !(world.build(dock.incoming.first()) instanceof ItemBridgeBuild old)) continue;
            var base=new Lane(dock,old,sink,0,0);
            if(!live(e,item,base)) continue;
            if(flow==null) flow=new EconFlow(null,null);
            var node=flow.at(dock.tileX(),dock.tileY());
            if(node==null || node.build!=dock || node.link!=-1 || node.items!=EconFlow.bit(item) ||
                node.incoming==null || node.incoming.size!=1 || node.incoming.first().build!=old) continue;
            float room=Math.min(EconBooks.carries(belt),base.room());
            if(!(room>0)) continue;
            for(int d=0;d<4;d++){
                int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
                // Incoming bridges disable dumping on their side of the dock.
                if(world.build(dock.tileX()-dx,dock.tileY()-dy)==sink) continue;
                for(int dist=3;dist<=bridge.range;dist++){
                    int x=dock.tileX()-dx*dist,y=dock.tileY()-dy*dist;
                    int key=Point2.pack(x,y);
                    if(!e.ground.in(x,y) || !e.ground.free[x+y*e.ground.w] || result.choices.containsKey(key)) continue;
                    var lane=new Lane(dock,old,sink,x,y);
                    if(!lane.open() || lane.busy()) continue;
                    result.choices.put(key,lane);
                    result.ends.add(x,y,d,room);
                }
            }
        }
        return result.choices.isEmpty() ? null : result;
    }

    /** Road arrives with its normal final belt pointing at the dock. Replace
     * just that proposed tile, never a blueprint port or a standing belt. */
    Lane connect(Seq<BuildPlan> path){
        if(path.isEmpty()) return null;
        var last=path.peek();
        var l=choices.get(Point2.pack(last.x,last.y));
        if(l==null || !(last.block instanceof Conveyor)) return null;
        path.set(path.size-1,l.plan());
        return l;
    }

    /** Check the current graph including all new plans, not the survey from
     * which the quote was made. A changed warehouse or new third link vetoes. */
    static boolean valid(EconStep step){
        if(!(step instanceof EconStep.Make m) || m.terminal==null) return true;
        var l=m.terminal;
        if(!live(m.e,m.item,l) || !l.open() || l.busy() || m.rate>l.room() || m.needs>EconSite.spare(m.e.main())) return false;
        var f=new EconFlow(m.plans,null);
        var end=f.at(l.dock.tileX(),l.dock.tileY());
        var added=f.at(l.x,l.y);
        long bit=EconFlow.bit(m.item);
        if(end==null || end.build!=l.dock || end.link!=-1 || end.items!=bit ||
            end.incoming==null || end.incoming.size!=2 || added==null || !added.fresh ||
            added.block!=bridge || added.link!=l.dock.pos() || added.items!=bit || added.from.size!=1 || !added.from.first().fresh ||
            !end.incoming.contains(n->n.build==l.old && n.items==bit)) return false;
        for(var n:f.near(end)) if(n.build!=l.sink && (n.block.acceptsItems || n.block.outputsItems() || n.block.hasItems)) return false;
        return true;
    }
}
