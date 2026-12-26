package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.Pump.PumpBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Synthetic first wave with a single titanium patch. No hand mining,
 * external delivery, power source, drill or factory is pre-installed. */
public final class StrategyCheck{
    public static void main(String[] args){
        start(()->{
            ServerSide.shelf();
            Deed.init();
            new StrategyCheck().run(false,true);
            new StrategyCheck().run(true,false);
            var trial=new StrategyCheck();
            trial.run(true,true);
            trial.baseline();
            new StrategyCheck().ammo();
        });
    }

    CoreBuild core;
    Unit pilot;
    Solo solo;
    int blastRate,elapsed;
    final int[] developed=new int[5];
    int[] stocks;

    /** Consumption at a glass battery brings the replenishment decision
     * forward. The same stock change without that battery does not. */
    void ammo(){
        map(true,true);
        GunRow.reset();
        var row=new GunRow(25,25,0,3,6);
        row.item=Items.metaglass;
        row.side=-1;
        world.tile(26,23).setBlock(Blocks.cyclone,us,0);
        GunRow.all.add(row);
        expect(row.many()==1,"active glass row");
        var demand=new SupplyPlan();
        java.util.function.IntSupplier need=()->{
            demand.sample(core);
            return demand.get(Items.metaglass).forecast(core,0,600,
                GunRow.all.contains(r->r.item==Items.metaglass && r.many()>0));
        };
        core.items.set(Items.metaglass,2000);
        expect(need.getAsInt()==0,"no shortage yet");
        state.tick+=1800;
        core.items.set(Items.metaglass,1800);
        expect(need.getAsInt()==0,"do not overreact to a single draw");
        state.tick+=1800;
        core.items.set(Items.metaglass,1600);
        demand.get(Items.metaglass).reserve=900;
        int target=need.getAsInt();
        expect(target>1600 && target<=core.storageCapacity,"anticipate glass depletion");
        core.items.set(Items.metaglass,target);
        expect(need.getAsInt()==0,"no repeat after replenishment");
        row.item=Items.lead;
        core.items.set(Items.metaglass,1600);
        expect(need.getAsInt()==0,"other ammo does not need glass");
        GunRow.reset();
    }

    void map(boolean secure,boolean funded){
        logic.reset();
        Pilot.reset();
        Deed.reset();
        SeaLanes.reset();
        Auto.board.clear();
        state.rules.defaultTeam=us;
        state.rules.waves=state.rules.canGameOver=false;
        world.loadGenerator(80,80,tiles->{
            for(int x=0;x<80;x++) for(int y=0;y<80;y++){
                Block floor=x>=52 && x<=54 && y>=31 && y<=33 ? Blocks.tar :
                    x>=58 && x<=60 && y>=32 && y<=35 ? Blocks.water : Blocks.stone;
                Block ore=x>=54 && x<=57 && y>=39 && y<=42 ? Blocks.oreTitanium : Blocks.air;
                tiles.set(x,y,new Tile(x,y,floor,ore,Blocks.air));
            }
            tiles.get(40,40).setBlock(Blocks.coreNucleus,us,0);
        });
        logic.play();
        state.wave=1;
        core=us.core();
        if(!secure) core.health=core.maxHealth*.75f;
        Book.reset();
        Seat.sit();
        pilot=UnitTypes.alpha.spawn(us,core.x,core.y);
        Seat.player.unit(pilot);
        Seat.player.itemDepositRate=new Seat.SimulationRate();
        Role.now=Role.ALONE;
        Role.handed=true;
        Auto.board.managed=true;
        for(var item:new mindustry.type.Item[]{Items.copper,Items.lead,Items.graphite,Items.silicon,
            Items.metaglass,Items.thorium,Items.plastanium}) core.items.set(item,5000);
        core.items.set(Items.titanium,900);
        if(!funded) core.items.set(Items.silicon,0);
        SeaLanes.survey(core);
        for(int t=0;t<120;t++) logic.update();
        expect(!net.active() && !state.rules.infiniteResources && !core.cheating(),"require paid offline yard");
        expect(indexer.hasOre(Items.titanium) && us.data().buildings.size==1,"titanium and a bare core");
        expect(us.data().countType(UnitTypes.mono)==0 && !Development.inspect(core).factory(),"no starter fleet");
        solo=new Solo();
        elapsed=0;
    }

    void step(){
        double before=state.tick;
        Pilot.tick();
        pilot.updateBuilding(true);
        logic.update();
        if(state.tick==before) state.tick++;
        solo.industry.supply(core);
        if(++elapsed<=18000 && elapsed%3600==0){
            stocks[elapsed/3600-1]=core.items.get(Items.titanium);
        }
    }

