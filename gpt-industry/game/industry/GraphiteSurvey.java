package industry;

import java.util.*;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.consumers.ConsumeItems;

import static mindustry.Vars.*;

/** First-batch layout only. Enumerate sets of adjacent coal drills for each press and outlet.
 * Each press and its outlet are selected together. No order, direction or map data as input. */
final class GraphiteSurvey {
    record Proposal(List<Site> sites, Map<Item, Integer> cost, int ore, int drills, int belts,
                    double rate, double startup, double value, int landCost) {}
    record Pit(Tile anchor, int ore) {}
    private record Quantity(int drills, int belts) {}
    private final Map<Quantity, Map<Item,Integer>> quotes = new HashMap<>();

    private final Unit unit;
    private final CoreBuild home;
    private final Map<Item,Integer> floors;
    private final Access access;
    private final Drill drill = (Drill)Blocks.mechanicalDrill;
    private final GenericCrafter press = (GenericCrafter)Blocks.graphitePress;
    private final Conveyor belt = (Conveyor)Blocks.conveyor;
    private final Map<Item,Boolean> mineable = new HashMap<>();
    private final Map<Tile,Integer> coal = new HashMap<>();
    private final ReturnRoutes routes;
    private final double perTile, maxRate;
    private Proposal best;
    int pits, presses, exits, options, unfunded;

    GraphiteSurvey(Unit unit, CoreBuild home, Map<Item,Integer> floors, Access access) {
        this.unit = unit;
        this.home = home;
        this.floors = floors;
        this.access = access;
        ConsumeItems feed = press.findConsumer(c -> c instanceof ConsumeItems);
        if (press.size != 2 || drill.size != 2 || feed == null || feed.items.length != 1
                || feed.items[0].item != Items.coal || press.outputItem.item != Items.graphite
                || press.hasPower || drill.hasPower) throw new IllegalStateException("unsupported recipe");
        perTile = 60.0 * press.outputItem.amount / (drill.getDrillTime(Items.coal) * feed.items[0].amount);
        maxRate = Math.min(60.0 * press.outputItem.amount / press.craftTime, belt.displayedSpeed);
        routes = new ReturnRoutes(home, access);
    }

    Proposal search() {
        Set<Tile> anchors = new TreeSet<>(Comparator.comparingInt(Tile::pos));
        for (Tile tile : world.tiles) if (tile.drop() == Items.coal) {
            for (int x = tile.x - 1; x <= tile.x; x++) for (int y = tile.y - 1; y <= tile.y; y++) {
                Tile a = world.tile(x, y);
                if (a == null || coal.containsKey(a)) continue;
                int amount = coverage(a);
                coal.put(a, amount);
                if (amount > 0) {
                    pits++;
                    for (Tile p : touching(a, 2)) if (p != null) anchors.add(p);
                }
            }
        }
        for (Tile a : anchors) {
            Site factory = new Site(a, press, 0);
            if (!clear(factory)) continue;
            presses++;
            var sources = new ArrayList<Pit>();
            for (Tile b : touching(a, 2)) {
                int count = coal.getOrDefault(b, 0);
                if (count > 0) sources.add(new Pit(b, count));
            }
            for (Tile port : touching(a, 1)) {
                if (port == null || routes.direction(port) < 0) continue;
                List<Site> line = trace(port, a);
                if (line == null) continue;
                exits++;
                List<Pit> usable = new ArrayList<>();
                for (Pit pit : sources) {
                    if (line.stream().noneMatch(s -> gap(pit.anchor, s.tile()) <= 1)) usable.add(pit);
                }
                combine(factory, line, usable, 0, new ArrayList<>(), 0);
            }
        }
        return best;
    }

    private boolean clear(Site site) {
        if (!site.free(home.team, access)) return false;
        for (Tile t : touching(site.tile(), 1)) if (t != null && t.build != null) return false;
        return true;
    }

    // Same ordering as Drill.countOre in 160.9. Sand has lower priority than ore overlays.
    private int coverage(Tile a) {
        if (!clear(new Site(a, drill, 0))) return 0;
        Map<Item,Integer> count = new HashMap<>();
        for (int x = a.x; x <= a.x + 1; x++) for (int y = a.y; y <= a.y + 1; y++) {
            Tile t = world.tile(x, y);
            if (drill.canMine(t)) count.merge(drill.getDrop(t), 1, Integer::sum);
        }
        int n = count.getOrDefault(Items.coal, 0);
        for (var e : count.entrySet()) {
            Item i = e.getKey();
            if (!i.lowPriority && (e.getValue() > n || e.getValue() == n && i.id > Items.coal.id)) return 0;
        }
        return n;
    }

