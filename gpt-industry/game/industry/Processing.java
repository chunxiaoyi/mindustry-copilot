package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.*;

/** Shared investment questions. Record a negative search only until materials
 * or space can change. Proposals never reserve money or promise future stock. */
final class Processing {
    private FactoryGround ground;
    private final CapitalRecovery recovery=new CapitalRecovery();
    boolean accumulating(Item item,int stock,double rate) {
        return recovery.replacement(item,stock,rate)>0;
    }
    final ExpansionCapital capital=new ExpansionCapital();
    private List<FactoryLibrary.Module> catalog, alternatives, expansions;
    FactoryLibrary.Module coalSource;
    private final Map<Item,Integer> equipment = new HashMap<>();
    private final Set<Item> surveyed = new HashSet<>();
    private record Prospect(FactoryLibrary.Module module,List<Site> sites,Map<Item,Integer> cost,
                            Map<Item,Integer> missing,long until) {}
    private Prospect prospect;

    void changedDrills() {
        prospect=null;
        capital.clear();
        surveyed.clear();
    }

    private final Map<Item,Pressure> shortages = new HashMap<>();
    private Map<Item,Integer> declaredFloors=Map.of();
    // A low balance is relevant only when a real withdrawal was observed.
    // Require it to persist through a replenishment interval before expanding.
    private static final class Pressure {
        int last;
        long since=-1, spent=-1;
        void observe(int stock,int floor,int target,long now) {
            int balance=Math.max(0,stock-floor);
            if(balance>=target) since=spent=-1;
            else if(stock<last) {
                if(since<0) since=now;
                spent=now;
            }
            last=stock;
        }
        boolean underfed(int target,double rate,long now) {
            double span=Math.max(600,60*target/rate);
            return since>=0 && spent>=since && now-since>=span && now-spent<=span;
        }
    }
    void sample(mindustry.world.modules.ItemModule pool, Map<Item,Integer> floors, long now) {
        declaredFloors=floors;
        recovery.observe(pool,now);
        if (catalog==null) return;
        for (var m:catalog) {
            var i=m.output();
            shortages.computeIfAbsent(i,k->new Pressure()).observe(
                pool.get(i),floors.getOrDefault(i,0),equipment.getOrDefault(i,0),now);
        }
    }

    private void start(Consumer<String> log) {
        var library=FactoryLibrary.load(log);
        // This refinery supplies existing ports directly. It must not bid
        // to ship coal into the core as a separate industry.
        coalSource=library.stream().filter(m->m.whole() && m.oil()!=null && m.output()==coal &&
                m.ports().isEmpty()).findFirst().orElse(null);
        expansions=library.stream().filter(m->m!=coalSource && m.expansion()).toList();
        var primary=new LinkedHashMap<Item,FactoryLibrary.Module>();
        alternatives=new ArrayList<>();
        for (var module:library) {
            if (module==coalSource) continue;
            if (primary.putIfAbsent(module.output(),module)!=null) alternatives.add(module);
        }
        catalog=List.copyOf(primary.values());
        // Price a potential expansion with the actual local multipliers.
        for (var block:List.of(blastDrill,thermalGenerator,mechanicalPump))
            if (!block.isBanned()) Materials.add(equipment,block,1);
    }

    // A new optional technology should not tie up the only feasible mine
    // or cash for a competing plant until it has an actual consumer.
    private boolean discretionary(FactoryLibrary.Module m, SurveyTurns turns, Materials.Funding funds) {
        // An unmet requested reserve is a real use even without construction
        // demand. Don't mistake a temporary hold by another order for one.
        return m.elective() && !equipment.containsKey(m.output()) &&
                funds.payer.items.get(m.output())>=declaredFloors.getOrDefault(m.output(),0) &&
                turns.demand.pending(m.output(),turns.clock())==0;
    }