    void run(boolean secure,boolean funded){
        stocks=developed;
        map(secure,funded);
        boolean invest=secure && funded;
        int powerOrder=-1,firstPower=-1,drillOrder=-1,connected=-1,receipt=-1;
        Building generator=null,drill=null;
        int low=core.items.get(Items.titanium);
        for(int t=0;t<(invest?18000:1800);t++){
            solo.strategy.observe(core);
            if(t%60==0 && receipt<0){
                Auto.board.outlook(secure,null,0);
                solo.strategy.invest(solo,core);
                if(invest && t==0) expect(solo.strategy.pending(Items.titanium),"missing mining objective before power");
            }
            for(var p:pilot.plans){
                expect(invest,"investment during emergency or without silicon");
                expect(!(p.block instanceof Drill) || p.block==Blocks.blastDrill,"ordered lower tier "+p.block);
                expect(p.block!=Blocks.airFactory,"mine depends on an air factory");
                if(p.block==Blocks.steamGenerator && powerOrder<0) powerOrder=t;
                if(p.block==Blocks.blastDrill && drillOrder<0) drillOrder=t;
            }
            step();
            expect(pilot.mineTile==null && us.data().countType(UnitTypes.mono)==0,"unrelated mining");
            if(generator==null) generator=us.data().buildings.find(b->b.block==Blocks.steamGenerator);
            if(drill==null) drill=us.data().buildings.find(b->b.block==Blocks.blastDrill);
            if(firstPower<0 && generator!=null && generator.getPowerProduction()>0) firstPower=t;
            if(connected<0 && drill!=null && generator!=null && drill.power.graph==generator.power.graph &&
                drill.power.status>.95f) connected=t;
            int stock=core.items.get(Items.titanium);
            low=Math.min(low,stock);
            if(connected>=0 && receipt<0 && stock>low) receipt=t;
            if(receipt>=0 && t>receipt+600 && Pilot.queueEmpty()) break;
        }
        if(!invest){
            expect(Pilot.queueEmpty() && us.data().buildings.size==1 && core.items.get(Items.titanium)==900,
                "unfunded or unsafe base must defer investment");
            System.out.println((secure?"no silicon":"damaged core")+", no investment");
            return;
        }
        System.out.printf("oil order=%d producing=%d blast order=%d connected=%d first receipt=%d ticks%n",
            powerOrder,firstPower,drillOrder,connected,receipt);
        expect(powerOrder>=0 && firstPower>powerOrder && drillOrder>firstPower &&
            connected>drillOrder && receipt>=connected,"incomplete commissioning");
        expect(!solo.strategy.pending(Items.titanium),"did not observe the running drill and stock increase");
        expect(Pilot.queueEmpty() && us.data().buildings.contains(b->b instanceof PumpBuild p && p.liquidDrop==Liquids.oil),
            "unfinished oil station");
        expect(us.data().buildings.count(b->b.block instanceof Drill)==1,
            "unexpected extra mine");
        int before=core.items.get(Items.titanium);
        for(int t=0;t<3600;t++) step();
        int delivered=core.items.get(Items.titanium)-before;
        blastRate=delivered;
        System.out.printf("blast @%d,%d Ti stocks initial 900 low %d, steady %d -> %d, delivered %d/min, grid %.1f/s%n",
            drill.tileX(),drill.tileY(),low,before,before+delivered,delivered,drill.power.graph.getPowerBalance()*60f);
        expect(delivered>0 && drill.isValid() && drill.power.graph==generator.power.graph &&
            drill.power.status>.95f && Pilot.queueEmpty(),"no sustained paid mine receipts");
        while(elapsed<18000) step();
    }

    /** Same starting stock, ore and route planner. Force only the competing
     * unpowered quote, then let the real pilot pay, build and transport. */
    void baseline(){
        stocks=new int[5];
        map(true,true);
        Drill cheap=solo.digger(Items.titanium,core);
        var field=MineInvestment.field(core,Items.titanium,(Drill)Blocks.blastDrill);
        var alt=MineInvestment.quote(core,Items.titanium,field,cheap,null);
        expect(alt!=null && cheap.consPower==null && !alt.forecast(),"no conventional alternative");
        Auto.board.outlook(true,null,0);
        expect(solo.industry.extract(core,alt.line()),"alternative not ordered");
        int receipt=-1,low=core.items.get(Items.titanium);
        for(int t=0;t<18000;t++){
            step();
            int count=core.items.get(Items.titanium);
            low=Math.min(low,count);
            if(count>low && receipt<0) receipt=t;
            if(receipt>=0 && t>receipt+600 && Pilot.queueEmpty()) break;
        }
        int before=core.items.get(Items.titanium);
        for(int t=0;t<3600;t++) step();
        int received=core.items.get(Items.titanium)-before;
        System.out.printf("baseline %d %s first receipt=%d low=%d steady=%d/min, blast=%d/min%n",
            us.data().buildings.count(b->b.block==cheap),cheap.name,receipt,low,received,blastRate);
        expect(receipt>=0 && received>0 && received<blastRate && Pilot.queueEmpty(),"check baseline receipts");
        while(elapsed<18000) step();
        System.out.printf("net titanium stocks at minutes 1..5: unpowered %s, oil + blast %s%n",
            java.util.Arrays.toString(stocks),java.util.Arrays.toString(developed));
        expect(developed[4]>stocks[4],"five-minute investment did not pay back in titanium");
    }
}
