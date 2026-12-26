package claudectl;

import arc.files.Fi;
import arc.struct.*;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.*;
import mindustry.world.blocks.production.Pump.PumpBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Paid replay of an oil pool on a base with neither a hangar nor Monos.
 * Use the private 8.1 second pier observation and local fuel catalog.
 * richOpening changes only the wave number in the in-memory copy. */
public final class OilCommissionCheck{
    final LocalIndustry local=new LocalIndustry();
    final MainLine crew=new MainLine(new Solo());
    final ObjectSet<Building> old=new ObjectSet<>();
    CoreBuild core;
    Unit pilot;
    int clearances;

    public static void main(String[] args){
        DepotCheck.start(()->{
            ServerSide.shelf();
            Deed.init();
            new OilCommissionCheck().check(args[0]);
        });
    }

    void noFleet(){
        expect(!us.data().buildings.contains(b->b.block==Blocks.airFactory) &&
            us.data().countType(UnitTypes.mono)==0,"unexpected air factory or Mono");
    }

    void step(){
        double before=state.tick;
        Pilot.tick();
        pilot.updateBuilding(true);
        logic.update();
        if(state.tick==before) state.tick++;
        local.supply(core);
        if(Auto.board.clearance.pending()){
            crew.survey(core,Auto.board);
            if(crew.prepare(core,false)) clearances++;
        }
        noFleet();
    }

    void check(String save){
        logic.reset();
        Pilot.reset();
        SeaLanes.reset();
        Deed.reset();
        Auto.board.clear();
        mindustry.io.SaveIO.load(new Fi(save));
        state.set(GameState.State.playing);
        // Freeze the timer, not the production planner's defence check.
        state.rules.waveTimer=state.rules.canGameOver=false;
        state.wavetime=Math.max(1,state.wavetime);
        if(Boolean.getBoolean("claudectl.richOpening")) state.wave=1;
        int wave=state.wave;
        core=us.core();
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        Seat.sit();
        pilot=UnitTypes.alpha.spawn(us,core.x,core.y);
        Seat.player.unit(pilot);
        Seat.player.itemDepositRate=new Seat.SimulationRate();
        Role.now=Role.ALONE;
        Role.handed=true;
        Auto.board.managed=true;
        SeaLanes.survey(core);
        for(int i=0;i<180;i++) logic.update();
        old.addAll(us.data().buildings);
        System.out.printf("wave=%d core=%d,%d stock=%s power blocks=%d monos=%d air=%d%n",
            state.wave,core.tile.x,core.tile.y,core.items,us.data().buildings.count(b->b.power!=null),
            us.data().countType(UnitTypes.mono),us.data().buildings.count(b->b.block==Blocks.airFactory));
        expect(!net.active() && !state.rules.infiniteResources && !core.cheating(),"offline paid replay only");
        noFleet();
        int ordered=-1;
        for(int i=0;i<10800;i++){
            if(i%60==0 && Pilot.queueEmpty() && !Auto.board.clearance.pending()){
                Auto.board.outlook(true,null,0);
                if(local.power(core) && pilot.plans.indexOf(p->p.block==Blocks.steamGenerator)>=0){
                    ordered=i;
                    break;
                }
            }
            step();
        }
        expect(ordered>=0,"no oil station ordered, clearance batches "+clearances);
        var plans=new Seq<BuildPlan>();
        for(BuildPlan p:pilot.plans) plans.add(p);
        expect(!plans.contains(p->p.block==Blocks.airFactory),"ordered an air factory with power");
        System.out.printf("ordered=%d pieces=%d price=%s%n",ordered,plans.size,Plan.cost(plans).toSeq());
        int built=0;
        while(built<18000 && (!Pilot.queueEmpty() || Auto.board.clearance.pending())){
            step();
            built++;
        }
        expect(Pilot.queueEmpty() && !Auto.board.clearance.pending() &&
            !plans.contains(p->p.tile().block()!=p.block),"unfinished station");
        for(int i=0;i<3600;i++) step();
        var additions=us.data().buildings.select(b->!old.contains(b));
        var steam=additions.select(b->b.block==Blocks.steamGenerator);
        var coal=additions.select(b->b.block==Blocks.coalCentrifuge);
        var pumps=additions.select(b->b instanceof PumpBuild p && p.liquidDrop==Liquids.oil);
        var water=additions.select(b->b instanceof PumpBuild p && p.liquidDrop==Liquids.water);
        System.out.printf("built=%d clearances=%d steam=%s coal=%s oil=%s water=%s%n",
            built,clearances,sites(steam),sites(coal),sites(pumps),sites(water));
        expect(pumps.any() && steam.any() && coal.any(),"missing oil-to-steam equipment");
        var graph=steam.first().power.graph;
        expect(additions.contains(b->b.block==Blocks.powerNode && b.power.graph==graph),
            "no usable power takeoff");
        for(int k=1;k<=3;k++){
            double output=0,netEnergy=0;
            int running=0;
            for(int i=0;i<1200;i++){
                step();
                for(Building b:steam){
                    expect(b.isValid() && b.power.graph==graph && b.liquids.get(Liquids.oil)==0,
                        "lost generator, split power or mixed fuel");
                    output+=b.getPowerProduction();
                }
                for(Building b:coal){
                    expect(b.isValid() && b.power.graph==graph && b.liquids.get(Liquids.water)==0,
                        "lost centrifuge, split power or mixed fuel");
                    if(b.efficiency>0) running++;
                }
                netEnergy+=graph.getLastPowerProduced()-graph.getLastPowerNeeded();
            }
            System.out.printf("window=%d steam=%.1f/s grid net=%.1f/s centrifuge ticks=%d%n",
                k,output/20,netEnergy/20,running);
            expect(output/20>300 && netEnergy>0 && running>0,"no sustained net generation in window "+k);
        }
        expect(state.wave==wave && !Groups.unit.contains(u->u.team==state.rules.waveTeam),"unexpected wave");
        expect(Pilot.queueEmpty() && !Auto.board.clearance.pending() && !net.active(),"pending work");
    }

    static String sites(Seq<Building> list){
        return list.toString(" ",b->b.block.name+"@"+b.tile.x+","+b.tile.y);
    }
}
