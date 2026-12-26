package claudectl;

import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolated v160.9 tests. Only the fixture is placed for free. The repair goes
 * through the normal planner and the builder pays for it. */
public final class SupplyRecoveryCheck{
    public static void main(String[] args){
        start(() -> {
            Deed.init();
            delivery();
            veto();
            shared();
            causes();
            timeout();
            water();
        });
    }

    static void begin(){
        yard();
        Auto.board.clear();
        Auto.board.managed = true;
        Watch.reset();
        for(Item item : content.items()) us.core().items.set(item,100);
    }

    static void step(){
        double now = state.tick;
        logic.update();
        if(state.tick == now) state.tick++;
        Watch.tick();
    }

    static void drill(int x,int y,Block ore){
        for(int i=x;i<=x+1;i++) for(int j=y;j<=y+1;j++) world.tile(i,j).setOverlay(ore);
        world.tile(x,y).setBlock(Blocks.mechanicalDrill,us,0);
    }

    static SupplyRecovery cut(){
        begin();
        drill(51,40,Blocks.oreCopper);
        drill(49,44,Blocks.oreCopper);
        for(int x=43;x<=50;x++) world.tile(x,40).setBlock(Blocks.conveyor,us,2);
        for(int y=41;y<=43;y++) world.tile(49,y).setBlock(Blocks.conveyor,us,3);
        for(int i=0;i<10;i++) step();
        world.build(47,40).kill();
        step();
        expect(world.build(47,40)==null && us.data().plans.size==1,"cut wasn't recorded");
        Doctor.Case report=Doctor.look(Items.copper);
        expect(report.troubles.size==1 && report.troubles.first().all.size==2,report.text());
        return new SupplyRecovery();
    }

    static void delivery(){
        var r=cut();
        var c=us.core();
        r.survey(c,Items.copper,Items.copper);
        expect("damaged".equals(r.reason(Items.copper)) && r.waiting(Items.copper),"no trace "+Doctor.look(Items.copper).text());
        var batch=r.repair(c);
        expect(batch.size==1 && r.repair(c).isEmpty(),"duplicate repair");
        int before=c.items.get(Items.copper);
        String no=Plan.order(batch,false,"recovery",null);
        expect(no==null,"order rejected "+no);
        Unit u=Seat.player.unit();
        for(int i=0;i<240 && world.tile(47,40).block()!=Blocks.conveyor;i++){
            Pilot.tick();
            u.updateBuilding(true);
            step();
            r.observe(c);
        }
        expect(world.tile(47,40).block()==Blocks.conveyor && world.build(47,40).rotation==2,"not rebuilt");
        expect(c.items.get(Items.copper)<before && !r.recovered(Items.copper),"build was free or counted as delivery");
        c.items.add(Items.copper,1);
        r.observe(c);
        expect(!r.recovered(Items.copper),"unrelated deposit counted");
        int paid=c.items.get(Items.copper);
        boolean transit=false;
        for(int i=0;i<900 && !r.recovered(Items.copper);i++){
            step();
            r.observe(c);
            if(!transit && world.build(47,40).items.has(Items.copper)){
                transit=true;
                c.items.add(Items.copper,1);
                paid++;
                r.observe(c);
                expect(!r.recovered(Items.copper),"in-flight deposit counted");
            }
        }
        expect(transit && c.items.get(Items.copper)>paid && r.recovered(Items.copper) && !r.waiting(Items.copper),"no downstream receipt");
        System.out.println("2 drills, 1 repair, received "+(c.items.get(Items.copper)-paid)+" copper");
    }

    static void veto(){
        var r=cut();
        var c=us.core();
        c.items.set(Items.copper,0);
        r.survey(c,Items.copper);
        expect(!r.waiting(Items.copper) && r.repair(c).isEmpty(),"unfunded repair");
        c.items.set(Items.copper,100);
        Auto.board.managed=false;
        r.reset();
        r.survey(c,Items.copper);
        expect(!r.waiting(Items.copper) && r.repair(c).isEmpty(),"unmanaged repair");
        Auto.board.managed=true;
        var held=new BuildPlan(47,40,1,Blocks.conveyor);
        Pilot.waiting.add(held);
        r.reset();
        r.survey(c,Items.copper);
        expect(!r.waiting(Items.copper) && r.repair(c).isEmpty(),"claimed a held tile");
        Pilot.waiting.remove(held,true);
        r.reset();
        r.survey(c,Items.copper);
        expect(r.waiting(Items.copper),"retry after funding");
        world.tile(47,40).setBlock(Blocks.conveyor,us,1);
        expect(r.repair(c).isEmpty() && !r.waiting(Items.copper),"replaced a player's belt");
        r=cut();
        r.survey(us.core(),Items.copper);
        drill(47,42,Blocks.oreLead);
        world.tile(47,41).setBlock(Blocks.conveyor,us,3);
        step();
        expect(r.repair(us.core()).isEmpty(),"restored a now-contaminated line");
    }

    static void press(){
        begin();
        world.tile(46,40).setBlock(Blocks.graphitePress,us,0);
        for(int x=43;x<46;x++) world.tile(x,40).setBlock(Blocks.conveyor,us,2);
    }

    static void feed(){
        drill(55,40,Blocks.oreCoal);
        for(int x=48;x<55;x++) world.tile(x,40).setBlock(Blocks.conveyor,us,2);
    }

