package industry;

import java.util.*;
import java.util.function.Predicate;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import mindustry.content.Liquids;
import mindustry.game.Team;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.meta.Attribute;
import mindustry.world.blocks.power.PowerNode;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;

/** Price a separate, whole, single-oil-input plant at a missing material inlet.
 * No transfer to the pool or shared inventory is assumed. Scoped to one survey. */
final class OilFeed {
    // Work limits per synchronous survey, not per frame or per map.
    private static final int STARTS=12, OUTLETS=96, SEARCH=64, BELT=96, ROUTES=8;
    private final Team team;
    private final Access access;
    private final Predicate<Site> compatible;
    private final FactoryLibrary.Module source;
    private final FactoryGround ground;
    // Seed order breaks ties in both the flood and the short delivery list.
    // Preserve shoreline traversal order across JVMs and instrumentation.
    private final Map<Tile,List<Plant>> exports=new LinkedHashMap<>();
    private record Plant(List<Site> equipment,Set<Tile> keep) {}
    private final FactoryGround.Space space;
    private final boolean[] blockedApproach=new boolean[4];
    int pumps, landings, candidates;
    // One synchronous survey has one fixed return field. Share only the
    // ordered frontier, never a target's score, reservation or delivery.
    private Map<Tile,Integer> frontier;
    private Tile[] previous;
    private final List<Tile> queue=new ArrayList<>();

    OilFeed(Team team, Access access, Predicate<Site> compatible,
            FactoryLibrary.Module source, FactoryGround ground) {
        this.team=team;
        this.access=access;
        this.compatible=compatible;
        this.source=source;
        this.ground=ground;
        space=ground.new Space();
        index();
    }

    private boolean open(Tile t) {
        return t!=null && t.block()==air && !ReturnRoutes.adjacentBuilding(t,null) &&
                t.floor().attributes.get(Attribute.heat)<=0 && (t.drop()==null || t.drop().lowPriority);
    }

    List<FactoryGround.Pick> places(FactoryLibrary.Module target, ReturnRoutes routes) {
        var port=target.ports().stream().filter(p->p.item()==source.output()).findFirst().orElse(null);
        if (port==null || exports.isEmpty()) return List.of();
        if (frontier==null) frontier=reachable(routes);
        var cells=frontier;
        var inputs=target.ports().stream().filter(p->p.item()!=source.output()).toList();
        int w=target.parts().stream().mapToInt(p->p.x()+p.block().size).max().orElseThrow();
        int h=target.parts().stream().mapToInt(p->p.y()+p.block().size).max().orElseThrow();
        var choices=new ArrayList<FactoryGround.Pick>();
        for (var cell:cells.keySet()) for (int turn=0;turn<4;turn++) {
            int dx=Geometry.d4x(turn),dy=Geometry.d4y(turn);
            int ox=cell.x-dx*port.x()+dy*port.y(),oy=cell.y-dy*port.x()-dx*port.y();
            int x=ox+(turn==1?1-h:turn==2?1-w:0);
            int y=oy+(turn==2?1-h:turn==3?1-w:0);
            if (!space.fits(x,y,turn%2==0?w:h,turn%2==0?h:w)) continue;
            var pos=new FactorySurvey.Origin(ox,oy,turn);
            var out=pos.tile(target.outletX(),target.outletY(),1);
            if (out==null || routes.direction(out)<0) continue;
            double score=cells.get(cell)+routes.cost(out)*.1;
            for (var p:inputs) {
                var t=pos.tile(p.x(),p.y(),1);
                if (t==null) {score=Double.POSITIVE_INFINITY;break;}
                score+=ground.distanceTo(p.item())[t.x+t.y*world.width()];
            }
            if (Double.isFinite(score)) choices.add(new FactoryGround.Pick(out,score,turn));
        }
        choices.sort(Comparator.comparingDouble(FactoryGround.Pick::score));
        return choices;
    }