    private boolean needed(Item item,Map<Item,Double> flows,Materials.Funding funds,long now) {
        double supply=flows.getOrDefault(item,0d);
        if (supply<=0) return true;
        int need=equipment.getOrDefault(item,0);
        var signal=shortages.get(item);
        boolean low=signal!=null && signal.underfed(need,supply,now);
        return funds.free(item)<need && (supply*60<need || low)
                && flows.containsKey(copper) && flows.containsKey(lead);
    }

    // One fresh comparison after an enabling investment. Never replay a
    // stored quote. A changed balance or permission can erase the opportunity.
    IndustryOrder review(ProductionPlan.Goal goal,Unit unit,Access area,Materials.Funding funds,
                         Map<Item,Double> flows,SurveyTurns turns,Consumer<String> log) {
        Item item=goal.product();
        if (catalog==null || ground==null || conveyor.isBanned() || !conveyor.unlockedNowHost() ||
                !conveyor.canBeBuilt() || turns.plan.waiting(item)) return null;
        double rate=flows.getOrDefault(item,0d);
        if (!needed(item,flows,funds,turns.clock()) &&
                turns.demand.pressure(item,funds.free(item),rate,turns.clock(),0)<=1) return null;
        for (var starter:catalog) if (starter.output()==item && starter.legal()) {
            var survey=new FactorySurvey(unit,area,funds,turns,ground,log);
            survey.revisit(goal.hint());
            var chosen=new FactoryChoice(funds,flows,log).choose(survey,starter,alternatives,goal.trigger());
            return chosen==null ? null : chosen.order();
        }
        return null;
    }

    ProductionPlan.Proposal choose(Unit unit, Access access, Materials.Funding funds, Map<Item,Double> flows,
                         SurveyTurns turns, long now, Consumer<String> log) {
        if (catalog==null) start(log);
        if (conveyor.isBanned() || !conveyor.unlockedNowHost() || !conveyor.canBeBuilt()) return null;
        var options = new ArrayList<FactoryLibrary.Module>();
        for (var m:catalog) {
            if (discretionary(m,turns,funds)) continue;
            if (now<turns.plan.regularAt(m.output()) || turns.plan.waiting(m.output()) || !m.legal() ||
                    !needed(m.output(),flows,funds,now)) continue;
            var price=new HashMap<Item,Integer>();
            for (var part:m.parts()) Materials.add(price,part.block(),1);
            // A complete quote checks actual inlet geometry and the joint grid.
            // A shared or narrow inlet can have a different bill.
            if (!turns.advanced()) Materials.add(price,mechanicalDrill,m.ports().size());
            Materials.add(price,conveyor,m.ports().size()+1);
            boolean ready=true;
            for(var e:price.entrySet()) if (funds.free(e.getKey())<e.getValue()) {
                if ((e.getKey()==copper || e.getKey()==lead) && unit.canMine(e.getKey()) &&
                        flows.containsKey(copper)) continue;
                funds.thresholds.merge(e.getKey(),e.getValue(),Math::min);
                ready=false;
            }
            if (!ready) {
                turns.evidence.record(now,log,funds,"body",m.id(),null,price);
                continue;
            }
            if (ground==null) ground=new FactoryGround();
            options.add(m);
        }
        if (options.isEmpty()) return null;
        // Optional investment must not outrank an unsupplied construction material
        // just because the optional product has no starting inventory.
        options.sort(Comparator.<FactoryLibrary.Module,Boolean>comparing(m -> !equipment.containsKey(m.output()))
                .thenComparingDouble(m -> -pressure(m,flows,funds)));
        // Keep a long approach as a fallback. A more urgent product may
        // otherwise consume the only local deposit before a neighbour can bid.
        IndustryOrder fallback=null;
        FactorySurvey search=null;
        for (var m:options) {
            Access surveyArea=access;
            if (prospect!=null && now<prospect.until && prospect.module.output()!=m.output()
                    && flows.containsKey(m.output()) && !flows.containsKey(prospect.module.output())) {
                // Keep a route open for the missing product while duplicates
                // compete for the remaining sites, even when stock is low.
                var area=new WorkArea(access);
                area.avoid(prospect.sites);
                log.accept("factory avoid="+prospect.module.id()+" while="+m.id());
                surveyArea=area;
            }
            if (search==null || prospect!=null)
                search=new FactorySurvey(unit,surveyArea,funds,turns,ground,log);
            var candidate=new FactoryChoice(funds,flows,log).choose(search,m,alternatives,FactoryChoice.Trigger.REGULAR);
            if (candidate!=null) {
                IndustryOrder order=candidate.order();
                if (candidate.longFeed()) {
                    if (fallback==null) fallback=order;
                    continue;
                }
                if (order.blueprint().equals(m.id()) && options.size()>1 && m==options.get(0) && options.stream().noneMatch(
                        option -> flows.containsKey(option.output()))) {
                    order=new PlantLayout(unit,access,funds,turns,ground,log).compare(order,options);
                }
                return ProductionPlan.Proposal.plant(order,FactoryChoice.Trigger.REGULAR,false);
            }
            turns.plan.missedPlant(m.output(),now);
            // Only try grid work for a missing or genuinely scarce product.
            // A payable factory for this product has already won above.
            if (fallback==null && equipment.containsKey(m.output())) {
                var investment=ProductionPlan.Proposal.power(search.powerFirst(),FactoryChoice.Trigger.REGULAR,now);
                if (investment!=null) return investment;
            }
        }
        if (fallback==null) return null;
        log.accept("factory longFeed="+fallback.blueprint()+" sites="+fallback.sites().size());
        return ProductionPlan.Proposal.plant(fallback,FactoryChoice.Trigger.REGULAR,true);
    }

