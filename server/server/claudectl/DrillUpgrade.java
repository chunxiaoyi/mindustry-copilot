package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.production.Drill.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/** Improve a producing mine without changing its delivery line. Only the
 * particular owned drills in a replacement are vacant in its forecast. */
final class DrillUpgrade{
    private record Change(Item ore, Seq<Building> old, Seq<BuildPlan> backup,
                          Seq<Building> exits, Seq<BuildPlan> plans, float gain){}
    private Change pending;
    private double next;
    private int cursor;

    void reset(){
        pending=null;
        next=0;
        cursor=0;
    }

    private static boolean free(BuildPlan p){
        return !Role.busy(p.block,p.x,p.y) && Auto.board.claimed(p.block,p.x,p.y,"drills")==null &&
            !Neck.exposed(p.x,p.y,0);
    }

    private static boolean vacant(BuildPlan p,Seq<Building> allowed){
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                Tile t=world.tile(x,y);
                if(t==null || (t.build==null ? t.block()!=Blocks.air && !t.block().alwaysReplace :
                    allowed==null || !allowed.contains(t.build,true))) return false;
            }
        return true;
    }

    static boolean eligible(DrillBuild b){
        return b.isValid() && b.enabled && b.dominantItem!=null && Deed.holds(b) &&
            b.healthf()>=0.99f && !Role.busy(b.block,b.tile.x,b.tile.y) &&
            Auto.board.claimed(b.block,b.tile.x,b.tile.y,"drills")==null;
    }

    private static boolean funded(Seq<BuildPlan> plans){
        for(var cost:Plan.cost(plans).toSeq()) if(Book.free(cost.item)<cost.amount) return false;
        return true;
    }

    private static boolean powered(BuildPlan p){
        if(p.block.consPower==null) return true;
        float need=p.block.consPower.usage*1.25f;
        Seq<Building> nodes=new Seq<>();
        PowerNode.getNodeLinks(p.tile(),p.block,player.team(),nodes::add);
        for(Point2 e:Edges.getEdges(p.block.size)){
            Building b=world.build(p.x+e.x,p.y+e.y);
            if(b!=null && b.team==player.team() && b.power!=null && (!b.block.consumesPower || b.block.outputsPower))
                nodes.addUnique(b);
        }
        return nodes.contains(b->Power.spare(b)>=need);
    }

    // Keep exits on one homogeneous core-bound belt. A larger footprint
    // must not turn an unrelated passing belt into an extra drill outlet.
    private static boolean outlets(BuildPlan p,Seq<Building> exits){
        for(Building b:exits) if(!b.isValid() || !b.enabled || !CoreSide.touches(b,p.block,p.x,p.y)) return false;
        for(Point2 e:Edges.getEdges(p.block.size)){
            Building b=world.build(p.x+e.x,p.y+e.y);
            if(b==null || exits.contains(b,true)) continue;
            if(b instanceof DrillBuild && b.team==player.team()) continue;
            if(Flow.moves(b.block) || b.block.hasLiquids) return false;
        }
        return exits.any();
    }

    private static boolean intact(CoreBuild core,Seq<Building> exits){
        IntSet seen=new IntSet();
        for(Building b:exits){
            seen.clear();
            while(b instanceof ConveyorBuild && b.team==core.team && b.enabled && seen.add(b.pos())) b=b.front();
            if(b==null || !Depot.linked(core,b)) return false;
        }
        return true;
    }

    /** The ordinary engine check runs again on empty ground, before posting. */
    private static Change larger(CoreBuild core,Solo.Trunk line,Drill type,int x,int y){
        var p=new BuildPlan(x,y,0,type);
        if(world.tile(x,y)==null || !free(p) || type.isOverPlacementLimit(core.team) ||
            state.teams.anyEnemyCoresWithinBuildRadius(core.team,x*tilesize+type.offset,y*tilesize+type.offset) ||
            GunRow.why(type,x,y)!=null || Shelled.why(type,x,y)!=null) return null;
        ObjectSet<Building> gone=new ObjectSet<>();
        Seq<Building> old=new Seq<>(), exits=new Seq<>();
        Seq<BuildPlan> backup=new Seq<>();
        float before=0, work=type.buildTime;
        for(int a=Plan.lo(type,x);a<=Plan.hi(type,x);a++) for(int b=Plan.lo(type,y);b<=Plan.hi(type,y);b++){
            Tile t=world.tile(a,b);
            if(t==null || world.getDarkness(a,b)>=3 || t.floor().attributes.get(Attribute.heat)>0 ||
                state.rules.fog && state.rules.staticFog && !fogControl.isDiscovered(core.team,a,b) ||
                t.drop()!=null && !t.drop().lowPriority && t.drop()!=line.item) return null;
            if(t.build==null || !gone.add(t.build)) continue;
            if(!(t.build instanceof DrillBuild d) || !eligible(d) || !line.drills.contains(d,true) ||
                d.dominantItem!=line.item || d.block.size>=type.size || !Build.validBreak(core.team,d.tile.x,d.tile.y) ||
                d.block.consPower!=null && d.power.status<.99f ||
                Plan.lo(d.block,d.tile.x)<Plan.lo(type,x) || Plan.hi(d.block,d.tile.x)>Plan.hi(type,x) ||
                Plan.lo(d.block,d.tile.y)<Plan.lo(type,y) || Plan.hi(d.block,d.tile.y)>Plan.hi(type,y)) return null;
            for(Building out:d.proximity) if(out instanceof ConveyorBuild){
                if(!line.belts.contains(out,true)) return null;
                exits.addUnique(out);
            }
            old.add(d);
            backup.add(new BuildPlan(d.tile.x,d.tile.y,d.rotation,d.block));
            before+=DrillFlow.capacity(d);
            work+=d.block.buildTime;
        }
        if(!Plan.fitsLater(type,x,y,gone,new Seq<>()) || Flow.digs(type,x,y)!=line.item ||
            !type.canPlaceOn(p.tile(),core.team,0) || !Build.contactsShallows(x,y,type) ||
            !outlets(p,exits) || !intact(core,exits) || !powered(p)) return null;
        Seq<BuildPlan> plans=Seq.with(p);
        int tiles=Flow.ores(type,x,y).get(line.item);
        float dry=DrillFlow.capacity(type,line.item,tiles,0,1);
        if(dry<before || !funded(plans)) return null;
        float travel=Math.max(0,player.unit().dst(p.tile())-Pilot.buildRange(player.unit()));
        float seconds=5+travel/Math.max(.01f,player.unit().speed())/60+
            work*state.rules.buildCostMultiplier/Math.max(.01f,player.unit().type.buildSpeed*state.rules.buildSpeed(core.team))/60;
        if(Book.free(line.item)<Plan.cost(plans).get(line.item)+before*seconds/60) return null;
        float rate=dry;
        if(line.room>dry-before){
            Seq<BuildPlan> water=DrillFlow.water(type,x,y,plans);
            if(water!=null && water.allMatch(DrillUpgrade::free) && funded(plans.copy().addAll(water))){
                plans.addAll(water);
                rate=DrillFlow.capacity(type,line.item,tiles,1,1);
            }
        }
        float gain=Math.min(line.room,rate-before);
        if(gain<=0 || gain*600<before*seconds) return null;
        return new Change(line.item,old,backup,exits,plans,gain);
    }

    private static Change choose(CoreBuild core,Solo.Trunk line,DrillBuild old){
        Change best=null;
        var d=(Drill)old.block;
        int a=old.tile.x,b=old.tile.y;
        if(old.liquids!=null && old.liquids.get(Liquids.water)<=0 &&
            (d.consPower==null || old.power.status>=.99f)){
            var water=DrillFlow.water(d,a,b,new Seq<>());
            if(water!=null && water.allMatch(DrillUpgrade::free) && funded(water)){
                float wet=DrillFlow.capacity(d,line.item,old.dominantItems,1,1);
                float gain=Math.min(line.room,wet-DrillFlow.capacity(old));
                if(gain>0) best=new Change(line.item,new Seq<>(),new Seq<>(),new Seq<>(),water,gain);
            }
        }
        for(Block block:new Block[]{Blocks.laserDrill,Blocks.blastDrill}){
            if(!(block instanceof Drill type) || type.size<=d.size || Plan.available(type)!=null ||
                !Plan.pays(type,1)) continue;
            for(int x=Plan.hi(d,a)-Plan.hi(type,0);x<=Plan.lo(d,a)-Plan.lo(type,0);x++)
                for(int y=Plan.hi(d,b)-Plan.hi(type,0);y<=Plan.lo(d,b)-Plan.lo(type,0);y++){
                    Change c=larger(core,line,type,x,y);
                    if(c!=null && (best==null || c.gain>best.gain)) best=c;
                }
        }
        return best;
    }

    boolean begin(CoreBuild core){
        var board=Auto.board;
        if(pending!=null || !board.managed || !board.canExpand() || !Role.handed || state.tick<next ||
            !Pilot.queueEmpty() || player.dead() || !player.unit().canBuild()) return false;
        next=state.tick+240;
        var buildings=core.team.data().buildings;
        Item ore=null;
        for(int i=0;i<buildings.size;i++){
            cursor=(cursor+1)%buildings.size;
            if(buildings.get(cursor) instanceof DrillBuild d && eligible(d) &&
                core.items.get(d.dominantItem)<core.storageCapacity*.85f){
                ore=d.dominantItem;
                break;
            }
        }
        if(ore==null) return false;
        Change best=null;
        for(var line:Solo.trunks(ore,core)){
            for(Building b:line.belts) line.room=Math.min(line.room,EconBooks.carries(b.block)-line.load);
            if(line.room<=0) continue;
            for(var b:line.drills){
                Slice.breathe();
                if(!(b instanceof DrillBuild d) || !eligible(d) || d.dominantItem!=ore) continue;
                Change c=choose(core,line,d);
                if(c!=null && (best==null || c.gain>best.gain)) best=c;
            }
        }
        if(best==null || !Pilot.queueEmpty() || !board.canExpand() || !board.window.fits(core,best.plans,false) || !funded(best.plans)) return false;
        if(best.old.isEmpty()) return best.plans.allMatch(q->free(q) && vacant(q,null) &&
            Plan.whyNot(q.block,q.x,q.y,q.rotation,null,"cmd")==null) &&
            Plan.order(best.plans,false,"cmd","drill-water")==null;
        pending=best;
        return resume(core);
    }

    /** Revalidate every handover. Demolition has a normal ownership receipt,
     * never a salvage permit. Restore original drills if the upgrade is lost. */
    boolean resume(CoreBuild core){
        Change c=pending;
        if(c==null) return false;
        if(!Role.handed || Role.now!=Role.ALONE || !Auto.board.managed){
            Plan.retract("cmd","drill-upgrade");
            pending=null;
            return false;
        }
        if(!Pilot.queueEmpty() || player.dead() || !player.unit().canBuild()) return false;
        BuildPlan p=c.plans.first();
        boolean ok=free(p) && vacant(p,c.old) && funded(c.plans) && powered(p) &&
            intact(core,c.exits) && outlets(p,c.exits) && Flow.digs((Drill)p.block,p.x,p.y)==c.ore;
        for(BuildPlan q:c.plans) if(q!=p && (!free(q) || !vacant(q,null))) ok=false;
        for(int i=0;i<c.old.size && ok;i++){
            Building b=c.old.get(i);
            BuildPlan q=c.backup.get(i);
            if(b.isValid()) ok=eligible((DrillBuild)b) && Build.validBreak(core.team,q.x,q.y);
            else ok=world.build(q.x,q.y)==null;
        }
        if(ok) for(Building b:c.old) if(b.isValid()){
            if(Deed.remove(b,"cmd","drill-upgrade")==null) return true;
            ok=false;
            break;
        }
        pending=null;
        next=state.tick+600;
        if(ok && c.plans.allMatch(q->free(q) && Plan.whyNot(q.block,q.x,q.y,q.rotation,null,"cmd")==null) &&
            Plan.order(c.plans,false,"cmd","drill-upgrade")==null){
            Auto.log("solo","drill upgrade","ordered "+c.old.size+" -> "+p.block.name+" "+c.ore.name+" expected +"+(int)c.gain+"/min");
            return true;
        }
        Seq<BuildPlan> restore=c.backup.select(q->free(q) && vacant(q,null) &&
            Plan.whyNot(q.block,q.x,q.y,q.rotation,null,"cmd")==null);
        Auto.log("solo","drill upgrade","conditions changed, restoring "+restore.size);
        return restore.any() && funded(restore) && Plan.order(restore,false,"cmd","drill-restore")==null;
    }
}
