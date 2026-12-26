package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Shared allocation and permissions, without relying on a battle outcome. */
public final class UnitDirectorCheck{
    public static void main(String[] args){ start(UnitDirectorCheck::check); }

    static void check(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        Herd.reset();
        Deed.reset();
        var units=new UnitDirector();
        var core=us.core();
        var both=UnitDirector.split(1,1,1,0);
        expect(both.defense()==1 && both.production()==0 && both.productionGap()==1 &&
            both.replacements()==1,"one aircraft cannot be promised twice");
        expect(UnitDirector.split(1,1,1,1).replacements()==0,"in production counted twice");
        expect(UnitDirector.split(0,1,1,0).production()==1,"return to industry");
        var fighter=UnitTypes.flare.spawn(us,core.x,core.y);
        var cargo=UnitTypes.flare.spawn(us,core.x,core.y);
        cargo.addItem(Items.lead,3);
        var friend=UnitTypes.flare.spawn(us,core.x,core.y);
        Herd.byHand(arc.struct.Seq.with(friend));
        var builder=UnitTypes.mega.spawn(us,core.x,core.y);
        for(int i=0;i<5;i++) logic.update();
        expect(Herd.claim(builder,"hands",Herd.FIX,"test"),"builder requested");
        units.update(Auto.board,core,null);
        var initial=units.report();
        expect(initial.freeCarriers()==1 && initial.protectedUnits()>=2 &&
            initial.buildSpeed()==UnitTypes.mega.buildSpeed,"initial "+initial);
        expect(Herd.claim(fighter,"army",Herd.ARMY,"guard") && Herd.claim(builder,"heal",Herd.HEAL,"repair"),"mobilise");
        state.tick+=31;
        units.update(Auto.board,core,null);
        var busy=units.report();
        expect(busy.fighting()==1 && busy.recovering()==1 && busy.freeCarriers()==0 &&
            busy.buildSpeed()==0,"busy troops still in production pool "+busy);
        Herd.release(fighter,"army");
        state.tick+=31;
        units.update(Auto.board,core,null);
        expect(units.report().freeCarriers()==1,"released unit missing");
        fighter.kill();
        state.tick+=31;
        units.update(Auto.board,core,null);
        expect(units.report().lost()==1 && units.report().freeCarriers()==0,"loss "+units.report());
        world.tile(29,40).setBlock(Blocks.airFactory,us,0);
        var factory=(UnitFactoryBuild)world.build(29,40);
        factory.configured(Seat.player.unit(),UnitTypes.mono);
        expect(!FlightOrder.usable(factory,null),"player factory taken");
        Deed.take(factory,"solo");
        expect(FlightOrder.usable(factory,null),"idle factory unavailable");
        var order=new FlightOrder();
        int cap=state.rules.unitCap;
        state.rules.unitCap=0;
        state.rules.unitCapVariable=false;
        expect(!mindustry.entities.Units.canCreate(us,UnitTypes.flare),"cap fixture");
        order.tick(core,null,true,true,true,true);
        expect(!order.owns(factory) && order.shortage==null,"production despite cap");
        state.rules.unitCap=cap;
        state.rules.unitCapVariable=true;
        core.items.set(Items.silicon,0);
        order.tick(core,null,true,true,true,true);
        expect(!order.owns(factory) && order.shortage==Items.silicon,"missing silicon request");
        core.items.set(Items.silicon,11000);
        Book.commissioning.add(Items.silicon,11000);
        order.tick(core,null,true,true,true,true);
        expect(!order.owns(factory) && order.shortage==Items.silicon,"took protected engineering stock");
        Book.commissioning.clear();
        world.tile(32,40).setBlock(Blocks.additiveReconstructor,us,0);
        expect(!FlightOrder.usable(factory,null),"engineering line reassigned");
        units.reset();
        expect(units.report()==null,"stale report after reset");
    }
}