    // A successful order delays routine duplicate scans. A surge in new bills
    // has its own quote path, after protecting earlier first-supply prospects.
    ProductionPlan.Proposal expandSupply(Unit unit, Access access, Materials.Funding funds,
                               Map<Item,Double> flows, SurveyTurns turns, Consumer<String> log,
                               Map<Item,Integer> proposed) {
        if (catalog == null || ground == null || conveyor.isBanned() || !conveyor.unlockedNowHost()
                || !conveyor.canBeBuilt() || !flows.containsKey(copper) || !flows.containsKey(lead)) return null;
        long now = turns.clock();
        var ready=capital.ready(unit,access,funds,now,log);
        if (capital.waiting()) return null;
        FactoryLibrary.Module target = null;
        double highest = 1;
        for (var m : catalog) {
            Item item = m.output();
            double rate = flows.getOrDefault(item, 0d);
            int cost=proposed.getOrDefault(item,0);
            if (turns.plan.waiting(item) || !proposed.isEmpty() && cost==0) continue;
            double pressure = turns.demand.pressure(item, funds.free(item), rate, now, cost);
            if (ready!=null && item==ready.design().output() && m.legal()) {
                target=m;
                highest=pressure;
                break;
            }
            if (pressure <= highest || !m.legal() || !turns.plan.canExpand(item,now)) continue;
            highest = pressure;
            target = m;
        }
        if (target == null) return null;
        Item item = target.output();
        log.accept("expansion bid=" + item + " pressure=" + highest + " free=" + funds.free(item)
                + " forecast=" + flows.get(item) + " regularRetry=" + turns.plan.regularAt(item)
                + " stalledBill="+turns.demand.pending(item,now));
        if (!proposed.isEmpty())
            log.accept("expansion beforeMine="+item+" cost="+proposed.get(item)+" free="+funds.free(item));
        var survey=new FactorySurvey(unit,access,funds,turns,ground,log);
        survey.revisit(ready);
        var trigger=proposed.isEmpty() ? FactoryChoice.Trigger.DEMAND : FactoryChoice.Trigger.BEFORE_MINE;
        var candidate=new FactoryChoice(funds,flows,log).choose(survey,target,alternatives,trigger);
        if (candidate == null) {
            var investment=ProductionPlan.Proposal.power(survey.powerFirst(),trigger,now);
            if (investment!=null) return investment;
            // Check a single shortage against live terrain. Only quoted sites
            // escape preview, never a construction order or spending authority.
            capital.consider(target,alternatives,unit,access,funds,flows.getOrDefault(item,0d),turns,ground,log);
            long due=turns.plan.missedDemand(item,now);
            log.accept("expansion unavailable=" + item + " retry=" + due);
            return null;
        }
        return ProductionPlan.Proposal.plant(candidate.order(),trigger,candidate.longFeed());
    }

