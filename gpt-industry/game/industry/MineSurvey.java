package industry;

import java.util.*;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.gen.Unit;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** Standalone, unpowered mining. One reverse tree for the whole pool.
 * The receiving core affects transport. The actual worker position affects travel. */
final class MineSurvey {
    record Line(Item item, Building receiver, List<Site> sites, int drills, int belts, double rate,
                BlastSurvey.Plant plant) {
        Line(Item item, Building receiver, List<Site> sites, int drills, int belts, double rate) {
            this(item, receiver, sites, drills, belts, rate, null);
        }
    }
    private record Pit(Site site, Item item, int count, double rate, int minCost) {}
    private record Size(Drill drill, int count, int belts) {}
    private record Choice(Pit pit, Tile port, double value) {}

    private final Unit unit;
    private final CoreBuild payer;
    private final Access access;
    private final Map<Item,Integer> floors;
    private final Map<Item,Double> installed;
    private final Conveyor belt = (Conveyor)Blocks.conveyor;
    private final Drill[] types = {(Drill)Blocks.mechanicalDrill, (Drill)Blocks.pneumaticDrill};
    private final Map<Size,Map<Item,Integer>> quotes = new HashMap<>();
    private final Materials.Funding funds;
    private final ReturnRoutes routes;
    private Choice best;
    int pits, exits, unfunded;
    final Map<Item,Integer> thresholds;

    MineSurvey(Unit unit, CoreBuild payer, Access access, Materials.Funding funds, Map<Item,Double> installed,
               ReturnRoutes routes) {
        this.unit = unit;
        this.payer = payer;
        this.access = access;
        this.funds = funds;
        this.floors = funds.floors;
        thresholds = funds.thresholds;
        this.installed = installed;
        this.routes = routes;
    }

    private static boolean useful(Item i) {
        return i == Items.copper || i == Items.lead || i == Items.titanium;
    }

    // Enumerate each 2x2 anchor once, even for ore that covers the entire map.
    Line search(Item unavailable) {
        // A suspended order has first claim on replenishment of its missing ingredient.
        // Only consider independent alternatives, even when a smaller order would fit.
        if (unavailable != null && price(types[0], 0, 1).containsKey(unavailable)) return null;
        for (Tile a : world.tiles) {
            if (a.block() != Blocks.air || a.x + 1 >= world.width() || a.y + 1 >= world.height()) continue;
            if (!(useful(a.drop()) || useful(a.nearby(0).drop()) || useful(a.nearby(1).drop())
                    || useful(world.tile(a.x+1,a.y+1).drop()))) continue;
            for (Drill type : types) {
                if (unavailable != null && price(type, 1, 0).containsKey(unavailable)) continue;
                var pit = inspect(a, type);
                if (pit == null) continue;
                pits++;
                for (int i = 0; i < 2; i++) {
                    consider(pit, world.tile(a.x-1,a.y+i));
                    consider(pit, world.tile(a.x+2,a.y+i));
                    consider(pit, world.tile(a.x+i,a.y-1));
                    consider(pit, world.tile(a.x+i,a.y+2));
                }
            }
        }
        if (best == null) return null;
        // Use the initial choice to select a mineral patch, then compare complete
        // collectors at neighboring anchors. The best first drill can block its peers.
        Choice first = best;
        Line winner = alongTrunk(assemble(first));
        double score = value(first, winner);
        Tile center = first.pit.site.tile();
        for (Drill option : types) {
            if (option != first.pit.site.block() && (first.pit.item == Items.titanium ||
                    unavailable != null && price(option, 1, 0).containsKey(unavailable))) continue;
            for (int dx=-2; dx<=2; dx++) for (int dy=-2; dy<=2; dy++) {
                if (dx==0 && dy==0 && option == first.pit.site.block()) continue;
                Tile a = world.tile(center.x+dx, center.y+dy);
                if (a == null) continue;
                Pit pit = inspect(a, option);
                if (pit == null || pit.item != first.pit.item || pit.count < first.pit.count) continue;
                best = null;
                for (int i=0; i<2; i++) {
                    consider(pit, world.tile(a.x-1, a.y+i));
                    consider(pit, world.tile(a.x+2, a.y+i));
                    consider(pit, world.tile(a.x+i, a.y-1));
                    consider(pit, world.tile(a.x+i, a.y+2));
                }
                if (best == null) continue;
                Line next = alongTrunk(assemble(best));
                double metric = value(best, next);
                if (metric > score) {
                    winner = next;
                    score = metric;
                }
            }
        }
        return winner;
    }

