package industry;

import java.util.Map;
import java.util.function.Consumer;
import mindustry.content.Blocks;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.blocks.distribution.Conveyor;

import static mindustry.Vars.state;

/** One auction per idle worker. Feasibility belongs to each layout search.
 * A quotation cannot occupy land, draw power or promise income to another pilot. */
final class MiningChoice {
    private final Unit unit;
    private final Access access;
    private final Materials.Funding funds;
    private final Map<Item,Double> supply;
    private final SurveyTurns turns;
    private final Consumer<String> log;
    private final BlastSurvey powered;
    private String wait;

    String reason() { return wait; }

    private final double lane = ((Conveyor)Blocks.titaniumConveyor).displayedSpeed;

    MiningChoice(Unit unit, Access access, Materials.Funding funds, Map<Item,Double> supply,
                 SurveyTurns turns, Consumer<String> log) {
        this.unit = unit;
        this.access = access;
        this.funds = funds;
        this.supply = supply;
        this.turns = turns;
        this.log = log;
        powered = new BlastSurvey(unit, access, funds, supply, turns, log);
    }

    MineSurvey.Line bridge() { return powered.bridge(); }

    IndustryOrder offer(MineSurvey.Line line) {
        if (line.plant()!=null) powered.describe();
        var c=line.receiver();
        var order=IndustryOrder.mine(line);
        log.accept("mine item=" + line.item() + " receiver=" + c.tile.x + "," + c.tile.y +
                " drills=" + line.drills() + " belts=" + line.belts() + " estimate=" + line.rate() +
                " bill=" + Materials.bill(line.sites()) + order.drillRecord());
        return order;
    }

    // An additional plant can spend the last capital for an unserved input.
    // Compare a real first line. Preserve all other unserved materials needed
    // by this plant and use only stock already available for the mine.
    IndustryOrder upstream(IndustryOrder plant) {
        if (!turns.advanced() || supply.isEmpty()) return null;
        var bill=Materials.bill(plant.sites());
        var targets=new java.util.HashSet<Item>();
        var exported=new java.util.HashSet<Item>();
        for (var e:bill.entrySet()) {
            Item item=e.getKey();
            if (item.hardness<=0 || supply.containsKey(item)) continue;
            if (2L*e.getValue()>funds.free(item)) targets.add(item);
            if (!unit.canMine(item) && funds.outgoing(item)>0) exported.add(item);
        }
        // Even a small bill can lose its seed ore to an older export before
        // the next drill is paid. A failed bid must not mask the usual lines.
        if (!exported.isEmpty()) {
            var urgent=new MiningChoice(unit,access,funds,supply,turns,log)
                    .priceInput(plant,bill,exported);
            if (urgent!=null) {
                log.accept("factory exporting="+urgent.item()+" before="+plant.blueprint());
                return urgent;
            }
            if (targets.equals(exported)) return null;
        }
        return priceInput(plant,bill,targets);
    }

    private IndustryOrder priceInput(IndustryOrder plant,Map<Item,Integer> bill,java.util.Set<Item> targets) {
        if (targets.isEmpty()) return null;
        var line=powered.choose(null,targets);
        if (line==null) return null;
        var mine=Materials.bill(line.sites());
        for (var e:mine.entrySet()) {
            Item item=e.getKey();
            int keep=item==line.item() || supply.containsKey(item) ? 0 : bill.getOrDefault(item,0);
            if (e.getValue()+(long)keep>funds.free(item)) return null;
        }
        log.accept("factory upstream="+line.item()+" before="+plant.blueprint()+
                " due="+bill.get(line.item())+" free="+funds.free(line.item()));
        return offer(line);
    }

    MineSurvey.Line choose(Item blocked) {
        var high = powered.choose(blocked);
        if (turns.advanced()) {
            if (high==null) {
                wait="wait for blast drill, supply or power";
                turns.failed(unit,blocked,funds.thresholds,powered.paced || !funds.thresholds.isEmpty());
            }
            return high;
        }
        Double value = high == null ? null : value(high);
        // All low-tech collectors share a single plain belt. Even a free
        // instantaneous one cannot beat a higher present value than its cap.
        if (high != null && value >= ((Conveyor)Blocks.conveyor).displayedSpeed) return high;
        var ground = powered.prepareAlternative();
        var low = new MineSurvey(unit, funds.payer, ground, funds, supply, turns.routes);
        var alternative = low.search(blocked);
        if (high == null) {
            if (alternative == null) {
                wait = "wait pits=" + low.pits + " exits=" + low.exits + " unfunded=" + low.unfunded
                        + (blocked == null ? "" : " blocked=" + blocked);
                turns.failed(unit, blocked, low);
            }
            return alternative;
        }
        if (alternative != null) {
            double other = value(alternative);
            log.accept("compare blast=" + high.item() + "/" + value +
                    " collector=" + alternative.item() + "/" + other);
            if (other > value) return alternative;
        }
        return high;
    }

    // Discount late deliveries, repeated investment in a well-supplied ore,
    // and the fraction of a scarce building input tied up by this one line.
    // No estimates from this calculation participate in payment or telemetry.
    private double value(MineSurvey.Line line) {
        var bill = Materials.bill(line.sites());
        double delay = funds.gather(bill);
        double work = 0, scarcity = 0;
        for (var site : line.sites()) work += site.block().buildTime;
        delay += work / (unit.type.buildSpeed * state.rules.buildSpeed(unit.team));
        delay += Math.max(0, unit.dst(line.sites().get(0).tile()) - unit.type.buildRange) / unit.type.speed;
        var belt = (Conveyor)line.sites().get(line.sites().size()-1).block();
        delay += line.belts() / belt.speed;
        for (var e : bill.entrySet()) {
            Item item = e.getKey();
            if (item.hardness > 0 && unit.canMine(item)) continue;
            scarcity = Math.max(scarcity, e.getValue() / (double)Math.max(1, funds.free(item)));
        }
        return Math.min(line.rate(), belt.displayedSpeed) / (1 + supply.getOrDefault(line.item(),0d) / lane)
                / (1 + delay / (180 * 60) + scarcity);
    }
}
