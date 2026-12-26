package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.storage.StorageBlock.*;
import mindustry.world.blocks.storage.Unloader;

import static mindustry.Vars.*;

/** The same receiving edge for a mine quote, an industrial return and a
 * parallel upgrade. Coordinates denote the final conveyor, direction is
 * towards the store. All quoted capacities are items per game minute. */
final class CoreHub{
    static final boolean on=!Boolean.getBoolean("claudectl.noHub");
    private static final int[] turns={0,1,3};
    private CoreHub(){}

    static boolean store(CoreBuild c,Building b){
        return c!=null && c.isValid() && b!=null && b.isValid() && b.team==c.team && b.items==c.items &&
            (b==c || b instanceof StorageBuild s && s.linkedCore==c);
    }

    static Building receiver(CoreBuild c,int x,int y,int d){
        if(d<0 || d>3) return null;
        Building b=world.build(x+Geometry.d4x(d),y+Geometry.d4y(d));
        return store(c,b) && world.build(x,y)!=b?b:null;
    }

    static boolean permitted(Building target,Item item,int x,int y,int d){
        if(!on || !Auto.board.managed || item==null || !store(player.team().core(),target)) return true;
        return world.build(x+Geometry.d4x(d),y+Geometry.d4y(d))==target && open(x,y,d,target,item,null);
    }

    /** A planned store may touch two existing stores at a corner. Credit
     * only a usable edge facing into the new footprint, never that corner
     * twice. A claimed exit and its access square are both unavailable. */
    static boolean projected(int x,int y,int cx,int cy,Block block){
        int d=x<Plan.lo(block,cx)?0:x>Plan.hi(block,cx)?2:y<Plan.lo(block,cy)?1:3;
        int ax=x-Geometry.d4x(d),ay=y-Geometry.d4y(d);
        return open(x,y,d,null,null,null) && open(ax,ay,d,null,null,null);
    }

    static Seq<Building> stores(CoreBuild c){
        Seq<Building> list=Seq.with((Building)c);
        for(Building b:c.proximity) if(store(c,b)) list.addUnique(b);
        return list;
    }

    /** A side-by-side belt is safe. An incoming belt, splitter or unloader
     * would acquire an extra destination, even if it is currently empty. */
    private static boolean open(int x,int y,int dir,Building sink,Item item,EconGround g){
        Tile t=world.tile(x,y);
        if(t==null || !SiteClearance.space(t) || t.floor().isDeep() || !t.floor().placeableOn ||
            Auto.board.reserved(x,y) || CoreSide.holds(x,y) || Depot.holds(x,y) ||
            Role.busy(Blocks.conveyor,x,y)) return false;
        if(g!=null){
            int i=x+y*g.w;
            if(!g.free[i] || (g.dumps[i]&~EconFlow.bit(item))!=0) return false;
        }
        for(int d=0;d<4;d++){
            Building b=SiteClearance.standing(world.build(x+Geometry.d4x(d),y+Geometry.d4y(d)));
            if(b==null || b==sink || b instanceof StorageBuild || b instanceof CoreBuild) continue;
            if(b instanceof ConveyorBuild){
                if(b.rotation%2==d%2) return false; // preserve its output and its empty rear inlet
            }else if(b.block.outputsItems() || b.block instanceof Unloader) return false;
        }
        return Plan.survey(Blocks.conveyor,x,y,dir,null)==null;
    }

    record Intake(Building store,int x,int y,int direction,int approach){
        int key(){return Point2.pack(x,y);}
        boolean live(CoreBuild c,Item item){
            return receiver(c,x,y,direction)==store &&
                approach==CoreHub.approach(x,y,direction,store,item,null);
        }
    }

    /** The actual route still has to pass Track/Road. For the reservation
     * require a legal feeding square outside the storage edge, preferably
     * straight in. A pocket between two stores is not an incoming lane. */
    private static int approach(int x,int y,int d,Building sink,Item item,EconGround g){
        if(!open(x,y,d,sink,item,g)) return -1;
        for(int turn:turns){
            int from=(d+turn)%4;
            int ax=x-Geometry.d4x(from), ay=y-Geometry.d4y(from);
            if(!open(ax,ay,from,null,item,g)) continue;
            boolean edge=false;
            for(int k=0;k<4;k++){
                var neighbor=world.build(ax+Geometry.d4x(k),ay+Geometry.d4y(k));
                if(neighbor instanceof StorageBuild || neighbor instanceof CoreBuild) edge=true;
            }
            if(!edge) return Point2.pack(ax,ay);
        }
        return -1;
    }

