package industry;

import java.util.*;
import java.util.function.Predicate;
import mindustry.game.Team;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.Tiles;
import mindustry.world.blocks.power.ConsumeGenerator;
import mindustry.world.blocks.production.Drill;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.coal;

/** Local coal power for a factory. Only touching generators, fed directly by
 * dedicated drills. GeoPower owns all links and the check for outside grids. */
final class FuelPower {
    record Source(List<Site> drills, List<Site> generators, double generation) {}
    private record Pair(Tile a, Tile b) {}
    private record Option(Tile first, Tile second, double distance) {}

    private final Drill drill = (Drill)mechanicalDrill;
    private final ConsumeGenerator burner = (ConsumeGenerator)combustionGenerator;
    private Tiles terrain;
    private final Map<Tile,List<Pair>> positions = new LinkedHashMap<>();

    /** Generation and demand in power/s. Every burner needs its own continuous
     * fuel supply, even when its consumers are idle. No startup fuel credited. */
    List<Source> candidates(Team team, Access access, Set<Tile> occupied, Site load, double demand,
                            int reach, Predicate<Site> clear) {
        double each = burner.powerProduction * coal.flammability * 60d;
        if (demand <= 0 || demand > 2 * each || drill.size != 2 || burner.size != 1
                || !allowed(drill) || !allowed(burner) || !burner.consumesItem(coal)) return List.of();
        index();
        var near = new ArrayList<Option>();
        boolean twin = demand > each;
        for (Tile a : positions.keySet()) {
            double distance = Math.hypot(load.tile().x - a.x, load.tile().y - a.y);
            if (distance > reach || occupied.contains(a) || a.block() != air) continue;
            if (!twin) near.add(new Option(a, null, distance));
            else for (int d = 0; d < 2; d++) {
                Tile b = a.nearby(d);
                if (b != null && positions.containsKey(b) && !occupied.contains(b) && b.block() == air)
                    near.add(new Option(a, b, distance));
            }
        }
        near.sort(Comparator.comparingDouble(Option::distance));
        var options = new ArrayList<Source>();
        var checked = new HashMap<Site,Boolean>();
        for (var z : near) {
            Tile a = z.first, b = z.second;
            if (!valid(a, burner, team, access, occupied, checked)
                    || twin && !valid(b, burner, team, access, occupied, checked)) continue;
            var first = new Site(a, burner, 0);
            var second = twin ? new Site(b, burner, 0) : null;
            if (!clear.test(first) || twin && !clear.test(second)) continue;
            for (Pair left : positions.get(a)) {
                if (!fits(left, b) || !valid(left.a, drill, team, access, occupied, checked)
                        || !valid(left.b, drill, team, access, occupied, checked)) continue;
                if (!twin) {
                    options.add(new Source(List.of(pit(left.a), pit(left.b)), List.of(first), each));
                    break;
                }
                Pair right = null;
                for (Pair p : positions.get(b)) {
                    if (!fits(p, a) || overlaps(left.a, p.a) || overlaps(left.a, p.b)
                            || overlaps(left.b, p.a) || overlaps(left.b, p.b)) continue;
                    if (valid(p.a, drill, team, access, occupied, checked)
                            && valid(p.b, drill, team, access, occupied, checked)) { right = p; break; }
                }
                if (right == null) continue;
                options.add(new Source(List.of(pit(left.a), pit(left.b), pit(right.a), pit(right.b)),
                        List.of(first, second), 2 * each));
                break;
            }
            if (options.size() == 8) break;
        }
        return options;
    }

    private Site pit(Tile t) { return new Site(t, drill, 0); }

    private static boolean allowed(Block b) {
        return b.isPlaceable() && b.unlockedNowHost() && !b.isBanned() && b.canBeBuilt();
    }

    private static boolean overlaps(Tile a, Tile b) {
        return Math.abs(a.x - b.x) < 2 && Math.abs(a.y - b.y) < 2;
    }

    private static boolean touches(Tile drill, Tile generator) {
        int dx = Math.max(0, Math.max(drill.x - generator.x, generator.x - drill.x - 1));
        int dy = Math.max(0, Math.max(drill.y - generator.y, generator.y - drill.y - 1));
        return dx + dy <= 1;
    }

    private static boolean fits(Pair p, Tile other) {
        return other == null || !touches(p.a, other) && !touches(p.b, other);
    }

    private static boolean valid(Tile t, Block block, Team team, Access access, Set<Tile> occupied,
                                 Map<Site,Boolean> checked) {
        return checked.computeIfAbsent(new Site(t, block, 0), s -> {
            if (!s.free(team, access)) return false;
            for (int i = 0; i < block.size; i++) for (int j = 0; j < block.size; j++) {
                Tile v = world.tile(t.x+i, t.y+j);
                if (occupied.contains(v) || ReturnRoutes.adjacentBuilding(v, null)) return false;
                for (int d = 0; d < 4; d++) {
                    Tile n = v.nearby(d);
                    if (n != null && occupied.contains(n)) return false;
                }
            }
            return true;
        });
    }

    // Cache terrain only. Building ownership and active work are checked per call.
    private void index() {
        if (terrain == world.tiles) return;
        terrain = world.tiles;
        positions.clear();
        double duration = burner.itemDuration * (burner.itemDurationMultipliers == null
                ? 1 : burner.itemDurationMultipliers.get(coal, 1f));
        int need = (int)Math.ceil(drill.getDrillTime(coal) / duration);
        var around = new LinkedHashMap<Tile,List<Tile>>();
        var coverage = new HashMap<Tile,Integer>();
        for (Tile t : terrain) {
            if (t.drop() != coal) continue;
            for (int x = t.x-1; x <= t.x; x++) for (int y = t.y-1; y <= t.y; y++) {
                Tile a = world.tile(x,y);
                if (a == null || coverage.containsKey(a)) continue;
                int n = coalTiles(a);
                coverage.put(a, n);
                if (n == 0 || n + 4 < need) continue;
                for (int i = 0; i <= 1; i++) {
                    add(around, a, x-1, y+i);
                    add(around, a, x+2, y+i);
                    add(around, a, x+i, y-1);
                    add(around, a, x+i, y+2);
                }
            }
        }
        around.forEach((t,pits) -> {
            for (int i = 0; i < pits.size(); i++) for (int j = i+1; j < pits.size(); j++) {
                Tile a = pits.get(i), b = pits.get(j);
                if (!overlaps(a,b) && coverage.get(a) + coverage.get(b) >= need)
                    positions.computeIfAbsent(t, k -> new ArrayList<>()).add(new Pair(a,b));
            }
        });
    }

    private static void add(Map<Tile,List<Tile>> around, Tile a, int x, int y) {
        Tile t = world.tile(x,y);
        if (t != null && t.floor().attributes.get(Attribute.heat) <= 0
                && (t.drop() == null || t.drop().lowPriority || t.drop() == coal))
            around.computeIfAbsent(t, k -> new ArrayList<>()).add(a);
    }

    private int coalTiles(Tile a) {
        int n = 0;
        for (int i = 0; i < 4; i++) {
            Tile t = world.tile(a.x + i%2, a.y + i/2);
            if (t == null || t.floor().attributes.get(Attribute.heat) > 0) return 0;
            if (!drill.canMine(t)) continue;
            if (drill.getDrop(t) == coal) n++;
            else if (!drill.getDrop(t).lowPriority) return 0;
        }
        return n;
    }
}
