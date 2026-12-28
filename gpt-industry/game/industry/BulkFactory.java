package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.SolidPump;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.meta.Attribute;
import industry.FactorySurvey.Origin;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.sand;

/** Fully funded driver-fed plants. Geometry only shortlists districts.
 * Every offer still requires physical returns, fresh ore, cooling,
 * a single restartable network and the entire bill on the current pool. */
final class BulkFactory {
    private final FactoryLibrary.Module m;
    private final Unit unit;
    private final Access access;
    private final Materials.Funding funds;
    private final SurveyTurns turns;
    private final FactoryGround ground;
    private final Consumer<String> log;
    private final DriverSupply sources;
    // As in FactorySurvey, only fixed tile checks can be reused within a quote.
    private final Map<Site,Boolean> powerPads=new HashMap<>();
    private record Pick(Origin pos,double score) {}
    private int body,returned,fed,wired,paid;
    private final Map<Object,Integer> gaps=new LinkedHashMap<>();
    private FactorySurvey.Quote best;

    BulkFactory(FactoryLibrary.Module module,Unit unit,Access access,Materials.Funding funds,
                SurveyTurns turns,FactoryGround ground,Consumer<String> log) {
        m=module;
        this.unit=unit;
        this.access=access;
        this.funds=funds;
        this.turns=turns;
        this.ground=ground;
        this.log=log;
        sources=new DriverSupply(unit.team,access,turns.power);
    }

    FactorySurvey.Quote quote() {
        var banks=new LinkedHashMap<Item,Integer>();
        for (var port:m.ports()) if (port.item()!=sand) banks.put(port.item(),sources.count(port.item()));
        var picks=banks.containsValue(0) ? List.<Pick>of() : places();
        int tried=0;
        for (var pick:picks) {
            if (tried>=96 || body>=30 || returned>=16 || fed>=8 || paid>=3) break;
            tried++;
            check(pick.pos,true);
        }
        log.accept("factory bulk="+m.id()+" banks="+banks+" districts="+picks.size()+" tried="+tried+
                " fit="+body+" returns="+returned+" fed="+fed+" wired="+wired+" paid="+paid+" gaps="+gaps);
        return best;
    }

    // Reserve a clear rectangle even for a partially filled original.
    // then keep two orientations per district for the more expensive exact fit.
    private List<Pick> places() {
        int w=world.width(),h=world.height(),cols=(w+7)/8;
        var space=ground.new Space();
        int[][] sandCells=m.bulk().localSand() ? new int[w+1][h+1] : null;
        var drill=(Drill)blastDrill;
        if (sandCells!=null) for (int x=0;x<w;x++) for (int y=0;y<h;y++) {
            Tile t=world.tile(x,y);
            sandCells[x+1][y+1]=sandCells[x][y+1]+sandCells[x+1][y]-sandCells[x][y]+
                    (drill.canMine(t) && drill.getDrop(t)==sand ? 1:0);
        }
        var pits=m.parts().stream().filter(p->p.block()==blastDrill).toList();
        var ports=m.ports().stream().filter(p->p.item()!=sand).toList();
        List<int[]> targets=new ArrayList<>();
        for (var port:ports) targets.add(ground.distanceTo(port.item()));
        var layout=m.bulk();
        var extensions=m.parts().stream().filter(p->p.x()<0 || p.y()<0 ||
                p.x()+p.block().size>layout.width() || p.y()+p.block().size>layout.height()).toList();
        var picks=new Pick[2*cols*((h+7)/8)];
        for (int d=0;d<4;d++) {
            int a=d%2==0 ? layout.width():layout.height(),b=d%2==0 ? layout.height():layout.width();
            for (int x=0;x<=w-a;x++) for (int y=0;y<=h-b;y++) {
                if (!space.fits(x,y,a,b)) continue;
                var pos=new Origin(x+(d==1 || d==2 ? a-1:0),y+(d>=2 ? b-1:0),d);
                var l=pos.tile(m.outletX(),m.outletY(),1);
                var other=layout.second();
                var r=other==null ? l : pos.tile(other.x(),other.y(),1);
                if (l==null || r==null || turns.routes.direction(l)<0 || turns.routes.direction(r)<0) continue;
                int minimum=drill.size*drill.size,total=0;
                for (var pit:pits) {
                    var t=pos.tile(pit.x(),pit.y(),drill.size);
                    int lo=t.x-1,bot=t.y-1,hi=lo+drill.size,top=bot+drill.size;
                    int cover=sandCells[hi][top]-sandCells[lo][top]-sandCells[hi][bot]+sandCells[lo][bot];
                    minimum=Math.min(minimum,cover);
                    total+=cover;
                }
                if (minimum==0) continue;
                // Reject impossible endpoints before the district shortlist.
                // Each external adapter is a single conveyor outside the body.
                boolean possible=true;
                for (var p:extensions) {
                    var t=pos.tile(p.x(),p.y(),1);
                    if (t==null || !space.fits(t.x,t.y,1,1)) {
                        possible=false;
                        break;
                    }
                }
                if (!possible) continue;
                for (var port:ports)
                    if (!sources.reaches(pos.tile(port.x(),port.y(),1),port.item())) { possible=false; break; }
                if (!possible) continue;
                int k=x+a/2+(y+b/2)*w;
                double score=(turns.routes.cost(l)+turns.routes.cost(r))*.1;
                for (var t:targets) score+=t[k]*1.5;
                // Sand is not shared freely across the plant. A starved
                // quadrant cannot use the opposite side's spare production.
                if (!pits.isEmpty()) score*=2d*drill.size*drill.size/(minimum+total/(double)pits.size());
                int slot=2*(x/8+cols*(y/8))+(d&1);
                if (picks[slot]==null || score<picks[slot].score) picks[slot]=new Pick(pos,score);
            }
        }
        return Arrays.stream(picks).filter(Objects::nonNull).sorted(Comparator.comparingDouble(Pick::score)).toList();
    }