    static Seq<Intake> intakes(CoreBuild c,Item item,EconGround g){
        var ends=new Seq<Intake>();
        for(Building b:stores(c)) for(Point2 e:Edges.getEdges(b.block.size)){
            int x=b.tileX()+e.x,y=b.tileY()+e.y;
            for(int d=0;d<4;d++){
                if(world.build(x+Geometry.d4x(d),y+Geometry.d4y(d))!=b) continue;
                int a=approach(x,y,d,b,item,g);
                if(a!=-1) ends.add(new Intake(b,x,y,d,a));
            }
        }
        return ends;
    }

    static Econ.Ends mouths(EconGround g,Item item,float most){
        var ends=new Econ.Ends();
        CoreBuild c=player.team().core();
        if(c!=null) for(Intake p:intakes(c,item,g)) ends.add(p.x,p.y,p.direction,most);
        return ends;
    }

    /** The caller's flow graph certifies the material and subtracts upstream
     * demand. Check the actual last leg, including a slower belt anywhere
     * downstream. Complex split paths are not a new merge opportunity. */
    static float capacity(CoreBuild core,Building at,Item item){
        float rate=Float.MAX_VALUE;
        for(int steps=0;steps<160 && at instanceof ConveyorBuild b;steps++){
            if(!Deed.holds(b) || !b.enabled || b.items.get(item)!=b.items.total() ||
                b.next==null || b.front()!=b.next || b.clogHeat>.5f || Role.busy(b.block,b.tileX(),b.tileY()))
                return 0;
            rate=Math.min(rate,EconBooks.carries(b.block)*b.timeScale());
            at=b.next;
        }
        return rate<Float.MAX_VALUE && store(core,at)?rate:0;
    }

    static boolean canJoin(Building b,Item item,int x,int y,int d){
        return b instanceof ConveyorBuild && side(b,item,x,y,d) && capacity(player.team().core(),b,item)>0;
    }

    /** A flow survey can also prove the spare downstream of a bridge.
     * Feed from an empty side only, without acquiring or editing the trunk.
     * This exception needs the entire observed, single-product path to a
     * store and an autonomous handover. A mine quote alone cannot prove it. */
    static boolean feed(EconBooks.Line line,Building b,int x,int y,int d){
        if(canJoin(b,line.item,x,y,d)) return true;
        if(!Role.handed || Role.now!=Role.ALONE || line.mixed || line.into.size!=1 ||
            !(b instanceof ConveyorBuild belt) || !belt.isValid() || !belt.enabled ||
            belt.team!=player.team() || belt.clogHeat>.5f || belt.items.total()!=belt.items.get(line.item) ||
            Role.busy(b.block,b.tileX(),b.tileY()) || Auto.board.reserved(b.tileX(),b.tileY())) return false;
        var to=line.into.first();
        if(!(to.build instanceof ConveyorBuild out) || out.front()!=receiver(player.team().core(),to.x,to.y,to.rot) ||
            !out.isValid() || out.next==null || out.next!=out.front() || !out.enabled || out.clogHeat>.5f ||
            out.items.get(line.item)!=out.items.total()) return false;
        return side(b,line.item,x,y,d);
    }

    static boolean side(Building b,Item item,int x,int y,int d){
        return (d+2)%4!=b.rotation && world.build(x+Geometry.d4x(d),y+Geometry.d4y(d))==b &&
            open(x,y,d,b,item,null);
    }

    /** Spare approaches, not warehouse contents. Deduplicate corners and
     * throats. Give every missing product its own lane and budget additional
     * lanes only when the forecast exceeds one belt's capacity. */
    static boolean keepIntakes(CoreBuild c,SupplyPlan plan){
        var belt=EconStep.belt(9999,b->Plan.pays(b,1));
        if(belt==null) return true;
        float rate=EconBooks.carries(belt);
        int reserve=0;
        var future=Seq.with(Items.metaglass,Items.graphite,Items.silicon);
        for(var goal:plan.goals) if(goal.item()!=null && goal.target()>c.items.get(goal.item()))
            future.addUnique(goal.item());
        for(Item i:future){
            var p=plan.get(i);
            float refill=60f*Math.max(0,p.target-c.items.get(i))/Math.max(60,p.lead);
            float remaining=Math.max(0,p.draw+refill-p.offered);
            if(!p.blueprint && p.offered<1) remaining=Math.max(1,remaining);
            reserve+=(int)Math.ceil(remaining/rate);
        }
        if(reserve==0) return false;
        var ends=new IntSet();
        var feeds=new IntSet();
        // Empty approaches exclude incidental sources for every product.
        for(Intake p:intakes(c,null,null)){
            if(ends.contains(p.key()) || feeds.contains(p.approach)) continue;
            ends.add(p.key());
            feeds.add(p.approach);
            if(ends.size>reserve) return false;
        }
        return true;
    }
}
