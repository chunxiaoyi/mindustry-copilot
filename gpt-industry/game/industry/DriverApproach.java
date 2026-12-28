package industry;

import java.util.*;
import arc.math.geom.Point2;
import arc.math.geom.Geometry;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.production.Drill;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Mineral-side survey. The receiving factory, power and reservations
 * are checked separately when pricing each route. */
final class DriverApproach {
    record Pit(Site drill,int cover) {}
    record Bank(Tile sender,List<Pit> pits,int cover,List<Site> belt) {}

    private final Team team;
    private final Access access;
    private final Drill drill=(Drill)blastDrill;
    private final MassDriver driver=(MassDriver)massDriver;

    DriverApproach(Team team,Access access) {
        this.team=team;
        this.access=access;
    }

    static boolean clear(Tile t,Item ore) {
        return t!=null && t.block()==air && t.floor().attributes.get(Attribute.heat)<=0 &&
                (t.drop()==null || t.drop().lowPriority || t.drop()==ore) && !ReturnRoutes.adjacentBuilding(t,null);
    }

    boolean sender(Tile t) {
        for (int i=-1;i<=1;i++) for (int j=-1;j<=1;j++)
            if (!clear(world.tile(t.x+i,t.y+j),null)) return false;
        return Site.free(t,driver,0,team,access);
    }

    // Common sand can cover most of the map. Survey only once a particular
    // receiver and its return line fit. Sample opposite pinwheels of four
    // disjoint 4x4 footprints in direct contact with the 3x3 sender.
    private static final int[][] ring={{-1,3},{-4,-1},{0,-4},{3,0},{0,3},{-4,0},{-1,-4},{3,-1}};

    List<Bank> nearbySand(Tile target,Set<Tile> reserved,java.util.function.Predicate<Site> usable) {
        var choices=new ArrayList<Bank>();
        int limit=(int)Math.ceil(driver.range/tilesize);
        var sand=mindustry.content.Items.sand;
        for (int r=1;r<=limit;r++) for (int edge=0;edge<4;edge++) for (int k=-r;k<r;k++) {
            int dx=Geometry.d4x(edge),dy=Geometry.d4y(edge);
            Tile t=world.tile(target.x+r*dx-k*dy,target.y+r*dy+k*dx);
            if (t==null || reserved.contains(t) || !t.within(target,driver.range)) continue;
            boolean checked=false;
            for (int first=0;first<ring.length;first+=4) {
                var pits=new ArrayList<Pit>();
                int total=0;
                for (int i=first;i<first+4;i++) {
                    var a=world.tile(t.x+ring[i][0],t.y+ring[i][1]);
                    if (a==null || reserved.contains(a) || a.drop()!=sand) continue;
                    if (!checked && (!sender(t) || !usable.test(new Site(t,driver,0)))) break;
                    checked=true;
                    int n=cover(a,sand);
                    if (n==0 || !Site.free(a,drill,0,team,access)) continue;
                    var site=new Site(a,drill,0);
                    if (!usable.test(site)) continue;
                    pits.add(new Pit(site,n));
                    total+=n;
                }
                if (total==0) continue;
                pits.sort(Comparator.comparingInt(Pit::cover).reversed());
                choices.add(new Bank(t,pits,total,List.of()));
                if (choices.size()>=64) return choices;
            }
        }
        return choices;
    }

    List<Bank> banks(Item ore,boolean compareApproaches) {
        var seen=new HashSet<Tile>();
        var places=new LinkedHashMap<Tile,List<Pit>>();
        var spare=new ArrayList<Pit>();
        for (Tile t:world.tiles) if (t.drop()==ore && t.block()==air)
            for (int i=-2;i<=1;i++) for (int j=-2;j<=1;j++) {
                var anchor=world.tile(t.x+i,t.y+j);
                if (anchor==null || !seen.add(anchor)) continue;
                int cover=cover(anchor,ore);
                if (cover==0 || !Site.free(anchor,drill,0,team,access)) continue;
                var pit=new Pit(new Site(anchor,drill,0),cover);
                spare.add(pit);
                for (int edge:new int[]{-3,4}) for (int k=-2;k<=3;k++) {
                    places.computeIfAbsent(world.tile(anchor.x+edge,anchor.y+k),x->new ArrayList<>()).add(pit);
                    places.computeIfAbsent(world.tile(anchor.x+k,anchor.y+edge),x->new ArrayList<>()).add(pit);
                }
            }
        List<Bank> result=new ArrayList<>();
        for (var e:places.entrySet()) {
            Tile t=e.getKey();
            if (t==null || !sender(t)) continue;
            var pits=e.getValue();
            pits.sort(Comparator.comparingInt(Pit::cover).reversed());
            List<Pit> chosen=new ArrayList<>();
            int n=0;
            for (var p:pits) {
                var a=p.drill.tile();
                if (chosen.stream().anyMatch(q->Math.abs(q.drill.tile().x-a.x)<4 && Math.abs(q.drill.tile().y-a.y)<4)) continue;
                chosen.add(p);
                n+=p.cover;
            }
            result.add(new Bank(t,chosen,n,List.of()));
        }
        // An external receiver can be much closer to a deposit behind a
        // short belt than to the first drill touching a legal sender.
        if (!spare.isEmpty() && (compareApproaches || result.isEmpty())) {
            boolean bridge=phaseConveyor.isPlaceable() && phaseConveyor.unlockedNowHost()
                    && !phaseConveyor.isBanned();
            result.addAll(approaches(spare,compareApproaches && bridge,false));
            if (!compareApproaches && bridge && result.isEmpty()) result.addAll(approaches(spare,true,false));
            // A short crossing can reach a tile first, exhausting the only
            // bridge. A walking detour to that tile can still cross later.
            if (bridge && result.isEmpty()) result.addAll(approaches(spare,true,true));
        }
        return result;
    }

