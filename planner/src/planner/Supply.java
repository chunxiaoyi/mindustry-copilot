package planner;

import java.util.*;

/** Compare alternative, already surveyed supply chains for one incremental production goal.
 * No implicit deposits, inventory, unlocks or grid connections. All times in game seconds. */
public final class Supply {
    private Supply() {}

    public record Area(int x, int y, int width, int height) {
        public Area {
            if (x < 0 || y < 0 || width <= 0 || height <= 0) throw new IllegalArgumentException("area");
        }
    }

    /** Each input and its delivered rate must use the same units, e.g. oil/s and titanium/min. */
    public record Recipe(double outputPerMinute, Map<String, Double> fullLoad) {
        public Recipe {
            positive(outputPerMinute);
            fullLoad = Map.copyOf(fullLoad);
            fullLoad.values().forEach(Supply::positive);
        }
    }

    /** Masks and rates come from a feasibility provider, never from the name of the floor.
     * delivered is net of route bottlenecks. Penalties are in equivalent units of the product. */
    public record Option(String source, Area reserve, Set<String> blocks, Map<String, Integer> buildCost,
                         double powerPerSecond, Map<String, Double> delivered,
                         double readySeconds, double opportunityCost) {
        public Option {
            Objects.requireNonNull(source);
            Objects.requireNonNull(reserve);
            blocks = Set.copyOf(blocks);
            buildCost = Map.copyOf(buildCost);
            delivered = Map.copyOf(delivered);
            buildCost.values().forEach(v -> nonnegative(v));
            delivered.values().forEach(Supply::nonnegative);
            nonnegative(powerPerSecond);
            nonnegative(readySeconds);
            nonnegative(opportunityCost);
        }
    }

    /** Spendable after commitments. availableBlocks already accounts for this map and technology.
     * Only compare options on the same grid. Unknown live evidence produces a waiting reason. */
    public record Budget(Map<String, Integer> spendable, Set<String> availableBlocks, Double sparePower) {
        public Budget {
            if (spendable != null) {
                spendable = Map.copyOf(spendable);
                spendable.values().forEach(v -> nonnegative(v));
            }
            if (availableBlocks != null) availableBlocks = Set.copyOf(availableBlocks);
            if (sparePower != null && !Double.isFinite(sparePower)) throw new IllegalArgumentException("power");
        }
    }

    public record Estimate(Option option, double perMinute, String bottleneck, double netUnits) {}
    public record Choice(Optional<Estimate> best, Map<String, String> rejected) {}

    public static Choice choose(Recipe recipe, double wantPerMinute, double horizon, Budget budget,
                                List<Option> options, Runnable breath) {
        positive(wantPerMinute);
        positive(horizon);
        Estimate best = null;
        var declined = new TreeMap<String, String>();
        var names = new HashSet<String>();
        for (Option o : options) {
            breath.run();
            if (!names.add(o.source)) throw new IllegalArgumentException("duplicate source");
            String reason = unavailable(recipe, budget, o);
            if (reason != null) {
                declined.put(o.source, reason);
                continue;
            }
            double rate = recipe.outputPerMinute;
            String limit = "factory";
            for (String input : new TreeSet<>(recipe.fullLoad.keySet())) {
                double cap = recipe.outputPerMinute * (o.delivered.get(input) / recipe.fullLoad.get(input));
                if (cap < rate) {
                    rate = cap;
                    limit = input;
                }
            }
            double units = Math.min(wantPerMinute, rate) * Math.max(0, horizon - o.readySeconds) / 60;
            double net = units - o.opportunityCost;
            if (net <= 0) {
                declined.put(o.source, rate == 0 ? "no-supply:" + limit : "no-net-gain");
                continue;
            }
            if (best == null || net > best.netUnits ||
                    (net == best.netUnits && o.source.compareTo(best.option.source) < 0))
                best = new Estimate(o, rate, limit, net);
        }
        return new Choice(Optional.ofNullable(best), Map.copyOf(declined));
    }

    private static String unavailable(Recipe recipe, Budget b, Option o) {
        if (b.availableBlocks == null) return "need:availableBlocks";
        for (String block : new TreeSet<>(o.blocks))
            if (!b.availableBlocks.contains(block)) return "unavailable:" + block;
        if (o.powerPerSecond > 0) {
            if (b.sparePower == null) return "need:grid";
            if (b.sparePower < o.powerPerSecond) return "no-power";
        }
        for (String item : new TreeSet<>(o.buildCost.keySet())) {
            if (b.spendable == null || !b.spendable.containsKey(item)) return "need:spendable." + item;
            if (b.spendable.get(item) < o.buildCost.get(item)) return "too-dear:" + item;
        }
        for (String input : new TreeSet<>(recipe.fullLoad.keySet()))
            if (!o.delivered.containsKey(input)) return "need:delivery." + input;
        return null;
    }

    /** Keep a surveyed site free when evaluating an unrelated earlier build. No order is posted. */
    public static Regions.Terrain protect(Regions.Terrain map, Area area) {
        if (area.x > map.width() - area.width || area.y > map.height() - area.height)
            throw new IllegalArgumentException("outside map");
        boolean[] blocked = map.blocked().clone();
        for (int y = area.y; y < area.y + area.height; y++) {
            int start = y * map.width() + area.x;
            Arrays.fill(blocked, start, start + area.width, true);
        }
        return new Regions.Terrain(map.width(), map.height(), blocked, map.rent());
    }

    private static void nonnegative(double n) {
        if (!Double.isFinite(n) || n < 0) throw new IllegalArgumentException("invalid quantity");
    }

    private static void positive(double n) {
        nonnegative(n);
        if (n == 0) throw new IllegalArgumentException("zero rate or horizon");
    }
}
