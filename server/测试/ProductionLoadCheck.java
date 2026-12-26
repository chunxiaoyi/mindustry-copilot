package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Schematic;
import mindustry.type.Item;
import mindustry.world.Block;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** v160.9. Synthetic recipe rates stress the real site and accounting code;
 * the last three tests count actual engine transfers over 3600 updates. */
public final class ProductionLoadCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            fractions();
            site(false,1000);
            site(false,250);
            site(true,500);
            attached();
            measure(null,660);
            measure(Blocks.conveyor,300);
            measure(Blocks.titaniumConveyor,660);
        });
    }

    private static void attached(){
        // Two ingredients compete for one filter-changing tap. A spare
        // dedicated third tap cannot serve either of them.
        near(CorePorts.shared(new float[]{-600,-600,-100},new long[]{3,4,4},
            new float[]{660,660,660}),.55f,"shared pair is the bottleneck");
        near(CorePorts.shared(new float[]{-600,-600},new long[]{3,1},
            new float[]{660,660}),1,"flexible plus dedicated tap");
        near(CorePorts.shared(new float[]{-600,-600},new long[]{1},
            new float[]{1600}),0,"missing filter");
        yard();
        var e=new Econ();
        e.income=new float[content.items().size];
        e.ground=new EconGround(new EconFlow(null,null),e.stores());
        while(!e.ground.step(Long.MAX_VALUE));
        var p=recipe(false);
        p.in.clear();
        p.out.clear();
        p.plans.set(0,new BuildPlan(0,0,0,Blocks.unloader,Items.coal));
        p.rate.item[Items.coal.id]=-1200;
        p.rate.item[Items.graphite.id]=600;
        var a=new EconStep.Attach(e,p,Items.graphite,true);
        for(int i=0;!a.search(Long.MAX_VALUE);i++) expect(i<40,"bounded attachment");
        expect(a.fail==null,"attached to core "+a.fail);
        near(a.share,.55f,"one real loader for the whole attachment");
        near(a.gain(),330,"attached production");
        var m=new EconModel();
        m.stocked=EconFlow.bit(Items.coal);
        a.apply(m);
        m.settle();
        near(m.core[Items.coal.id],-660,"stock may feed the attachment with no new income");
        near(m.core[Items.graphite.id],330,"attached output under load");
        m.stocked=0;
        m.settle();
        near(m.core[Items.graphite.id],0,"no production with empty bins");
    }

    private static void near(float got,float expected,String msg){
        expect(Math.abs(got-expected)<.01f,msg+" got "+got+" expected "+expected);
    }

    private static EconPrint.Port port(int x,Item item,float rate){
        var p=new EconPrint.Port(new BuildPlan(x,0,0,Blocks.titaniumConveyor),item,null,rate);
        p.share=1;
        return p;
    }

    private static EconPrint recipe(boolean power){
        var p=new EconPrint(new Schematic(new Seq<>(),new StringMap(),3,2));
        p.w=3;
        p.h=2;
        p.plans.add(new BuildPlan(0,0,0,Blocks.titaniumConveyor));
        p.plans.add(new BuildPlan(1,0,0,Blocks.graphitePress));
        p.in.add(port(-1,Items.coal,600));
        p.rate.item[Items.coal.id]=-600;
        if(power) p.rate.power=900;
        else{
            p.rate.item[Items.graphite.id]=1200;
            p.out.add(port(3,Items.graphite,1200));
        }
        return p;
    }

    private static void fractions(){
        var p=recipe(false);
        p.out.first().share=.75f;
        near(ProductionLoad.output(p,Items.graphite,1500),900,"unreachable product");
        near(ProductionLoad.fraction(p,0,.8f,240,1000,new float[]{450},1),.2f,"joined line room");
        near(ProductionLoad.fraction(p,0,.8f,1200,1500,new float[]{300},1),.5f,
            "independent ceilings are not multiplied");
        p.in.add(port(-1,Items.lead,2400));
        near(ProductionLoad.output(p,Items.graphite,600),300,"next port has a slower belt");
        near(ProductionLoad.fraction(p,0,1,600,600,new float[]{120,0},1),.2f,"ignore stale feed");
        near(ProductionLoad.fraction(p,0,1,600,600,new float[]{120,0},2),0,"missing feed");
        near(ProductionLoad.lane(1800,Seq.with(new BuildPlan(0,0,0,Blocks.unloader))),660,"tap limit");
    }

    private static void site(boolean power,float available){
        yard();
        var e=new Econ();
        e.income=new float[content.items().size];
        e.income[Items.coal.id]=available;
        e.ground=new EconGround(new EconFlow(null,null),e.stores());
        while(!e.ground.step(Long.MAX_VALUE));
        var make=new EconStep.Make(e,recipe(power),power?null:Items.graphite);
        for(int i=0;!make.search(Long.MAX_VALUE);i++) expect(i<40,"bounded search");
        expect(make.fail==null && make.plans.contains(p->p.block==Blocks.unloader),"core feed "+make.fail);
        float belt=EconBooks.carries(Blocks.titaniumConveyor);
        float used=Math.min(available,power ? belt : belt/2);
        near(make.share,used/600f,"selected load");
        var m=new EconModel();
        m.stocked=EconFlow.bit(Items.coal);
        make.apply(m);
        m.settle();
        near(m.core[Items.coal.id],-used,"core raw materials");
        if(power) near(make.gives,used*1.5f,"power");
        else near(m.core[Items.graphite.id],2*used,"core receipts");
    }

    private static void measure(Block belt,int expected){
        yard();
        world.tile(43,40).setBlock(Blocks.unloader,us,0);
        world.build(43,40).configured(Seat.player.unit(),Items.lead);
        if(belt!=null) for(int i=44;i<50;i++) world.tile(i,40).setBlock(belt,us,0);
        world.tile(belt==null?44:50,40).setBlock(Blocks.itemVoid,us,0);
        for(int i=0;i<240;i++) logic.update();
        int before=us.core().items.get(Items.lead);
        for(int i=0;i<3600;i++) logic.update();
        int got=before-us.core().items.get(Items.lead);
        System.out.println("unloader -> "+belt+" "+got+"/min");
        expect(Math.abs(got-expected)<=1,"one minute of steady flow");
    }
}
