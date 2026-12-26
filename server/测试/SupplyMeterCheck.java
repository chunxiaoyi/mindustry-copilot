package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild;
import static claudectl.DepotCheck.*;
import static claudectl.SupplyMeter.*;
import static mindustry.Vars.*;

/** Isolated v160.9, real conveyor, turret and recipe cycles. The press
 * refill fixture injects metered inputs after consumption on purpose. */
public final class SupplyMeterCheck{
    public static void main(String[] args){ start(SupplyMeterCheck::check); }
    static Building place(int x,int y,Block b){
        world.tile(x,y).setBlock(b,us,0);
        return world.build(x,y);
    }
    static void advance(int n){
        for(int i=0;i<n;i++){
            step();
            tick(us);
        }
    }
    static void step(){
        double t=state.tick;
        logic.update();
        // No network host owns the clock in this isolated fixture.
        if(state.tick==t) state.tick++;
    }
    static void check(){
        yard();
        var gun=(ItemTurretBuild)place(12,10,Blocks.duo);
        var source=place(10,10,Blocks.itemSource);
        source.configured(Seat.player.unit(),Items.copper);
        var belt=place(11,10,Blocks.conveyor);
        tick(us);
        expect(!query(gun,Items.copper).known(),"no baseline arrivals");
        advance(360);
        var copper=query(gun,Items.copper);
        var expected=gun.totalAmmo/((ItemTurret)gun.block).ammoTypes.get(Items.copper).ammoMultiplier;
        expect(copper.known() && copper.received()>0 && Math.abs(copper.received()-expected)<.01f &&
            Math.abs(copper.rate()-expected/6f)<.01f && !copper.active() && copper.dryTicks()==0,"copper "+copper+" "+expected);
        belt.tile.setAir();
        gun.ammo.clear();
        gun.totalAmmo=0;
        advance(700);
        var dry=query(gun,Items.copper);
        expect(dry.dryTicks()>=690 && dry.received()==0 && dry.demand()>0,"outage "+dry);
        expect(summary().contains("dry") && summary().isEmpty(),"one dry report");
        gun.enabled=false;
        advance(2);
        expect(!query(gun,Items.copper).active() && query(gun,Items.copper).dryTicks()==0 && summary().isEmpty(),"off is not recovery");
        gun.enabled=true;
        place(11,10,Blocks.conveyor);
        advance(180);
        expect(summary().contains("resupplied"),"actual recovery");
        gun.tile.setAir();
        var newer=place(12,10,Blocks.duo);
        expect(!query(newer,Items.copper).known() && !query(gun,Items.copper).known(),"replacement");
        expect(!query(newer,Items.sand).known() && !query(newer,Liquids.water).known(),"unknown");
        query(newer,Items.graphite);
        advance(10);
        expect(!query(newer,Items.graphite).active(),"one shortage per turret");
        world.tile(11,10).setAir();
        var swapped=(ItemTurretBuild)newer;
        swapped.ammo.clear();
        swapped.totalAmmo=0;
        swapped.handleItem(us.core(),Items.graphite);
        advance(1);
        expect(query(newer,Items.graphite).received()==1 && !query(newer,Items.copper).active(),"switched ammo");
        swapped.ammo.clear();
        swapped.totalAmmo=0;
        advance(10);
        expect(query(newer,Items.graphite).dryTicks()==10 && query(newer,Items.copper).dryTicks()==0,"only current ammo dries up");
        yard();
        expect(!query(newer,Items.copper).known(),"map reset");
        var press=place(20,20,Blocks.multiPress);
        var plain=place(30,20,Blocks.graphitePress);
        var factory=(UnitFactoryBuild)place(40,20,Blocks.airFactory);
        var wave=place(60,20,Blocks.wave);
        var pump=place(58,20,Blocks.liquidSource);
        pump.configured(Seat.player.unit(),Liquids.water);
        place(59,20,Blocks.conduit);
        place(22,20,Blocks.powerSource);
        press.items.set(Items.coal,6);
        press.liquids.set(Liquids.water,5);
        tick(us);
        query(press,Items.coal);
        query(press,Liquids.water);
        query(wave,Liquids.water);
        expect(!query(factory,Items.silicon).known(),"no active unit recipe");
        int coal=0;
        float water=0;
        for(int i=0;i<360;i++){
            step();
            coal+=6-press.items.get(Items.coal);
            water+=5-press.liquids.get(Liquids.water);
            press.items.set(Items.coal,6);
            press.liquids.set(Liquids.water,5);
            press.items.set(Items.graphite,0);
            tick(us);
            tick(us);
        }
        var a=query(press,Items.coal);
        var b=query(press,Liquids.water);
        System.out.println("same-tick actual "+coal+" "+water+" measured "+a+" "+b);
        expect(coal>0 && water>0 && a.received()==coal && Math.abs(b.received()-water)<.01f,"consumption and refill");
        expect(!a.lowerBound() && !b.lowerBound() && b.observedTicks()==360,"period and precision");
        var discovered=query(plain,Items.coal);
        expect(discovered.known() && discovered.dryTicks()>120,"auto discovery "+discovered);
        var wet=query(wave,Liquids.water);
        expect(wet.received()>0 && Math.abs(wet.received()-wave.liquids.get(Liquids.water))<.01f,"pipe receipts "+wet);
        expect(!query(wave,Liquids.oil).active(),"wrong liquid");
        factory.currentPlan=0;
        query(factory,Items.silicon);
        press.items.set(Items.graphite,press.block.itemCapacity);
        press.liquids.clear();
        advance(80);
        var full=query(press,Liquids.water);
        expect(!full.active() && full.dryTicks()==0,"blocked output "+full);
        var factorySupply=query(factory,Items.silicon);
        expect(factorySupply.known() && factorySupply.lowerBound() && !factorySupply.active(),"unpowered hangar "+factorySupply);
        factory.currentPlan=-1;
        advance(1);
        expect(!query(factory,Items.silicon).known(),"unit plan reset");
        advance(610);
        var wanted=new arc.struct.Seq<mindustry.type.Item>();
        outages(us,wanted,2);
        expect(wanted.size==1 && wanted.first()==Items.graphite,"dry inputs must trigger product diagnosis "+wanted);
        state.tick+=90;
        tick(us);
        expect(!query(press,Items.coal).known(),"gap in observation");
        reset();
        expect(!query(press,Items.coal).known(),"explicit reset");
        System.out.println("copper "+copper+" dry "+dry);
    }
}
