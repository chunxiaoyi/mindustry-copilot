package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.type.Item;
import mindustry.entities.units.BuildPlan;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;

import static mindustry.Vars.*;

/** One soft approach for an unfed battery's first factory. No construction
 * right, material charge or change of ownership. WorkOrders remains the only
 * hard reservation once the planner chooses a complete site and route. */
final class IntakeReserve{
    static final boolean enabled=Boolean.parseBoolean(System.getProperty("claudectl.factoryAccess","true"));
    private CoreHub.Intake edge;
    private Item item;
    private final IntSet lane=new IntSet();
    private double expires=-1;
    private final IntSet site=new IntSet();
    private Item waiting;
    private float power;
    private double until=-1,ready=-1;
    private double waitingSince;

    void delay(Item product){
        // Only the delay issued in the same decision as this grid shortfall
        // can be woken by power. A subsequent route failure supersedes it.
        if(waiting==product && state.tick!=waitingSince) clearSite();
    }

    // A single affordable layout, awaiting its grid. Keep an advisory
    // footprint only, never direct it to Pilot or book its materials.
    void pending(EconStep.Make make){
        if(!enabled || !Auto.board.managed || !Role.handed || Role.now!=Role.ALONE ||
            make.item==null || make.needs<=1 || make.plans.isEmpty() ||
            !Auto.board.supply.goals.contains(g->g.item()==make.item) ||
            Auto.board.works.has(make.item) || waiting!=null && waiting!=make.item && state.tick<=until) return;
        clearSite();
        for(var p:make.plans){
            if(p.breaking || p.block==null) continue;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                    site.add(Point2.pack(x,y));
        }
        waiting=make.item;
        waitingSince=state.tick;
        power=make.needs;
        until=state.tick+3600;
    }

    void clearSite(){
        site.clear();
        waiting=null;
        until=ready=-1;
    }

    boolean overlaps(Item product,Seq<BuildPlan> plans){
        if(!enabled || !Auto.board.managed || !Role.handed || Role.now!=Role.ALONE ||
            (edge==null || product==item || state.tick>expires) &&
            (waiting==null || product==waiting || state.tick>until)) return false;
        for(var p:plans){
            if(p.breaking || p.block==null) continue;
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                    if(avoids(product,x,y)) return true;
        }
        return false;
    }

    // A generator may start between two surveys. Wake only the power
    // wait, once. Econ rechecks the actual grid, route, control and budget.
    void watch(CoreBuild core,SupplyPlan supply){
        if(waiting==null || core==null) return;
        var s=supply.get(waiting);
        if(state.tick>until || !Role.handed || Role.now!=Role.ALONE || !Auto.board.managed ||
            Auto.board.works.has(waiting) || !supply.goals.contains(g->g.item()==waiting)){
            clearSite();
            return;
        }
        if(ready>=0) return;
        // Use the same principal grid criterion and per-second units as
        // Econ.learn. A small disconnected source cannot wake a larger grid.
        mindustry.world.blocks.power.PowerGraph main=null;
        float best=1;
        for(var b:core.team.data().buildings){
            if(!(b.block instanceof PowerGenerator) || b.power==null || !b.isValid() || b.power.graph==main) continue;
            var graph=b.power.graph;
            float made=EconSite.made(graph);
            if(made>best){
                main=graph;
                best=made;
            }
        }
        if(main==null || !(EconSite.spare(main)>=power)) return;
        ready=state.tick;
        if(s.retry>state.tick) s.retry=state.tick;
        if(SupplyPlan.trace) Auto.log("industry","power ready",waiting.name+" recheck "+(int)power+"/s");
    }

    // Revisit the selected site for one short opportunity after a power
    // change. Immediate stockouts and recovery still use the normal priorities.
    float boost(SupplyPlan.Goal g){
        return g.item()==waiting && ready>=0 && state.tick>=ready && state.tick-ready<1200 ? 42 : 0;
    }

    boolean deferOptional(Seq<BuildPlan> plans){
        return ready>=0 && state.tick>=ready && state.tick-ready<1200 && overlaps(null,plans);
    }

    void reset(){
        clearSite();
        clearLane();
    }

    void clearLane(){
        edge=null;
        item=null;
        lane.clear();
        expires=-1;
    }

    boolean avoids(Item other,int x,int y){
        if(!enabled || !Auto.board.managed || !Role.handed || Role.now!=Role.ALONE) return false;
        int cell=Point2.pack(x,y);
        // A prerequisite power station is only scored against this preference.
        return edge!=null && other!=item && state.tick<=expires && lane.contains(cell) ||
            waiting!=null && other!=waiting && state.tick<=until && site.contains(cell);
    }

    String status(){
        return edge==null?"none":item.name+"@"+edge.x()+","+edge.y();
    }

    void update(CoreBuild core,Item product){
        if(!enabled || !CoreHub.on || !Auto.board.managed || !Role.handed || Role.now!=Role.ALONE ||
            !state.rules.schematicsAllowed || product==null || Auto.board.works.has(product)){
            clearLane();
            return;
        }
        // Keep a usable corridor through several surveys. Reject a two-tile
        // pocket and any path hugging another receiver or a foreign outlet.
        if(edge!=null && item==product && edge.live(core,product) && inspect(edge,product,false)>=0){
            expires=state.tick+360;
            return;
        }
        clearLane();
        int best=-1;
        for(var option:CoreHub.intakes(core,product,null)){
            int score=inspect(option,product,false);
            if(score>best){
                edge=option;
                best=score;
            }
        }
        if(edge==null) return;
        inspect(edge,product,true);
        item=product;
        expires=state.tick+360;
    }

    private int inspect(CoreHub.Intake port,Item product,boolean save){
        int x=port.x(),y=port.y();
        int dx=Point2.x(port.approach())-x,dy=Point2.y(port.approach())-y;
        int dir=Math.abs(dx)==1 ? (dx>0?2:0) : (dy>0?3:1);
        int score=0;
        if(save) lane.add(port.key());
        // Check a short straight run across the warehouse strip. A later
        // road search still has to prove the path from the factory output.
        for(int n=1;n<=4;n++){
            x+=dx;
            y+=dy;
            if(!CoreHub.open(x,y,dir,null,product,null)) return -1;
            for(int k=0;k<4;k++)
                if(world.build(x+Geometry.d4x(k),y+Geometry.d4y(k)) instanceof StorageBuild) return -1;
            if(save) lane.add(Point2.pack(x,y));
            if(world.tile(x,y).drop()==null) score++;
        }
        return score;
    }
}
