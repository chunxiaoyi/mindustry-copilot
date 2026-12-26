package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.*;
import mindustry.world.Block;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.*;

/** Connect new water-fed steam modules to a nearby grid. Leave the existing
 * nodes and their configurations intact, adding only the new branch. */
final class StationGrid{
    static final int maxBonus=24;
    private final BuildPlan hub;
    private final Seq<BuildPlan> extra;
    private final Building source;
    private final float draw;
    private final boolean borrowed;

    private StationGrid(BuildPlan hub,Seq<BuildPlan> extra,Building source,float draw,boolean borrowed){
        this.hub=hub;
        this.extra=extra;
        this.source=source;
        this.draw=draw;
        this.borrowed=borrowed;
    }

    int bonus(){
        return borrowed?maxBonus-extra.size*4:source!=null?8:0;
    }

    private static boolean usable(Building b){
        if(b==null || !b.isValid() || !b.enabled || b.power==null || !b.block.connectedPower) return false;
        if(b.block instanceof PowerNode n){
            if(b.power.links.size>=n.maxNodes) return false;
        }else if(!(b.block instanceof PowerGenerator)) return false;
        return b.power.graph.getLastPowerProduced()>0 && !Neck.exposedRelay(b.block,b.tile.x,b.tile.y);
    }

    static Seq<Building> sources(CoreBuild core){
        return core.team.data().buildings.select(StationGrid::usable);
    }

    /** Per tick. Storage can bridge four seconds of simultaneous pumping
     * and cultivation, but never substitutes for a working supply. */
    private static boolean canStart(Building b,float draw){
        float spare=Power.spare(b);
        return spare>0 && (spare>=draw || b.power.graph.getBatteryStored()>=(draw-spare)*240f);
    }

    private static boolean reaches(BuildPlan hub,int x,int y,Block block){
        float range=((PowerNode)hub.block).laserRange*tilesize;
        float dx=hub.drawx()-x*tilesize-block.offset,dy=hub.drawy()-y*tilesize-block.offset;
        return dx*dx+dy*dy<range*range && !PowerNode.insulated(hub.x,hub.y,x,y);
    }

    /** Use the normal power router. Keep links in both directions because
     * builders can finish in either order. Avoid a costly cross-map tie. */
    private static Seq<BuildPlan> bridge(Building from,BuildPlan hub,Seq<BuildPlan> occupied){
        var plans=occupied.copy();
        int base=plans.size;
        try{ Spot.connect(from,hub,plans); }catch(CmdError no){ return null; }
        if(plans.size==base || plans.size>base+3) return null;
        var links=new Seq<BuildPlan>();
        for(int i=base;i<plans.size;i++){
            BuildPlan p=plans.get(i);
            if(Neck.exposedRelay(p.block,p.x,p.y) || !LocalIndustry.clear(p.block,p.x,p.y) ||
                Auto.board.claimed(p.block,p.x,p.y,"cmd")!=null) return null;
            if(i+1<plans.size){
                BuildPlan next=plans.get(i+1);
                p.config=Seq.with((Point2[])p.config).add(new Point2(next.x-p.x,next.y-p.y)).toArray(Point2.class);
            }
            links.add(p);
        }
        return links;
    }

