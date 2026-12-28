package industry;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import mindustry.content.Blocks;
import mindustry.gen.Unit;
import mindustry.type.Item;
import industry.ProductionPlan.Proposal;
import industry.ProductionPlan.Support;
import industry.ProductionPlan.Source;

/** One planning turn for an available pilot. Forecasts rank proposals.
 * Only the chosen order may claim grid capacity and enter committed demand.
 * Construction remains responsible for live permission and payment. */
final class Investment {
    private final Unit unit;
    private final WorkArea area;
    private final SurveyTurns turns;
    private final Map<Item,Double> supply;
    private final boolean expand;
    private final Consumer<String> log, status;
    private final Materials.Funding initial;
    private Materials.Funding funds;

    Investment(Unit unit,WorkArea area,SurveyTurns turns,Map<Item,Double> supply,
               Map<Item,Integer> floors,boolean expand,Consumer<String> log,Consumer<String> status) {
        this.unit=unit;
        this.area=area;
        this.turns=turns;
        this.supply=supply;
        this.expand=expand;
        this.log=log;
        this.status=status;
        initial=funds=new Materials.Funding(unit,unit.core(),area,floors);
    }

    IndustryOrder next(Item shortage,Set<Item> installed,boolean alone,Support support,Map<Item,Integer> offset) {
        // Keep the real initial budget for demand evidence. This temporary view
        // cannot claim stock, change a floor or reduce an existing builder's credit.
        if (!offset.isEmpty()) {
            var prices = new HashMap<>(initial.floors);
            offset.forEach((i,n) -> prices.merge(i,n,Integer::sum));
            funds = new Materials.Funding(unit,initial.payer,area,prices);
        }
        Proposal bid;
        turns.evidence.exposure = offset;
        try {
            bid=select(shortage,installed,alone,support);
        } finally {
            turns.evidence.exposure = Map.of();
        }
        if (bid==null) return null;
        var order=bid.order();
        if (turns.advanced() && order.sites().stream().anyMatch(s ->
                s.block()==Blocks.mechanicalDrill || s.block()==Blocks.pneumaticDrill)) {
            status.accept("reject obsolete drill");
            return null;
        }
        accept(bid);
        return order;
    }

    private Proposal select(Item shortage,Set<Item> installed,boolean alone,Support support) {
        boolean develop=expand && shortage==null;
        boolean compareMine=false;
        if (develop) {
            funds=turns.plan.protect(unit,area,funds);
            var goal=turns.plan.takeReview();
            if (goal!=null) {
                var factory=turns.processing.review(goal,unit,area,funds,supply,turns,log);
                log.accept("goal review="+goal.identity()+
                        " result="+(factory==null?"released":factory.blueprint()));
                if (factory!=null) return Proposal.plant(factory,goal.trigger(),false);
            }
            var first=firstSupply();
            if (first!=null) return first;
            var training=turns.hangars.quote(unit,area,funds,turns,supply,log);
            if (training!=null) return new Proposal(training,Source.TRAINING);
            if (support==Support.FUNDED) {
                turns.assistFactory=true;
                status.accept("yield for funded factory");
                return null;
            }
            funds=turns.processing.beforeMining(unit,area,funds,supply,turns,log);
            if (support==Support.NONE) {
                var urgent=expansion(Map.of());
                if (urgent!=null) return urgent.source()==Source.DEMAND && supply.containsKey(urgent.order().item())
                        ? considerInput(urgent,FactoryChoice.Trigger.DEMAND) : urgent;
            }
            compareMine=support==Support.NONE && !turns.processing.capital.waiting();
            funds=turns.processing.capital.protect(unit,area,funds);
        }

        var mines=new MiningChoice(unit,area,funds,supply,turns,log);
        var line=mines.choose(shortage);
        if (line!=null) {
            if (compareMine && installed.contains(line.item())) {
                var cost=Materials.bill(line.sites());
                cost.remove(line.item());
                if (!cost.isEmpty()) {
                    var urgent=expansion(cost);
                    if (urgent!=null) return urgent;
                    if (turns.processing.capital.waiting()) {
                        status.accept("defer repeat mine for quoted expansion");
                        return null;
                    }
                }
            }
            return new Proposal(mines.offer(line),Source.MINE);
        }

        if (develop && alone && !turns.transition.saving()) {
            var plant=turns.processing.idleUpgrade(unit,area,funds,supply,turns,log);
            if (plant!=null) return new Proposal(plant,Source.IDLE);
            if (turns.advanced()) {
                var attempt=new MiningChoice(unit,area,funds,supply,turns,log);
                var extended=attempt.bridge();
                if (extended!=null) return new Proposal(attempt.offer(extended),Source.MINE);
                var grid=turns.power.reinforce(unit.team,area,funds,turns.clock(),log);
                if (grid!=null) return new Proposal(grid,Source.POWER);
            }
        }
        // Speculative holds create a separate funding view. They cannot
        // supply evidence that an otherwise payable project was blocked.
        if (develop && funds==initial && turns.demand.waiting(funds.blocked,turns.clock())) {
            log.accept("expansion stalled="+funds.blocked);
            turns.recheck();
        }
        status.accept(mines.reason());
        return null;
    }

