package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import industry.FactoryFeeds.Mode;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;

import mindustry.world.meta.Attribute;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.*;

/** Quote the complete plant, including local inputs and a dedicated output
 * returning to the same pool. A proposed position confers no build rights. */
final class FactorySurvey {
    private final Unit unit;
    private final Access access;
    private final Materials.Funding funds;
    private final SurveyTurns turns;
    private final FactoryGround ground;
    private final FactoryFeeds feeds;
    private OilFeed oilFeed;
    private DriverInlet driverInlet, depotInlet;
    private final Set<Retry> disconnected=new LinkedHashSet<>();
    private boolean tryOil;
    // Within this synchronous survey only. The grid search and construction
    // still validate every final load against the live network.
    private final Map<Site,Boolean> compatible=new HashMap<>();
    private final Map<Site,Boolean> powerPads=new HashMap<>();

    private boolean isolated(Site s) {
        return compatible.computeIfAbsent(s,site -> turns.power.clear(unit.team,site));
    }
    private final Consumer<String> log;
    private static final int[] X={1,0,-1,0}, Y={0,1,0,-1};
    private Conveyor belt=(Conveyor)conveyor;
    record Origin(int x,int y,int turn) {
        Tile tile(int a, int b, int size) {
            int tx=x+X[turn]*a-Y[turn]*b, ty=y+Y[turn]*a+X[turn]*b;
            // Anchor is the lower left cell for 2x2 buildings.
            if (turn==1 || turn==2) tx-=size-1;
            if (turn==2 || turn==3) ty-=size-1;
            int offset=(size-1)/2;
            return world.tile(tx+offset,ty+offset);
        }
    }

    FactorySurvey(Unit unit, Access access, Materials.Funding funds, SurveyTurns turns,
                  FactoryGround ground, Consumer<String> log) {
        this.unit=unit;
        this.access=access;
        this.funds=funds;
        this.turns=turns;
        this.ground=ground;
        this.log=log;
        this.feeds=new FactoryFeeds(unit.team,access,turns.advanced(),this::isolated);
        turns.routes.rebuild(funds.payer, access, true, belt, true);
    }

    private ReturnRoutes crossings;
    private ReturnRoutes returns(FactoryLibrary.Module module) {
        if (module.integrated()==null) return turns.routes;
        if (crossings==null) crossings=turns.routes.withCrossings(funds.payer,access,belt);
        return crossings;
    }

    private int fitted,fed,wired,paid;
    private final Map<GeoPower.Gap,Integer> gaps=new EnumMap<>(GeoPower.Gap.class);
    private Hint blockedPower;
    private record Unpowered(Hint hint, List<Site> loads, List<Site> sites) {}
    private Unpowered unpowered;

    // Only a real, fully funded footprint from this product's failed search
    // can propose a separate upstream investment. Previews cannot reach it.
    void startProduct() { unpowered=null; }

    record Extension(IndustryOrder station,Hint hint,List<Site> downstream,double watts) {}

    Extension powerFirst() {
        if (unpowered==null) return null;
        var p=unpowered;
        var stock=new HashMap<Item,Integer>();
        for (Item i:content.items()) stock.put(i,funds.free(i));
        for (var e:Materials.bill(p.sites).entrySet())
            if (stock.merge(e.getKey(),-e.getValue(),Integer::sum)<0) return null;
        var area=new WorkArea(access);
        area.avoid(p.sites);
        var cells=new HashSet<Tile>();
        for (var s:p.sites) s.occupy(cells);
        var extension=turns.power.extend(unit.team,area,cells,p.loads,stock);
        if (extension==null) return null;
        var sites=new ArrayList<>(p.sites);
        sites.addAll(extension.relays());
        var station=IndustryOrder.reinforcement(extension.addition(),funds.payer);
        return new Extension(station,p.hint,List.copyOf(sites),extension.watts());
    }
    private record Retry(Tile outlet, Origin pos) {}
    private final List<Retry> distant=new ArrayList<>();
    private final List<Retry> water=new ArrayList<>();
    private final List<Retry> crowded=new ArrayList<>();
    private final Set<Retry> lighter=new LinkedHashSet<>();
    private final Map<Item,Integer> missed=new LinkedHashMap<>();
    private int overBudget;
    private boolean remote;
    private double best,bestDelay;
    private IndustryOrder winner;
    private Retry bestSpot;

