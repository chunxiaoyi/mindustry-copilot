package industry;

import arc.util.Log;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mindustry.content.Liquids;
import mindustry.game.Schematics;
import mindustry.game.Team;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.Tiles;
import mindustry.world.blocks.production.AttributeCrafter;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;

/** One self-contained shallow-water blueprint. GeoPower checks external power
 * links and provides the starter. No item, liquid or saved node links are used. */
final class WaterPower {
    private static final int LIMIT = 4;
    private record Part(Block block, int x, int y, int direction) {
        // Rotate about the centre of the 2x2 rotary pump, preserving even anchors.
        Part turn() { return new Part(block, 2 - block.size - y, x, (direction + 1) & 3); }
    }
    private record Spot(Tile pump, int turns, int order) {}

    // Group pump positions, not placements. Dynamic occupancy, permissions,
    // supplies and the proposed customer's footprint still change per bid.
    private static final int SIDE=16;
    private record Area(int x,int y,List<Spot> members) {
        int distance(Tile near,int reach) {
            int dx=Math.max(0,Math.max(x-near.x,near.x-x-SIDE+1)-reach);
            int dy=Math.max(0,Math.max(y-near.y,near.y-y-SIDE+1)-reach);
            return dx*dx+dy*dy;
        }
    }

    private final List<List<Part>> shapes = load();
    private final List<Area> areas = new ArrayList<>();
    private int reach;
    private Tiles indexed;

    double buildTime() {
        return shapes.isEmpty() ? Double.POSITIVE_INFINITY :
                shapes.get(0).stream().mapToDouble(p->p.block.buildTime).sum();
    }

    // An independently commissioned station has no product-factory wrapper.
    // Verify the complete rotated original, including all cultivators. Cables,
    // panels and geothermal seed power can be present outside the blueprint.
    static boolean verified(List<Site> sites) {
        var centres=sites.stream().filter(s->s.block()==rotaryPump).toList();
        if (centres.size()!=1) return false;
        var centre=centres.get(0).tile();
        var placed=new java.util.HashSet<Part>();
        int crafters=0;
        for (var s:sites) {
            if (s.block() instanceof mindustry.world.blocks.production.GenericCrafter) crafters++;
            placed.add(new Part(s.block(),s.tile().x-centre.x,s.tile().y-centre.y,s.direction()));
        }
        return crafters==4 && load().stream().anyMatch(placed::containsAll);
    }

    private static List<List<Part>> load() {
        try (var input = WaterPower.class.getResourceAsStream("/industry/module-WaterMini.msch")) {
            if (input == null) return List.of();
            var plan = Schematics.read(input);
            if (plan.width != 6 || plan.height != 8 || plan.tiles.size != 21)
                throw new IOException("WaterMini dimensions");
            var centre = plan.tiles.find(p -> p.block == rotaryPump);
            if (centre == null) throw new IOException("WaterMini pump");
            var parts = new ArrayList<Part>();
            var counts = new HashMap<Block,Integer>();
            boolean[] used = new boolean[plan.width * plan.height];
            for (var p : plan.tiles) {
                Block b = p.block;
                if (b.size > 2 || p.config != null && b != powerNode)
                    throw new IOException("WaterMini unexpected part");
                for (int x = p.x; x < p.x + b.size; x++) for (int y = p.y; y < p.y + b.size; y++) {
                    int k = y * plan.width + x;
                    if (x < 0 || y < 0 || x >= plan.width || y >= plan.height || used[k])
                        throw new IOException("WaterMini footprint");
                    used[k] = true;
                }
                counts.merge(b, 1, Integer::sum);
                var part = new Part(b, p.x - centre.x, p.y - centre.y, p.rotation & 3);
                if (b == powerNode) parts.add(0, part);
                else parts.add(part);
            }
            if (!counts.equals(Map.of(powerNode,1, battery,3, steamGenerator,4,
                    cultivator,4, mechanicalPump,8, rotaryPump,1)))
                throw new IOException("WaterMini bill of parts");
            var shapes = new ArrayList<List<Part>>();
            shapes.add(List.copyOf(parts));
            for (int i = 1; i < 4; i++) shapes.add(shapes.get(i - 1).stream().map(Part::turn).toList());
            return List.copyOf(shapes);
        } catch (IOException | RuntimeException e) {
            Log.warn("[industry] WaterMini unavailable: @", e);
            return List.of();
        }
    }

    private static boolean wet(Tile cell) {
        return cell != null && cell.floor().liquidDrop == Liquids.water &&
                cell.floor().liquidMultiplier >= water.asFloor().liquidMultiplier;
    }