    private static void reserve(List<Site> sites,Set<Tile> reserved) {
        for (var s:sites) s.buffer(reserved);
    }

    private double sandRate(Site site,List<Site> wells) {
        var drill=(Drill)blastDrill;
        int n=0;
        for (int i=-1;i<=2;i++) for (int j=-1;j<=2;j++) {
            var t=world.tile(site.tile().x+i,site.tile().y+j);
            if (drill.canMine(t) && drill.getDrop(t)==sand) n++;
        }
        var well=(SolidPump)waterExtractor;
        ConsumeLiquid water=drill.findConsumer(c->c instanceof ConsumeLiquid);
        double fraction=0;
        for (var s:wells) {
            var t=s.tile();
            int dx=Math.abs(site.tile().x-t.x),dy=Math.abs(site.tile().y-t.y);
            if (Math.max(dx,dy)!=3 || Math.min(dx,dy)>=3) continue;
            double efficiency=FactoryGround.wellEfficiency(well,t);
            fraction=Math.max(fraction,well.pumpAmount*efficiency/water.amount);
        }
        return 60d*n/drill.getDrillTime(sand)*Math.pow(1+(drill.liquidBoostIntensity-1)*Math.min(1,fraction),2);
    }

    private void gap(Object key) { gaps.merge(key,1,Integer::sum); }

    // A node placed last reaches the footprint of an existing load. The
    // reverse placement can miss at the fringe (e.g. a 3x3 at distance 7).
    // Keep those loads, paired drivers and relays in their original sequence
    // with one pilot. Only the remaining suffix may be given to helpers.
    private static int crewBoundary(List<Site> sites) {
        var nodes=sites.stream().filter(s->s.block() instanceof PowerNode).toList();
        var first=new HashSet<Site>();
        for (var s:sites) {
            if (!s.block().hasPower) continue;
            if (s.block() instanceof PowerNode || s.block()==massDriver || s.block()==phaseConveyor ||
                    nodes.stream().noneMatch(n->RelayRoute.linked(n,s) &&
                            RelayRoute.distance(n,s)<=((PowerNode)n.block()).laserRange))
                first.add(s);
        }
        sites.sort(Comparator.comparing(s->!first.contains(s)));
        return first.size();
    }