    private int cover(Tile anchor,Item ore) {
        int n=0;
        for (int x=-1;x<=2;x++) for (int y=-1;y<=2;y++) {
            Tile t=world.tile(anchor.x+x,anchor.y+y);
            if (!clear(t,ore)) return 0;
            if (drill.canMine(t) && drill.getDrop(t)==ore) n++;
        }
        return n;
    }

    private record Step(Tile tile,Step prev,int dir,int len,boolean crossed) {
        boolean landing() {
            return crossed && !prev.crossed;
        }
    }

    // A single straight span across a blocked ground route. Both pads
    // must be isolated. A bridge is never anchored in an existing line.
    private void span(Step p,int d,Set<Tile> seen,ArrayDeque<Step> queue) {
        if (p.prev==null || p.crossed || d==((p.dir+2)&3) ||
                !Site.free(p.tile,phaseConveyor,0,team,access)) return;
        Tile t=p.tile;
        boolean blocked=false;
        for (int i=1;i<=((ItemBridge)phaseConveyor).range;i++) {
            t=t.nearby(d);
            if (t==null || !access.at(t).allowed()) return;
            if (!clear(t,null) || !Site.free(t,phaseConveyor,0,team,access)) {
                blocked=true;
                continue;
            }
            if (!blocked || seen.contains(t)) continue;
            if (seen.add(t)) queue.add(new Step(t,p,d,p.len+1,true));
        }
    }

    // A dedicated lane reaches the first clear sender site for each approach.
    // A lane stays off mines, heat, occupied cells and live building edges.
    private Collection<Bank> approaches(List<Pit> spare,boolean cross,boolean retry) {
        if (!titaniumConveyor.isPlaceable() || !titaniumConveyor.unlockedNowHost()) return List.of();
        var out=new LinkedHashMap<Tile,Bank>();
        var senders=new HashMap<Tile,Boolean>();
        spare.sort(Comparator.comparingInt(Pit::cover).reversed());
        for (var pit:spare) {
            var queue=new ArrayDeque<Step>();
            var seen=new HashSet<Tile>();
            Tile a=pit.drill.tile();
            for (int i=-1;i<=2;i++) for (int j=-1;j<=2;j++) {
                var t=world.tile(a.x+i,a.y+j);
                seen.add(t);
                if (i==-1 || i==2 || j==-1 || j==2) queue.add(new Step(t,null,0,0,false));
            }
            var spent=retry ? new HashSet<>(seen) : seen;
            // Search at most one driver's reach. Once a pad is found,
            // only keep exploring within one pad width of that distance.
            int limit=(int)(driver.range/tilesize);
            while (!queue.isEmpty()) {
                var p=queue.remove();
                if (p.len>limit) break;
                for (int r=0;r<4;r++) {
                    int d=(p.dir+r)%4;
                    var t=p.tile.nearby(d);
                    if (t==null) continue;
                    if (p.len>0 && !p.landing()) for (int k=-1;k<=1;k++) {
                        int dx=t.x-p.tile.x,dy=t.y-p.tile.y;
                        var end=world.tile(t.x+dx+k*dy,t.y+dy+k*dx);
                        if (end==null || !senders.computeIfAbsent(end,this::sender)) continue;
                        var previous=out.get(end);
                        if (previous!=null && (previous.cover>pit.cover ||
                                previous.cover==pit.cover && previous.belt.size()<=p.len)) continue;
                        var lane=lane(p,d,end,a);
                        if (lane==null) continue;
                        out.put(end,new Bank(end,List.of(pit),pit.cover,lane));
                        limit=Math.min(limit,p.len+driver.size);
                    }
                    if (p.len<limit && (p.crossed ? spent : seen).add(t) &&
                            clear(t,null) && Site.free(t,titaniumConveyor,d,team,access))
                        queue.add(new Step(t,p,d,p.len+1,p.crossed));
                    if (cross && !p.crossed && p.len<limit) span(p,d,spent,queue);
                }
            }
        }
        return out.values();
    }

    private List<Site> lane(Step p,int dir,Tile end,Tile pit) {
        if (end.x>=pit.x-2 && end.x<=pit.x+3 && end.y>=pit.y-2 && end.y<=pit.y+3) return null;
        if (p.crossed) {
            // Different search states still need distinct physical sites.
            var used=new HashSet<Tile>();
            for (var s=p;s.prev!=null;s=s.prev) if (!used.add(s.tile)) return null;
        }
        var lane=new ArrayList<Site>();
        for (;p.prev!=null;p=p.prev) {
            if (Math.abs(p.tile.x-end.x)<=1 && Math.abs(p.tile.y-end.y)<=1) return null;
            if (p.landing()) {
                if (dir==((p.dir+2)&3)) return null;
                var exit=p.tile;
                p=p.prev;
                if (Math.abs(p.tile.x-end.x)<=1 && Math.abs(p.tile.y-end.y)<=1) return null;
                lane.add(new Site(exit,phaseConveyor,0));
                lane.add(new Site(p.tile,phaseConveyor,0,new Point2(exit.x-p.tile.x,exit.y-p.tile.y)));
                dir=p.dir;
                continue;
            }
            var site=new Site(p.tile,titaniumConveyor,dir);
            if (!site.free(team,access)) return null;
            lane.add(site);
            dir=p.dir;
        }
        return lane;
    }
}