    private Map<Tile,Integer> reachable(ReturnRoutes routes) {
        var cells=new LinkedHashMap<Tile,Integer>();
        var todo=new ArrayDeque<Tile>();
        for (var t:exports.keySet()) if (routes.direction(t)>=0) {
            cells.put(t,0);
            todo.add(t);
        }
        while (!todo.isEmpty()) {
            var t=todo.remove();
            int depth=cells.get(t);
            if (depth>=SEARCH) continue;
            for (int d=0;d<4;d++) {
                var n=t.nearby(d);
                if (n!=null && !cells.containsKey(n) && routes.direction(n)>=0 && space.fits(n.x,n.y,1,1)) {
                    cells.put(n,depth+1);
                    todo.add(n);
                }
            }
        }
        return cells;
    }

    private record PipeStart(Tile first,int dir) {}
    private record Pipe(Tile at,int length,Pipe back) {}

    private void index() {
        if (!source.legal() || !source.whole() || source.oil()==null ||
                !source.ports().isEmpty() || source.second()!=null || source.water()>0 ||
                !titaniumConveyor.isPlaceable() || !titaniumConveyor.unlockedNowHost()) return;
        int w=source.parts().stream().mapToInt(p->p.x()+p.block().size).max().orElseThrow();
        int h=source.parts().stream().mapToInt(p->p.y()+p.block().size).max().orElseThrow();
        // Every preceding cell, including a bridge receiver, belongs to
        // service. If it touches the body's one-cell collar it can never
        // pass the disjoint check below. Test in unrotated plan coordinates.
        for (int d=0;d<4;d++) {
            int x=source.oil().x()+Geometry.d4x(d), y=source.oil().y()+Geometry.d4y(d);
            for (var p:source.parts()) {
                int span=p.block().size-1;
                int dx=Math.max(0,Math.max(p.x()-x,x-p.x()-span));
                int dy=Math.max(0,Math.max(p.y()-y,y-p.y()-span));
                if (dx+dy<=1) blockedApproach[d]=true;
            }
        }
        var shores=new ArrayList<PipeStart>();
        for (var wet:world.tiles) if (wet.floor().liquidDrop==Liquids.oil && wet.block()==air) {
            for (int d=0;d<4;d++) {
                var first=wet.nearby(d);
                if (!open(first) || first.floor().liquidDrop==Liquids.oil) continue;
                shores.add(new PipeStart(first,d));
            }
        }
        var home=team.core();
        shores.sort(Comparator.comparingDouble(s->home.dst(s.first.worldx(),s.first.worldy())));
        var starts=new HashSet<Tile>();
        for (var start:shores) {
            if (starts.size()>=STARTS || exports.size()>=OUTLETS) break;
            var first=start.first;
            if (starts.contains(first)) continue;
            int d=start.dir;
            var taps=OilIntake.plan(team,access,Set.of(),first,d,1);
            if (taps==null || taps.size()!=2) continue;
            Site pump=taps.get(1);
            var pad=new HashSet<Tile>();
            pump.occupy(pad);
            if (pad.stream().anyMatch(t->!open(t)) || !compatible.test(pump)) continue;
            starts.add(first);
            pumps++;
            // Keep the original single-pump checks. A blocked shore may
            // require one legal liquid bridge before the pipe can turn.
            run(w,h,pump,pad,first,null);
            if (bridgeConduit.isBanned() || !bridgeConduit.unlockedNowHost() ||
                    !bridgeConduit.isPlaceable() || !Site.free(first,bridgeConduit,0,team,access)) continue;
            for (int dir=0;dir<4;dir++) for (int k=2;k<=((ItemBridge)bridgeConduit).range;k++) {
                // ItemBridgeBuild.checkAccept rejects the face towards
                // the receiver, even when the intervening tiles are clear.
                if (pad.contains(first.nearby(dir))) continue;
                Tile next=world.tile(first.x+Geometry.d4x(dir)*k,first.y+Geometry.d4y(dir)*k);
                if (!open(next) || pad.contains(next) || !Site.free(next,bridgeConduit,0,team,access)) continue;
                landings++;
                run(w,h,pump,pad,first,next);
            }
        }
    }

