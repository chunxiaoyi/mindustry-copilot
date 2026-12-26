package claudectl;

import arc.Events;
import arc.files.Fi;
import arc.struct.Seq;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.UnitBlock.UnitBuild;
import mindustry.world.modules.ItemModule;

import static claudectl.DepotCheck.expect;
import static mindustry.Vars.*;

/** Offline paid commissioning at low stock. Same local designs and first
 * pier observation as StationGridCheck. No scripted production or hauling.
 * Use -Dclaudectl.builderHighStock=true for the high-stock comparison. */
public final class BuilderCommissionCheck{
    static final Team us=Team.sharded;
    final LocalIndustry local=new LocalIndustry();
    final MainLine crew=new MainLine(new Solo());
    CoreBuild core;
    Unit pilot;

    public static void main(String[] args){
        DepotCheck.start(()->{
            ServerSide.shelf();
            Deed.init();
            new BuilderCommissionCheck().check(args[0]);
        });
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
            crew.prepare(core,false);
        }
    }

    void check(String save){
        logic.reset();
        Pilot.reset();
        Deed.reset();
        SeaLanes.reset();
        Auto.board.clear();
        mindustry.io.SaveIO.load(new Fi(save));
        state.set(GameState.State.playing);
        core=us.core();
        // The real carrier needs the bench's seat and simulation-time
        // deposit cooldown. A bare Player.create() cannot deliver inventory.
        Seat.sit();
        expect(!net.active(),"fixture must be offline");
        expect(Seat.player.team()==us,"unexpected player team");
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        Seat.player.itemDepositRate=new Seat.SimulationRate();
        pilot=Seat.player.unit();
        Role.now=Role.ALONE;
        Role.handed=true;
        Auto.board.managed=true;
        // Rewind the observation's half-built power module in memory.
        var site=us.data().buildings.select(b->b.tile.x>=226 && b.tile.x<=239 &&
            b.tile.y>=211 && b.tile.y<=220);
        expect(site.count(b->b.block==Blocks.solarPanel)==8,"wrong observation");
        for(Building b:site) b.tile.remove();
        SeaLanes.survey(core);
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        for(int i=0;i<420;i++) logic.update();
        expect(!core.cheating() && !state.rules.infiniteResources,"materials must be paid");
        expect(local.expand(core),"station not ordered");
        for(int i=0;i<10800;i++) step();
        System.out.println("after station "+core.items+" monos="+us.data().countType(UnitTypes.mono));
        for(int i=0;i<4800 && !local.expand(core);i++) step();
        var plans=new Seq<BuildPlan>();
        for(BuildPlan plan:pilot.plans) plans.add(plan);
        BuildPlan f=plans.find(p->p.block==Blocks.airFactory);
        BuildPlan a=plans.find(p->p.block==Blocks.additiveReconstructor);
        BuildPlan m=plans.find(p->p.block==Blocks.multiplicativeReconstructor);
        expect(f!=null && a!=null && m!=null,"missing T3 order");
        int cost=Plan.cost(plans).get(Items.silicon);
        int target=Boolean.getBoolean("claudectl.builderHighStock")?1100:520;
        int budget=cost+target;
        expect(core.items.get(Items.silicon)>=budget,"insufficient stock");
        // Reserve the rest for other construction as soon as the order is placed.
        core.items.remove(Items.silicon,core.items.get(Items.silicon)-budget);
        int built=0;
        while(built<10800 && !Pilot.queueEmpty()){
            step();
            built++;
        }
        expect(Pilot.queueEmpty() && !plans.contains(p->p.tile().block()!=p.block),"unfinished factory or power route");
        UnitBuild first=(UnitBuild)f.tile().build, second=(UnitBuild)a.tile().build, last=(UnitBuild)m.tile().build;
        expect(Deed.holds(first) && Deed.holds(second) && Deed.holds(last),"missing or unowned machines");
        expect(first.front()==second && second.front()==last,"unaligned machines");
        var exit=LocalIndustry.exit(m);
        expect("reserved unit discharge".equals(Plan.survey(Blocks.mender,exit.x,exit.y,0,null)),
            "a later job could block the final output");
        expect(!"reserved unit discharge".equals(Plan.survey(Blocks.conveyor,exit.x,exit.y,0,null)),
            "a passable belt does not block payloads");
        int stock=core.items.get(Items.silicon);
        int floor=Book.floor(Items.silicon);
        System.out.printf("T3 paid build %d ticks, silicon budget=%d cost=%d left=%d floor=%d%n",
            built,budget,cost,stock,floor);
        expect(stock==target && stock>=floor+200,"wrong post-build stock or insufficient repair reserve");
        expect(us.data().countType(UnitTypes.mega)==0,"existing Mega");
        var deliveries=new ItemModule();
        Events.on(EventType.DepositEvent.class,e->{
            if(e.player==Seat.player && (e.tile==first || e.tile==second || e.tile==last))
                deliveries.add(e.item,e.amount);
        });
        Unit mega=null;
        int monoAt=0,polyAt=0,megaAt=0;
        for(int t=1;t<=14400;t++){
            step();
            if(first.payload!=null && first.payload.unit.type==UnitTypes.mono && monoAt==0) monoAt=t;
            if(second.payload!=null && second.payload.unit.type==UnitTypes.poly && polyAt==0) polyAt=t;
            if(last.payload!=null && last.payload.unit.type==UnitTypes.mega && mega==null){
                mega=last.payload.unit;
                megaAt=t;
            }
            if(t==180 || t%1800==0 || mega!=null && mega.isAdded()){
                System.out.printf("tick=%d grid=%.1f/s power=%.2f/%.2f/%.2f Si=%d supplies=%d inputs=%s %s %s%n",
                    t,first.power.graph.getLastPowerProduced()*60,first.power.status,second.power.status,last.power.status,
                    core.items.get(Items.silicon),Pilot.supplies.size,first.items,second.items,last.items);
            }
            if(mega!=null && mega.isAdded() && Groups.unit.getByID(mega.id)==mega){
                System.out.printf("Mono=%d Poly=%d Mega=%d field=%d ticks (%.2fs), delivered=%s%n",
                    monoAt,polyAt,megaAt,t,t/60f,deliveries);
                expect(monoAt>0 && monoAt<polyAt && polyAt<megaAt && megaAt<t,"stage sequence");
                expect(mega.type==UnitTypes.mega && mega.team==us && mega.within(last,5*tilesize),"wrong exit");
                expect(deliveries.get(Items.lead)==15 && deliveries.get(Items.graphite)==40 &&
                    deliveries.get(Items.titanium)==80 && deliveries.get(Items.metaglass)==40,
                    "expected one batch of real supply deliveries");
                int spent=stock-core.items.get(Items.silicon);
                expect(spent==200 && deliveries.get(Items.silicon)==200,
                    "expected exactly one Mega batch, spent "+spent+" silicon");
                expect(!net.active(),"unexpected network activity");
                return;
            }
        }
        throw new AssertionError("Mega not deployed, stages="+monoAt+"/"+polyAt+"/"+megaAt);
    }
}