    // Only cache water geometry. The centre pump covers four tiles, and
    // opposite orientations share the same eight mechanical pump positions.
    private void index() {
        if (indexed == world.tiles) return;
        indexed = world.tiles;
        areas.clear();
        reach=0;
        for (var shape:shapes) {
            Part node=shape.get(0);
            reach=Math.max(reach,Math.max(Math.abs(node.x),Math.abs(node.y)));
        }
        var bins=new HashMap<Integer,Area>();
        int order=0;
        for (Tile t : indexed) {
            if (!wet(t) || !wet(t.nearby(1,0)) || !wet(t.nearby(0,1)) || !wet(t.nearby(1,1))) continue;
            int mask = 0;
            for (int d = 0; d < 2; d++) {
                boolean fits = true;
                for (var part : shapes.get(d)) if (part.block == mechanicalPump && !wet(t.nearby(part.x, part.y))) {
                    fits = false;
                    break;
                }
                if (fits) mask |= 5 << d;
            }
            if (mask==0) continue;
            int x=t.x/SIDE*SIDE,y=t.y/SIDE*SIDE;
            var area=bins.computeIfAbsent(x+y*indexed.width,k->new Area(x,y,new ArrayList<>()));
            area.members.add(new Spot(t,mask,order++));
        }
        areas.addAll(bins.values());
    }

    List<List<Site>> candidates(Team team, Access access, Set<Tile> occupied, Tile near) {
        if (shapes.isEmpty() || near == null) return List.of();
        for (var part : shapes.get(0)) {
            var b = part.block;
            if (!b.isPlaceable() || b.isBanned() || !b.canBeBuilt() || !b.unlockedNowHost()) return List.of();
        }
        index();
        var results = new ArrayList<List<Site>>(LIMIT);
        // Visit nearer areas first. A tied lower bound still needs checking.
        // Resolve equal actual distances by original tile and rotation order.
        long[] pending=new long[areas.size()];
        for (int i=0;i<pending.length;i++) pending[i]=((long)areas.get(i).distance(near,reach)<<32)|i;
        java.util.Arrays.sort(pending);
        long[] distances = new long[LIMIT];
        for (long entry:pending) {
            if (results.size()==LIMIT && (entry>>>32)>(distances[LIMIT-1]>>>32)) break;
            for (var spot:areas.get((int)entry).members) for (int d = 0; d < 4; d++) {
                if ((spot.turns & (1 << d)) == 0) continue;
                var shape = shapes.get(d);
                var node = shape.get(0);
                int dx = spot.pump.x + node.x - near.x, dy = spot.pump.y + node.y - near.y;
                long cost = ((long)(dx*dx+dy*dy)<<32) | (4L*spot.order+d);
                int rank = results.size();
                while (rank > 0 && cost < distances[rank-1]) rank--;
                if (rank == LIMIT) continue;
                var layout = check(shape, spot.pump, team, access, occupied);
                if (layout == null) continue;
                if (results.size() == LIMIT) results.remove(LIMIT - 1);
                for (int i = results.size(); i > rank; i--) distances[i] = distances[i-1];
                distances[rank] = cost;
                results.add(rank, layout);
            }
        }
        return List.copyOf(results);
    }

    private List<Site> check(List<Part> shape, Tile centre, Team team, Access access, Set<Tile> occupied) {
        var result = new ArrayList<Site>(shape.size());
        for (var p : shape) {
            Block b = p.block;
            Tile t = centre.nearby(p.x, p.y);
            if (t == null) return null;
            for (int x = 0; x < b.size; x++) for (int y = 0; y < b.size; y++) {
                Tile cell = t.nearby(x,y);
                if (cell == null || cell.block() != air || occupied.contains(cell) ||
                        cell.drop() != null && !cell.drop().lowPriority ||
                        cell.floor().attributes.get(Attribute.heat) > 0 ||
                        ReturnRoutes.adjacentBuilding(cell,null)) return null;
                // The consumer and its feed lines are only proposed, so the live
                // world cannot yet reveal that a cultivator could dump onto a belt.
                for (int d=0;d<4;d++) {
                    Tile neighbor=cell.nearby(d);
                    if (neighbor!=null && occupied.contains(neighbor)) return null;
                }
                if ((b == mechanicalPump || b == rotaryPump) && !wet(cell)) return null;
            }
            if (b == cultivator) {
                var machine = (AttributeCrafter)b;
                float boost = machine.boostScale * b.sumAttribute(machine.attribute, t.x, t.y);
                if (machine.baseEfficiency + Math.min(machine.maxBoost, boost) + machine.attribute.env() < 1f)
                    return null;
            }
            if (!Site.free(t, b, p.direction, team, access)) return null;
            result.add(new Site(t,b,p.direction));
        }
        return List.copyOf(result);
    }
}