    /** Anchors of side-adjacent squares around a 2x2 block, including offset contact. */
    private static List<Tile> touching(Tile a, int size) {
        List<Tile> out = new ArrayList<>();
        for (int offset = 1 - size; offset <= 1; offset++) {
            out.add(world.tile(a.x - size, a.y + offset));
            out.add(world.tile(a.x + 2, a.y + offset));
            out.add(world.tile(a.x + offset, a.y - size));
            out.add(world.tile(a.x + offset, a.y + 2));
        }
        return out;
    }

    private static int gap(Tile a, Tile t) {
        return Math.max(0, Math.max(a.x - t.x, t.x - a.x - 1))
             + Math.max(0, Math.max(a.y - t.y, t.y - a.y - 1));
    }

    private List<Site> trace(Tile start, Tile factory) {
        List<Site> line = new ArrayList<>();
        for (Tile t = start; t.build != home; ) {
            int d = routes.direction(t);
            if (d < 0 || gap(factory, t) == 0) return null;
            line.add(new Site(t, belt, d));
            t = t.nearby(d);
        }
        return line;
    }

    private void combine(Site factory, List<Site> line, List<Pit> pits, int from,
                         List<Tile> chosen, int ore) {
        if (ore > 0) consider(factory, line, chosen, ore);
        if (perTile * ore >= maxRate) return;
        for (int i = from; i < pits.size(); i++) {
            Pit p = pits.get(i);
            if (chosen.stream().anyMatch(t -> Math.abs(t.x - p.anchor.x) < 2
                    && Math.abs(t.y - p.anchor.y) < 2)) continue;
            chosen.add(p.anchor);
            combine(factory, line, pits, i + 1, chosen, ore + p.ore);
            chosen.remove(chosen.size() - 1);
        }
    }

    private void consider(Site factory, List<Site> line, List<Tile> chosen, int ore) {
        options++;
        double rate = Math.min(maxRate, ore * perTile);
        double build = (press.buildTime + chosen.size() * drill.buildTime + belt.buildTime * line.size())
                / (unit.type.buildSpeed * state.rules.buildSpeed(unit.team));
        double travel = 2 * Math.max(0, home.dst(factory.tile()) - unit.type.buildRange) / unit.speed();
        double ticks = build + travel + line.size() / belt.speed;
        // Identical parts lists recur across thousands of alternative footprints.
        var cost = quotes.computeIfAbsent(new Quantity(chosen.size(), line.size()),
                k -> Materials.bill(layout(factory, line, chosen)));
        for (var e : cost.entrySet()) {
            var item = e.getKey();
            int missing = Materials.deficit(item, e.getValue(), home, floors);
            if (missing == 0) continue;
            if (e.getValue() + floors.getOrDefault(item, 0) > home.storageCapacity ||
                    !mineable.computeIfAbsent(item, k -> Materials.nearest(unit, home, k, access) != null)) {
                unfunded++;
                return;
            }
            ticks += Materials.miningTicks(unit, item, missing);
        }
        // Heuristic only: discount steady output for start delay, with a three-minute time scale.
        double value = rate * Math.exp(-ticks / (180 * 60));
        int land = routes.cost(line.get(0).tile());
        if (best != null && (value < best.value || value == best.value && land >= best.landCost)) return;
        best = new Proposal(List.copyOf(layout(factory, line, chosen)), Map.copyOf(cost), ore, chosen.size(), line.size(),
                rate, ticks / 60, value, land);
    }

    private List<Site> layout(Site factory, List<Site> line, List<Tile> chosen) {
        var sites = new ArrayList<Site>();
        for (Tile t : chosen) sites.add(new Site(t, drill, 0));
        sites.add(factory);
        sites.addAll(line);
        return sites;
    }

    String summary() {
        return "pits=" + pits + " presses=" + presses + " exits=" + exits + " options=" + options
                + " unfunded=" + unfunded + (best == null ? "" : " drills=" + best.drills + " coverage=" + best.ore
                + " belts=" + best.belts + " predictedRate=" + best.rate + " estimatedSeconds=" + best.startup
                + " budget=" + best.cost + " sites=" + best.sites);
    }
}
