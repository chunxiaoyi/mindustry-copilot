package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild;

import static mindustry.Vars.*;

/** One ledger, shared by the frontline and the economy. Orders continue
 * to go through Herd and the logistics processor. A reservation for an
 * upcoming trip is not an order, nor evidence of an actual delivery. */
final class UnitDirector{
    record Allocation(int defense,int production,int defenseGap,int productionGap,int replacements){}
    record Report(Allocation trips,int freeCarriers,int busy,int inProduction,int tripTicks,long delivered,
                  int mining,int repair,int fighting,int recovering,int protectedUnits,
                  int lost,float buildSpeed,String factory){}
    private final FlightOrder flight=new FlightOrder();
    private final IntMap<Unit> previous=new IntMap<>();
    private int lost;
    private double next,unmet=-1,review;
    private Report report;
    private Object map;

    Report report(){ return report; }
    boolean owns(Building b){ return flight.owns(b); }
    void stop(){ flight.stop(); report=null; }
    mindustry.type.Item shortage(){ return flight.shortage; }
    boolean needsAmmo(){ return report!=null && report.trips.defenseGap>0; }
    float hands(){
        return report==null?0:report.buildSpeed;
    }

    /** One aircraft can cover at most one share. Existing assignments
     * are repooled by Haul. Production receives the unfilled balance
     * immediately when an urgent ammunition run takes priority. */
    static Allocation split(int defense,int production,int ready,int pending){
        int d=Math.min(defense,ready),p=Math.min(production,ready-d);
        return new Allocation(d,p,defense-d,production-p,Math.max(0,defense+production-d-p-pending));
    }

    void reset(){
        flight.reset();
        previous.clear();
        map=world.tiles;
        lost=0;
        report=null;
        unmet=-1;
        next=review=0;
    }

    void update(Board board,CoreBuild core,LocalIndustry industry){
        if(map!=world.tiles) reset();
        if(state.tick<next) return;
        next=state.tick+30;
        HaulAuto haul=(HaulAuto)Auto.algos.find(a->a instanceof HaulAuto && a.on);
        HaulDemand demand=haul==null?null:haul.demand();
        boolean authorized=demand!=null && demand.available();
        int mine=0,repair=0,combat=0,healing=0,locked=0,idle=0,building=0,busy=0;
        float work=0;
        var team=core.team.data();
        var pilot=Seat.player.unit();
        for(var e:previous) if(e.value.dead) lost++;
        previous.clear();
        for(Unit u:team.units){
            if(!u.isValid() || u.spawnedByCore) continue;
            previous.put(u.id,u);
            if(haul!=null && haul.assigned(u)){ busy++; continue; }
            if(u==pilot) continue; // counted separately by MainLine
            if(!Herd.commandable(u) || u.flag!=0 || u instanceof Payloadc p && p.hasPayload()){ locked++; continue; }
            if(Herd.holds(u,"heal")){ healing++; continue; }
            if(Herd.holds(u,"army")){ combat++; continue; }
            if(Herd.holds(u,"fix") || Herd.holds(u,"hold")){ repair++; continue; }
            if(Herd.holds(u,"mine")){ mine++; continue; }
            boolean assisting=Herd.holds(u,"hands");
            if(!assisting && (Herd.personal(u) || !Herd.idle(u) || u.stack.amount>0)){ locked++; continue; }
            if(u.healthf()<.5f){ healing++; continue; }
            if(u.canBuild() && (assisting || u.type==UnitTypes.poly || u.type==UnitTypes.mega)){
                work+=u.type.buildSpeed;
            }else if(Haul.carrier(u.type) && Haul.free(u)) idle++;
        }
        for(var b:team.buildings) if(b instanceof UnitFactoryBuild f && f.unit()==UnitTypes.flare &&
            f.enabled && (f.payload!=null || f.progress>0 && f.efficiency>0)) building++;
        int d=authorized?demand.defense():0, p=authorized?demand.production():0;
        var trips=split(d,p,idle+busy,building);
        if(trips.replacements==0) unmet=-1;
        else if(unmet<0) unmet=state.tick;
        // Do not buy a plane for a single tick of hunger. Allow the
        // regular line and hand delivery to take over first.
        int trip=authorized?demand.tripTicks():0;
        boolean persistent=unmet>=0 && state.tick-unmet>=
            (trips.defenseGap>0 || demand.urgency()>=70 ? 300 : Math.max(600,Math.min(1800,trip)));
        boolean permit=board.managed && haul!=null && haul.permitsFlights();
        flight.tick(core,industry,permit && (authorized || flight.invested()),
            persistent && building==0,trips.defenseGap>0,permit && haul.needsPost(core));
        report=new Report(trips,idle,busy,building,trip,demand==null?0:demand.delivered(),
            mine,repair,combat,healing,locked,lost,work,flight.state());
        if(state.tick>=review && (d+p+busy+building>0 || report.delivered>0)){
            review=state.tick+900;
            Auto.log("units","service",report.toString());
        }
    }
}
