package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/** Shorten only our last few conveyor cells into a shared vault. The outer
 * belt remains in place. Turn it against its own feeder while the tail drains,
 * then queue the vault and restore the inlet, even if the order is cancelled. */
final class CoreExpansion{
    private record Gate(Building belt,Building back,int dir){
        BuildPlan plan(int rotation){
            return new BuildPlan(belt.tile.x,belt.tile.y,rotation,belt.block);
        }
        boolean ours(){
            return belt.isValid() && Deed.holds(belt) && back.isValid() && back.front()==belt &&
                (!CoreHub.on || CoreExpansion.belt(back) && available(belt) && available(back));
        }
    }
    private record Cut(Depot.Slot slot,Seq<Building> tail,Seq<Gate> gates){}
    private Cut work;
    private double stop;
    private boolean building;

    void reset(){
        work=null;
        building=false;
    }

    private static boolean belt(Building b){
        return b instanceof ConveyorBuild && (b.block==Blocks.titaniumConveyor || b.block==Blocks.conveyor)
            && b.enabled && Deed.holds(b) && !Role.busy(b.block,b.tile.x,b.tile.y);
    }

    private static boolean available(Building b){
        return !CoreHub.on || !Auto.board.managed || !Auto.board.reserved(b.tileX(),b.tileY()) &&
            Auto.board.claimed(b.block,b.tileX(),b.tileY(),"storage")==null;
    }

    private static boolean enters(Building b,Building to){
        if(b instanceof ConveyorBuild) return b.front()==to;
        return b.block.outputsItems() && !(b instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild);
    }

    /** All lanes must already end in shared stock. No splitter, bridge,
     * machine output, side branch or unrelated crossing may be clipped. */
    private static Cut inspect(CoreBuild c,Depot.Slot s){
        if(s.block()!=Blocks.vault || !s.free(true)) return null;
        Seq<Building> tail=new Seq<>();
        for(int x=s.x()-1;x<=s.x()+1;x++) for(int y=s.y()-1;y<=s.y()+1;y++){
            Building b=world.build(x,y);
            if(b==null) continue;
            if(!belt(b)) return null;
            tail.add(b);
        }
        if(tail.isEmpty() || s.gain(c)==Integer.MIN_VALUE) return null;
        Seq<Gate> gates=new Seq<>();
        for(Building b:tail){
            // Turns within the footprint disappear too. Follow each lane
            // to its actual sink, rejecting cycles and any outgoing branch.
            Building next=b;
            for(int i=0;i<tail.size && tail.contains(next,true);i++) next=next.front();
            if(!Depot.linked(c,next)) return null;
            for(Building source:b.proximity){
                if(tail.contains(source,true) || !enters(source,b)) continue;
                if(!belt(source)) return null;
                Building feeder=source.back();
                if(!belt(feeder) || feeder.front()!=source || feeder.rotation!=source.rotation || !available(feeder) ||
                    !available(source) ||
                    Auto.board.claimed(source.block,source.tile.x,source.tile.y,"storage")!=null) return null;
                for(Building p:source.proximity) if(p!=feeder && enters(p,source)) return null;
                gates.add(new Gate(source,feeder,source.rotation));
            }
        }
        if(gates.isEmpty() || gates.size>3) return null;
        return new Cut(s,tail,gates);
    }

    private static boolean buffered(Cut cut,CoreBuild c,Flow flow){
        float speed=player.unit().type.buildSpeed*state.rules.buildSpeed(c.team);
        if(speed<=0) return false;
        float seconds=4f+cut.slot.block().buildTime*state.rules.buildCostMultiplier/speed/60f;
        float[] need=new float[content.items().size];
        for(Gate g:cut.gates){
            Flow.Node n=flow.at(g.belt.tile.x,g.belt.tile.y);
            if(n==null) return false;
            for(var item:content.items()) if((n.items&Flow.bit(item))!=0 || g.belt.items.has(item))
                need[item.id]+=seconds*((Conveyor)g.belt.block).displayedSpeed;
        }
        for(var cost:cut.slot.block().requirements) if(need[cost.item.id]>0)
            need[cost.item.id]+=cost.amount*state.rules.buildCostMultiplier;
        for(var item:content.items()) if(need[item.id]>0 && Book.free(item)<Math.max(240,need[item.id])) return false;
        return true;
    }

    boolean begin(CoreBuild c){
        if(!Depot.on || work!=null || c.block.size!=5 || !Depot.funded(Blocks.vault) ||
            !c.proximity.contains(b->b instanceof ConveyorBuild && b.front()==c) ||
            !Pilot.queueEmpty() || player.dead() || !player.unit().canBuild() ||
            !player.unit().within(c,Pilot.buildRange(player.unit())-7*tilesize)) return false;
        Cut pick=null;
        Flow flow=null;
        int best=Integer.MIN_VALUE;
        for(var s:Depot.layout(c)){
            Cut move=inspect(c,s);
            if(move==null) continue;
            int score=s.gain(c)-move.gates.size;
            if(score<=best) continue;
            if(flow==null) flow=new Grid().flow();
            if(buffered(move,c,flow)){best=score;pick=move;}
        }
        if(pick==null) return false;
        Seq<BuildPlan> turns=new Seq<>();
        for(Gate g:pick.gates) turns.add(g.plan((g.dir+2)%4));
        if(Plan.order(turns,false,"cmd","storage")!=null) return false;
        work=pick;
        stop=state.tick+240;
        return true;
    }

    boolean resume(CoreBuild c){
        if(work==null) return false;
        if(!Pilot.queueEmpty()) return false;
        var s=work.slot;
        boolean ready=!building && state.tick<stop && c.healthf()>=0.9f && Depot.layout(c).contains(s,true) && Depot.funded(s.block()) &&
            work.gates.allMatch(g->g.ours() && g.belt.rotation==(g.dir+2)%4) &&
            work.tail.allMatch(CoreExpansion::belt) && s.free(true) &&
            !Groups.unit.contains(u->u.team==state.rules.waveTeam && u.within(c,33*tilesize));
        if(ready && work.tail.contains(b->b.items.total()!=0)) return true;
        if(ready){
            // Recheck the exact identity at every tile just before construction.
            for(int i=s.x()-1;i<=s.x()+1;i++) for(int j=s.y()-1;j<=s.y()+1;j++){
                Building b=world.build(i,j);
                if(b!=null && !work.tail.contains(b,true)) ready=false;
            }
        }
        if(ready){
            BuildPlan p=new BuildPlan(s.x(),s.y(),0,s.block());
            if(Plan.order(Seq.with(p),false,"cmd","storage")==null){
                building=true;
                Auto.log("solo","storage","shortening "+work.gates.size+" inlets for vault @ "+s.x()+","+s.y());
            }
        }
        Seq<BuildPlan> back=new Seq<>();
        for(Gate g:work.gates) if(g.belt.isValid() && Deed.holds(g.belt) &&
            g.belt.rotation==(g.dir+2)%4) back.add(g.plan(g.dir));
        if(back.any()){
            // The inlet rotations must survive an interrupted vault order.
            Plan.commit(back,false,"cmd","storage");
            building=true;
            return true;
        }
        boolean started=building;
        reset();
        return started;
    }
}
