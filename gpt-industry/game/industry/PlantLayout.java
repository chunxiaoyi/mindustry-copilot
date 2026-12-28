package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;

/** Compare two opening layouts only when factories compete for a local
 * ingredient. These are quotes: no occupation, payment or grid claim. */
final class PlantLayout {
    private final Unit unit;
    private final Access access;
    private final Materials.Funding funds;
    private final SurveyTurns turns;
    private final FactoryGround ground;
    private final Consumer<String> log;

    PlantLayout(Unit unit, Access access, Materials.Funding funds, SurveyTurns turns,
                FactoryGround ground, Consumer<String> log) {
        this.unit=unit;
        this.access=access;
        this.funds=funds;
        this.turns=turns;
        this.ground=ground;
        this.log=log;
    }

    /** A plant with just one local input may lose its only rich patch to
     * the plant that gets to survey first. Try keeping that patch open. */
    IndustryOrder compare(IndustryOrder first, List<FactoryLibrary.Module> options) {
        var main=options.get(0);
        if (main.ports().size()<2) return first;
        for (var next:options) {
            if (next.ports().size()!=1 ||
                main.ports().stream().noneMatch(p -> p.item()==next.ports().get(0).item())) continue;
            var target=quote(next,List.of());
            if (target==null || !payable(List.of(first,target)) ||
                    Collections.disjoint(cells(first),cells(target))) continue;
            var original=following(first,options);
            if (rate(original,next.output())>=target.rate()) continue;
            var preserve=new ArrayList<IndustryOrder>();
            preserve.add(target);
            for (var order:original) if (order.item()!=next.output()) preserve.add(order);
            var moved=quote(main,preserve);
            if (moved==null || moved.rate()<first.rate()) return first;
            var changed=following(moved,options);
            var total=new ArrayList<>(changed);
            total.add(moved);
            boolean improve=payable(total) && rate(changed,next.output())>rate(original,next.output());
            for(var prior:original) if (rate(changed,prior.item())<prior.rate()) improve=false;
            log.accept("factory layout="+main.id()+" rival="+next.id()+" before="+rates(original)+
                    " after="+rates(changed)+" relocated="+improve);
            return improve ? moved : first;
        }
        return first;
    }

    private static double rate(List<IndustryOrder> orders,Item product) {
        for (var order:orders) if (order.item()==product) return order.rate();
        return 0;
    }

    private static String rates(List<IndustryOrder> orders) {
        return orders.stream().map(o -> o.blueprint()+"/"+o.rate()).toList().toString();
    }

    private boolean payable(List<IndustryOrder> orders) {
        var cost=new HashMap<Item,Integer>();
        for (var o:orders) for (var s:o.sites()) Materials.add(cost,s.block(),1);
        return cost.entrySet().stream().allMatch(e -> e.getValue()<=funds.free(e.getKey()));
    }

    private List<IndustryOrder> following(IndustryOrder first,List<FactoryLibrary.Module> options) {
        var placed=new ArrayList<IndustryOrder>();
        placed.add(first);
        for(int i=1;i<options.size();i++) {
            var quote=quote(options.get(i),placed);
            if (quote!=null) placed.add(quote);
        }
        placed.remove(0);
        return placed;
    }

    private static Set<Tile> cells(IndustryOrder order) {
        var tiles=new HashSet<Tile>();
        for(var site:order.sites()) site.occupy(tiles);
        return tiles;
    }

    private IndustryOrder quote(FactoryLibrary.Module module,List<IndustryOrder> placed) {
        var reserved=new HashSet<Tile>();
        for (var order:placed) for (var t:cells(order)) {
            reserved.add(t);
            for (int i=0;i<4;i++) reserved.add(t.nearby(i));
        }
        Access trial = t -> {
            var actual=access.at(t);
            return actual.allowed() && reserved.contains(t) ? BUSY : actual;
        };
        return new FactorySurvey(unit,trial,funds,turns,ground,log).find(module);
    }

    private static final Access.Check BUSY = new Access.Check(Access.State.WAITING,
            "potential neighbor", "after comparing factory sites");
}
