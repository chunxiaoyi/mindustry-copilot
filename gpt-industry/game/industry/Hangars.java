package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.entities.Units;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.Tile;
import mindustry.world.blocks.payloads.UnitPayload;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.units.UnitBlock.UnitBuild;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.air;
import static mindustry.content.UnitTypes.*;

/** One owner for a unit line, its open output and the next paid payload.
 * Each output type has an independent cap. Intermediate payloads never enter the roster. */
final class Hangars {
    private List<Airframe> catalog;
    private final Map<UnitType,Long> retry=new HashMap<>();
    private final Set<UnitType> ordered=new HashSet<>();
    private final Map<UnitType,Double> siliconDemand=new HashMap<>();
    private final List<Line> lines=new ArrayList<>();
    private boolean enabled;
    private int cursor;
    void enable() { enabled=true; }
    void protect(WorkArea area) {
        for (var line:lines) if (line.present()) area.exclude(line.apron);
    }

    private static boolean legal(Airframe design,Team team) {
        if (state.rules.unitBuildSpeed(team)<=0) return false;
        for (var stage:design.stages()) if (stage.unit().isBanned() || !stage.unit().unlockedNowHost() ||
                !stage.block().unlockedNowHost() || stage.block().isBanned() || !stage.block().isPlaceable()) return false;
        return true;
    }
    static int need(ItemStack s, Team team) { return Math.round(s.amount*state.rules.unitCost(team)); }
    private static int priority(Airframe a) {
        // A mining-only craft and a fast builder have complementary uses.
        return a.unit()==mono ? 0 : a.unit()==mega ? 1 : a.unit()==poly ? 2 : a.tier()+1;
    }
    private double perSecond(Airframe design,Team team) {
        int units=0;
        double bottleneck=0;
        for(var stage:design.stages()) {
            bottleneck=Math.max(bottleneck,stage.ticks());
            for(var input:stage.inputs()) if(input.item==mindustry.content.Items.silicon) units+=need(input,team);
        }
        return units*60*state.rules.unitBuildSpeed(team)/bottleneck;
    }
    IndustryOrder quote(Unit worker,WorkArea access,Materials.Funding funds,SurveyTurns turns,
                        Map<Item,Double> supply,Consumer<String> log) {
        if (!enabled || Units.getCap(worker.team)<=0) return null;
        if (catalog==null) {
            catalog=new ArrayList<>(Airframe.load(log));
            catalog.sort(Comparator.comparingInt(Hangars::priority));
        }
        for (var design:catalog) {
            UnitType product=design.unit();
            if (ordered.contains(product) || retry.getOrDefault(product,0L)>turns.clock() ||
                    !legal(design,worker.team) || !Units.canCreate(worker.team,product)) continue;
            var bill=new HashMap<Item,Integer>();
            var first=new HashMap<Item,Integer>();
            for (var part:design.stages()) {
                Materials.add(bill,part.block(),1);
                for (var s:part.inputs()) first.merge(s.item,need(s,worker.team),Integer::sum);
            }
            var inventory=new HashMap<Item,Integer>();
            for (var i:content.items()) inventory.put(i,funds.free(i)-first.getOrDefault(i,0));
            if (bill.entrySet().stream().anyMatch(e -> inventory.get(e.getKey())<e.getValue()) ||
                    first.keySet().stream().anyMatch(i->inventory.get(i)<0)) {
                retry.put(product,turns.clock()+120);
                continue;
            }
            // A fast-build map can consume several full silicon lines with a
            // single assembler. Compare the actual next minute of production.
            var si=mindustry.content.Items.silicon;
            double demand=perSecond(design,worker.team);
            for(var entry:siliconDemand.entrySet())
                if(Units.canCreate(worker.team,entry.getKey())) demand+=entry.getValue();
            double net=demand+turns.demand.spending(si,turns.clock())-supply.getOrDefault(si,0d);
            if (net>0 && inventory.get(si)-bill.getOrDefault(si,0)<60*net) {
                retry.put(product,turns.clock()+180);
                continue;
            }
            var proposal=find(design,worker,access,turns,inventory,log);
            if (proposal!=null) {
                if(net<=0 || inventory.get(si)-Materials.bill(proposal.sites()).getOrDefault(si,0)>=60*net)
                    return proposal;
                retry.put(product,turns.clock()+180);
                continue;
            }
            retry.put(product,turns.clock()+900);
            log.accept("hangar deferred="+product.name+" reason=layout-grid-or-payment");
        }
        return null;
    }

