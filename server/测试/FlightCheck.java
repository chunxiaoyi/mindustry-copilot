package claudectl;

import arc.struct.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** An unattended, dry gun, a paid air line and no carriers. No player supply
 * orders or scripted movement. Observe cargo leaving the live transport and
 * ammo entering the gun in the same frame, then watch the idle factory. */
public final class FlightCheck{
    public static void main(String[] args){
        start(FlightCheck::check);
    }

    static void check(){
        boolean halt=Boolean.getBoolean("claudectl.haltFlight");
        ServerSide.shelf();
        Deed.init();
        yard();
        Seat.player.unit().remove();
        Seat.sit();
        Unit pilot=UnitTypes.alpha.spawn(us,us.core().x,us.core().y);
        Seat.player.unit(pilot);
        Seat.player.itemDepositRate=new Seat.SimulationRate();
        Pilot.reset();
        Herd.reset();
        Auto.board.clear();
        Auto.board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        world.tile(29,40).setBlock(Blocks.airFactory,us,0);
        var factory=(UnitFactoryBuild)world.build(29,40);
        factory.configured(pilot,UnitTypes.mono);
        Deed.take(factory,"solo");
        for(int d=1;d<=3;d++)
            world.tile(29+3*arc.math.geom.Geometry.d4x(d),40+3*arc.math.geom.Geometry.d4y(d))
                .setBlock(Blocks.largeSolarPanel,us,0);
        world.tile(72,66).setBlock(Blocks.salvo,us,0);
        var gun=(ItemTurretBuild)world.build(72,66);
        Deed.take(gun,"solo");
        for(int i=0;i<4;i++) UnitTypes.mono.spawn(us,(29+i)*tilesize,32*tilesize);
        for(int i=0;i<120;i++) logic.update();
        expect(!net.active() && !state.rules.infiniteResources && !us.core().cheating(),"offline paid yard only");
        expect(factory.unit()==UnitTypes.mono && factory.front()==null && Deed.holds(factory) &&
            factory.power.graph.getLastPowerProduced()>0,"idle, powered factory");
        expect(!gun.hasAmmo() && Haul.carriers(us).isEmpty(),"no supplied gun or transport at start");
        var haul=new HaulAuto();
        var crew=new Crew();
        Auto.add(haul);
        Auto.add(crew);
        haul.on=crew.on=true;
        var units=new UnitDirector();
        // DepotCheck runs the entire simulation in one application callback.
        // Pump the deferred config events (including Deed) once per frame.
        var events=new arc.util.TaskQueue();
        arc.Core.app=new arc.mock.MockApplication(){
            @Override public void post(Runnable r){ events.post(r); }
        };
        int gap=0,planned=0,launched=0,owned=0,pickup=0,drop=0,received=0;
        Unit returning=null;
        int stored=0;
        mindustry.type.Item held=null;
        var born=new IntSet();
        int stock=us.core().items.get(Items.silicon);
        for(int t=1;t<=14400;t++){
            events.run();
            Gate.frame();
            Herd.tick();
            Auto.board.tidy();
            if(haul.on && t%60==0) haul.run(Auto.board);
            if(t%30==0){
                Auto.board.outlook(true,null,0);
                units.update(Auto.board,us.core(),null);
                if(gap==0 && units.needsAmmo()) gap=t;
            }
            if(t%20==0) crew.run(Auto.board);
            if(factory.unit()==UnitTypes.flare && planned==0) planned=t;
            int ammo=gun.totalAmmo;
            Unit flying=null;
            for(Unit u:Groups.unit) if(u.team==us && u.type==UnitTypes.flare){
                born.add(u.id);
                if(launched==0) launched=t;
                if(u.controller() instanceof LogicAI ai && Haul.ours(ai.controller)){
                    if(owned==0) owned=t;
                    if(u.stack.amount>0){
                        if(pickup==0) pickup=t;
                        if(halt && returning==null){
                            returning=u;
                            held=u.item();
                            stored=us.core().items.get(held)+u.stack.amount;
                            haul.on=false;
                            haul.stop();
                            haul.stop();
                        }
                        if(u.within(gun,14*tilesize)) flying=u;
                    }
                }
            }
            int before=flying==null?0:flying.stack.amount;
            double tick=state.tick;
            Pilot.tick();
            pilot.updateBuilding(true);
            logic.update();
            if(state.tick==tick) state.tick++;
            if(returning!=null && t>pickup+900){
                expect(!gun.hasAmmo() && returning.isValid() && returning.stack.amount==0 &&
                    us.core().items.get(held)==stored && !(returning.controller() instanceof LogicAI),
                    "cargo was not returned on stop "+returning.stack+" "+us.core().items.get(held)+"/"+stored);
                expect(units.report().delivered()==0 && born.size==1,"returned cargo is not delivered");
                System.out.println("cargo returned and carrier released");
                return;
            }
            if(gun.totalAmmo>ammo){
                expect(flying!=null && flying.stack.amount<before,"ammunition came from another source");
                received+=before-flying.stack.amount;
                if(drop==0) drop=t;
            }
            if(t%1800==0) System.out.println("flight t="+t+" plan="+factory.unit()+" progress="+factory.progress+
                " items="+factory.items+" flares="+born.size+" ammo="+gun.totalAmmo+" "+haul.line());
            if(drop>0 && t>drop+4800) break;
        }
        System.out.printf("Flare demand=%d order=%d field=%d bound=%d cargo=%d receipt=%d ammo=%d delivered=%d built=%d silicon=%d%n",
            gap,planned,launched,owned,pickup,drop,gun.totalAmmo,received,born.size,stock-us.core().items.get(Items.silicon));
        expect(!halt && gap>0 && planned>gap && launched>planned && owned>=launched && pickup>=owned && drop>=pickup,"missing flight stage");
        expect(gun.hasAmmo() && us.core().items.get(Items.silicon)<stock,"paid shipment");
        expect(units.report().delivered()==received && !units.needsAmmo(),"wrong delivery feedback "+units.report());
        expect(born.size==1 && factory.unit()==UnitTypes.mono && !units.owns(factory) &&
            Deed.holds(factory) && !Pilot.targets.containsKey(factory),"could not return the factory "+Deed.why(factory));
        expect(!net.active(),"unexpected network activity");
    }
}
