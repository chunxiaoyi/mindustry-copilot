package industry;

import java.util.*;
import mindustry.gen.Unit;
import mindustry.content.Blocks;
import mindustry.type.Item;
import mindustry.type.UnitType;

/** Sequential route planning. A failed search can be shared by equivalent idle
 * pilots. Travel time affects ranking only. Never cache a positive permission. */
final class SurveyTurns {
    final ReturnRoutes routes = new ReturnRoutes();
    final GeoPower power = new GeoPower();
    final FirstOre transition=new FirstOre();
    final Processing processing = new Processing();
    final ExpansionDemand demand = new ExpansionDemand();
    final Hangars hangars = new Hangars();
    final ProductionPlan plan = new ProductionPlan();
    boolean assistFactory;
    long clock() { return now; }
    OreParcels parcels;
    private record Key(UnitType type, Item blocked) {}
    private record Miss(long retry, Map<Item,Integer> thresholds) {}
    private final Map<Key,Miss> misses = new HashMap<>();
    private long now;
    private boolean used;
    private Map<Item,Integer> observedFloors=Map.of();
    private final Map<Item,Integer> blastCost=new HashMap<>();
    private boolean advanced;
    private long observedAt=-1;

    boolean advanced() { return advanced; }

    // Capital is evidence of the team's development, not spending authority.
    // A higher floor, another pilot's reservation or a brownout must never
    // re-enable the early drills. This state belongs to the entire crew.
    void observeDrills(Unit unit, java.util.function.Consumer<String> log) {
        if (advanced || observedAt==now) return;
        observedAt=now;
        if (blastCost.isEmpty()) Materials.add(blastCost,Blocks.blastDrill,1);
        var pool=unit.core().items;
        boolean capital=blastCost.entrySet().stream().allMatch(e->pool.get(e.getKey())>=e.getValue());
        if (!capital && !unit.team.data().buildings.contains(b->b.block==Blocks.blastDrill)) return;
        advanced=true;
        transition.release();
        processing.changedDrills();
        plan.changedDrills();
        recheck();
        log.accept("drill policy=blast-only tick="+clock()+" evidence="+(capital?"capital":"installation"));
    }

    final InvestmentEvidence evidence=new InvestmentEvidence();

    void advance(Map<Item,Integer> floors,mindustry.world.modules.ItemModule pool) {
        evidence.floor=Map.copyOf(floors);
        used = false;
        assistFactory = false;
        if (power.observe() || processing.capital.waiting() && now%60==0) recheck();
        now++;
        if (pool!=null) processing.sample(pool,floors,now);
    }

    void recheck() { misses.clear(); }
    boolean spareCapacity() {
        if (assistFactory) return true;
        for (var key : misses.keySet()) if (key.blocked == null) return true;
        return false;
    }

    boolean claim(Unit unit, Item blocked, Map<Item,Integer> floors) {
        if (used) return false;
        var key = new Key(unit.type, blocked);
        var miss = misses.get(key);
        if (miss != null && now < miss.retry) {
            boolean ready = false;
            for (var e : miss.thresholds.entrySet()) {
                Item item = e.getKey();
                if (unit.core().items.get(item) - floors.getOrDefault(item, 0) >= e.getValue()) {
                    ready = true;
                    break;
                }
            }
            if (!ready) return false;
        }
        misses.remove(key);
        observedFloors=floors;
        used = true;
        return true;
    }

    void failed(Unit unit, Item blocked, MineSurvey survey) {
        failed(unit,blocked,survey.thresholds,survey.unfunded>0);
    }

    void failed(Unit unit, Item blocked, Map<Item,Integer> thresholds, boolean unfunded) {
        var key = new Key(unit.type, blocked);
        var targets=new HashMap<Item,Integer>();
        thresholds.forEach((item,price)->{
            int available=unit.core().items.get(item)-observedFloors.getOrDefault(item,0);
            if (price>available) targets.put(item,price);
        });
        long due=now + (unfunded ? 300 : 1800);
        if (blocked==null) due=plan.nextReview(now,due);
        misses.put(key, new Miss(due, targets));
    }
}