    private static Set<Tile> apron(Airframe design,List<Site> body) {
        Site last=body.get(design.tier()-1);
        var cells=new HashSet<Tile>();
        for(int offset=-1;offset<=1;offset++) {
            int r=last.block().size/2+1;
            Tile t=last.tile().nearby(arc.math.geom.Geometry.d4x(last.direction())*r,
                    arc.math.geom.Geometry.d4y(last.direction())*r);
            if(t==null) return Set.of();
            Tile u=world.tile(t.x+(last.direction()%2)*offset,t.y+(1-last.direction()%2)*offset);
            if(u==null || u.block()!=air || (!design.unit().flying && !u.floor().hasSurface())) return Set.of();
            cells.add(u);
        }
        return cells;
    }

    private IndustryOrder find(Airframe design, Unit worker, WorkArea access, SurveyTurns turns,
                               Map<Item,Integer> inventory,Consumer<String> log) {
        Team team=worker.team;
        var homes=new ArrayList<CoreBuild>();
        for(var core:team.cores()) if(core.items==worker.core().items &&
                access.at(core.tile).allowed()) homes.add(core);
        if(homes.isEmpty()) return null;
        homes.sort(Comparator.comparingDouble(worker::dst2));
        int checked=0, rejected=0, offset=cursor++%homes.size();
        var pads=new HashMap<Site,Boolean>();
        var failures=new EnumMap<GeoPower.Gap,Integer>(GeoPower.Gap.class);
        // First prefer walking distance to a stocked core. A nearby pad may
        // be electrically isolated, so also probe along real power corridors.
        var visited=new HashSet<Integer>();
        var anchors=new ArrayList<Building>();
        for(int j=0;j<homes.size();j++) anchors.add(homes.get((j+offset)%homes.size()));
        int near=anchors.size();
        for (var b:team.data().buildings) if(b.power!=null &&
                (b.block instanceof mindustry.world.blocks.power.PowerNode ||
                 b.block==mindustry.content.Blocks.thermalGenerator)) anchors.add(b);
        for(int phase=0;phase<2;phase++) {
            survey: for(int radius=5;radius<=(phase==0?36:15);radius+=2)
                    for(int j=phase==0?0:near;j<(phase==0?near:anchors.size());j++) {
                var origin=anchors.get(j);
                for(int a=0;a<8;a++) {
                    var direction=arc.math.geom.Geometry.d8[a];
                    int dx=direction.x, dy=direction.y;
                    int x=origin.tile.x+dx*radius-design.width()/2;
                    int y=origin.tile.y+dy*radius-design.height()/2;
                    if(!visited.add(arc.math.geom.Point2.pack(x,y))) continue;
                    var body=design.at(x,y);
                    if(body.isEmpty() || body.stream().anyMatch(s->!s.free(team,access))) continue;
                    var occupied=new HashSet<Tile>();
                    for(var s:body) s.occupy(occupied);
                    if(occupied.stream().anyMatch(t->t.drop()!=null && !t.drop().lowPriority ||
                            t.floor().attributes.get(Attribute.heat)>0 || ReturnRoutes.adjacentBuilding(t,null))) continue;
                    var clear=apron(design,body);
                    if(clear.isEmpty() || clear.stream().anyMatch(t->!access.at(t).allowed())) continue;
                    if(body.stream().anyMatch(s->!turns.power.clear(team,s))) {
                        if(++rejected>=256*(phase+1)) break survey;
                        continue;
                    }
                    for(var site:body) site.buffer(occupied);
                    if(checked>=16*(phase+1)) break survey;
                    checked++;
                    var connection=turns.power.factory(team,access,occupied,body,inventory,true,true,pads);
                    if(!(connection instanceof GeoPower.Service service)) {
                        failures.merge((GeoPower.Gap)connection,1,Integer::sum);
                        continue;
                    }
                    var sites=new ArrayList<>(body);
                    sites.addAll(service.grid().sites());
                    sites.addAll(service.mines());
                    if(Materials.bill(sites).entrySet().stream().anyMatch(e->inventory.get(e.getKey())<e.getValue()))
                        continue;
                    CoreBuild home=origin instanceof CoreBuild core ? core :
                            Collections.min(homes,Comparator.comparingDouble(origin::dst2));
                    return new IndustryOrder(null,home,List.copyOf(sites),0,service.grid(),body.size(),null,null,null,design);
                }
            }
        }
        log.accept("hangar survey="+design.unit().name+" checked="+checked+" conflicts="+rejected+
                " failures="+failures);
        return null;
    }