    // Only the final dispatch can satisfy a pending request or postpone a rescan.
    void accepted(IndustryOrder order,Map<Item,Double> flows,long now,Consumer<String> log) {
        Item item=order.item();
        capital.built(item);
        var signal=shortages.remove(item);
        var prior=flows.getOrDefault(item,0d);
        int need=equipment.getOrDefault(item,0);
        if(signal!=null && prior>0 && prior*60>=need && signal.underfed(need,prior,now))
            log.accept("reinvest short="+item+" lowTicks="+(now-signal.since)+" supply="+prior);
    }

    // Give an unfunded next plant one chance to divert speculative mining.
    // Another first plant, bootstrap order or interrupted job can preempt this hold.
    Materials.Funding beforeMining(Unit u, WorkArea area, Materials.Funding funds, Map<Item,Double> flows,
                                    SurveyTurns turns, Consumer<String> log) {
        if (catalog==null || conveyor.isBanned() || !conveyor.unlockedNowHost() || !conveyor.canBeBuilt())
            return funds;
        if (prospect!=null) {
            var p=prospect;
            var product=p.module.output();
            double remaining=waitSeconds(p.cost,funds,flows);
            boolean valid=!flows.containsKey(product) && !turns.plan.tried(product) && p.module.legal()
                    && Double.isFinite(remaining) && p.sites.stream().allMatch(s->s.free(u.team,area));
            if (valid && turns.clock()>=p.until && remaining>0 && remaining<=60 && progressed(p,funds)) {
                // One grace interval if real free stock has moved towards
                // the quote. No second extension even if the estimate drifts.
                prospect=new Prospect(p.module,p.sites,p.cost,Map.of(),turns.clock()+3600);
                log.accept("factory extended="+p.module.id()+" secondsLeft="+remaining+" until="+prospect.until);
            } else if (!valid || turns.clock()>=p.until) {
                log.accept("factory release="+p.module.id()+" until="+p.until);
                prospect=null;
            }
        }
        if (prospect==null) {
            for (var m:catalog) {
                var item=m.output();
                if (discretionary(m,turns,funds)) continue;
                if (flows.containsKey(item) || turns.plan.tried(item) || surveyed.contains(item) || !m.legal()) continue;
                var cost=new HashMap<Item,Integer>();
                for (var part:m.parts()) Materials.add(cost,part.block(),1);
                cost.keySet().removeIf(i -> i==copper || i==lead);
                double wait=waitSeconds(cost,funds,flows);
                if (wait<=0 || wait>120) continue;
                var missing=new HashMap<Item,Integer>();
                cost.forEach((i,n)->{if (n>funds.free(i)) missing.put(i,n-funds.free(i));});
                if (ground==null) ground=new FactoryGround();
                surveyed.add(item);
                var sites=new FactorySurvey(u,area,funds,turns,ground,log).preview(m,missing);
                if (sites.isEmpty()) continue;
                var bill=Materials.bill(sites);
                long until=turns.clock()+Math.round(60*(60+wait));
                log.accept("factory prospect="+m.id()+" at="+sites.get(0).tile().pos()+
                           " bill="+bill+" missing="+missing+" until="+until);
                bill.keySet().removeIf(i -> i==copper || i==lead);
                prospect=new Prospect(m,sites,bill,missing,until);
                break;
            }
        }
        if (prospect==null) return funds;
        return funds.avoid(u,area,prospect.sites,prospect.cost);
    }