    private void run(int w,int h,Site pump,Set<Tile> pad,Tile first,Tile bridge) {
        var seen=new HashSet<>(pad);
        var todo=new ArrayDeque<Pipe>();
        seen.add(first);
        if (bridge!=null) seen.add(bridge);
        todo.add(bridge==null ? new Pipe(first,1,null) : new Pipe(bridge,2,null));
        while (!todo.isEmpty()) {
            if (exports.size()>=OUTLETS) return;
            var pipe=todo.remove();
            var cell=pipe.at;
            if (pipe.back!=null || bridge==null) for (int turn=0;turn<4;turn++) {
                int dx=Geometry.d4x(turn),dy=Geometry.d4y(turn);
                if (pipe.back!=null && blockedApproach[(cell.relativeTo(pipe.back.at)-turn)&3]) continue;
                var port=source.oil();
                int ox=cell.x-dx*port.x()+dy*port.y(),oy=cell.y-dy*port.x()-dx*port.y();
                int x=ox+(turn==1?1-h:turn==2?1-w:0);
                int y=oy+(turn==2?1-h:turn==3?1-w:0);
                if (!space.fits(x,y,turn%2==0?w:h,turn%2==0?h:w)) continue;
                var pos=new FactorySurvey.Origin(ox,oy,turn);
                var out=pos.tile(source.outletX(),source.outletY(),1);
                if (!open(out)) continue;
                var all=new ArrayList<Site>();
                var keep=new HashSet<Tile>();
                boolean good=true;
                for (var p:source.parts()) {
                    var s=new Site(pos.tile(p.x(),p.y(),p.block().size),p.block(),(p.dir()+turn)&3,p.rotated(turn));
                    if (!s.free(team,access) || s.block().hasPower && !compatible.test(s)) {good=false;break;}
                    s.occupy(keep);
                    all.add(s);
                }
                if (!good || keep.contains(cell) || keep.contains(out)) continue;
                for (var inner:List.copyOf(keep)) for (int k=0;k<4;k++) keep.add(inner.nearby(k));
                keep.remove(cell);
                var service=new ArrayList<Site>();
                service.add(pump);
                int next=(port.dir()+turn)&3;
                for (var p=pipe;p!=null && p.at!=bridge;p=p.back) {
                    var s=new Site(p.at,pulseConduit,next);
                    if (!s.free(team,access)) {good=false;break;}
                    service.add(s);
                    if (p.back!=null) next=p.back.at.relativeTo(p.at);
                }
                if (!good) continue;
                if (bridge!=null) {
                    service.add(new Site(bridge,bridgeConduit,0));
                    service.add(new Site(first,bridgeConduit,0,new Point2(bridge.x-first.x,bridge.y-first.y)));
                }
                var occupied=new HashSet<Tile>();
                for (var s:service) s.occupy(occupied);
                if (!Collections.disjoint(occupied,keep) || occupied.contains(out)) continue;
                keep.addAll(occupied);
                for (var t:occupied) for (int i=0;i<4;i++) keep.add(t.nearby(i));
                keep.remove(null);
                keep.remove(out);
                all.addAll(service);
                all.sort(Comparator.comparing(s->s.block()==powerNode));
                boolean escape=false;
                for (int k=0;k<4;k++) {
                    var t=out.nearby(k);
                    if (open(t) && !keep.contains(t)) escape=true;
                }
                if (!escape) continue;
                var jobs=exports.computeIfAbsent(out,k->new ArrayList<>());
                var plant=new Plant(all,keep);
                if (jobs.isEmpty() || all.size()<jobs.get(0).equipment.size()) jobs.add(0,plant);
                else if (jobs.size()<2) jobs.add(plant);
                if (jobs.size()>2) jobs.remove(2);
                candidates++;
            }
            if (pipe.length>=OilIntake.MAX_PIPES) continue;
            for (int d=0;d<4;d++) {
                var n=cell.nearby(d);
                // The receiver cannot dump back along its incoming link.
                if (cell==bridge && n!=null && n.dst2(first)<cell.dst2(first)) continue;
                if (!open(n) || !seen.add(n) || !Site.free(n,pulseConduit,d,team,access)) continue;
                todo.add(new Pipe(n,pipe.length+1,pipe));
            }
        }
    }

