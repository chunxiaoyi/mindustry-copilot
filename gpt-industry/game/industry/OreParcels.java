package industry;

import java.util.*;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Drill;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.world;

/** Map potential, never a permit. Preserve non-overlapping intact 4x4s even if
 * the next project cannot yet pay. Land is rechecked when a project is priced. */
final class OreParcels {
    record Patch(Tile anchor, Item item, int count) {}
    private final Set<Tile> ore = new HashSet<>();
    private final Map<Tile, Patch> intact = new LinkedHashMap<>();
    private final Set<Tile> hot = new HashSet<>();
    final List<Patch> candidates = new ArrayList<>();
    private static final Access.Check SAVED = new Access.Check(Access.State.WAITING,
            "reserved for blast drill or thermal generator", "after mining layout changes");
    private final Drill drill = (Drill)Blocks.blastDrill;

    OreParcels() {
        var partial = new ArrayList<Patch>();
        Item[] drops = new Item[16];
        for (Tile t : world.tiles) {
            if (t.floor().attributes.get(Attribute.heat) > 0) hot.add(t);
            if (t.x < 1 || t.y < 1 || t.x+2 >= world.width() || t.y+2 >= world.height()) continue;
            if (!useful(t.drop()) && !useful(t.nearby(0).drop()) && !useful(t.nearby(1).drop())
                    && !useful(world.tile(t.x+1,t.y+1).drop())) continue;
            Patch patch = inspect(t, drops);
            if (patch == null) continue;
            if (patch.count == 16 && !touchesParcel(t)) {
                candidates.add(patch);
                intact.put(t,patch);
                new Site(t, drill, 0).occupy(ore);
            } else partial.add(patch);
        }
        // Do not shift a drill by a single cell and sacrifice a second full pit.
        for (var p : partial) if (!touchesParcel(p.anchor)) candidates.add(p);
    }

    // Stop a cascade: a small drill or its basic conveyor cannot, by its
    // own presence, release further intact parcels for low-tier mining.
    static boolean hasNeighbor(Tile a) {
        for (int d=-1; d<=2; d++)
            if (built(a.x-2, a.y+d) || built(a.x+3, a.y+d)
                    || built(a.x+d, a.y-2) || built(a.x+d, a.y+3)) return true;
        return false;
    }

    private static boolean built(int x, int y) {
        var t = world.tile(x,y);
        return t != null && t.build != null && t.block() != Blocks.conveyor
                && t.block() != Blocks.pneumaticDrill && t.block() != Blocks.mechanicalDrill;
    }

    private boolean touchesParcel(Tile a) {
        for (int x=-1; x<=2; x++) for (int y=-1; y<=2; y++)
            if (ore.contains(world.tile(a.x+x,a.y+y))) return true;
        return false;
    }

    // For each actual operating blast drill, leave room for one local
    // expansion. Recompute this optional buffer on the live board. An
    // unfinished or disconnected project cannot reserve a whole ore field.
    Access expansion(Access access, mindustry.game.Team team) {
        Set<Tile> saved = new HashSet<>();
        for (var p : intact.values()) {
            var source = p.anchor;
            if (source.block() != drill || source.team() != team || source.build == null
                    || source.build.power == null || source.build.power.status <= 0) continue;
            Tile next = null;
            int nearest = Integer.MAX_VALUE;
            int radius = 2 * drill.size;
            for (int dx=-radius; dx<=radius; dx++) for (int dy=-radius; dy<=radius; dy++) {
                int distance = dx*dx + dy*dy;
                if (distance == 0 || distance >= nearest || distance > radius*radius) continue;
                var neighbor = intact.get(world.tile(source.x+dx, source.y+dy));
                if (neighbor == null || neighbor.item != p.item || hasNeighbor(neighbor.anchor)) continue;
                if (!Site.free(neighbor.anchor, drill, 0, team, access)) continue;
                nearest = distance;
                next = neighbor.anchor;
            }
            if (next != null) {
                for (int dx=-2; dx<=3; dx++) for (int dy=-2; dy<=3; dy++) {
                    Tile t = world.tile(next.x+dx,next.y+dy);
                    if (t != null) saved.add(t);
                }
            }
        }
        if (saved.isEmpty()) return access;
        return t -> {
            var check = access.at(t);
            return check.allowed() && saved.contains(t) ? SAVED : check;
        };
    }

    Access corridor(Access access, boolean reserveHeat) {
        return corridor(access, reserveHeat, Set.of());
    }

    Access corridor(Access access, boolean reserveHeat, Set<Tile> release) {
        return t -> {
            var result = access.at(t);
            if (result.allowed() && (ore.contains(t) && !release.contains(t) || reserveHeat && hot.contains(t))) return SAVED;
            return result;
        };
    }

    private static boolean useful(Item item) {
        return item == Items.copper || item == Items.lead || item == Items.titanium || item == Items.thorium;
    }

    /** Same priority as the native drill: ordinary drops before sand, then count and item ID. */
    private Patch inspect(Tile a, Item[] drops) {
        int n=0;
        for (int x=-1; x<=2; x++) for (int y=-1; y<=2; y++) {
            Tile t = world.tile(a.x+x, a.y+y);
            if (t.block() != Blocks.air) return null;
            if (drill.canMine(t)) {
                var item = drill.getDrop(t);
                if (item != null && !item.lowPriority) drops[n++] = item;
            }
        }
        Item winner = null;
        int count = 0;
        for (int i=0; i<n; i++) {
            int hits = 0;
            for (int j=0; j<n; j++) if (drops[j] == drops[i]) hits++;
            if (hits > count || hits == count && drops[i].id > winner.id) {
                count = hits;
                winner = drops[i];
            }
        }
        return useful(winner) ? new Patch(a, winner, count) : null;
    }

    boolean unchanged(Patch p) { return p.equals(inspect(p.anchor, new Item[16])); }

    int reserved() { return ore.size()/16; }
    boolean hasHeat() { return !hot.isEmpty(); }
}