    static StationGrid plan(Seq<BuildPlan> plans,Seq<Building> sources){
        BuildPlan root=plans.find(p->p.block==Blocks.powerNode);
        if(root==null) return null;
        root.config=null;
        Seq<BuildPlan> pumps=plans.select(p->p.block==Blocks.impulsePump);
        float draw=plans.sumf(p->p.block.consPower==null?0:p.block.consPower.usage);
        Seq<Building> near=sources.select(b->b.within(root.drawx(),root.drawy(),54*tilesize));
        near.sort(b->b.dst2(root.drawx(),root.drawy()));
        Building warm=near.find(b->usable(b) && canStart(b,draw));
        float light=1+Attribute.light.env()-(state.rules.lighting?state.rules.ambientLight.a:0);
        boolean sun=state.rules.solarMultiplier*light>=0.35f && Plan.available(Blocks.solarPanel)==null;
        if(!sun && warm==null) return null;
        // Prefer direct connection from the new hub when a live source
        // is within one span. Otherwise keep a compact hub near the plant.
        BuildPlan first=null;
        boolean tryDirect=warm!=null && warm.within(root.drawx(),root.drawy(),30*tilesize);
        hubs: for(int r=3;r<=9;r++){
            Slice.breathe();
            for(int i=-r;i<=r;i++) for(int j=-r;j<=r;j++){
                if(Math.max(Math.abs(i),Math.abs(j))!=r) continue;
                int x=root.x+i,y=root.y+j;
                var hub=new BuildPlan(x,y,0,Blocks.powerNodeLarge);
                boolean direct=tryDirect && reaches(hub,warm.tile.x,warm.tile.y,warm.block);
                if(!direct && first!=null) continue;
                if(!LocalIndustry.canAdd(hub.block,x,y,0,plans) || !reaches(hub,root.x,root.y,root.block) ||
                    pumps.contains(p->!reaches(hub,p.x,p.y,p.block))) continue;
                Seq<Point2> links=Seq.with(new Point2(-i,-j));
                for(BuildPlan pump:pumps) links.add(new Point2(pump.x-x,pump.y-y));
                if(direct) links.add(new Point2(warm.tile.x-x,warm.tile.y-y));
                if(links.size>((PowerNode)hub.block).maxNodes) continue;
                hub.config=links.toArray(Point2.class);
                if(direct) return new StationGrid(hub,new Seq<>(),warm,draw,true);
                first=hub;
                if(!tryDirect) break hubs;
            }
        }
        if(first==null) return null;
        var busy=plans.copy().add(first);
        var links=Seq.with((Point2[])first.config);
        if(warm!=null){
            var path=bridge(warm,first,busy);
            if(path!=null){
                BuildPlan last=path.peek();
                links.add(new Point2(last.x-first.x,last.y-first.y));
                first.config=links.toArray(Point2.class);
                return new StationGrid(first,path,warm,draw,true);
            }
        }
        if(!sun) return null;
        // A weak or unreachable grid must not carry the cold start.
        var panels=new Seq<BuildPlan>();
        for(int a=-3;a<=3 && panels.size<8;a++) for(int b=-3;b<=3 && panels.size<8;b++){
            int x=first.x+a,y=first.y+b;
            if(!LocalIndustry.canAdd(Blocks.solarPanel,x,y,0,busy) || !reaches(first,x,y,Blocks.solarPanel)) continue;
            panels.add(new BuildPlan(x,y,0,Blocks.solarPanel));
            links.add(new Point2(a,b));
        }
        if(panels.size<6 || links.size>((PowerNode)first.block).maxNodes) return null;
        first.config=links.toArray(Point2.class);
        return new StationGrid(first,panels,near.isEmpty()?null:near.first(),draw,false);
    }

    void append(Seq<BuildPlan> plans){
        plans.addAll(extra);
        plans.add(hub);
    }

    /** When the local station has come up, let the rest of the base use it.
     * No live node is reconfigured. The new branch supplies both endpoints. */
    boolean join(Building generator){
        if(source==null || !source.isValid()) return true;
        if(generator==null || generator.power==null || !Pilot.queueEmpty()) return false;
        if(source.power==null || source.power.graph==generator.power.graph) return true;
        if(!usable(source) || generator.team!=source.team ||
            generator.power.graph.getLastPowerProduced()<draw ||
            Power.spare(generator)+Power.surplus(source.power.graph)<=0) return false;
        var dest=new BuildPlan(generator.tile.x,generator.tile.y,0,generator.block);
        var path=bridge(source,dest,new Seq<>());
        if(path==null) return true;
        for(var k:Plan.cost(path).toSeq()) if(generator.team.core().items.get(k.item)<k.amount+30) return false;
        return Plan.order(path,false,"cmd","industry")==null;
    }
}
