package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.ctype.UnlockableContent;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.ItemTurret;

import static claudectl.DepotCheck.*;
import static claudectl.SupplyNetwork.*;
import static mindustry.Vars.*;

/** Real engine, synthetic yard. Expensive orders and drop events are
 * validated by the independent FlightCheck, topology by this fixture. */
public final class SupplyNetworkCheck{
    public static void main(String[] args){ start(SupplyNetworkCheck::check); }

    static Building place(int x,int y,Block block,int direction){
        world.tile(x,y).setBlock(block,us,direction);
        return world.build(x,y);
    }

    static void check(){
        FlightCheck.check();
        var gun=(ItemTurret.ItemTurretBuild)world.build(72,66);
        var ammo=((ItemTurret.ItemEntry)gun.ammo.peek()).item;
        var flight=query(gun,ammo);
        expect(flight.airborne()>0 && flight.lastAirTick()>0 && !flight.connected(),"direct receipt "+flight);
        var other=place(65,66,Blocks.salvo,0);
        expect(query(other,ammo).airborne()==0 && query(gun,Items.sand).airborne()==0,"no cross-credit");
        gun.tile.setAir();
        var replacement=place(72,66,Blocks.salvo,0);
        expect(query(replacement,ammo).airborne()==0,"replaced destination");

        yard();
        var source=place(12,12,Blocks.itemSource,0);
        source.configured(Seat.player.unit(),Items.copper);
        var belt=place(13,12,Blocks.conveyor,0);
        place(14,12,Blocks.router,0);
        var teamA=place(15,12,Blocks.duo,0);
        var teamB=place(14,13,Blocks.duo,0);
        var pump=place(12,24,Blocks.liquidSource,0);
        pump.configured(Seat.player.unit(),Liquids.water);
        place(13,24,Blocks.conduit,0);
        place(14,24,Blocks.liquidRouter,0);
        var wetA=place(15,24,Blocks.wave,0);
        var wetB=place(13,25,Blocks.wave,0);
        for(int i=0;i<900;i++) logic.update();
        var a=query(teamA,Items.copper);
        var b=query(teamB,Items.copper);
        expect(a.connected() && b.connected() && a.shared() && a.supplied() && a.bottleneck()==belt,"trunk "+a+" "+b);
        expect(((ItemTurret.ItemTurretBuild)teamA).totalAmmo>0 && ((ItemTurret.ItemTurretBuild)teamB).totalAmmo>0,"live ammo delivery");
        expect(!query(teamA,Items.lead).connected() && a.airborne()==0,"only copper from fixed line");
        split(teamA,teamB,Items.copper,a.capacity());
        var manager=new Haul.Manager(us,null);
        var receiver=(ItemTurret.ItemTurretBuild)teamA;
        manager.look.tick();
        var ask=manager.look.ammo(receiver,us.core(),UnitTypes.flare.itemCapacity);
        HaulDemand.fixed(manager,Seq.with(ask));
        expect(manager.fixed.contains(ask.key()),"working belt takes over "+ask+" "+world.build(14,12).items+" "+a+" "+receiver.proximity+" each "+ask.each);
        manager.fixed.clear();
        receiver.ammo.clear();
        receiver.totalAmmo=0;
        HaulDemand.fixed(manager,Seq.with(ask));
        expect(manager.fixed.isEmpty(),"dry gun still eligible for emergency air");
        var wet=query(wetA,Liquids.water);
        expect(wet.connected() && wet.supplied() && wet.shared() && wet.capacity()>0 && query(wetB,Liquids.water).connected(),"water "+wet);
        expect(wetA.liquids.get(Liquids.water)>0 && wetB.liquids.get(Liquids.water)>0,"wet branches");
        expect(!query(wetA,Liquids.oil).connected(),"wrong liquid");
        split(wetA,wetB,Liquids.water,wet.capacity());
        System.out.println("air "+flight.airborne()+" "+ammo+" shared copper/s "+a.capacity()+" water/s "+wet.capacity());
        belt.rotation=2;
        state.tick++;
        expect(!query(teamA,Items.copper).connected(),"backwards");
        belt.tile.setAir();
        state.tick++;
        expect(!query(teamA,Items.copper).connected(),"broken");
        compare(Blocks.sorter,true);
        compare(Blocks.invertedSorter,false);
    }

    static void split(Building a,Building b,UnlockableContent c,float capacity){
        float[] shares=allocate(Seq.with(new Request(a,c,.75f*capacity),new Request(b,c,capacity)));
        expect(shares[0]>0 && shares[1]>0 && Math.abs(shares[0]+shares[1]-capacity)<.01f,"one capacity "+java.util.Arrays.toString(shares));
    }

    static void compare(Block sorter,boolean straight){
        var plans=Seq.with(new BuildPlan(5,5,0,Blocks.itemSource,Items.copper),
            new BuildPlan(6,5,0,sorter,Items.copper),new BuildPlan(7,5,0,Blocks.conveyor),new BuildPlan(6,6,1,Blocks.conveyor));
        var f=new Flow(plans,14,14,null);
        var e=new EconFlow(plans,14,14,null);
        long item=Flow.bit(Items.copper);
        expect((f.at(7,5).items==item)==straight && (f.at(6,6).items==item)!=straight &&
            f.at(7,5).items==e.at(7,5).items && f.at(6,6).items==e.at(6,6).items,"plan parity "+sorter);
        expect(turn(sorter,Items.copper,0,0,false,Items.copper)==straight &&
            !turn(sorter,Items.copper,4,0,true,Items.copper),"doctor parity");
    }
}