    // A return belt often passes another deposit of the same ore. Share the
    // trunk before paying for a second route and consuming another inlet.
    private Line alongTrunk(Line line) {
        var head = line.sites.subList(0, line.drills);
        var path = line.sites.subList(line.drills, line.sites.size());
        var used = new HashSet<Tile>();
        for (var s : head) mark(s.tile(), used);
        for (var s : path) used.add(s.tile());
        var main = inspect(head.get(0).tile(), (Drill)head.get(0).block());
        if (main == null || line.rate + main.rate > belt.displayedSpeed) return line;
        return feed(main, line.receiver, path, 0, used, head, line.rate, path.size());
    }

    private double value(Choice anchor, Line line) {
        double marginal = (line.drills-1) * anchor.pit.site.block().buildTime +
                (line.belts-routes.steps(anchor.port)) * belt.buildTime;
        double extra = marginal / (unit.type.buildSpeed * state.rules.buildSpeed(unit.team));
        Drill drill = (Drill)anchor.pit.site.block();
        extra += miningTicks(price(drill, line.drills, line.belts))
                - miningTicks(price(drill, 1, routes.steps(anchor.port)));
        // Price the opportunity to equip other pits. A full belt of mechanical
        // drills can free scarce graphite for ore that actually needs it.
        int graphite = price(drill, line.drills, line.belts).getOrDefault(Items.graphite, 0);
        int free = payer.items.get(Items.graphite) - floors.getOrDefault(Items.graphite, 0);
        double share = graphite / (double)Math.max(1, free);
        return anchor.value * (line.rate/anchor.pit.rate) / (1 + extra / (180*60) + share);
    }

