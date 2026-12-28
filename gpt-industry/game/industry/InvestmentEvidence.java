package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.type.Item;
import mindustry.world.Tile;

/** Observations only. An early gate is not proof of a feasible next investment.
 * The fully priced and construction paths keep their original payment tests. */
final class InvestmentEvidence {
    private final Map<String,Long> next=new HashMap<>();
    Map<Item,Integer> floor=Map.of();
    Map<Item,Integer> exposure=Map.of();

    void record(long now, Consumer<String> log, Materials.Funding funds,
                String stage, String target, Tile at, Map<Item,Integer> cost) {
        String key=stage+"/"+target;
        var bill=new TreeMap<String,Integer>();
        var stock=new TreeMap<String,Integer>();
        var held=new TreeMap<String,Integer>();
        var free=new TreeMap<String,Integer>();
        var gaps=new TreeMap<String,Integer>();
        for (var e:cost.entrySet()) {
            var i=e.getKey();
            int need=e.getValue();
            if (need<=0) continue;
            bill.put(i.name,need);
            stock.put(i.name,funds.payer.items.get(i));
            // Never report a discretionary risk allowance as an unpaid bill.
            int reserved=funds.floors.getOrDefault(i,0)-exposure.getOrDefault(i,0);
            int h=reserved-floor.getOrDefault(i,0);
            if (h>0) held.put(i.name,h);
            free.put(i.name,Math.max(0,funds.payer.items.get(i)-reserved));
            int gap=Math.addExact(need,reserved)-funds.payer.items.get(i);
            if (gap>0) gaps.put(i.name,gap);
        }
        if (gaps.isEmpty()) return;
        // Repeated failed routes to one target in a single survey are not
        // independent failures. Keep a single-input gap separately.
        if (!stage.equals("supply")) {
            key+="/"+(gaps.size()>1 ? "multi" : gaps.firstKey());
            if (now<next.getOrDefault(key,0L)) return;
            next.put(key,now+300);
        }
        log.accept("INVEST stage="+stage+" target="+target+" at="+(at==null?"-":at.x+","+at.y)+
                " bill="+bill+" stock="+stock+" floor="+floor+" held="+held+" free="+free+" gaps="+gaps);
    }
}
