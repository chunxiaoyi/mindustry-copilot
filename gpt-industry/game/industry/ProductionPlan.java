package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;

/** Per crew. A goal describes the requested output. A prerequisite is the only
 * paid action for now. Completion reopens competition, never a saved order. */
final class ProductionPlan {
    enum Source { FIRST_ORE, FACTORY, UPSTREAM, DEMAND, BEFORE_MINE, MINE, IDLE, POWER, TRAINING }
    enum Support { NONE, GATHERING, FUNDED }

    record Proposal(IndustryOrder order,Source source,Goal goal,boolean longFeed) {
        Proposal(IndustryOrder order,Source source) { this(order,source,null,false); }

        static Proposal plant(IndustryOrder order,FactoryChoice.Trigger trigger,boolean longFeed) {
            Source source=switch(trigger) {
                case REGULAR -> Source.FACTORY;
                case DEMAND -> Source.DEMAND;
                case BEFORE_MINE -> Source.BEFORE_MINE;
                case IDLE -> Source.IDLE;
            };
            return new Proposal(order,source,null,longFeed);
        }
        static Proposal power(FactorySurvey.Extension extension,FactoryChoice.Trigger trigger,long now) {
            if (extension==null) return null;
            var goal=new Goal(now,extension.hint().design(),trigger,extension.hint(),extension.downstream(),extension.watts());
            return new Proposal(extension.station(),Source.POWER,goal,false);
        }
    }

    record Goal(long request,FactoryLibrary.Module design, FactoryChoice.Trigger trigger,
                FactorySurvey.Hint hint, List<Site> downstream, double watts) {
        Item product() { return design.output(); }
        String identity() { return product()+" design="+design.id()+" request="+request; }
        static Goal afterMine(IndustryOrder factory,long now,FactoryChoice.Trigger trigger) {
            return new Goal(now,factory.design(),trigger,null,List.of(),0);
        }
    }

    // Retry windows only limit expensive searches. Each source has independent
    // evidence, so an idle miss must not postpone a shortage or first supply.
    private final Map<Item,Long> regular=new HashMap<>(), demand=new HashMap<>();
    private final Map<String,Long> idle=new HashMap<>();
    private final Map<IndustryOrder,Goal> working=new IdentityHashMap<>();
    private final Map<IndustryOrder,Support> priority=new IdentityHashMap<>();
    private final Map<Item,Goal> ready=new LinkedHashMap<>();

    long regularAt(Item product) { return regular.getOrDefault(product,0L); }
    boolean tried(Item product) { return regular.containsKey(product); }
    boolean canExpand(Item product,long now) { return now>=demand.getOrDefault(product,0L); }
    // Only geometry misses share the idle retry window. No price, power
    // or approval is cached. Finish or loss of any project reopens routing.
    private long retryBridge;
    boolean checkBridge(long now) { return now>=retryBridge; }
    void disconnected(long now) { retryBridge=now+1800; }
    boolean canReview(String id,long now) { return now>=idle.getOrDefault(id,0L); }
    void missedPlant(Item product,long now) { regular.put(product,now+900); }
    long missedDemand(Item product,long now) {
        long due=now+600;
        demand.put(product,due);
        return due;
    }
    void missedIdle(String id,long now) { idle.put(id,now+1800); }
    long nextReview(long now,long otherwise) {
        if (!ready.isEmpty()) return now+1;
        long next=otherwise;
        for (var times:List.of(regular.values(),demand.values(),idle.values()))
            for (long due:times) if (due>now) next=Math.min(next,due);
        return next;
    }

    void changedDrills() {
        retryBridge=0;
        regular.clear();
        demand.clear();
        idle.clear();
    }

    Support support(Support prior,IndustryOrder order) {
        return prior==Support.FUNDED ? prior : priority.getOrDefault(order,prior);
    }
    boolean waiting(Item product) {
        for (var g:working.values()) if (g.product()==product && g.watts>0) return true;
        return false;
    }

    void accepted(Proposal bid,Support support,long now,Consumer<String> log) {
        var order=bid.order;
        var goal=bid.goal;
        if (support!=Support.NONE) priority.put(order,support);
        if (order.design()!=null) {
            regular.put(order.item(),now+600);
            var prior=ready.remove(order.item());
            if (prior!=null) log.accept("goal superseded="+prior.identity()+" tick="+now);
            // A different pilot can build the factory alongside a first mine.
            // Its original goal no longer justifies a second factory.
            working.entrySet().removeIf(entry -> {
                if (entry.getValue().product()!=order.item()) return false;
                log.accept("goal superseded="+entry.getValue().identity()+" tick="+now);
                return true;
            });
        }
        if (goal==null) return;
        working.put(order,goal);
        log.accept("goal waiting="+goal.identity()+" trigger="+goal.trigger+
                " via="+(order.powerOnly()?"power":order.item())+" watts="+goal.watts+" tick="+now);
    }

    void interrupted(IndustryOrder order,long now,Consumer<String> log) {
        if (working.containsKey(order)) finished(order,false,now,log);
    }

    // A support pilot finishing one piece cannot release the parent goal.
    // Only a terminal event for the entire batch reaches here.
    void finished(IndustryOrder order,boolean connected,long now,Consumer<String> log) {
        retryBridge=0;
        priority.remove(order);
        var goal=working.remove(order);
        if (goal==null) return;
        var item=goal.product();
        if (connected) {
            regular.remove(item);
            demand.remove(item);
            idle.remove(goal.design.id());
            var prior=ready.put(item,goal);
            if (prior!=null) log.accept("goal superseded="+prior.identity()+" tick="+now);
        }
        log.accept("goal "+(connected?"reopen=":"cancel=")+goal.identity()+" tick="+now);
    }

    // Protect only the surveyed follow-up of an active grid project. This
    // quote-only view never modifies external floors or older commitments.
    Materials.Funding protect(Unit unit,WorkArea area,Materials.Funding funds) {
        for (var g:working.values()) {
            if (g.downstream.isEmpty()) continue;
            area.avoid(g.downstream);
            var adjusted=new HashMap<>(funds.floors);
            Materials.bill(g.downstream).forEach((i,n)->adjusted.merge(i,n,Integer::sum));
            funds=new Materials.Funding(unit,funds.payer,area,adjusted);
        }
        return funds;
    }

    Goal takeReview() {
        if (ready.isEmpty()) return null;
        return ready.remove(ready.keySet().iterator().next());
    }
}
