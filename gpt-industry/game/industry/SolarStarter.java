package industry;

import java.util.*;
import java.util.function.Predicate;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.power.SolarGenerator;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.state;
import static mindustry.content.Blocks.solarPanel;

/** Temporary seed power only. Never add a panel's output to the turbine budget. */
final class SolarStarter {
    private SolarStarter() {}

    static List<Site> plan(Team team, Access access, Site node, Set<Tile> occupied,
                           List<Site> parts, Map<Item,Integer> stock, Predicate<Site> placeable) {
        if (!(node.block() instanceof PowerNode relay) || !(solarPanel instanceof SolarGenerator panel)
                || panel.size != 1 || !panel.unlockedNowHost() || !panel.isPlaceable()
                || panel.isBanned() || !panel.canBeBuilt() || stock == null) return List.of();

        // v160.9 SolarGeneratorBuild.updateTile. One unit per tick is 60/s.
        var rules = state.rules;
        float light = Attribute.light.env() + (rules.lighting ? 1f - rules.ambientLight.a : 1f);
        float power = panel.powerProduction * (rules.solarMultiplier * Math.max(0f, light));
        if (!(power > 0) || !Float.isFinite(power)) return List.of();
        int count = (int)Math.ceil(1d / power);
        int radius = (int)Math.ceil(relay.laserRange);
        int width = 2 * radius + 1;
        if (count > width * width) return List.of();
        var bill = Materials.bill(parts);
        Materials.add(bill, panel, count);
        for (var e : bill.entrySet()) if (stock.getOrDefault(e.getKey(), 0) < e.getValue()) return List.of();

        // A connected patch needs at most one relay link. Prefer physical contact
        // with the mini station, including a battery, generator or powered pump.
        var seen = new HashSet<Tile>();
        var roots = new LinkedHashSet<Tile>();
        for (Site s : parts) {
            s.occupy(seen);
            if (s.block().hasPower && s.block().connectedPower) s.occupy(roots);
        }
        var queue = new ArrayDeque<Tile>();
        var result = new ArrayList<Site>(count);
        Tile center = node.tile();
        Predicate<Tile> add = t -> {
            if (t == null || !seen.add(t) || occupied.contains(t)
                    || Math.abs(t.x - center.x) > radius || Math.abs(t.y - center.y) > radius
                    || t.drop() != null && !t.drop().lowPriority
                    || t.floor().attributes.get(Attribute.heat) > 0) return false;
            Site s = new Site(t, panel, 0);
            if (!placeable.test(s)) return false;
            result.add(s);
            queue.add(t);
            return true;
        };
        queue.addAll(roots);
        if (fill(queue, add, result, count)) return List.copyOf(result);
        if (!relay.autolink || relay.maxNodes <= 0) return List.of();

        // A separated shore needs an automatic link. Keep panels already
        // touching the station, but try only one detached cluster at a time.
        int attached = result.size();
        for (int ring = 1; ring <= radius; ring++) {
            for (int x = -ring; x <= ring; x++) for (int y = -ring; y <= ring; y++) {
                if (Math.max(Math.abs(x), Math.abs(y)) != ring ||
                        x*x + y*y > relay.laserRange * relay.laserRange) continue;
                Tile t = center.nearby(x, y);
                if (t == null || seen.contains(t) || PowerNode.insulated(center, t) || !add.test(t)) continue;
                if (fill(queue, add, result, count)) return List.copyOf(result);
                result.subList(attached, result.size()).clear();
            }
        }
        return List.of();
    }

    private static boolean fill(ArrayDeque<Tile> queue, Predicate<Tile> add, List<Site> result, int count) {
        if (result.size() == count) return true;
        while (!queue.isEmpty()) {
            Tile cell = queue.remove();
            for (int d = 0; d < 4; d++)
                if (add.test(cell.nearby(d)) && result.size() == count) return true;
        }
        return false;
    }
}
