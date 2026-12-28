package industry;

import java.util.HashMap;
import java.util.Map;
import mindustry.type.Item;

/** Forecast construction demand from recent project commitments. One observation
 * per order, independent of the number of builders and their later instalments.
 * Never changes spending authority, paid balances, or actual production. */
final class ExpansionDemand {
    private static final double WINDOW_SECONDS = 60;
    private final Map<Item, Double> recent = new HashMap<>();
    private final Map<Item,Shortfall> blocked = new HashMap<>();
    private long last;

    // Detect censored demand: a complete project cannot be paid, another
    // commitment draws the replenished material, then work stalls again.
    // Repeated polling without an intervening purchase never creates a surge.
    static final class Shortfall {
        private long seen=-1;
        private long repeatedAt=-1;
        private boolean used;
        private int due;
        void committed() { used=true; }
        void missed(long now,int cost) {
            if (seen==now) return;
            if (used && seen>=0 && now-seen<=60*WINDOW_SECONDS) repeatedAt=now;
            used=false;
            due=cost;
            seen=now;
        }
        int pending(long now) {
            return repeatedAt>=0 && now-repeatedAt<=60*WINDOW_SECONDS ? due : 0;
        }
    }

    boolean waiting(Map<Item,Integer> bills,long now) {
        boolean review=false;
        for (var e:bills.entrySet()) {
            var event=blocked.computeIfAbsent(e.getKey(),k->new Shortfall());
            int before=event.pending(now);
            event.missed(now,e.getValue());
            review|=before==0 && event.pending(now)>0;
        }
        return review;
    }

    int pending(Item item,long now) {
        var event=blocked.get(item);
        return event==null ? 0 : event.pending(now);
    }

    private void advance(long now) {
        if (now == last) return;
        double remaining = Math.exp((last - now) / (60 * WINDOW_SECONDS));
        recent.replaceAll((item, value) -> value * remaining);
        last = now;
    }

    void accepted(IndustryOrder order, long now) {
        advance(now);
        // Do not let a factory create an endless order for itself merely
        // by paying for its own inputs. Other projects' bills remain real.
        blocked.remove(order.item());
        Materials.bill(order.sites()).forEach((item, n) -> {
            if (item==order.item()) return;
            recent.merge(item,(double)n,Double::sum);
            var event=blocked.get(item);
            if (event!=null) event.committed();
        });
    }

    double spending(Item item,long now) {
        advance(now);
        return recent.getOrDefault(item,0d)/WINDOW_SECONDS;
    }

    // How many windows of quoted supply have just been committed, weighted
    // by the share of available capital at risk? Even an optimistic forecast
    // can reveal a shortage. Zero prior supply belongs to first-plant search.
    double pressure(Item item, int free, double forecast, long now, int proposed) {
        advance(now);
        // Preview the pressure after accepting a competing bid. Only accepted()
        // may actually count it. The factory can still use today's real stock.
        double spent = recent.getOrDefault(item, 0d) + proposed;
        free = Math.max(0, free - proposed);
        if (spent == 0 || forecast <= 0) return 0;
        double projected=spent / (WINDOW_SECONDS * forecast) * (spent / (spent + free));
        // A recurrent stall independently merits a quote, not an imaginary
        // withdrawal. Recovery switches this signal off before the next scan.
        int due=pending(item,now);
        return due>free ? Math.max(projected,1+(due-free)/(double)due) : projected;
    }

}