    static void shared(){
        press();
        feed();
        world.tile(50,40).setBlock(Blocks.router,us,0);
        for(int y=41;y<44;y++) world.tile(50,y).setBlock(Blocks.conveyor,us,1);
        world.tile(50,44).setBlock(Blocks.siliconSmelter,us,0);
        world.build(50,44).items.add(Items.sand,8);
        world.tile(52,44).setBlock(Blocks.powerSource,us,0);
        world.build(52,44).placed();
        for(int x=42;x<50;x++) world.tile(x,44).setBlock(Blocks.conveyor,us,x==42?3:2);
        world.tile(42,43).setBlock(Blocks.conveyor,us,3);
        for(int i=0;i<10;i++) step();
        world.build(53,40).kill();
        step();
        var r=new SupplyRecovery();
        var c=us.core();
        r.survey(c,Items.graphite,Items.silicon);
        expect(r.waiting(Items.graphite) && r.waiting(Items.silicon),Doctor.look(Items.graphite).text()+" | "+Doctor.look(Items.silicon).text());
        var order=r.repair(c);
        expect(order.size==1 && r.repair(c).isEmpty(),"same coal belt ordered twice");
        String no=Plan.order(order,false,"recovery",null);
        expect(no==null,"coal order "+no);
        Unit u=Seat.player.unit();
        boolean one=false;
        for(int i=0;i<900 && !r.recovered(Items.silicon);i++){
            Pilot.tick();
            u.updateBuilding(true);
            step();
            r.observe(c);
            if(!one && (world.build(50,44).items.has(Items.coal) != world.build(46,40).items.has(Items.coal))){
                expect(!r.recovered(Items.silicon) && !r.recovered(Items.graphite),"only one end received coal");
                one=true;
            }
        }
        expect(one && r.recovered(Items.graphite) && r.recovered(Items.silicon),"shared line missing delivery");
    }

    static void causes(){
        press();
        for(int i=0;i<1860;i++) step();
        check("material",Items.graphite);
        feed();
        for(int i=0;i<1860;i++) step();
        check("capacity",Items.graphite);
        press();
        feed();
        world.build(48,40).handleItem(world.build(49,40),Items.scrap);
        for(int i=0;i<1860;i++) step();
        check("mixed",Items.graphite);
        press();
        feed();
        world.tile(44,40).setAir();
        for(int i=0;i<1860;i++) step();
        check("blocked",Items.graphite);
        press();
        world.tile(46,40).setBlock(Blocks.siliconSmelter,us,0);
        world.build(46,40).items.add(Items.coal,4);
        world.build(46,40).items.add(Items.sand,8);
        for(int i=0;i<1860;i++) step();
        check("power",Items.silicon);
    }

    static void check(String reason,Item item){
        var r=new SupplyRecovery();
        r.survey(us.core(),item);
        expect(reason.equals(r.reason(item)) && !r.waiting(item) && r.repair(us.core()).isEmpty(),
            reason+" got "+r.reason(item)+" "+Doctor.look(item).text());
    }

    static void timeout(){
        var r=cut();
        var c=us.core();
        r.survey(c,Items.copper);
        expect(r.waiting(Items.copper),"ready");
        for(int i=0;i<620;i++) step();
        r.survey(c,Items.copper);
        expect(!r.waiting(Items.copper) && r.repair(c).isEmpty(),"repeated surveys kept blocking expansion");
        r.reset();
        r.survey(c,Items.copper);
        expect(r.repair(c).size==1,"missing offer");
        for(int i=0;i<620;i++) step();
        r.survey(c,Items.copper);
        expect(!r.waiting(Items.copper) && r.repair(c).isEmpty() && !r.recovered(Items.copper),"late repair duplicated or counted");
    }

    static void water(){
        begin();
        var c=us.core();
        world.tile(47,40).setBlock(Blocks.multiPress,us,0);
        world.build(47,40).items.add(Items.coal,6);
        world.tile(47,42).setBlock(Blocks.powerSource,us,0);
        world.build(47,42).placed();
        for(int x=43;x<46;x++) world.tile(x,40).setBlock(Blocks.conveyor,us,2);
        for(int x=49;x<55;x++) world.tile(x,40).setBlock(Blocks.conduit,us,2);
        world.tile(55,40).setFloor(Blocks.water.asFloor());
        world.tile(55,40).setBlock(Blocks.mechanicalPump,us,0);
        world.build(52,40).kill();
        for(int i=0;i<200;i++) step();
        var r=new SupplyRecovery();
        world.tile(52,41).setBlock(Blocks.conduit,us,3);
        world.build(52,41).liquids.add(Liquids.oil,3);
        r.survey(c,Items.graphite);
        expect(!r.waiting(Items.graphite) && r.repair(c).isEmpty(),"connected oil to water");
        world.tile(52,41).setAir();
        r.reset();
        r.survey(c,Items.graphite);
        var plans=r.repair(c);
        expect(plans.size==1 && plans.first().block==Blocks.conduit,Doctor.look(Items.graphite).text());
        String no=Plan.order(plans,false,"recovery",null);
        expect(no==null,"water order "+no);
        int before=c.items.get(Items.graphite);
        for(int i=0;i<900 && c.items.get(Items.graphite)==before;i++){
            Pilot.tick();
            Seat.player.unit().updateBuilding(true);
            step();
            r.observe(c);
        }
        expect(r.recovered(Items.graphite) && c.items.get(Items.graphite)>before,"no graphite after water repair");
    }
}
