package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.blocks.production.*;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** One clean lane can take the product but cannot also supply the raw ore.
 * Synthetic surplus and power source, real planning, paid construction
 * and engine receipts. Test with -Dclaudectl.deliveryB=false and with the development default. */
public final class DeliveryRetryCheck{
    static EconPrint.Port port(int x,Item item,float rate){
        var p=new EconPrint.Port(new BuildPlan(x,0,0,Blocks.titaniumConveyor),item,null,rate);
        p.share=1;
        return p;
    }

    static EconPrint press(){
        var p=new EconPrint(new Schematic(new Seq<>(),new StringMap(),3,2));
        p.w=3;
        p.h=2;
        p.plans.add(new BuildPlan(0,0,0,Blocks.titaniumConveyor));
        p.plans.add(new BuildPlan(1,0,0,Blocks.graphitePress));
        float rate=3600f/((GenericCrafter)Blocks.graphitePress).craftTime;
        p.in.add(port(-1,Items.coal,2*rate));
        p.rate.item[Items.coal.id]=-2*rate;
        p.out.add(port(3,Items.graphite,rate));
        p.rate.item[Items.graphite.id]=rate;
        return p;
    }

    static EconPrint glass(){
        var p=new EconPrint(new Schematic(new Seq<>(),new StringMap(),2,2));
        p.w=2;
        p.h=2;
        p.plans.add(new BuildPlan(0,0,0,Blocks.kiln));
        p.rate.plus(Blocks.kiln,1,null,0,false);
        p.in.add(port(-1,Items.lead,-p.rate.item[Items.lead.id]));
        var sand=port(0,Items.sand,-p.rate.item[Items.sand.id]);
        sand.at.y=-1;
        sand.at.rotation=1;
        p.in.add(sand);
        p.out.add(port(2,Items.metaglass,p.rate.item[Items.metaglass.id]));
        return p;
    }

    static EconStep.Make attempt(boolean ore,int lanes,boolean warehouse,boolean kiln){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        var c=us.core();
        if(warehouse) world.tile(44,40).setBlock(Blocks.vault,us,0);
        for(var b:CoreHub.stores(c)) for(Point2 edge:Edges.getEdges(b.block.size)){
            Tile t=world.tile(b.tileX()+edge.x,b.tileY()+edge.y);
            if(t.block()==Blocks.air) t.setBlock(Blocks.copperWall,us,0);
        }
        if(lanes>0) world.tile(warehouse?46:43,40).setAir();
        if(lanes>1) world.tile(40,43).setAir();
        if(ore) for(int x=54;x<=65;x++) for(int y=34;y<=48;y++) world.tile(x,y).setOverlay(kiln?Blocks.oreLead:Blocks.oreCoal);
        if(kiln){
            for(int x=46;x<=58;x++) for(int y=15;y<=29;y++) world.tile(x,y).setFloor(Blocks.sand.asFloor());
            world.tile(48,33).setBlock(Blocks.powerSource,us,0);
            world.build(48,33).placed();
            for(int t=0;t<120;t++) tick();
        }
        var e=new Econ(){
            @Override PowerGraph main(){return kiln?world.build(48,33).power.graph:null;}
            @Override boolean payable(Block b){
                if(b instanceof Drill && b!=Blocks.mechanicalDrill) return false;
                return super.payable(b);
            }
        };
        e.income=new float[content.items().size];
        e.income[kiln?Items.lead.id:Items.coal.id]=1000;
        e.books.flow=new EconFlow(null,null);
        e.ground=new EconGround(e.books.flow,e.stores());
        while(!e.ground.step(Long.MAX_VALUE));
        Item product=kiln?Items.metaglass:Items.graphite;
        expect(e.mouths(product).goals.size==lanes,"wrong fixture");
        var m=new EconStep.Make(e,kiln?glass():press(),product);
        for(int i=0;!m.search(Long.MAX_VALUE);i++) expect(i<40,"search loop");
        System.out.println("ore="+ore+" lanes="+lanes+" warehouse="+warehouse+" "+m.fail+" "+m.what);
        return m;
    }

