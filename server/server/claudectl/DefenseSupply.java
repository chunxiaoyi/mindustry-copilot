package claudectl;

import arc.struct.Seq;
import mindustry.gen.Building;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.Pump.PumpBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import java.util.*;

/** One read-only planning pass. A cut means loss of fixed resupply, not
 * instant silence: local buffers and player deliveries can still help.
 * A null cut includes unknown routes and never proves redundancy. */
final class DefenseSupply{
    enum Kind{ POWER, LIQUID, AMMO }
    record Point(Building building, Kind kind, int guns){}
    record Status(boolean ready, boolean noPower, boolean noLiquid, boolean noAmmo, Point critical){}
    private final Map<Building,Status> guns=new IdentityHashMap<>();
    private Point worst;
    Status get(Building gun){ return guns.get(gun); }
    Point critical(){ return worst; }

    static DefenseSupply inspect(CoreBuild core){
        DefenseSupply result=new DefenseSupply();
        if(core==null || !core.isValid() || Seat.player==null || core.team!=Seat.player.team()) return result;
        var grids=new IdentityHashMap<PowerGraph,Map<Building,Building>>();
        var loads=new LinkedHashMap<Building,List<TurretBuild>>();
        for(TurretBuild gun:Firepower.installed()){
            Turret kind=(Turret)gun.block;
            boolean live=Firepower.shot(gun)!=null;
            boolean needsLiquid=kind instanceof LiquidTurret || kind.coolant!=null &&
                (!kind.coolant.optional || kind instanceof LaserTurret);
            boolean power=false,liquid=false,ammo=false;
            if(!gun.cheating()){
                if(kind.consPower!=null){
                    power=gun.power==null || gun.power.status<=0.001f;
                    if(gun.enabled && gun.power!=null && gun.power.graph!=null){
                        var cut=grids.computeIfAbsent(gun.power.graph,DefenseSupply::cuts).get(gun);
                        if(cut!=null) add(loads,cut,gun);
                    }
                }
                if(needsLiquid){
                    liquid=kind instanceof LiquidTurret ? !gun.hasAmmo() :
                        gun.liquids==null || gun.liquids.currentAmount()<=0 || !kind.coolant.consumes(gun.liquids.current());
                    if(gun.enabled) trace(loads,gun,true);
                }
                if(kind instanceof ItemTurret){
                    // hasAmmo() also tests canConsume(). A loaded but dark
                    // Foreshadow has a power outage, not an empty magazine.
                    ammo=!gun.ammo.contains(entry->entry.amount>=kind.ammoPerShot);
                    if(gun.enabled) trace(loads,gun,false);
                }
            }
            result.guns.put(gun,new Status(live,power,liquid,ammo,null));
        }
        for(var entry:loads.entrySet()){
            Building b=entry.getKey();
            int count=entry.getValue().size();
            if(count<2) continue;
            Kind type=b.block instanceof LiquidBlock ? Kind.LIQUID :
                b.block instanceof Conveyor || b.block instanceof Router || b.block instanceof OverflowGate ? Kind.AMMO : Kind.POWER;
            Point p=new Point(b,type,count);
            if(better(p,result.worst)) result.worst=p;
            for(TurretBuild g:entry.getValue()){
                Status s=result.get(g);
                if(better(p,s.critical)) result.guns.put(g,new Status(s.ready,s.noPower,s.noLiquid,s.noAmmo,p));
            }
        }
        return result;
    }

    private static boolean better(Point p,Point old){
        if(old==null || p.guns!=old.guns) return old==null || p.guns>old.guns;
        if(p.building instanceof PumpBuild && !(old.building instanceof PumpBuild)) return true;
        if(old.building instanceof PumpBuild) return false;
        return p.building.healthf()<old.building.healthf();
    }

    private static void add(Map<Building,List<TurretBuild>> loads,Building b,TurretBuild gun){
        loads.computeIfAbsent(b,k->new ArrayList<>()).add(gun);
    }

