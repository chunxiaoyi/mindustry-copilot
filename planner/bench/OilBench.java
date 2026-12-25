import arc.util.Time;
import mindustry.content.*;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.consumers.*;
import planner.Supply;
import java.util.*;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Synthetic fixture. Measure unthrottled supply, plan, then run the selected physical line. */
public class OilBench {
    static final int Y = 20, PRESS = 40, TICKS = 300 * 60;
    static GenericCrafter factory;
    record Site(Block block, int x, Block floor) {
        Supply.Area area() {
            int offset = (block.size - 1) / 2;
            return new Supply.Area(x - offset, Y - offset, block.size, block.size);
        }
        void paint() {
            var a = area();
            for (int i = 0; i < block.size; i++) for (int j = 0; j < block.size; j++)
                world.tile(a.x() + i, a.y() + j).setFloor((Floor)floor);
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            MapDump.boot();
            factory = (GenericCrafter)plastaniumCompressor;
            Time.setDeltaProvider(() -> 1);
            run();
            System.out.flush();
            Runtime.getRuntime().halt(0);
        } catch (Throwable t) {
            t.printStackTrace();
            Runtime.getRuntime().halt(1);
        }
    }

    static void setup(Site local, Site lake, boolean water) {
        logic.reset();
        world.beginMapLoad();
        world.resize(80, 40).fill();
        for (var t : world.tiles) t.setFloor((Floor)stone);
        local.paint();
        if (water) lake.paint();
        world.endMapLoad();
    }

    static Building place(Block block, int x, int rotation) {
        if (!Build.validPlaceIgnoreUnits(block, Team.sharded, x, Y, rotation, true, true))
            throw new AssertionError("invalid fixture " + block.name + " at " + x);
        world.tile(x, Y).setBlock(block, Team.sharded, rotation);
        return world.build(x, Y);
    }

    static void tick(Building source, Building press) {
        Time.delta = 1;
        Time.update();
        if (source.power != null) source.power.status = 1;
        if (source.block == oilExtractor) {
            source.items.set(Items.sand, source.block.itemCapacity);
            source.liquids.set(Liquids.water, source.block.liquidCapacity);
        }
        if (press != null) {
            press.power.status = 1;
            press.items.set(Items.titanium, press.block.itemCapacity);
        }
        Groups.build.update();
        Groups.updatePooling();
    }

    static double capacity(Site site) {
        var source = place(site.block, site.x, 0);
        double total = 0;
        for (int i = -600; i < 3600; i++) {
            tick(source, null);
            if (i >= 0) total += source.liquids.get(Liquids.oil);
            source.liquids.remove(Liquids.oil, source.liquids.get(Liquids.oil));
        }
        return total / 60;
    }

    static int pipeLength(Site site) {
        var a = site.area();
        return site.x < PRESS ? PRESS - (a.x() + a.width()) : a.x() - (PRESS + factory.size);
    }

    static Supply.Option option(Site site, double supply, double titanium) {
        var cost = new TreeMap<String, Integer>();
        double power = 0;
        for (Block b : List.of(site.block, factory, conduit)) {
            int count = b == conduit ? pipeLength(site) : 1;
            for (var req : b.requirements) cost.merge(req.item.name, count * req.amount, Integer::sum);
            if (b.consPower != null) power += count * b.consPower.usage * 60;
        }
        // Test valuation: using a multi-purpose tile for the full window costs one product.
        double rent = site.floor.itemDrop != null ? site.block.size * site.block.size : 0;
        return new Supply.Option(site.block.name, site.area(), Set.of(site.block.name, factory.name, conduit.name),
                cost, power, Map.of("oil", supply, "titanium", titanium), 0, rent);
    }

    static void run() {
        var local = new Site(oilExtractor, 28, darksand);
        var lake = new Site(rotaryPump, 62, tar);
        double oil = 0, titanium = 0;
        for (var c : factory.consumers) {
            if (c instanceof ConsumeLiquid l && l.liquid == Liquids.oil) oil = l.amount * 60;
            if (c instanceof ConsumeItems items) for (var item : items.items)
                if (item.item == Items.titanium) titanium = item.amount * 3600d / factory.craftTime;
        }
        var recipe = new Supply.Recipe(factory.outputItem.amount * 3600d / factory.craftTime,
                Map.of("oil", oil, "titanium", titanium));
        System.out.println("Recipe " + recipe);
        setup(local, lake, false);
        var extract = option(local, capacity(local), titanium);
        setup(local, lake, true);
        var pump = option(lake, capacity(lake), titanium);
        var cash = new HashMap<String, Integer>();
        var unlocks = new HashSet<String>();
        for (var o : List.of(extract, pump)) {
            System.out.println(o);
            o.buildCost().keySet().forEach(k -> cash.put(k, 5000));
            unlocks.addAll(o.blocks());
        }
        var budget = new Supply.Budget(cash, unlocks, 2000d);
        for (boolean withLake : new boolean[]{false, true}) {
            setup(local, lake, withLake);
            var options = withLake ? List.of(extract, pump) : List.of(extract);
            var plan = Supply.choose(recipe, recipe.outputPerMinute(), TICKS / 60d, budget, options, () -> {});
            var best = plan.best().orElseThrow();
            Site site = best.option() == extract ? local : lake;
            if (site != (withLake ? lake : local)) throw new AssertionError("unexpected reservation");
            var source = place(site.block, site.x, 0);
            var press = place(factory, PRESS, 0);
            int start = site.x < PRESS ? site.area().x() + site.block.size : site.area().x() - 1;
            for (int i = 0; i < pipeLength(site); i++)
                place(conduit, start + (site.x < PRESS ? i : -i), site.x < PRESS ? 0 : 2);
            int first = -1, produced = 0, dry = 0;
            for (int t = 1; t <= TICKS; t++) {
                tick(source, press);
                int n = press.items.get(Items.plastanium);
                if (n > 0 && first < 0) first = t;
                produced += n;
                press.items.remove(Items.plastanium, n);
                if (press.liquids.get(Liquids.oil) < oil / 60d) dry++;
            }
            System.out.printf(Locale.ROOT,
                    "lake=%b source=%s pipes=%d predicted/min=%.2f limit=%s first=%.2fs produced=%d low_oil_ticks=%d%n",
                    withLake, site.block.name, pipeLength(site), best.perMinute(), best.bottleneck(),
                    first / 60d, produced, dry);
            if (first <= 0 || produced < best.perMinute() * TICKS / 3600d * 0.95)
                throw new AssertionError("insufficient delivered oil");
        }
    }
}
