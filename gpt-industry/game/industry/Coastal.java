package industry;

import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import java.util.*;
import mindustry.game.Team;
import mindustry.world.Tile;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.production.Drill;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.titanium;

/** A short axial oil crossing to an intact shore factory. The inlet still
 * needs a physically independent source, electricity and an actual outlet. */
record Coastal(Team team, Access access, GeoPower power) {
    record Option(FactorySurvey.Origin origin, Tile outlet, List<Site> oil,double cost) {}

    static boolean supports(FactoryLibrary.Module plant) {
        return plant.whole() && plant.output()==mindustry.content.Items.plastanium &&
                plant.oil()!=null && plant.ports().size()==1 && plant.ports().get(0).item()==titanium;
    }

    private static boolean available(Block b) {
        return !b.isBanned() && b.unlockedNowHost() && b.isPlaceable() && b.canBeBuilt();
    }

    static boolean enabled(Materials.Funding funds) {
        if (!available(phaseConduit) || !available(pulseConduit) || !available(rotaryPump)) return false;
        var minimum=new HashMap<mindustry.type.Item,Integer>();
        Materials.add(minimum,phaseConduit,2);
        Materials.add(minimum,pulseConduit,1);
        Materials.add(minimum,rotaryPump,1);
        return minimum.entrySet().stream().allMatch(e->funds.free(e.getKey())>=e.getValue());
    }

    private boolean pad(Tile t,Block kind) {
        return DriverApproach.clear(t,null) && Site.free(t,kind,0,team,access)
                && power.clear(team,new Site(t,kind,0));
    }

    List<Option> options(FactoryLibrary.Module m, ReturnRoutes routes,FactoryGround ground) {
        var p=m.oil();
        var shore=new LinkedHashMap<FactorySurvey.Origin,Option>();
        int[] ore=ground.distanceTo(titanium);
        int range=((ItemBridge)phaseConduit).range;
        var space=ground.new Space();
        int w=m.parts().stream().mapToInt(x->x.x()+x.block().size).max().orElseThrow();
        int h=m.parts().stream().mapToInt(x->x.y()+x.block().size).max().orElseThrow();
        for (var wet:world.tiles) {
            if (wet.floor().liquidDrop!=mindustry.content.Liquids.oil || wet.block()!=air) continue;
            for (int from=0;from<4;from++) {
                // Phase conduit is placeable on tar. A perpendicular pump
                // can feed the sender, but never on its outgoing face.
                var start=wet.nearby(from);
                if (start==null || !pad(start,phaseConduit)) continue;
                var taps=OilIntake.plan(team,access,Set.of(),start,from,1);
                if (taps==null || taps.size()!=2 || !power.clear(team,taps.get(1))) continue;
                var pump=taps.get(1);
                var base=new HashSet<Tile>();
                pump.occupy(base);
                if (base.stream().anyMatch(t->!DriverApproach.clear(t,null))) continue;
                for (int turn=0;turn<4;turn++) {
                    int d=(p.dir()+turn)&3;
                    if (base.contains(start.nearby(d))) continue;
                    Tile end=start;
                    for (int n=1;n<=range;n++) {
                        end=end.nearby(d);
                        if (end==null || !access.at(end).allowed()) break;
                        if (n<2 || !pad(end,phaseConduit)) continue;
                        var oil=new ArrayList<Site>();
                        oil.add(new Site(end,phaseConduit,0));
                        oil.add(new Site(start,phaseConduit,0,new Point2(end.x-start.x,end.y-start.y)));
                        oil.add(pump);
                        var pipe=end;
                        for (int i=1;i<=rotaryPump.size+1;i++) {
                            pipe=pipe.nearby(d);
                            if (!DriverApproach.clear(pipe,null) || !Site.free(pipe,pulseConduit,d,team,access)) break;
                            oil.add(new Site(pipe,pulseConduit,d));
                            int a=Geometry.d4x(turn),b=Geometry.d4y(turn);
                            int x=pipe.x-a*p.x()+b*p.y(),y=pipe.y-b*p.x()-a*p.y();
                            int lx=x+(turn==1?1-h:turn==2?1-w:0),ly=y+(turn==2?1-h:turn==3?1-w:0);
                            if (!space.fits(lx,ly,turn%2==0?w:h,turn%2==0?h:w)) continue;
                            var pos=new FactorySurvey.Origin(x,y,turn);
                            var out=pos.tile(m.outletX(),m.outletY(),1);
                            if (out==null || routes.direction(out)<0 || out.block()!=air) continue;
                            var port=m.ports().get(0);
                            var feed=pos.tile(port.x(),port.y(),1);
                            if (feed==null || feed.block()!=air) continue;
                            double score=routes.cost(out)*.2+i+ore[feed.x+feed.y*world.width()]
                                    +ground.heatCost(feed)*3+ground.heatCost(start);
                            var option=new Option(pos,out,List.copyOf(oil),score);
                            shore.merge(pos,option,(a1,b1)->a1.cost<=b1.cost?a1:b1);
                        }
                    }
                }
            }
        }
        var options=new ArrayList<>(shore.values());
        options.sort(Comparator.comparingDouble(Option::cost));
        // Give each district a turn before spending the shortlist on
        // near-identical placements with the same power or access problem.
        var rounds=new HashMap<Integer,Integer>();
        var depth=new IdentityHashMap<Option,Integer>();
        for (var q:options) {
            int key=q.outlet.x/8+(q.outlet.y/8)*world.width();
            depth.put(q,rounds.merge(key,1,Integer::sum));
        }
        options.sort(Comparator.comparingInt(depth::get));
        return options;
    }

