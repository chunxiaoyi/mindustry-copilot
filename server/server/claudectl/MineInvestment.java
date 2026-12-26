package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** A quote for the entire chain. A forecast grid is only valid for costing.
 * Never submit its wires until a live supply can be selected. */
record MineInvestment(Item ore,BuildPlan drill,Seq<BuildPlan> line,boolean forecast,Building grid,
                      float rate,float value,float seconds){
    boolean ready(CoreBuild core){
        return !forecast && grid!=null && grid.isValid() && grid.team==core.team &&
            grid.enabled && Power.spare(grid)>=drill.block.consPower.usage*1.15f;
    }
    static boolean funded(Seq<BuildPlan> plans){
        for(var s:Plan.cost(plans).toSeq()) if(Book.free(s.item)<s.amount) return false;
        return true;
    }

    // Shortlist dense ore, not the first mineral pixel seen from the core.
    static Tile field(CoreBuild core,Item ore,Drill drill){
        Tile best=null;
        float score=0;
        for(int i=-60;i<=60;i++){
            if((i&7)==0) Slice.breathe();
            for(int j=-60;j<=60;j++){
                Tile t=world.tile(core.tileX()+i,core.tileY()+j);
                if(t==null || t.drop()!=ore || !SiteClearance.space(t)) continue;
                int n=Plan.oreCount(drill,t.x,t.y,ore);
                float v=n/(24f+(float)Math.hypot(i,j));
                if(n<drill.size*drill.size/2 || v<=score ||
                    DefenseSafety.blocked(DefenseSafety.Use.industry,t.x,t.y) ||
                    Plan.survey(drill,t.x,t.y,0,null)!=null) continue;
                best=t;
                score=v;
            }
        }
        return best;
    }

    static MineInvestment quote(CoreBuild core,Item item,Tile near,Drill type,Seq<BuildPlan> station){
        if(type.tier<item.hardness || Plan.available(type)!=null || !Plan.pays(type,1)) return null;
        boolean electric=type.consPower!=null;
        Block belt=Plan.available(Blocks.titaniumConveyor)==null && Plan.pays(Blocks.titaniumConveyor,30)
            ? Blocks.titaniumConveyor : Blocks.conveyor;
        try{
            // Compare one large drill with enough conventional drills to cover the same patch.
            Plan.Mine m=Plan.mine(item,type,belt,electric?1:4,near.x,near.y,7,
                core.tileX(),core.tileY(),electric?station:null);
            var plans=m.route.plans.copy().addAll(m.belt).addAll(m.drills);
            if(!EconStep.Mine.compact(plans,new Point2(core.tileX(),core.tileY()))) return null;
            var drill=m.drills.first();
            float capacity=EconBooks.carries(belt);
            for(var p:m.route.plans) capacity=Math.min(capacity,EconBooks.carries(p.block));
            float rate=DrillFlow.capacity(type,item,m.ore,0,1);
            if(electric && rate<capacity){
                var wet=DrillFlow.water(type,drill.x,drill.y,plans);
                if(wet!=null && funded(plans.copy().addAll(wet)) &&
                    (station==null || !wet.contains(a->station.contains(b->Plan.overlap(a.block,a.x,a.y,b.block,b.x,b.y))))){
                    plans.addAll(wet);
                    rate=DrillFlow.capacity(type,item,m.ore,1,1);
                }
            }
            boolean future=false;
            Building source=null;
            if(electric){
                float load=type.consPower.usage*1.15f;
                source=StationGrid.sources(core).select(b->Power.spare(b)>=load).min(b->b.dst2(drill.tile()));
                BuildPlan plug;
                if(source!=null){
                    plug=new BuildPlan(source.tileX(),source.tileY(),source.rotation,source.block);
                }else{
                    if(station==null || station.sumf(p->EconRate.of(p.block,1,null,0,false).power)<load*60) return null;
                    future=true;
                    plug=station.find(p->p.block==Blocks.steamGenerator);
                    if(plug==null) return null;
                    plans.addAll(station);
                }
                int start=plans.size;
                Spot.connect(plug,drill,plans);
                for(int k=start;k<plans.size;k++){
                    BuildPlan p=plans.get(k);
                    if(Neck.exposedRelay(p.block,p.x,p.y) || !(p.config instanceof Point2[] links)) return null;
                    for(Point2 delta:links) if(PowerNode.insulated(p.x,p.y,p.x+delta.x,p.y+delta.y)) return null;
                    if(k+1<plans.size){
                        var q=plans.get(k+1);
                        p.config=Seq.with(links).add(new Point2(q.x-p.x,q.y-p.y)).toArray(Point2.class);
                    }
                }
            }
            if(!funded(plans) || Gives.meets(plans,true)!=null) return null;
            rate=Math.min(rate,capacity);
            var pilot=Seat.player.unit();
            float speed=pilot.type.buildSpeed*state.rules.buildSpeed(core.team);
            float build=EconRate.effort(plans)/Math.max(.01f,speed);
            float seconds=(build+pilot.dst(near)/Math.max(.01f,pilot.speed()))/60f+
                (future?20:0)+m.route.length*.25f;
            float minutes=Book.horizon;
            if(state.rules.waves && state.rules.winWave>0 && state.rules.waveTimer)
                minutes=Math.min(minutes,(state.wavetime+Math.max(0,state.rules.winWave-state.wave)*state.rules.waveSpacing)/3600f);
            float worth=Math.min(core.storageCapacity-core.items.get(item),rate*Math.max(0,minutes-seconds/60f))
                *Book.price(item)-Book.value(Plan.cost(plans));
            return new MineInvestment(item,drill,plans,future,source,rate,worth,seconds);
        }catch(CmdError unavailable){
            return null;
        }
    }
}