    // The team found no new supply, transition or mining project. A larger
    // design can now be affordable even when today's small plant meets demand.
    // Only try a separate, fully funded plant. Never interrupt an active line.
    IndustryOrder idleUpgrade(Unit unit, Access access, Materials.Funding funds, Map<Item,Double> flows,
                              SurveyTurns turns, Consumer<String> log) {
        if (ground==null || prospect!=null || conveyor.isBanned() || !conveyor.unlockedNowHost() ||
                !conveyor.canBeBuilt()) return null;
        // A first supply always receives 100% relative growth, however low its
        // output. Do not compare that number directly to a producing plant.
        var upgrade=idleBid(unit,access,funds,flows,turns,log,false);
        return upgrade!=null ? upgrade : idleBid(unit,access,funds,flows,turns,log,true);
    }

    private IndustryOrder idleBid(Unit unit, Access access, Materials.Funding funds, Map<Item,Double> flows,
                                  SurveyTurns turns, Consumer<String> log, boolean elective) {
        FactorySurvey survey=null;
        var offers=new ArrayList<FactorySurvey.Quote>();
        var choice=new FactoryChoice(funds,flows,log);
        for (var design:expansions) {
            if (discretionary(design,turns,funds)!=elective) continue;
            double existing=flows.getOrDefault(design.output(),0d);
            // Opening a new material gives the base a useful option. Once it
            // is supplied, revisit spare capacity on actual pressure. Regular
            // demand and a stalled payable project have independent paths.
            if (elective && existing>0 && funds.free(design.output())>0 &&
                    turns.demand.pressure(design.output(),funds.free(design.output()),existing,turns.clock(),0)<=1)
                continue;
            if (existing<=0 && !design.elective() || !design.legal() ||
                    turns.plan.waiting(design.output()) || !turns.plan.canReview(design.id(),turns.clock())) continue;
            if (!choice.canFundBody(design)) continue;
            if (survey==null) survey=new FactorySurvey(unit,access,funds,turns,ground,log);
            // A dedicated driver line can consume the last viable ore site
            // for another plant. Only buy remote spare input for active use.
            boolean remote=existing<=0 || turns.demand.spending(design.output(),turns.clock())>existing;
            var quote=survey.quote(design,remote);
            // A failed optional layout is expensive. A new mine's payment
            // threshold can wake us every few ticks without changing the site.
            // Never delay the separate first-supply and shortage searches.
            if (quote==null) {
                turns.plan.missedIdle(design.id(),turns.clock());
                continue;
            }
            offers.add(quote);
        }
        var selected=choice.idle(offers,recovery);
        if (selected==null) return null;
        return selected.order();
    }

    private static boolean progressed(Prospect p, Materials.Funding funds) {
        for (var e:p.missing.entrySet())
            if (p.cost.get(e.getKey())-funds.free(e.getKey())<e.getValue()) return true;
        return false;
    }

    private static double waitSeconds(Map<Item,Integer> cost, Materials.Funding funds, Map<Item,Double> flows) {
        double wait=0;
        for (var e:cost.entrySet()) {
            Item i=e.getKey();
            int gap=e.getValue()-funds.free(i);
            if (gap<=0) continue;
            if (e.getValue()+(long)funds.floors.getOrDefault(i,0)>funds.payer.storageCapacity ||
                    flows.getOrDefault(i,0d)<=0) return Double.POSITIVE_INFINITY;
            wait=Math.max(wait,gap/flows.get(i));
        }
        return wait;
    }

    private double pressure(FactoryLibrary.Module m, Map<Item,Double> flows, Materials.Funding funds) {
        double stock=funds.free(m.output());
        double use=equipment.getOrDefault(m.output(),0);
        return (1+use)/(1+stock+60*flows.getOrDefault(m.output(),0d)) *
                (flows.containsKey(m.output()) ? 1 : 2);
    }
}