    void accept(IndustryOrder order,Consumer<String> log) {
        var design=order.training();
        ordered.add(design.unit());
        siliconDemand.put(design.unit(),perSecond(design,order.receiver().team));
        log.accept("hangar order="+design.unit().name+" tier="+design.tier()+" whole=false sites="+
                order.sites().size()+" factory="+order.sites().get(0).tile().pos()+" bill="+Materials.bill(order.sites()));
    }
    void finished(IndustryOrder order,boolean connected,Consumer<String> log) {
        if (connected) lines.add(new Line(order));
        else {
            ordered.remove(order.training().unit());
            siliconDemand.remove(order.training().unit());
        }
        log.accept("hangar connected="+connected+" type="+order.training().unit().name);
    }

    static final class Line {
        final Airframe design;
        final List<Site> stages;
        final List<Building> blocks;
        final int[] ids;
        final CoreBuild home;
        final Set<Tile> apron;
        int next;
        Line(IndustryOrder order) {
            design=order.training();
            home=(CoreBuild)order.receiver();
            stages=order.sites().subList(0,design.tier());
            blocks=stages.stream().map(s->s.tile().build).toList();
            ids=blocks.stream().mapToInt(b->b.id).toArray();
            apron=apron(design,stages);
        }
        boolean present() {
            if(!home.isValid()) return false;
            for (int i=0;i<blocks.size();i++) {
                Building b=blocks.get(i);
                if (b.id!=ids[i] || b!=stages.get(i).tile().build || !stages.get(i).installed(home.team)) return false;
                if (i>0 && blocks.get(i-1).front()!=b) return false;
            }
            return true;
        }
        boolean ready(Access access) {
            if(!present() || !legal(design,home.team) || !Units.canCreate(home.team,design.unit()) ||
                    apron.isEmpty()) return false;
            for(Tile t:apron) if(t.block()!=air || !access.at(t).allowed()) return false;
            for(int i=0;i<blocks.size();i++) {
                var b=blocks.get(i);
                if(!stages.get(i).access(access).allowed() || !b.enabled || b.power==null || b.power.status<.99f)
                    return false;
            }
            return true;
        }
        // Count a unit in a reconstructor only once, including while the outgoing
        // carrier is waiting at a full cap. Do not feed another finished unit into it.
        int missing(int stage, ItemStack input) {
            var team=home.team;
            int slots=Units.getCap(team)-team.data().countType(design.unit());
            for(int i=stage;i<blocks.size();i++) {
                UnitPayload p=((UnitBuild)blocks.get(i)).payload;
                if(p!=null &&
                        (i>stage || p.unit.type==design.stages().get(i).unit())) slots--;
            }
            return slots<=0 ? 0 : Math.max(0,need(input,team)-blocks.get(stage).items.get(input.item));
        }
    }
    record Job(Line line,int index,ItemStack stack) {
        Building target(){return line.blocks.get(index);}
        Item item(){return stack.item;}
        int missing(){return line.missing(index,stack);}
        Job remaining(Access access,Map<Item,Integer> budget) {
            if(!line.ready(access)) return null;
            for(var input:line.design.stages().get(index).inputs()) {
                var job=new Job(line,index,input);
                int n=job.missing();
                if(n>0 && line.home.items.get(input.item)-budget.getOrDefault(input.item,0)>=n)
                    return job;
            }
            return null;
        }
    }
    private int rotation;
    Job request(Access access,Map<Item,Integer> budget,Set<Line> occupied) {
        for(int n=0;n<lines.size();n++) {
            int k=(n+rotation)%lines.size();
            var line=lines.get(k);
            if(occupied.contains(line) || !line.ready(access)) continue;
            var steps=line.design.stages();
            for(int j=0;j<steps.size();j++) {
                int stage=(line.next+j)%steps.size();
                for(var input:steps.get(stage).inputs()) {
                    var job=new Job(line,stage,input);
                    if(job.missing()==0 || line.home.items.get(job.item())-budget.getOrDefault(job.item(),0)<job.missing()) continue;
                    rotation=(k+1)%lines.size();
                    line.next=(stage+1)%steps.size();
                    return job;
                }
            }
        }
        return null;
    }
}