    // Keep each quotation independent of the next survey's mutable workspace.
    record Quote(IndustryOrder order, double near, boolean longFeed, double startupSeconds) {}

    Quote quote(FactoryLibrary.Module module) {
        return quote(module,true);
    }

    Quote quote(FactoryLibrary.Module module,boolean allowRemoteInput) {
        if (module.bulk()!=null)
            return new BulkFactory(module,unit,access,funds,turns,ground,log).quote();
        var order=search(module,Map.of(),null,allowRemoteInput);
        return order==null ? null : new Quote(order,best,remote,bestDelay/60d);
    }

    // The regular shortlist can miss a site that supported a bigger cut.
    // Start a fresh quotation at the same outlet. Do not reuse its bill,
    // drills, power or construction rights.
    Quote smaller(FactoryLibrary.Module module) {
        var p=bestSpot;
        var order=search(module,Map.of(),p);
        return order==null ? null : new Quote(order,best,remote,bestDelay/60d);
    }

    IndustryOrder find(FactoryLibrary.Module module) {
        return search(module,Map.of());
    }

    // Only a footprint and estimates can leave this path. Never return a dispatchable
    // order, claim a power network or change the payer's balance.
    // A remembered inlet and orientation are only a search hint. Re-run
    // every check, including the paid water option, before comparing it.
    record Hint(FactoryLibrary.Module design, Tile outlet, Origin pos, Mode method) {}
    record Preview(List<Site> sites, double near, double rate, Hint hint) {}
    private Hint hint;
    private Mode bestMethod;

    void revisit(Hint hint) { this.hint=hint; }

    Preview potential(FactoryLibrary.Module module, Map<Item,Integer> expected) {
        var proposal=search(module,expected);
        return proposal==null ? null : new Preview(proposal.sites(),best,proposal.rate(),
                new Hint(module,bestSpot.outlet,bestSpot.pos,bestMethod));
    }

    List<Site> preview(FactoryLibrary.Module module,Map<Item,Integer> expected) {
        var candidate=potential(module,expected);
        return candidate==null ? List.of() : candidate.sites();
    }

    private IndustryOrder search(FactoryLibrary.Module module,Map<Item,Integer> expected) {
        return search(module,expected,null);
    }

    private IndustryOrder search(FactoryLibrary.Module module,Map<Item,Integer> expected,Retry fixed) {
        return search(module,expected,fixed,false);
    }

