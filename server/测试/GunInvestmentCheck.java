package claudectl;

import mindustry.content.*;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Paid-world balance checks. Does not assume all compatible rounds are interchangeable. */
public final class GunInvestmentCheck{
    public static void main(String[] args){
        System.setProperty("claudectl.batteryC","true");
        System.setProperty("claudectl.investmentA","true");
        System.setProperty("claudectl.supplyD","true");
        start(()->{
            yard();
            var core=us.core();
            var plastic=Items.plastanium;
            var glass=Items.metaglass;
            var kind=(ItemTurret)Blocks.cyclone;
            world.tile(35,40).setBlock(kind,us,0);
            var gun=(ItemTurretBuild)world.build(35,40);
            core.items.set(Items.copper,core.storageCapacity);
            core.items.set(Items.plastanium,96);
            core.items.set(Items.metaglass,0);
            gun.handleStack(plastic,6,Seat.player.unit());
            AmmoDemand.observe(core);
            expect(AmmoDemand.inUse(plastic) && !AmmoDemand.inUse(glass),"only observed round");
            expect(Book.floor(plastic)>=15,"two reloads reserved");
            var defense=new DefenseAssessment(null);
            gun.handleStack(glass,1,Seat.player.unit());
            var primary=kind.ammoTypes.get(glass);
            var backup=kind.ammoTypes.get(plastic);
            float front=AmmoEndurance.lasting(gun,primary,10);
            float behind=AmmoEndurance.lasting(gun,backup,10);
            float full=10*AmmoWorth.against(kind,primary,UnitTypes.dagger);
            float expected=full*front+10*Math.min(1-front,behind)*AmmoWorth.against(kind,backup,UnitTypes.dagger);
            float actual=defense.volley(gun,primary,UnitTypes.dagger,10,full);
            expect(actual>full*front && Math.abs(actual-expected)<.01 && AmmoDemand.loaded(gun)==glass,
                "price both magazine entries within one contact without changing their order");
            gun.ammo.clear();
            gun.totalAmmo=0;
            gun.handleStack(plastic,6,Seat.player.unit());
            var late=new GunInvestment.Request(GunInvestment.Cause.surplus,3,4,2,1);
            var early=new GunInvestment.Request(GunInvestment.Cause.surplus,8,4,10,1);
            var breach=GunInvestment.due(1,1,0,1);
            var shortfall=GunInvestment.quote(core,kind,null,plastic,4,late);
            expect(shortfall.count()==0 && shortfall.limiting()==plastic && shortfall.cost()==96,
                "copper full, gun and first two loads cannot consume the last emergency reserve");
            expect(GunInvestment.quote(core,kind,null,plastic,4,breach).count()==1,
                "imminent gap overrides buffer without buying an entire discretionary batch");
            core.items.set(plastic,145);
            expect(GunInvestment.quote(core,kind,null,plastic,4,late).count()==1,"shrink before committing");
            var stock=Auto.board.supply.get(plastic);
            stock.promised=50;
            expect(GunInvestment.quote(core,kind,null,plastic,4,late).count()==0,"respect pending work");
            stock.promised=0;
            expect(GunInvestment.quote(core,kind,null,plastic,4,early).count()==0,"no supplier before distant threat");
            stock.verified=state.tick;
            stock.offered=100;
            expect(GunInvestment.quote(core,kind,null,plastic,4,early).count()==1,"confirmed replenishment");
            stock.outpaced=true;
            expect(GunInvestment.quote(core,kind,null,plastic,4,early).count()==0,"outpaced supplier");
            gun.ammo.clear();
            gun.totalAmmo=0;
            state.tick+=120;
            AmmoDemand.observe(core);
            expect(AmmoDemand.inUse(plastic),"short dry interval keeps backup request alive");
            gun.handleStack(glass,4,Seat.player.unit());
            state.tick+=120;
            AmmoDemand.observe(core);
            expect(AmmoDemand.inUse(glass) && !AmmoDemand.inUse(plastic),"new primary replaces fallback");
            gun.tile.setAir();
            state.tick+=120;
            AmmoDemand.observe(core);
            expect(!AmmoDemand.inUse(glass),"destroyed gun releases demand");
            Book.reset();
            expect(!AmmoDemand.inUse(plastic),"reset");
        });
    }
}