    private Pit inspect(Tile anchor, Drill drill) {
        Site site = new Site(anchor, drill, 0);
        if (drill.size != 2 || !drill.isPlaceable() || !drill.unlockedNowHost()
                || !site.free(unit.team, access)) return null;
        Item[] drops = new Item[4];
        int minCost = Integer.MAX_VALUE;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            Tile t = world.tile(anchor.x + i % 2, anchor.y + i / 2);
            if (ReturnRoutes.adjacentBuilding(t, null)) return null;
            if (routes.direction(t) >= 0) minCost = Math.min(minCost, routes.cost(t));
            if (drill.canMine(t)) drops[n++] = drill.getDrop(t);
        }
        // Drill.countOre prioritizes non-lowPriority drops, then frequency, then item id.
        Item selected = null;
        int count = 0;
        for (int i = 0; i < n; i++) {
            Item drop = drops[i];
            if (drop.lowPriority) continue;
            int tiles = 0;
            for (int j = 0; j < n; j++) if (drops[j] == drop) tiles++;
            if (tiles > count || tiles == count && drop.id > selected.id) {
                selected = drop;
                count = tiles;
            }
        }
        return useful(selected) ? new Pit(site, selected, count, count * 60.0 / drill.getDrillTime(selected), minCost) : null;
    }

    private Map<Item,Integer> price(Drill type, int count, int length) {
        return quotes.computeIfAbsent(new Size(type, count, length), k -> {
            var bill = new LinkedHashMap<Item,Integer>();
            Materials.add(bill, type, count);
            Materials.add(bill, belt, length);
            return bill;
        });
    }

    private double miningTicks(Map<Item,Integer> bill) { return funds.gather(bill); }

    private void consider(Pit pit, Tile port) {
        if (port == null || routes.direction(port) < 0) return;
        Tile anchor = pit.site.tile();
        int length = routes.steps(port);
        // Tree costs decrease strictly toward a receiver. Once below the cheapest
        // reachable footprint tile the remaining path cannot cross the proposed drill.
        for (Tile t = port; routes.cost(t) >= pit.minCost; t = t.nearby(routes.direction(t))) {
            if (t.x >= anchor.x && t.x <= anchor.x+1 && t.y >= anchor.y && t.y <= anchor.y+1) return;
        }
        exits++;
        Drill drill = (Drill)pit.site.block();
        double gather = miningTicks(price(drill, 1, length));
        if (!Double.isFinite(gather)) {
            unfunded++;
            return;
        }
        double flight = Math.max(0, unit.dst(anchor) - unit.type.buildRange) / unit.speed();
        double build = (drill.buildTime + belt.buildTime * length) /
                (unit.type.buildSpeed * state.rules.buildSpeed(unit.team));
        double delay = gather + flight + build + length / belt.speed;
        // Prefer a low free stock without treating an empty warehouse as proof of demand.
        int free = Math.max(0, payer.items.get(pit.item) - floors.getOrDefault(pit.item, 0));
        double room = 1 - Math.min(1, free / (double)Math.max(1, payer.storageCapacity));
        double land = routes.cost(port) - 10.0 * length;
        // Installed nameplate rate only discounts another investment in the same
        // item. It is not spendable stock or a claim of realized throughput.
        double existing = installed.getOrDefault(pit.item, 0d);
        double value = pit.rate * (1 + room) / ((1 + delay / (180*60) + land / 1800)
                * (1 + existing / belt.displayedSpeed));
        if (best == null || value > best.value)
            best = new Choice(pit, port, value);
    }

    private Line assemble(Choice choice) {
        var sites = new ArrayList<Site>();
        var line = new ArrayList<Site>();
        var used = new HashSet<Tile>();
        var main = choice.pit;
        sites.add(main.site);
        mark(main.site.tile(), used);
        Tile t = choice.port;
        while (t.build == null) {
            used.add(t);
            line.add(new Site(t, belt, routes.direction(t)));
            t = t.nearby(routes.direction(t));
        }
        var receiver = t.build;
        // Grow a single straight collector back from the first drill. Compare every prefix:
        // a longer strip can make room for a row of drills, but must earn its extra tiles.
        Line bestLine = new Line(main.item, receiver, combine(sites, line), 1, line.size(), main.rate);
        double score = main.rate;
        int span = 2 * (int)Math.ceil(belt.displayedSpeed / main.rate);
        for (int dir = 0; dir < 4; dir++) {
            var path = new ArrayList<>(line);
            Tile out = choice.port;
            for (int length = 0; length <= span; length++) {
                if (length == 0 && dir != 0) continue;
                if (length > 0) {
                    out = out.nearby((dir+2)%4);
                    if (out == null || used.contains(out) || ReturnRoutes.adjacentBuilding(out, null)) break;
                    var step = new Site(out, belt, dir);
                    if (!step.free(unit.team, access)) break;
                    path.add(0, step);
                }
                Line option = feed(main, receiver, path, length, used, sites, main.rate, length+1);
                double value = option.rate / (1 + (double)length / Math.max(1, option.drills));
                if (value > score) {
                    bestLine = option;
                    score = value;
                }
            }
        }
        return bestLine;
    }

    private static List<Site> combine(List<Site> drills, List<Site> path) {
        var result = new ArrayList<>(drills);
        result.addAll(path);
        return List.copyOf(result);
    }

    private Line feed(Pit main, Building receiver, List<Site> line, int extra, Set<Tile> fixed,
                      List<Site> initial, double rate, int limit) {
        var sites = new ArrayList<>(initial);
        Set<Tile> used = new HashSet<>(fixed);
        for (int n = 0; n < extra; n++) used.add(line.get(n).tile());
        var drill = (Drill)main.site.block();
        var seen = new HashSet<Tile>();
        for (int n = 0; n < limit; n++) {
            if (rate + main.rate > belt.displayedSpeed) break;
            Tile t = line.get(n).tile();
            for (int i = 0; i < 2; i++) {
                for (Tile a : new Tile[]{world.tile(t.x-2,t.y-i), world.tile(t.x+1,t.y-i),
                        world.tile(t.x-i,t.y-2), world.tile(t.x-i,t.y+1)}) {
                    if (a == null || !seen.add(a) || used.contains(a)) continue;
                    Pit p = inspect(a, drill);
                    if (p == null || p.item != main.item || p.count < main.count
                            || rate + p.rate > belt.displayedSpeed || overlaps(a, used)) continue;
                    sites.add(p.site);
                    if (!Double.isFinite(miningTicks(price(drill, sites.size(), line.size())))) {
                        sites.remove(sites.size()-1);
                        continue;
                    }
                    rate += p.rate;
                    mark(a, used);
                }
            }
        }
        return new Line(main.item, receiver, combine(sites, line), sites.size(), line.size(), rate);
    }

    private static void mark(Tile a, Set<Tile> used) {
        used.add(a);
        used.add(a.nearby(0));
        used.add(a.nearby(1));
        used.add(world.tile(a.x+1,a.y+1));
    }

    private static boolean overlaps(Tile a, Set<Tile> used) {
        return used.contains(a) || used.contains(a.nearby(0)) || used.contains(a.nearby(1))
                || used.contains(world.tile(a.x+1,a.y+1));
    }
}