    private IndustryOrder search(FactoryLibrary.Module module,Map<Item,Integer> expected,Retry fixed,
                                 boolean allowRemoteInput) {
        // Integral mining and driver pairs require a fully paid quotation.
        if (module.bulk()!=null || (module.store()!=null || module.integrated()!=null || module.aquatic())
                && !turns.advanced()) return null;
        belt=(Conveyor)conveyor;
        if (module.rate()>belt.displayedSpeed && !titaniumConveyor.isBanned() &&
                titaniumConveyor.unlockedNowHost() && titaniumConveyor.canBeBuilt() &&
                funds.free(titanium)>0) belt=(Conveyor)titaniumConveyor;
        fitted=fed=wired=paid=0;
        best=0;
        winner=null;
        tryOil=false;
        distant.clear();
        disconnected.clear();
        water.clear();
        crowded.clear();
        lighter.clear();
        missed.clear();
        gaps.clear();
        blockedPower=null;
        overBudget=0;
        var returns=returns(module);
        int looked=0;
        if (fixed!=null)
            check(module,fixed.outlet,fixed.pos,expected,Mode.LOCAL);
        else if (hint!=null && hint.design==module && expected.isEmpty() && returns.direction(hint.outlet)>=0)
            check(module,hint.outlet,hint.pos,expected,hint.method);
        if (fixed==null) for (var pick:ground.places(module,returns)) {
            if (++looked>(pick.turn()<0 ? 160 : 480) || paid>=4 || fitted>=36) break;
            var t=pick.tile();
            int turn=(returns.direction(t)+1)%4;
            for(int spin:pick.turn()<0 ? new int[]{0,1,3} : new int[]{0}) {
                int d=pick.turn()<0 ? (turn+spin)%4 : pick.turn();
                int x=t.x-X[d]*module.outletX()+Y[d]*module.outletY();
                int y=t.y-Y[d]*module.outletX()-X[d]*module.outletY();
                check(module,t,new Origin(x,y,d),expected,Mode.LOCAL);
                if (paid>=4 || fitted>=36) break;
            }
        }
        var feeder=turns.processing.coalSource;
        if (fixed==null && winner==null && feeder!=null && module.whole() && module.oil()==null &&
                turns.advanced() && expected.isEmpty() && feeder.legal() &&
                new FactoryChoice(funds,Map.of(),log).canFundBody(feeder) &&
                module.ports().stream().anyMatch(p->p.item()==feeder.output()) &&
                (missed.containsKey(feeder.output()) || fitted==0)) {
            if (oilFeed==null) oilFeed=new OilFeed(unit.team,access,this::isolated,feeder,ground);
            tryOil=true;
            int tested=0,prior=fitted;
            for (var pick:oilFeed.places(module,turns.routes)) {
                var t=pick.tile();
                int d=pick.turn();
                int x=t.x-X[d]*module.outletX()+Y[d]*module.outletY();
                int y=t.y-Y[d]*module.outletX()-X[d]*module.outletY();
                check(module,t,new Origin(x,y,d),expected,Mode.LOCAL);
                if (++tested>=120 || fitted-prior>=36 || paid>=4) break;
            }
            log.accept("factory oilFeed="+module.id()+" pumpStarts="+oilFeed.pumps+
                    " landings="+oilFeed.landings+" layouts="+oilFeed.candidates+
                    " tried="+tested+" fit="+(fitted-prior)+" paid="+paid);
        }
        // Keep the local winner. Only retry layouts where an input search
        // reached the distance limit. Every retry rechecks the full bill,
        // all ports, power and construction authority on this same snapshot.
        // Reprice real inlet layouts with pumps and pipes. The dry quote
        // stays valid if water is too costly, blocked, or adds no throughput.
        for (var retry:water) check(module,retry.outlet,retry.pos,expected,Mode.WET);
        // Extra dry drills for one inlet can take the only approach to
        // its neighbour. Reprice from scratch with fewer, cooled drills.
        if (winner==null && !crowded.isEmpty()) {
            int prior=paid;
            for (var retry:crowded) check(module,retry.outlet,retry.pos,expected,Mode.WET,true);
            log.accept("factory crowded="+module.id()+" preview="+!expected.isEmpty()+
                    " retried="+crowded.size()+" quoted="+(paid-prior));
        }
        // Price the same intact factory with a single drill per inlet.
        // Even a fully routed line can make the joint power plan impossible.
        if (winner==null && !lighter.isEmpty()) {
            int prior=paid, tried=0;
            for (var retry:lighter) {
                check(module,retry.outlet,retry.pos,expected,Mode.WET_ONE,true);
                tried++;
                if (paid-prior>=4) break;
            }
            log.accept("factory singleFeed="+module.id()+" preview="+!expected.isEmpty()+
                    " retried="+tried+" quoted="+(paid-prior));
        }
        // Recheck the best payable site too. A marginal last drill can
        // cost more startup time than its share of the first deliveries.
        if (turns.advanced() && module.whole() && winner!=null && bestMethod!=Mode.WET_ONE &&
                winner.sites().stream().filter(s->s.block()==blastDrill).count()>module.ports().size()) {
            var before=winner;
            check(module,bestSpot.outlet,bestSpot.pos,expected,Mode.WET_ONE);
            if (winner!=before) log.accept("factory trimmed="+module.id()+" preview="+!expected.isEmpty()+
                    " from="+before.rate()+" to="+winner.rate()+" sites="+before.sites().size()+"/"+winner.sites().size());
        }
        if (expected.isEmpty() && winner!=null && turns.advanced() && module.whole() && parallelFeeds(module))
            repriceWater(module);
        remote=winner==null || bestMethod==Mode.DISTANT;
        int retries=0;
        if (winner==null) for (var retry:distant) {
            retries++;
            check(module,retry.outlet,retry.pos,expected,Mode.DISTANT);
            if (paid>=4) break;
        }
        // Try moving the whole plant across a short oil crossing. The
        // worker still needs a legal mine, return, power and a paid bill.
        if (fixed==null && expected.isEmpty() && turns.advanced() && winner==null &&
                Coastal.supports(module) && Coastal.enabled(funds)) {
            var coast=new Coastal(unit.team,access,turns.power);
            var options=coast.options(module,turns.routes,ground);
            int trials=0,before=fed;
            for (var option:options) {
                if (trials>=36 || paid>=4) break;
                trials++;
                check(module,option.outlet(),option.origin(),expected,Mode.WET_ONE,true,Intake.coastal(option));
            }
            log.accept("factory coastal="+module.id()+" found="+options.size()+" tried="+trials+
                    " fed="+(fed-before)+" paid="+paid);
            // A stocked, unrequested product can wait for a cheaper crossing.
            // An actual shortfall still allows a pair of mass drivers.
            if (funds.free(module.output())>0 &&
                    turns.demand.pending(module.output(),turns.clock())==0)
                disconnected.clear();
        }
        // A receiver behind the inlet is a separate alternative. Recheck
        // the body, the other feed, the entire grid and the full bill.
        if (allowRemoteInput && winner==null && !disconnected.isEmpty()) {
            if (driverInlet==null) driverInlet=new DriverInlet(unit.team,access,turns.power,DriverSupply.Approach.COMPARE);
            int prior=driverInlet.landings,old=driverInlet.linked;
            for (var retry:disconnected) {
                check(module,retry.outlet,retry.pos,expected,Mode.WET,true,Intake.REMOTE);
                if (paid>=3) break;
            }
            log.accept("factory remoteInlet="+module.id()+" trials="+disconnected.size()+
                    " pads="+(driverInlet.landings-prior)+" links="+(driverInlet.linked-old)+" paid="+paid);
        }
        // Improve only the selected local layout, keeping its original
        // quote if the extra branch hurts funding, power, or value.
        boolean real=expected.isEmpty();
        if (winner!=null && !module.expansion() && !remote &&
                winner.rate()<Math.min(belt.displayedSpeed,module.rate())) {
            var prior=winner;
            check(module,bestSpot.outlet,bestSpot.pos,expected,Mode.REFINE);
            // More branches compete with the next plant. Spend search time on
            // deeply underfed layouts, without requiring future manual mining.
            if (winner.rate()*2 <= Math.min(belt.displayedSpeed,module.rate()) &&
                    Materials.bill(winner.sites()).entrySet().stream()
                            .allMatch(e -> e.getValue() <= funds.free(e.getKey())))
                check(module,bestSpot.outlet,bestSpot.pos,expected,Mode.EXTEND);
            if (prior!=winner) log.accept("factory refine="+module.id()+" preview="+!real+
                    " from="+prior.rate()+" to="+winner.rate()+" sites="+prior.sites().size()+"/"+winner.sites().size());
        }
        if (blockedPower!=null) {
            var spot=blockedPower.pos;
            log.accept("factory powerGap="+module.id()+" preview="+!real+" reasons="+gaps+
                    " example="+spot.x+","+spot.y+" turn="+spot.turn+" outlet="+blockedPower.outlet.pos()+
                    " method="+blockedPower.method);
        }
        log.accept((real?"factory search=":"factory preview=")+module.id()+" regions="+looked+" fit="+fitted+
                   " fed="+fed+" wired="+wired+(real?" paid=":" quoted=")+paid+
                   " extended="+retries+" unaffordable="+overBudget+" missingFeed="+missed);
        return winner;
    }

