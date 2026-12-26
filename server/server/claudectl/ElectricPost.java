package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;

/** A supplemental anti-surface post on a proven nearby grid. No existing
 * battery, ammunition line or node configuration is removed. */
final class ElectricPost{
    private final ObjectMap<PowerGraph,Double> since=new ObjectMap<>();
    private final ObjectSet<PowerGraph> seen=new ObjectSet<>();
    private double next;

    void reset(){ since.clear(); seen.clear(); next=0; }

    void observe(CoreBuild core){
        if(state.tick<next) return;
        if(state.tick>next+180) since.clear();
        next=state.tick+60;
        seen.clear();
        for(var b:core.team.data().buildings){
            if(!(b.block instanceof PowerNode) || b.power==null || !b.enabled) continue;
            PowerGraph grid=b.power.graph;
            if(!seen.add(grid)) continue;
            if(Power.surplus(grid)<Blocks.lancer.consPower.usage*1.5f) since.remove(grid);
            else if(!since.containsKey(grid)) since.put(grid,(double)state.tick);
        }
        var keys=since.keys();
        while(keys.hasNext) if(!seen.contains(keys.next())) keys.remove();
    }

    private boolean supplied(CoreBuild core,Tile tile){
        var links=new Seq<PowerGraph>();
        PowerNode.getNodeLinks(tile,Blocks.lancer,core.team,b->{
            if(b.enabled && b.power!=null) links.addUnique(b.power.graph);
        });
        if(links.size!=1) return false;
        var grid=links.first();
        Double start=since.get(grid);
        return start!=null && state.tick-start>=300 && Power.surplus(grid)>=Blocks.lancer.consPower.usage*1.5f;
    }

    private static boolean fit(Block block,int x,int y,Seq<BuildPlan> plans){
        if(WallContinuity.reserved(block,x,y) || Plan.survey(block,x,y,0,plans)!=null) return false;
        for(int i=Plan.lo(block,x);i<=Plan.hi(block,x);i++) for(int j=Plan.lo(block,y);j<=Plan.hi(block,y);j++){
            Tile t=world.tile(i,j);
            if(!SiteClearance.space(t) || AuraSite.rich(t) || t.drop()!=null && !t.drop().lowPriority ||
               block==Blocks.battery && DefenseSafety.blocked(DefenseSafety.Use.relay,i,j)) return false;
        }
        plans.add(new BuildPlan(x,y,0,block));
        return true;
    }

    Seq<BuildPlan> plan(CoreBuild core,Tile target,Seq<Turret.TurretBuild> guns){
        var gun=(Turret)Blocks.lancer;
        if(since.isEmpty() || !Plan.pays(gun,2) || Plan.available(gun)!=null ||
            guns.contains(g->g.block==gun && g.within(target,gun.range))) return null;
        var at=Solo.bankSpot(gun,core,new Seq<>(),target,false,0);
        if(at==null || !supplied(core,at)) return null;
        int dir=new Neck.Bearing(target.x-at.x,target.y-at.y).direction();
        int dx=Geometry.d4x(dir),dy=Geometry.d4y(dir);
        var plans=new Seq<BuildPlan>();
        if(!fit(WallContinuity.largeWall(core),at.x+2*dx,at.y+2*dy,plans)) return null;
        // Contact with the rear edge connects the buffer even if the gun
        // consumes the last link. Never build a relay on the water side.
        int x=at.x+(dx<0?2:-dx),y=at.y+(dy<0?2:-dy);
        if(!fit(Blocks.battery,x,y,plans) || !fit(gun,at.x,at.y,plans)) return null;
        for(var s:Plan.cost(plans).toSeq()) if(core.items.get(s.item)<s.amount*1.5f) return null;
        return Gives.meets(plans,true)==null ? plans : null;
    }
}