    private Proposal firstSupply() {
        boolean pending=turns.transition.saving();
        if (pending) {
            var ore=firstOre();
            if (ore!=null) return ore;
        }
        var plant=turns.processing.choose(unit,area,funds,supply,turns,turns.clock(),log);
        if (plant==null) return pending ? null : firstOre();
        if (plant.goal()!=null || plant.longFeed() || supply.containsKey(plant.order().item())) return plant;
        return considerInput(plant,FactoryChoice.Trigger.REGULAR);
    }

    // The cost of another plant can strand a first ore line as easily as the
    // first plant can. Only dispatch the mine, then reopen the original need.
    private Proposal considerInput(Proposal plant,FactoryChoice.Trigger trigger) {
        if (plant.goal()!=null || plant.order().design()==null) return plant;
        // The mine can preempt this funded quote only when the two
        // footprints can coexist. This is a local comparison, not a hold.
        var together=new WorkArea(area);
        together.avoid(plant.order().sites());
        var upstream=new MiningChoice(unit,together,funds,supply,turns,log).upstream(plant.order());
        if (upstream==null) return plant;
        return new Proposal(upstream,Source.UPSTREAM,
                ProductionPlan.Goal.afterMine(plant.order(),turns.clock(),trigger),false);
    }

    private Proposal firstOre() {
        var order=turns.transition.choose(unit,area,funds,supply,turns,log);
        funds=turns.transition.budget(unit,area,funds);
        return order==null ? null : new Proposal(order,Source.FIRST_ORE);
    }

    private Proposal expansion(Map<Item,Integer> proposed) {
        return turns.processing.expandSupply(unit,area,funds,supply,turns,log,proposed);
    }

    private void accept(Proposal bid) {
        var order=bid.order();
        var support=Support.NONE;
        if (bid.source()==Source.DEMAND || bid.source()==Source.BEFORE_MINE) {
            double gather=funds.gather(Materials.bill(order.sites()));
            log.accept("expansion selected="+order.item()+" gatherTicks="+Math.round(gather));
            support=gather==0 ? Support.FUNDED : Support.GATHERING;
        } else if (bid.source()==Source.POWER && bid.goal()!=null) {
            var grid=order.grid();
            log.accept("power expansion grid="+grid.reuse().power.graph.getID()+" restart="+grid.assigned()+
                    " goal="+(grid.assigned()+bid.goal().watts())+" projected="+grid.generation()+
                    " bill="+Materials.bill(order.sites())+" for="+bid.goal().product());
            support=Support.FUNDED;
        } else if (bid.source()==Source.IDLE) {
            turns.recheck();
            log.accept("factory idleUpgrade="+order.blueprint());
        }
        if (order.training()!=null) turns.hangars.accept(order,log);
        if (order.blueprint()!=null) {
            turns.processing.accepted(order,supply,turns.clock(),log);
            log.accept("factory order=" + order.blueprint() + " item=" + order.item() +
                    " at=" + order.sites().get(0).tile().pos() + " sites=" + order.sites().size() +
                    " estimate=" + order.rate() + " bill=" + Materials.bill(order.sites()) + order.plantRecord() +
                    order.drillRecord());
        }
        turns.plan.accepted(bid,support,turns.clock(),log);
        turns.power.claim(order.grid());
        if (expand) turns.demand.accepted(order,turns.clock());
        log.accept("investment accepted="+bid.source()+" product="+order.item()+
                " grid="+(order.grid()!=null)+" sites="+order.sites().size()+" support="+support);
    }
}