    private static boolean parallelFeeds(FactoryLibrary.Module m) {
        var ports=m.ports();
        return ports.size()>2 && ports.stream().anyMatch(p->p.item()!=ports.get(0).item()) &&
                ports.stream().allMatch(p->ports.stream().anyMatch(q->p!=q && p.item()==q.item()));
    }

    // The shared grid can cover some but not all of the wells. Rebuild the
    // entire order for each smaller budget, preserving the original winner.
    private void repriceWater(FactoryLibrary.Module module) {
        double capacity=Math.min(module.rate(),belt.displayedSpeed*(module.second()==null?1:2));
        if (winner.rate()>=capacity) return;
        int dry=0;
        for (var s:winner.sites()) {
            if (s.block()==blastDrill) dry++;
            if (s.block()==mechanicalPump || s.block()==waterExtractor) dry--;
        }
        if (dry<=0) return;
        var before=winner;
        for (int limit=module.ports().size();limit>0;) {
            var wells=new Wells(limit);
            check(module,bestSpot.outlet,bestSpot.pos,Map.of(),Mode.WET_ONE,true,new Intake(false,null,wells));
            if (winner!=before) {
                log.accept("factory wellInlet="+module.id()+" wells="+wells.used+" from="+before.rate()+
                        " to="+winner.rate()+" sites="+before.sites().size()+"/"+winner.sites().size());
                break;
            }
            limit=wells.used-1;
        }
    }

