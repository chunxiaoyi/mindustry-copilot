package industry;

import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.Block;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** One committed project, one paying pool. No credit for expected receipts or reserve exceptions. */
final class Materials {
    private Materials() {}

    static Map<Item, Integer> bill(List<Site> sites) {
        var costs = new LinkedHashMap<Item, Integer>();
        for (Site s : sites) add(costs, s.block(), 1);
        return costs;
    }

    // v160.9 rounds each block's cost before quantity is applied.
    static void add(Map<Item,Integer> costs, Block block, int count) {
        for (var req : block.requirements) {
            int each = Math.round(state.rules.buildCostMultiplier * req.amount);
            if (each > 0 && count > 0) costs.merge(req.item, Math.multiplyExact(count, each), Math::addExact);
        }
    }

    static int deficit(Item item, int due, CoreBuild home, Map<Item, Integer> floors) {
        if (due == 0) return 0;
        int target = Math.addExact(due, floors.getOrDefault(item, 0));
        return Math.max(0, target - home.items.get(item));
    }

    static Tile nearest(Unit unit, CoreBuild home, Item item, Access access) {
        Tile best = null;
        if (!unit.canMine(item)) return null;
        for (Tile t : world.tiles) {
            if (t.drop() == item && access.at(t).allowed() && unit.validMine(t, false) && unit.getMineResult(t) == item
                    && (best == null || home.dst2(t) < home.dst2(best))) best = t;
        }
        return best;
    }

    static double miningTicks(Unit unit, Item item, int count) {
        double effort = 50 + 15 * (unit.type.mineHardnessScaling ? item.hardness : 1);
        return count * Math.ceil(effort / (unit.type.mineSpeed * state.rules.unitMineSpeed(unit.team)));
    }

    /** One quote context. Current stock can pay. A mineable shortfall adds work,
     * and the constructor still has to deposit the actual ore before paying. */
    static final class Funding {
        final Map<Item,Integer> thresholds = new HashMap<>();
        final Map<Item,Integer> blocked = new HashMap<>();

        // Only a complete, physically priced project. One cheapest alternative
        // per limiting input, never a sum across competing layouts.
        void declined(Item output, Map<Item,Integer> bill) {
            Item missing=null;
            for (var e:bill.entrySet()) {
                Item item=e.getKey();
                if (free(item)>=e.getValue()) continue;
                if (item==output || missing!=null ||
                        (long)e.getValue()+floors.getOrDefault(item,0)>payer.storageCapacity) return;
                missing=item;
            }
            if (missing!=null) blocked.merge(missing,bill.get(missing),Math::min);
        }

        final Map<Item,Integer> floors;
        final CoreBuild payer;
        private final Unit unit;
        private final Access access;
        private final Map<Item,Boolean> canMine = new HashMap<>();

        Funding(Unit unit, CoreBuild payer, Access access, Map<Item,Integer> floors) {
            this.unit = unit;
            this.payer = payer;
            this.access = access;
            this.floors = floors;
        }

        int free(Item item) { return Math.max(0, payer.items.get(item) - floors.getOrDefault(item, 0)); }

        // Potential withdrawals per second from this exact pool. Only count
        // an enabled filtered unloader with a currently accepting destination.
        // This capacity is neither an observed flow nor a payment reservation.
        double outgoing(Item item) {
            double rate=0;
            var pool=payer.items;
            for (var b:payer.team.data().buildings) {
                if (!(b instanceof mindustry.world.blocks.storage.Unloader.UnloaderBuild u)
                        || !u.enabled || u.sortItem!=item) continue;
                var block=(mindustry.world.blocks.storage.Unloader)u.block;
                if (block.allowCoreUnload && block.speed>0 && u.proximity.contains(n->n.items==pool)
                        && u.proximity.contains(n->n.items!=pool && n.team==u.team && n.acceptItem(u,item)))
                    rate+=60d*u.timeScale()/block.speed;
            }
            return rate;
        }

        // Restrict this survey only. Payment still checks the live pool and
        // the actual external floors, never these speculative line items.
        Funding avoid(Unit worker, WorkArea area, List<Site> sites, Map<Item,Integer> cost) {
            area.avoid(sites);
            var adjusted=new HashMap<>(floors);
            for(var e:cost.entrySet()) if(e.getKey()!=mindustry.content.Items.copper &&
                    e.getKey()!=mindustry.content.Items.lead)
                adjusted.merge(e.getKey(),e.getValue(),Integer::sum);
            return new Funding(worker,payer,area,adjusted);
        }

        double gather(Map<Item,Integer> bill) {
            double ticks = 0;
            for (var e : bill.entrySet()) {
                Item item = e.getKey();
                int need = deficit(item, e.getValue(), payer, floors);
                if (need == 0) continue;
                if (e.getValue() + (long)floors.getOrDefault(item, 0) > payer.storageCapacity ||
                        !canMine.computeIfAbsent(item, i -> nearest(unit, payer, i, access) != null)) {
                    thresholds.merge(item, e.getValue(), Math::min);
                    return Double.POSITIVE_INFINITY;
                }
                ticks += miningTicks(unit, item, need);
            }
            return ticks;
        }
    }
}
