package claudectl;

import arc.math.Mathf;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.production.Drill.*;
import mindustry.world.meta.*;
import static mindustry.Vars.*;

/** Ore per minute. Keep sustainable capacity separate from current production and
 * from receipts at the core. The drill warms up towards its effective speed. */
final class DrillFlow{
    static float capacity(Drill drill, Item item, int tiles, float water, float power){
        if(item==null || tiles<=0 || power<=0 || item.hardness>drill.tier) return 0;
        float boost=Print.drinks(drill,Liquids.water)<0?Mathf.clamp(water):0;
        float speed=Mathf.lerp(1f,drill.liquidBoostIntensity,boost)*Mathf.clamp(power);
        return 3600f*tiles/drill.getDrillTime(item)*speed*speed;
    }

    static float capacity(DrillBuild b){
        return capacity(b,(Drill)b.block);
    }

    static float capacity(DrillBuild b,Drill type){
        if(!b.enabled || b.dominantItem==null) return 0;
        float power=type.consPower==null?1:b.power==null?0:b.power.status;
        float water=b.liquids==null || b.liquids.get(Liquids.water)<=0?0:b.optionalEfficiency;
        return capacity(type,b.dominantItem,b.dominantItems,water,power)*b.timeScale();
    }

    /** A dedicated gravity feed. Reuse no port belonging to another fluid,
     * leave the outlet belt free and avoid expensive detours for an optional boost. */
    static Seq<BuildPlan> water(Drill drill,int x,int y,Seq<BuildPlan> reserved){
        float demand=-Print.drinks(drill,Liquids.water);
        if(demand<=0 || drill.liquidBoostIntensity<=1 || demand>((Pump)Blocks.mechanicalPump).pumpAmount*60 ||
            Plan.available(Blocks.mechanicalPump)!=null) return null;
        for(int distance=0;distance<=4;distance++) for(Point2 e:Edges.getEdges(drill.size)){
            int dir=e.x<Plan.lo(drill,0)?2:e.x>Plan.hi(drill,0)?0:e.y<Plan.lo(drill,0)?3:1;
            int dx=Geometry.d4x(dir),dy=Geometry.d4y(dir);
            Tile from=world.tile(x+e.x+distance*dx,y+e.y+distance*dy);
            if(from==null || from.floor().liquidDrop!=Liquids.water) continue;
            Seq<BuildPlan> add=new Seq<>();
            for(int i=distance;i>=0;i--){
                int a=x+e.x+i*dx,b=y+e.y+i*dy;
                Tile t=world.tile(a,b);
                Block k=i==distance?Blocks.mechanicalPump:Blocks.conduit;
                if(t==null || t.build!=null || t.drop()!=null && !t.drop().lowPriority ||
                    t.floor().attributes.get(Attribute.heat)>0 || Plan.whyNot(k,a,b,dir^2,reserved)!=null) break;
                boolean clean=true;
                for(int turn=0;turn<4;turn++){
                    int u=a+Geometry.d4x(turn),v=b+Geometry.d4y(turn);
                    if(Plan.overlap(drill,x,y,Blocks.conveyor,u,v)) continue;
                    Building other=world.build(u,v);
                    if(other!=null && other.block.hasLiquids ||
                        reserved.contains(p->p.block.hasLiquids && Plan.overlap(p.block,p.x,p.y,Blocks.conveyor,u,v))) clean=false;
                }
                if(!clean) break;
                add.add(new BuildPlan(a,b,dir^2,k));
            }
            if(add.size==distance+1) return add;
        }
        return null;
    }
}