    private static final class Wells {
        final int limit;
        int used;
        Wells(int limit) { this.limit=limit; }
    }
    private record Intake(boolean deliver,Coastal.Option shore,Wells wells) {
        static final Intake LOCAL=new Intake(false,null,null);
        static final Intake REMOTE=new Intake(true,null,null);
        static Intake coastal(Coastal.Option option) { return new Intake(false,option,null); }
    }

    // The world is still empty at this order's planned belts. A remote
    // drill or bridge can dump sideways and its cooling must avoid oil.
    // Leave the certified inlet open only on the factory side.
    private static Set<Tile> separate(Set<Tile> keep, List<Site> route, List<Site> input,
                                      List<Site> body, Set<Tile> occupied) {
        var blocked=new HashSet<>(keep);
        for (var site:route) site.buffer(blocked);
        for (var site:input) site.buffer(blocked);
        for (var site:body)
            if (site.block().hasLiquids && !occupied.contains(site.tile())) site.buffer(blocked);
        return blocked;
    }

    private void check(FactoryLibrary.Module module, Tile outlet, Origin pos, Map<Item,Integer> expected, Mode mode) {
        check(module,outlet,pos,expected,mode,mode==Mode.LOCAL || mode==Mode.DISTANT);
    }

    // Count a recovered inlet as a fresh quote. Repricing an already fed
    // layout with water or extra branches does not add another layout.
    private void check(FactoryLibrary.Module module, Tile outlet, Origin pos, Map<Item,Integer> expected,
                       Mode mode, boolean count) {
        check(module,outlet,pos,expected,mode,count,Intake.LOCAL);
    }