    private void check(Origin pos,boolean allowSpur) {
        var sites=new ArrayList<Site>();
        var wells=new ArrayList<Site>();
        var cells=new HashSet<Tile>();
        for (var p:m.parts()) {
            var t=pos.tile(p.x(),p.y(),p.block().size);
            if (t==null) return;
            var s=new Site(t,p.block(),(p.dir()+pos.turn())&3,p.rotated(pos.turn()));
            if (!s.free(unit.team,access)) return;
            int size=cells.size();
            s.occupy(cells);
            if (cells.size()!=size+s.block().size*s.block().size) return;
            if (s.block()==waterExtractor) wells.add(s);
            sites.add(s);
        }
        for (var t:cells) if (ReturnRoutes.adjacentBuilding(t,null) || t.drop()!=null && !t.drop().lowPriority ||
                t.floor().attributes.get(Attribute.heat)>0) return;
        double mined=0;
        for (var s:sites) if (s.block()==blastDrill) {
            double flow=sandRate(s,wells);
            if (flow<=0) return;
            mined+=flow;
        }
        body++;
        var blocked=new HashSet<Tile>();
        reserve(sites,blocked);
        var first=pos.tile(m.outletX(),m.outletY(),1);
        var other=m.bulk().second();
        var second=other==null ? null : pos.tile(other.x(),other.y(),1);
        var belt=other==null ? titaniumConveyor : plastaniumConveyor;
        blocked.remove(first);
        var left=StackReturn.find(first,other==null ? -1 : (pos.turn()+2)&3,blocked,turns.routes,access,funds.payer,belt);
        if (left==null) return;
        reserve(left.sites(),blocked);
        StackReturn right=null;
        if (other!=null) {
            blocked.remove(second);
            right=StackReturn.find(second,pos.turn(),blocked,turns.routes,access,funds.payer);
            if (right==null) return;
            reserve(right.sites(),blocked);
        }
        returned++;
        double capacity=m.bulk().capacity();
        if (belt instanceof mindustry.world.blocks.distribution.Conveyor c)
            capacity=Math.min(capacity,c.displayedSpeed);
        double load=Math.min(1,capacity/m.rate());
        var supply=new LinkedHashMap<Item,Double>();
        var relays=new LinkedHashMap<Item,Site>();
        if (m.bulk().localSand())
            for (var port:m.ports()) if (port.item()==sand) load=Math.min(load,mined/port.demand());
        boolean augmented=false;
        for (var port:m.ports()) {
            double rate=mined;
            if (port.item()!=sand || !m.bulk().localSand()) {
                double target=port.item()==sand ? load*port.demand() : port.demand();
                var link=sources.find(pos.tile(port.x(),port.y(),1),port.item(),target,blocked);
                if (link==null) { gap(port.item()); return; }
                // One dedicated sender can take a short extra lane. Include
                // plants whose demand exceeds one belt but not two.
                if (allowSpur && port.item()!=sand && link.rate()<load*port.demand() &&
                        port.demand()>((mindustry.world.blocks.distribution.Conveyor)titaniumConveyor).displayedSpeed) {
                    var extra=sources.supplement(link,port.item(),load*port.demand(),blocked);
                    augmented|=extra!=link;
                    link=extra;
                }
                reserve(link.sites(),blocked);
                if (link.relay()!=null) relays.put(port.item(),link.relay());
                sites.addAll(link.sites());
                rate=link.rate();
            }
            supply.put(port.item(),rate);
            load=Math.min(load,rate/port.demand());
        }
        fed++;
        // Receive first, then configure senders. The original internal nodes
        // are placed after loads to let the game establish local links.
        sites.sort(Comparator.comparing(s->s.block()==powerNode));
        var loads=sites.stream().filter(s->s.block().hasPower).toList();
        var tails=new ArrayList<>(left.sites());
        if (right!=null) tails.addAll(right.sites());
        var stock=new HashMap<Item,Integer>();
        for (var item:content.items()) stock.put(item,funds.free(item));
        for (var sections:List.of(sites,tails))
            for (var e:Materials.bill(sections).entrySet())
                if (stock.merge(e.getKey(),-e.getValue(),Integer::sum)<0) {
                    gap("bill-"+e.getKey());
                    if (augmented) check(pos,false);
                    return;
                }
        var connection=turns.power.factory(unit.team,access,blocked,loads,stock,ground.heat(),true,powerPads);
        if (!(connection instanceof GeoPower.Service service)) {
            gap(connection);
            if (augmented) check(pos,false);
            return;
        }
        wired++;
        sites.addAll(service.grid().sites());
        int equipment=service.grid().sites().stream().anyMatch(s->s.block()==steamGenerator)
                ? sites.size() : crewBoundary(sites);
        sites.addAll(service.mines());
        sites.addAll(tails);
        var bill=Materials.bill(sites);
        if (bill.entrySet().stream().anyMatch(e->e.getValue()>funds.free(e.getKey()))) { gap("capital"); return; }
        paid++;
        double rate=Math.min(capacity,m.rate()*load);
        double work=sites.stream().mapToDouble(s->s.block().buildTime).sum();
        int extra=right==null ? 0 : right.sites().size();
        double speed=belt instanceof mindustry.world.blocks.distribution.Conveyor c ? c.speed :
                ((mindustry.world.blocks.distribution.StackConveyor)belt).speed;
        double delay=work/(unit.type.buildSpeed*state.rules.buildSpeed(unit.team))+
                unit.dst(first)/unit.type.speed+Math.max(left.sites().size(),extra)/speed;
        double route=turns.routes.cost(first)+(right==null ? 0 : turns.routes.cost(second));
        double near=rate/(1+delay/3600+route/1800d);
        if (best!=null && near<=best.near()) return;
        log.accept("factory complete="+m.id()+" method=DRIVERS at="+pos.x()+","+pos.y()+" turn="+pos.turn()+
                " inputs="+supply+" rate="+rate+" returns="+left.sites().size()+"/"+extra+
                " phase="+sites.stream().filter(s->s.block()==phaseConveyor).toList()+" relays="+relays+" bill="+bill);
        var order=new IndustryOrder(m.output(),left.receiver(),List.copyOf(sites),rate,
                service.grid(),equipment,m,right==null ? null : right.receiver());
        best=new FactorySurvey.Quote(order,near,false,delay/60d);
    }
}