    // Direct, isolated drill -> sender, receiver -> inlet. Both end faces
    // point outwards, and a second neighbouring source or sink is forbidden.
    FactoryFeeds.Plan span(Tile inlet,int direction,double demand,Set<Tile> reserved,Set<Tile> body) {
        if (reserved.contains(inlet) || !available(phaseConveyor) || !available(blastDrill) ||
                !pad(inlet,phaseConveyor)) return null;
        for (int i=0;i<4;i++) if ((i==direction)!=body.contains(inlet.nearby(i))) return null;
        int back=(direction+2)&3,limit=((ItemBridge)phaseConveyor).range;
        var drill=(Drill)blastDrill;
        double high=0;
        FactoryFeeds.Plan best=null;
        Tile start=inlet;
        for (int n=1;n<=limit;n++) {
            start=start.nearby(back);
            if (start==null || !access.at(start).allowed()) break;
            if (n<2 || !pad(start,phaseConveyor) || reserved.contains(start)) continue;
            var receiver=new Site(inlet,phaseConveyor,0);
            var sender=new Site(start,phaseConveyor,0,new Point2(inlet.x-start.x,inlet.y-start.y));
            var blocked=new HashSet<>(reserved);
            receiver.buffer(blocked);
            blocked.add(start);
            for (int flank=0;flank<4;flank++) {
                if (flank==direction) continue;
                int dx=Geometry.d4x(flank),dy=Geometry.d4y(flank);
                next: for (int k=-1;k<=2;k++) {
                    int x=start.x+(dx>0 ? 2:dx<0 ? -3:-k), y=start.y+(dy>0 ? 2:dy<0 ? -3:-k);
                    int cells=0;
                    for (int i=x-1;i<=x+2;i++) for (int j=y-1;j<=y+2;j++) {
                        var t=world.tile(i,j);
                        if (blocked.contains(t) || !DriverApproach.clear(t,titanium)) continue next;
                        if (drill.canMine(t) && drill.getDrop(t)==titanium) cells++;
                    }
                    if (cells==0) continue;
                    var pit=new Site(world.tile(x,y),drill,0);
                    if (!pit.free(team,access) || !power.clear(team,pit)) continue;
                    var used=new HashSet<>(blocked);
                    pit.occupy(used);
                    var water=DrillWater.plan(pit.tile(),used,team,access);
                    if (water.fraction()<=0) water=DrillWater.well(pit.tile(),used,team,access);
                    double rate=60d*cells/drill.getDrillTime(titanium)*water.speedMultiplier();
                    double score=Math.min(rate,demand)/(1+water.sites().size()*.02);
                    if (score<=high) continue;
                    var sites=new ArrayList<>(List.of(receiver,sender,pit));
                    sites.addAll(water.sites());
                    best=new FactoryFeeds.Plan(sites,rate,1);
                    high=score;
                }
            }
        }
        return best;
    }
}