    static void tick(){
        double prev=state.tick;
        logic.update();
        if(state.tick==prev) state.tick++;
    }

    static void direction(){
        yard();
        int key=Point2.pack(20,20);
        var inlets=new IntIntMap();
        for(int d=0;d<4;d++){
            inlets.put(key,d);
            int x=20+Geometry.d4x(d),y=20+Geometry.d4y(d);
            // A 2x2 crafter extends one square right and one square up.
            var kiln=new BuildPlan(d==2?x-1:x,d==3?y-1:y,0,Blocks.kiln);
            var draft=Seq.with(kiln);
            var over=new EconGround.Over();
            over.add(draft,inlets);
            expect(!over.spoils(key,Items.lead),"front falsely mixed "+d);
            for(int t=1;t<=3;t++){
                var rotated=new EconGround.Over();
                inlets.put(key,(d+t)%4);
                rotated.add(draft,inlets);
                expect(rotated.spoils(key,Items.lead),"ignored a side/rear source "+d+"/"+t);
            }
            inlets.put(key,d);
            var side=new BuildPlan(20+Geometry.d4x((d+3)%4),20+Geometry.d4y((d+3)%4),0,Blocks.unloader,Items.silicon);
            draft.add(side);
            var mixed=new EconGround.Over();
            mixed.add(draft,inlets);
            expect(mixed.spoils(key,Items.lead),"lost independent source "+d);
        }
    }

    public static void main(String[] args){
        start(()->{
            Deed.init();
            Role.now=Role.ALONE;
            Role.handed=true;
            direction();
            var sealed=attempt(true,0,false,false);
            expect(sealed.fail!=null && sealed.plans.isEmpty(),"entered a sealed core");
            var bare=attempt(false,1,false,false);
            expect(bare.fail!=null && bare.plans.isEmpty(),"invented local ore");
            var two=attempt(true,2,false,false);
            expect(two.fail==null && two.plans.contains(p->p.block==Blocks.unloader),"lost working tap");
            for(boolean kiln:new boolean[]{false,true}) for(boolean warehouse:new boolean[]{false,true}){
                var m=attempt(true,1,warehouse,kiln);
                if(!Boolean.parseBoolean(System.getProperty("claudectl.deliveryB", "true"))){
                    expect(m.fail!=null && m.fail.contains(kiln?"lead to it":"coal to it"),"baseline unexpectedly feasible");
                    continue;
                }
                expect(m.fail==null && m.plans.contains(p->p.block instanceof Drill) &&
                    !m.plans.contains(p->p.block==Blocks.unloader),"missing alternate source "+m.fail);
                var model=new EconModel();
                m.apply(model);
                model.settle();
                expect(model.core[kiln?Items.lead.id:Items.coal.id]==0 && model.core[m.item.id]>0,"incorrect core debit");
                int start=us.core().items.get(Items.copper);
                String no=Plan.order(m.plans,false,"econ",null);
                expect(no==null,"order refused "+no);
                for(int t=0;t<12000 && !Pilot.queueEmpty();t++){
                    Pilot.tick();
                    Seat.player.unit().updateBuilding(true);
                    tick();
                }
                expect(Pilot.queueEmpty() && !m.plans.contains(p->!Econ.stands(p)) &&
                    us.core().items.get(Items.copper)<start,"construction incomplete");
                for(int t=0;t<900;t++) tick();
                for(int window=1;window<=2;window++){
                    int before=us.core().items.get(m.item);
                    for(int t=0;t<3600;t++) tick();
                    int got=us.core().items.get(m.item)-before;
                    System.out.println("window "+window+" actual "+m.item+"/min="+got+" quoted="+m.rate);
                    expect(got>0 && got>=.9f*m.rate,"did not sustain the quoted rate");
                }
            }
        });
    }
}