    record Delivery(FactoryFeeds.Plan link,Set<Tile> protection) {}

    // In this planner multiple original poles require a common large relay.
    // Exclude only pairs whose laser disks cannot possibly share one.
    private static boolean near(Plant p,List<Site> loads) {
        double span=2*(((PowerNode)powerNodeLarge).laserRange+1);
        for (var a:p.equipment) if (a.block()==powerNode)
            for (var b:loads) if (b.block()==powerNode && RelayRoute.distance(a,b)>span) return false;
        return true;
    }

    // Fail closed on every occupied cell, including both bridge ends.
    // The subsequent construction batch repeats the live perimeter checks.
    private boolean clear(List<Site> sites) {
        var cells=new HashSet<Tile>();
        for (var site:sites) {
            if (!site.free(team,access)) return false;
            site.occupy(cells);
        }
        return cells.stream().allMatch(this::open);
    }

    // Forget each attempt's parents, including any pending nodes after
    // an early success. Keep FIFO order and the exact per-outlet budget.
    private void reset(Tile out) {
        if (previous==null) previous=new Tile[world.width()*world.height()];
        for (var t:queue) previous[t.x+t.y*world.width()]=null;
        queue.clear();
        previous[out.x+out.y*world.width()]=out;
        queue.add(out);
    }

    Delivery connect(Tile inlet,int forward,Set<Tile> blocked,List<Site> loads) {
        if (exports.isEmpty() || blocked.contains(inlet) || !open(inlet)) return null;
        var start=new Site(inlet,titaniumConveyor,forward);
        if (!start.free(team,access)) return null;
        var starts=new ArrayList<>(exports.keySet());
        starts.sort(Comparator.comparingInt(t->Math.abs(t.x-inlet.x)+Math.abs(t.y-inlet.y)));
        int attempts=0;
        for (var out:starts) {
            if (Math.abs(out.x-inlet.x)+Math.abs(out.y-inlet.y)>BELT || blocked.contains(out) ||
                    !Site.free(out,titaniumConveyor,forward,team,access)) continue;
            for (var plant:exports.get(out)) {
                if (plant.keep.contains(inlet) || !Collections.disjoint(blocked,plant.keep) || !near(plant,loads)) continue;
                if (++attempts>ROUTES) return null;
                reset(out);
                int depth=0, head=0, width=world.width();
                while (head<queue.size() && depth++<BELT) {
                    for (int end=queue.size();head<end;) {
                        var tile=queue.get(head++);
                        if (tile==inlet) {
                            var sites=new ArrayList<>(plant.equipment);
                            sites.add(start);
                            for (var t=inlet;t!=out;) {
                                var prev=previous[t.x+t.y*width];
                                sites.add(new Site(prev,titaniumConveyor,prev.relativeTo(t)));
                                t=prev;
                            }
                            double load=Math.min(1,OilIntake.rate(1)/source.oil().perSecond());
                            double rate=Math.min(((Conveyor)titaniumConveyor).displayedSpeed,load*source.rate());
                            if (clear(sites))
                                return new Delivery(new FactoryFeeds.Plan(sites,rate,0),plant.keep);
                            continue;
                        }
                        for (int d=0;d<4;d++) {
                            var n=tile.nearby(d);
                            if (n==null || previous[n.x+n.y*width]!=null || !space.fits(n.x,n.y,1,1) ||
                                    blocked.contains(n) || plant.keep.contains(n) ||
                                    !Site.free(n,titaniumConveyor,d,team,access)) continue;
                            previous[n.x+n.y*width]=tile;
                            queue.add(n);
                        }
                    }
                }
            }
        }
        return null;
    }
}