    private void check(FactoryLibrary.Module module, Tile outlet, Origin pos, Map<Item,Integer> expected,
                       Mode mode, boolean count, Intake intake) {
        var shore=intake.shore;
        var wells=intake.wells;
        boolean deliver=intake.deliver;
        var body=new ArrayList<Site>();
        var loads=new ArrayList<Site>();
        var occupied=new HashSet<Tile>();
        double waterSupply=0,process=1;
        for (var p:module.parts()) {
            var t=pos.tile(p.x(),p.y(),p.block().size);
            if (t==null || t.block()!=air) return;
            var s=new Site(t,p.block(),(p.dir()+pos.turn)&3,p.rotated(pos.turn));
            if (!s.free(unit.team,access) || p.block().hasPower && !isolated(s)) return;
            s.occupy(occupied);
            body.add(s);
            if (p.block().hasPower) loads.add(s);
            if (module.store()!=null && p.block() instanceof mindustry.world.blocks.production.AttributeCrafter c)
                process=Math.min(process,LocalStore.efficiency(c,t));
            if (p.block()==waterExtractor) {
                var well=(mindustry.world.blocks.production.SolidPump)p.block();
                double efficiency=FactoryGround.wellEfficiency(well,t);
                if (efficiency<=0) return;
                waterSupply+=Math.min(60d*well.pumpAmount*efficiency,p.waterLimit(module.parts()));
            }
        }
        var store=module.store();
        double mined=0;
        if (store!=null) {
            mined=store.extraction(pos,waterSupply);
            process=Math.min(process,mined/store.demand());
            if (!(process>0)) return;
        }
        // Resolve automatic links after the machines they serve.
        if (module.whole() || module.integrated()!=null) body.sort(Comparator.comparing(s -> s.block()==powerNode));
        int beforeNodes=body.size();
        while (beforeNodes>0 && body.get(beforeNodes-1).block()==powerNode) beforeNodes--;
        int nodes=body.size()-beforeNodes;
        // Prevent any side contact between a raw belt and a dumping furnace.
        var reserved=new HashSet<>(occupied);
        for (var cell:occupied) {
            if (cell.drop()!=null && !cell.drop().lowPriority ||
                    cell.floor().attributes.get(Attribute.heat)>0 ||
                    ReturnRoutes.adjacentBuilding(cell,null)) return;
            for (int d=0;d<4;d++) if (cell.nearby(d)!=null) reserved.add(cell.nearby(d));
        }
        reserved.remove(outlet);
        Tile other=null;
        if (module.second()!=null) {
            other=pos.tile(module.second().x(),module.second().y(),1);
            if (other==null || other==outlet || other.block()!=air || occupied.contains(other)) return;
            reserved.add(other);
        }
        var ports=new LinkedHashMap<Tile,FactoryLibrary.Port>();
        for (var port:module.ports()) {
            var t=pos.tile(port.x(),port.y(),1);
            if (t==null || occupied.contains(t) || t.block()!=air || t==outlet || t==other || ports.containsKey(t)) return;
            ports.put(t,port);
            reserved.add(t);
        }
        double liquidLoad=module.aquatic() ? Aquatic.load(module,pos) :
                module.water()>0 ? Math.min(1,waterSupply/module.water()) : process;
        if (!(liquidLoad>0)) return;
        if (module.oil()!=null) {
            var port=module.oil();
            var inlet=pos.tile(port.x(),port.y(),1);
            if (inlet==null || occupied.contains(inlet) || ports.containsKey(inlet) || inlet==outlet || inlet==other) return;
            reserved.remove(inlet);
            int d=(port.dir()+pos.turn)&3;
            var taps=shore!=null ? shore.oil() : port.perSecond()>OilIntake.rate(1)
                    ? OilIntake.plan(unit.team,access,reserved,inlet,d,2) : null;
            if (taps==null) taps=OilIntake.plan(unit.team,access,reserved,inlet,d,1);
            if (taps==null) return;
            int pumps=0;
            for (var s:taps) {
                if (shore!=null) {
                    var footprint=new HashSet<Tile>();
                    s.occupy(footprint);
                    if (!Collections.disjoint(footprint,reserved)) return;
                    if (s.block()==phaseConduit) loads.add(s);
                }
                s.occupy(reserved);
                if (s.block()==rotaryPump) {
                    loads.add(s);
                    pumps++;
                }
                body.add(s);
            }
            liquidLoad=Math.min(liquidLoad,OilIntake.rate(pumps)/port.perSecond());
        }
        var route=new ArrayList<Site>();
        var returns=returns(module);
        boolean crossing=false;
        Tile end=outlet;
        while (end!=null && end.build==null) {
            if (!reserved.add(end) || returns.direction(end)<0) return;
            var landing=returns.jump(end);
            if (landing!=null) {
                if (crossing || module.integrated()==null) return;
                crossing=true;
                end=returns.cross(end,route,reserved,unit.team,access);
                if (end==null) return;
                continue;
            }
            var s=new Site(end,belt,returns.direction(end));
            if (!s.free(unit.team,access)) return;
            route.add(s);
            end=end.nearby(s.direction());
        }
        if (route.isEmpty() || end==null || ReturnRoutes.coreOf(end.build)==null) return;
        mindustry.gen.Building second=null;
        int longest=route.size();
        if (other!=null) {
            reserved.remove(other);
            var branch=StackReturn.find(other,-1,reserved,turns.routes,access,funds.payer,belt);
            if (branch==null || branch.sites().isEmpty()) return;
            second=branch.receiver();
            longest=Math.max(longest,branch.sites().size());
            for (var s:branch.sites()) s.occupy(reserved);
            route.addAll(branch.sites());
        }
        if (mode==Mode.LOCAL) fitted++;
        var inventory=new HashMap<Item,Integer>();
        for(var item:content.items()) inventory.put(item,funds.free(item));
        expected.forEach((i,n)->inventory.merge(i,n,Integer::sum));
        for (var item : List.of(copper,lead)) if (unit.canMine(item))
            inventory.put(item,Math.max(inventory.get(item),funds.payer.storageCapacity-funds.floors.getOrDefault(item,0)));
        var all=new ArrayList<>(body);
        all.addAll(route);
        for(var e:Materials.bill(all).entrySet())
            if (inventory.merge(e.getKey(),-e.getValue(),Integer::sum)<0) { overBudget++; return; }
        var input=new ArrayList<Site>();
        double load=liquidLoad;
        var supply=new LinkedHashMap<Item,Double>();
        var required=new LinkedHashMap<Item,Double>();
        boolean additional=false;
        FactoryLibrary.Module upstream=null;
        for (var p:ports.values()) required.merge(p.item(),p.demand(),Double::sum);
        // With several independent streams of each material, exhausting
        // a patch on the first inlet strands the others. Try cooling one
        // drill on each lane first. The WET retry may still add branches.
        Mode feed=mode;
        if (mode==Mode.LOCAL && module.expansion()) {
            boolean parallel=turns.advanced() && parallelFeeds(module);
            feed=parallel ? Mode.WET_ONE : Mode.EXTEND;
        }
        // A 4x4 drill on the centre inlet can occupy the only approach to
        // either outer inlet. Keep one tile open ahead of each pending belt.
        var approaches=new HashMap<Tile,Tile>();
        if (ports.size()>2 || store!=null) ports.forEach((t,p)->{
            var approach=t.nearby((p.dir()+pos.turn+2)&3);
            if (approach!=null) approaches.put(t,approach);
        });
        var entries=new ArrayList<>(ports.entrySet());
        int importsLeft=crossing ? 2:1;
        if (module.integrated()!=null) {
            // Beyond a blocked return corridor, short local inputs can stay
            // on the ground while two independent drivers cross the obstacle.
            feed=Mode.LONG_ONE;
            boolean nearFirst=crossing;
            entries.sort(Comparator.comparingInt(e->
                    (nearFirst?1:-1)*ground.distanceTo(e.getValue().item())[e.getKey().x+e.getKey().y*world.width()]));
        }
        for (var e:entries) {
            var port=e.getValue();
            reserved.remove(e.getKey());
            // An expensive second arm needs only what the first one can sustain.
            double demand=port.demand()*(mode==Mode.LOCAL ? liquidLoad : load);
            approaches.remove(e.getKey());
            Set<Tile> keep=reserved;
            if (!approaches.isEmpty()) {
                keep=new HashSet<>(reserved);
                keep.addAll(approaches.values());
            }
            var method=wells!=null && wells.used<wells.limit ? Mode.WELL_ONE : feed;
            var link=feeds.plan(e.getKey(),(port.dir()+pos.turn)&3,port.item(),demand,keep,inventory,method);
            if (method==Mode.WELL_ONE && link!=null &&
                    link.sites().stream().anyMatch(s->s.block()==waterExtractor)) wells.used++;
            if (link==null && (shore!=null || deliver || module.integrated()!=null && importsLeft>0))
                keep=separate(keep,route,input,body,occupied);
            if (shore!=null && link==null)
                link=new Coastal(unit.team,access,turns.power).span(e.getKey(),(port.dir()+pos.turn)&3,demand,keep,occupied);
            var refiner=turns.processing.coalSource;
            if (link==null && upstream==null && tryOil && refiner.output()==port.item()) {
                var plan=oilFeed.connect(e.getKey(),(port.dir()+pos.turn)&3,keep,loads);
                if (plan!=null) {
                    upstream=refiner;
                    link=plan.link();
                    reserved.addAll(plan.protection());
                }
            }
            if (link==null && module.integrated()!=null && importsLeft>0 && port.item()!=mindustry.content.Items.sand) {
                if (depotInlet==null) depotInlet=new DriverInlet(unit.team,access,turns.power,DriverSupply.Approach.DIRECT_FIRST);
                link=depotInlet.plan(e.getKey(),(port.dir()+pos.turn)&3,port.item(),demand,keep,reserved);
                if (link!=null) importsLeft--;
            }
            if (link==null && deliver && DriverInlet.supports(module,port.item()) &&
                    DriverInlet.minimumFits(inventory))
                link=driverInlet.plan(e.getKey(),(port.dir()+pos.turn)&3,port.item(),demand,keep,reserved);
            if (link==null) {
                if (mode==Mode.LOCAL && expected.isEmpty() && turns.advanced() && DriverInlet.supports(module,port.item())
                        && disconnected.size()<8) disconnected.add(new Retry(outlet,pos));
                missed.merge(port.item(),1,Integer::sum);
                if (mode==Mode.LOCAL && turns.advanced() && module.whole() &&
                        supply.containsKey(port.item()) && crowded.size()<8)
                    crowded.add(new Retry(outlet,pos));
                if (mode==Mode.LOCAL && feed!=Mode.LONG_ONE && distant.size()<8 && feeds.reachedLimit())
                    distant.add(new Retry(outlet,pos));
                return;
            }
            for(var cost:Materials.bill(link.sites()).entrySet())
                if (inventory.merge(cost.getKey(),-cost.getValue(),Integer::sum)<0) { overBudget++; return; }
            supply.merge(port.item(),link.rate(),Double::sum);
            additional|=link.drills()>1;
            if (!module.whole() || port.demand()==required.get(port.item())) load=Math.min(load,link.rate()/port.demand());
            link.reserve(reserved);
            // Powered drills must exist before the relays auto-link. Keep
            // them in the lead builder's equipment section like the furnaces.
            for (Site s:link.sites()) {
                if (s.block().hasPower) {
                    loads.add(s);
                    // At the laser fringe only the pole sees the drill's
                    // entire footprint. Do not delay internal wiring for
                    // remote mines that cannot link to a blueprint pole.
                    if (nodes>0 && body.subList(beforeNodes,beforeNodes+nodes).stream()
                            .anyMatch(n->RelayRoute.linked(n,s))) body.add(beforeNodes++,s);
                    else body.add(s);
                } else input.add(s);
            }
        }
        if (store!=null) {
            supply.put(mindustry.content.Items.sand,mined);
            required.put(mindustry.content.Items.sand,store.demand());
        }
        for (var e:required.entrySet()) load=Math.min(load,supply.get(e.getKey())/e.getValue());
        if (count) fed++;
        if (mode==Mode.LOCAL && feed!=Mode.LONG_ONE && turns.advanced() && water.size()<4 &&
                loads.stream().anyMatch(s -> s.block()==blastDrill)) water.add(new Retry(outlet,pos));
        GeoPower.Plan power=null;
        if (!loads.isEmpty()) {
            var connection=turns.power.factory(unit.team,access,reserved,loads,inventory,ground.heat(),turns.advanced(),powerPads);
            if (!(connection instanceof GeoPower.Service service)) {
                if (additional && turns.advanced() && module.whole() && (mode==Mode.LOCAL || mode==Mode.WET)
                        && connection!=GeoPower.Gap.CONFLICT &&
                        (lighter.size()<12 || upstream!=null && connection==GeoPower.Gap.GRID_BUDGET))
                    lighter.add(new Retry(outlet,pos));
                if (count) {
                    gaps.merge((GeoPower.Gap)connection,1,Integer::sum);
                    var spot=new Hint(module,outlet,pos,mode);
                    if (blockedPower==null) blockedPower=spot;
                    if (shore==null && wells==null && expected.isEmpty() && unpowered==null && ground.heat() &&
                            connection!=GeoPower.Gap.CONFLICT && connection!=GeoPower.Gap.NO_LOAD &&
                            turns.power.hasReusableSource()) {
                        var sites=new ArrayList<>(body);
                        sites.addAll(input);
                        sites.addAll(route);
                        if (Materials.bill(sites).entrySet().stream().allMatch(e->funds.free(e.getKey())>=e.getValue()))
                            unpowered=new Unpowered(spot,List.copyOf(loads),List.copyOf(sites));
                    }
                }
                return;
            }
            power=service.grid();
            input.addAll(service.mines());
            if (!turns.advanced() && power.sites().stream().anyMatch(s -> s.block()==steamGenerator))
                body.addAll(0,power.sites());
            else body.addAll(power.sites());
        }
        if (count) wired++;
        int equipment=body.size();
        body.addAll(input);
        body.addAll(route);
        var bill=Materials.bill(body);
        expected.forEach((i,n)->bill.computeIfPresent(i,(k,v)->Math.max(0,v-n)));
        double gather=funds.gather(bill);
        if (!Double.isFinite(gather) || (mode==Mode.EXTEND || mode.cool() || module.expansion()) && gather>0) {
            if (expected.isEmpty()) {
                if (!Double.isFinite(gather)) funds.declined(module.output(),bill);
                turns.evidence.record(turns.clock(),log,funds,"bill",module.id(),outlet,bill);
            }
            overBudget++;
            return;
        }
        if (count) paid++;
        double work=0;
        for (var s:body) work+=s.block().buildTime;
        double delay=gather+work/(unit.type.buildSpeed*state.rules.buildSpeed(unit.team)) +
                (input.size()+longest)/belt.speed + unit.dst(outlet)/unit.type.speed;
        double rate=Math.min(belt.displayedSpeed*(second==null?1:2),module.rate()*load);
        double value=rate/(1+delay/(60*60)+returns.cost(outlet)/1800d);
        if (value>best) {
            if (module.expansion()) log.accept("factory complete="+module.id()+" method="+(shore!=null?"COAST":deliver?"REMOTE":wells!=null?"WELL":mode)+
                    " at="+pos.x+","+pos.y+" turn="+pos.turn+" inputs="+supply+" demand="+required+
                    " rate="+rate+(second==null?"":" returns="+route.size()+" longest="+longest)+" gather="+gather+" bill="+bill);
            best=value;
            bestDelay=delay;
            bestSpot=new Retry(outlet,pos);
            bestMethod=mode;
            winner=new IndustryOrder(module.output(),end.build,List.copyOf(body),rate,power,equipment,module,second,upstream);
        }
    }
}
