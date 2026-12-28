package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.type.Item;
import mindustry.world.modules.ItemModule;

/** Price a possible repeat of net withdrawals while a producer still needs
 * its own output as building material. Never modify a construction floor. */
final class PaymentRisk {
    private static final class Watch {
        int balance, lost;
    }
    private final Map<Item,Watch> active = new HashMap<>();
    private final Map<Item,Integer> due = new HashMap<>();
    private ItemModule pool;

    private static boolean needed(List<Takeover> crew, Item item) {
        for (var worker : crew) if (worker.selfPayment() == item) return true;
        return false;
    }

    // Compare two balances bracketing the world step, before new orders.
    // A builder paying one item reduces stock and the unpaid bill equally.
    // A split preserves that bill. A receipt or a release restores headroom.
    boolean observe(ItemModule now, List<Takeover> crew, Collection<Takeover> parked) {
        if (now != pool) {
            boolean changed = !active.isEmpty();
            active.clear();
            pool = now;
            return changed;
        }
        if (active.isEmpty()) return false;
        due.clear();
        for (var worker : crew) worker.reserve(due);
        for (var worker : parked) worker.reserve(due);
        boolean released = false;
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var item = entry.getKey();
            var w = entry.getValue();
            if (!needed(crew,item)) {
                released |= w.lost > 0;
                it.remove();
                continue;
            }
            int balance = pool.get(item) - due.getOrDefault(item,0);
            int next = (int)Math.min(Integer.MAX_VALUE, Math.max(0L, (long)w.lost + w.balance - balance));
            released |= next < w.lost;
            w.lost = next;
        }
        return released;
    }

    // Snapshot *after* this round of new orders so a reservation never
    // looks like an external withdrawal. Floors are not part of the debt.
    void snapshot(List<Takeover> crew, Collection<Takeover> parked,
                  Map<Item,Integer> reserved, Map<Item,Integer> floors) {
        if (pool == null) return;
        for (var worker : crew) {
            Item item = worker.selfPayment();
            if (item != null) active.computeIfAbsent(item, k -> new Watch());
        }
        // Count parked claims on both sides. Reassignment is not a withdrawal.
        due.clear();
        if (!active.isEmpty()) for (var worker : parked) worker.reserve(due);
        active.forEach((i,w) -> w.balance = pool.get(i) - reserved.getOrDefault(i,0)
                + floors.getOrDefault(i,0) - due.getOrDefault(i,0));
    }

    // New, discretionary bids only. Existing workers and a rescue for an
    // actual shortage always receive the original spending authority.
    Map<Item,Integer> exposure(List<Takeover> crew, Map<Item,Integer> committed, Consumer<String> log) {
        Map<Item,Integer> result = null;
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var item = entry.getKey();
            // An earlier worker may have repriced or suspended after observe().
            if (!needed(crew,item)) {
                it.remove();
                continue;
            }
            int remaining = pool.get(item) - committed.getOrDefault(item,0);
            int risk = Math.min(entry.getValue().lost, remaining);
            if (risk <= 0) continue;
            if (result == null) result = new HashMap<>();
            result.put(item, risk);
            log.accept("payment exposure="+item+" observed="+entry.getValue().lost+" free="+remaining+" compare="+(remaining-risk));
        }
        return result == null ? Map.of() : result;
    }
}