    // Trace only a unique inlet. A fork, opaque bridge or unloaded line
    // supplies no evidence beyond the last compatible item/liquid observed.
    private static void trace(Map<Building,List<TurretBuild>> loads,TurretBuild gun,boolean liquid){
        var path=new ArrayList<Building>();
        Building down=gun;
        int confirmed=0;
        while(path.size()<48){
            Building next=inlet(down,liquid);
            if(next==null || path.contains(next)) break;
            path.add(next);
            if(liquid){
                var fluid=next.liquids==null || next.liquids.currentAmount()<=0 ? null : next.liquids.current();
                if(next instanceof PumpBuild pump && pump.liquidDrop!=null && pump.efficiency>0) fluid=pump.liquidDrop;
                if(fluid!=null){
                    if(!(gun.block instanceof LiquidTurret t ? t.ammoTypes.containsKey(fluid) :
                        ((Turret)gun.block).coolant.consumes(fluid))) break;
                    confirmed=path.size();
                }
                if(next instanceof PumpBuild) break;
            }else if(next.items!=null && !next.items.empty()){
                if(!((ItemTurret)gun.block).ammoTypes.containsKey(next.items.first())) break;
                confirmed=path.size();
            }
            down=next;
        }
        for(int i=0;i<confirmed;i++) add(loads,path.get(i),gun);
    }

    private static Building inlet(Building down,boolean liquid){
        Building found=null;
        for(Building b:down.proximity){
            if(b.team!=down.team || !b.isValid() || b.block instanceof Turret) continue;
            if(liquid){
                if(b.block instanceof Conduit){
                    if(b.front()!=down) continue;
                }else if(!(b.block instanceof LiquidRouter) && !(b instanceof PumpBuild)){
                    if(b.block.outputsLiquid) return null;
                    continue;
                }
            }else{
                if(b.block instanceof Conveyor){
                    if(b.front()!=down) continue;
                }else if(!(b.block instanceof Router) && !(b.block instanceof OverflowGate)){
                    if(b.block.outputsItems()) return null;
                    continue;
                }
            }
            if(!b.enabled || found!=null) return null;
            found=b;
        }
        return found;
    }

    private static final class Vertex{
        final Building b;
        final Vertex parent;
        final Seq<Building> links;
        final int order;
        int low,next;
        Building cut;
        Vertex(Building b,Vertex parent,int order,boolean source){
            this.b=b;
            this.parent=parent;
            this.order=order;
            low=source ? 0 : order;
            links=b.getPowerConnections(new Seq<>(4));
        }
    }

    // Iterative articulation search. A virtual root joins all actual producers
    // and charged batteries. The upstream-most unavoidable cut dominates every
    // cut below it. Visit each relevant grid once, including loops and relays.
    private static Map<Building,Building> cuts(PowerGraph grid){
        var sources=Collections.newSetFromMap(new IdentityHashMap<Building,Boolean>());
        for(Building b:grid.producers) if(b.isValid() && b.enabled && b.getPowerProduction()>0) sources.add(b);
        for(Building b:grid.batteries){
            // Diodes move stored power between separate graphs. The graph
            // alone can't tell us whether the other side could take over.
            for(Building n:b.proximity) if(n.block instanceof PowerDiode && n.team==b.team) return Map.of();
            if(b.isValid() && b.enabled && b.power.status>0) sources.add(b);
        }
        if(sources.isEmpty()) return Map.of();
        var seen=new IdentityHashMap<Building,Vertex>();
        var order=new ArrayList<Vertex>();
        Building first=sources.iterator().next();
        Vertex v=new Vertex(first,null,1,true);
        seen.put(first,v);
        order.add(v);
        while(v!=null){
            if(v.next==v.links.size){
                Vertex parent=v.parent;
                if(parent!=null) parent.low=Math.min(parent.low,v.low);
                v=parent;
                continue;
            }
            Building b=v.links.get(v.next++);
            if(b==null || !b.isValid() || b.team!=first.team || b.power==null || b.power.graph!=grid) return Map.of();
            Vertex link=seen.get(b);
            if(link==null){
                v=new Vertex(b,v,order.size()+1,sources.contains(b));
                seen.put(b,v);
                order.add(v);
            }else if(link!=v.parent) v.low=Math.min(v.low,link.order);
        }
        if(seen.size()!=grid.all.size) return Map.of();
        var result=new IdentityHashMap<Building,Building>();
        for(Vertex child:order){
            Vertex parent=child.parent;
            if(parent==null) continue;
            child.cut=parent.cut!=null ? parent.cut : child.low>=parent.order ? parent.b : null;
            if(child.cut!=null && child.b instanceof TurretBuild) result.put(child.b,child.cut);
        }
        return result;
    }
}
