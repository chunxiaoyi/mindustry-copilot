package claudectl;

import arc.math.geom.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Isolated engine. Free placement isolates routing from construction;
 * stock withdrawals and cuts are deliberate test interventions. */
public final class DeliveryAuditCheck{
    static Item cargo;
    public static void main(String[] args){start(DeliveryAuditCheck::check);}

    static Building place(int x,int y,Block b,int rot){
        world.tile(x,y).setBlock(b,us,rot);
        return world.build(x,y);
    }

    static EconStep setup(Block source,float wanted){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        us.core().items.set(cargo,0);
        var s=new EconStep(new Econ(),"audit",cargo,"delivery"){
            boolean search(long until){return true;}
            void apply(EconModel model){}
            float gain(){return wanted;}
        };
        s.plans.add(new BuildPlan(32,40,0,source));
        for(int x=32+source.size;x<=37;x++) s.plans.add(new BuildPlan(x,40,0,Blocks.conveyor));
        s.mouths.add(new Point2(37,40));
        for(var p:s.plans) place(p.x,p.y,p.block,p.rotation);
        if(source==Blocks.itemSource) world.build(32,40).configured(Seat.player.unit(),cargo);
        return s;
    }

    static DeliveryAudit begin(EconStep s){
        return new DeliveryAudit(s,us.core(),DeliveryAudit.select(s,us.core()),
            SupplyPlan.quote(s,1),state.tick,0,Auto.board.supply.get(cargo));
    }

    static void run(DeliveryAudit a,int ticks,boolean drain){
        for(int i=0;i<ticks;i++){
            double t=state.tick;
            logic.update();
            if(t==state.tick) state.tick++;
            if(drain) us.core().items.set(cargo,0);
            SupplyMeter.tick(us);
            if(a.update(us.core())) break;
        }
    }

    static void check(){
        cargo=Items.graphite;
        var s=setup(Blocks.itemSource,120);
        var a=begin(s);
        run(a,1700,true);
        System.out.println("same tick consumption "+a.first+" "+a.rate+" "+a.status);
        expect(a.sustained && a.rate>=120 && us.core().items.get(cargo)==0,"must see receipts despite consumption");
        world.tile(35,40).setAir();
        run(a,900,false);
        expect(a.status.equals("blocked") && a.longest>=600,"cut "+a.status+" gap "+a.longest);
        expect(a.needsSurvey(us.core()),"recovery survey");
        place(35,40,Blocks.conveyor,0);
        run(a,1800,false);
        expect(a.status.equals("sustained") && a.longest>=600,"reverify "+a.status);

        s=setup(Blocks.itemSource,850);
        a=begin(s);
        run(a,1700,false);
        expect(a.first>=0 && !a.sustained && a.status.equals("shortfall"),"throughput "+a.status);
        s=setup(Blocks.itemSource,60);
        place(37,40,Blocks.conveyor,1);
        a=begin(s);
        run(a,2,false);
        expect(a.status.equals("wrong-destination"),"turned output "+a.status);
        s=setup(Blocks.graphitePress,30);
        a=begin(s);
        run(a,900,false);
        expect(a.status.equals("underfed"),"no input "+a.status);
        s=setup(Blocks.multiPress,30);
        a=begin(s);
        run(a,900,false);
        expect(a.status.equals("power"),"unpowered "+a.status);
        s=setup(Blocks.itemSource,60);
        var second=place(35,39,Blocks.itemSource,1);
        second.configured(Seat.player.unit(),cargo);
        a=begin(s);
        run(a,1700,false);
        expect(us.core().items.get(cargo)>0 && a.first<0 && !a.sustained,"do not credit other makers");
        s=setup(Blocks.itemSource,60);
        us.core().items.set(cargo,us.core().storageCapacity);
        state.rules.coreIncinerates=true;
        a=begin(s);
        run(a,1700,false);
        expect(a.first<0 && a.longest==0 && !a.sustained,"incineration");
        bridge();
        warehouse();
        drain();
    }

    static void drain(){
        yard();
        var c=us.core();
        var stock=new SupplyPlan.Stock(cargo);
        c.items.set(cargo,1600);
        stock.observe(c,0);
        stock.verified=state.tick;
        for(int sample=1;sample<=2;sample++){
            for(int i=0;i<30;i++) c.handleItem(c,cargo);
            c.items.remove(cargo,100);
            state.tick+=1800;
            stock.observe(c,.5f);
            expect(stock.outpaced==(sample==2 && SupplyPlan.feedback),"delivery versus sustained draw");
        }
        c.items.add(cargo,30);
        state.tick+=1800;
        stock.observe(c,.5f);
        expect(!stock.outpaced,"recovered demand");
    }

    static void bridge(){
        yard();
        var c=us.core();
        c.items.set(cargo,0);
        var dock=(ItemBridgeBuild)place(43,40,Blocks.phaseConveyor,0);
        var old=(ItemBridgeBuild)place(53,40,Blocks.phaseConveyor,0);
        old.configured(Seat.player.unit(),new Point2(-10,0));
        var feed=place(54,40,Blocks.itemSource,0);
        feed.configured(Seat.player.unit(),cargo);
        var s=new EconStep(new Econ(),"shared",cargo,"bridge"){
            boolean search(long until){return true;}
            void apply(EconModel m){}
            float gain(){return 100;}
        };
        var lane=new BridgeIntake.Lane(dock,old,c,43,47);
        var end=new DeliveryAudit.End(c,Point2.pack(43,47),-1,true,lane);
        s.plans.add(lane.plan());
        s.plans.add(new BuildPlan(43,48,0,Blocks.itemSource));
        var sender=(ItemBridgeBuild)place(43,47,Blocks.phaseConveyor,0);
        sender.configured(Seat.player.unit(),new Point2(0,-7));
        var source=place(43,48,Blocks.itemSource,0);
        source.configured(Seat.player.unit(),cargo);
        source.enabled=false;
        place(48,37,Blocks.powerSource,0).placed();
        place(46,45,Blocks.powerSource,0).placed();
        var a=new DeliveryAudit(s,c,end,SupplyPlan.quote(s,1),state.tick,0,Auto.board.supply.get(cargo));
        run(a,600,false);
        expect(c.items.get(cargo)>0 && a.first<0,"bridge baseline "+a.status+" "+c.items.get(cargo)+" first "+a.first+" warmup "+old.warmup+" link "+old.link+" dock "+dock.pos());
        source.enabled=true;
        // Avoid a saturated sender with simultaneous ingress/egress hiding
        // departures. Each burst leaves a measurable inventory decline.
        for(int i=0;i<80;i++){
            source.enabled=true;
            run(a,4,false);
            source.enabled=false;
            run(a,26,false);
        }
        expect(a.first>600 && a.sustained,"shared bridge lower bound "+a.status+" "+a.rate);
    }

    static void warehouse(){
        var s=setup(Blocks.itemSource,60);
        var c=us.core();
        var warehouse=place(40,44,Blocks.vault,0);
        var end=new DeliveryAudit.End(warehouse,Point2.pack(38,44),0,false);
        place(38,44,Blocks.conveyor,0);
        var a=new DeliveryAudit(s,c,end,SupplyPlan.quote(s,1),state.tick,0,Auto.board.supply.get(cargo));
        warehouse.tile.setAir();
        place(40,44,Blocks.vault,0);
        run(a,2,false);
        expect(a.status.equals("wrong-destination"),"replacement at identical coordinates");
    }
}
