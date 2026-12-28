package industry;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import arc.struct.IntSeq;
import mindustry.game.Team;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;

import static mindustry.Vars.world;

/** One reverse search for all exits. A shared-pool search seeds every physical receiver.
 * One preferred successor per tile.
 * A missing compatible path in this tree does not prove there is no route. */
final class ReturnRoutes {
    private int width;
    private int[] cost, steps;
    // Keep the path preference out of the ore/plant investment comparison.
    private int[] preference;
    private byte[] direction;
    private boolean[] closed;
    // Only plain and titanium belts this session actually finished can be neighbors.
    // Ownership never follows a replacement, a rotation or a change of team.
    record Belt(Building body, int id, Team team, Site site) {
        boolean intact() {
            return body.id == id && body.isValid() && site.tile().build == body && site.installed(team);
        }
    }
    private final Map<Tile,Belt> lanes = new IdentityHashMap<>();

    void openLanes(Iterable<Belt> receipts) {
        for (var belt : receipts) if (belt.intact()) lanes.put(belt.site.tile(), belt);
    }

    boolean beside(Tile tile, Team team) {
        var belt = lanes.get(tile);
        return belt != null && belt.team == team && belt.intact();
    }

    // Only a completed, still-owned ordinary or titanium belt can guide the next return.
    // Project its two sides, never its outlet. The mask carries no permission.
    private byte[] alongside;

    private void markLanes(Team team) {
        Arrays.fill(alongside, (byte)0);
        for (var b : lanes.values()) {
            if (b.team != team || !b.intact()) continue;
            int d = b.site.direction();
            Tile t = b.site.tile();
            Tile left = t.nearby((d + 1) & 3), right = t.nearby((d + 3) & 3);
            if (left != null) alongside[id(left)] |= 1 << d;
            if (right != null) alongside[id(right)] |= 1 << d;
        }
    }

    // A parallel step pays for one elbow during routing, never for
    // materials or transportation. Do not discount ore or thermal ground.
    private static final int PARALLEL = 4;

    // Edge costs are strictly positive and at most 154. A 256-wide sliding
    // window separates all live priorities, including the starting receivers.
    private static final int WINDOW = 256;
    private final IntSeq[] buckets = new IntSeq[WINDOW];
    private int head, pending, cursor;
    { for (int i = 0; i < buckets.length; i++) buckets[i] = new IntSeq(); }

    ReturnRoutes() {}

    ReturnRoutes(CoreBuild home, Access access) {
        this(home, access, false);
    }

    ReturnRoutes(CoreBuild home, Access access, boolean shared) {
        rebuild(home, access, shared);
    }

    /** Reuse one private workspace across sequential searches. All previous routes expire here. */
    void rebuild(CoreBuild home, Access access, boolean shared) {
        rebuild(home, access, shared, Blocks.conveyor);
    }

    void rebuild(CoreBuild home, Access access, boolean shared, mindustry.world.Block conveyor) {
        rebuild(home, access, shared, conveyor, false);
    }

    void rebuild(CoreBuild home, Access access, boolean shared, mindustry.world.Block conveyor, boolean priceHeat) {
        search(home,access,shared,conveyor,priceHeat,22);
    }

    // Independent mine returns can choose another patch or go round the field.
    // Keep the factory survey's local terrain price separate from this choice.
    void mineReturns(CoreBuild home, Access access, mindustry.world.Block belt, boolean priceHeat) {
        search(home,access,true,belt,priceHeat,60);
    }

    private void search(CoreBuild home, Access access, boolean shared, mindustry.world.Block conveyor,
                        boolean priceHeat, int orePenalty) {
        jumps.clear();
        width = world.width();
        int n = width * world.height();
        if (preference == null || preference.length != n) {
            cost = new int[n];
            steps = new int[n];
            preference = new int[n];
            alongside = new byte[n];
            direction = new byte[n];
            closed = new boolean[n];
        } else {
            Arrays.fill(cost, 0);
            Arrays.fill(preference, 0);
            Arrays.fill(steps, 0);
            Arrays.fill(closed, false);
        }
        Arrays.fill(direction, (byte)-1);
        if (shared) markLanes(home.team);
        head = pending = cursor = 0;
        for (IntSeq bucket : buckets) bucket.clear();
        for (Tile t : world.tiles) if (receiver(t, home, shared)) add(t, 0);
        while (pending != 0) {
            Tile v = remove();
            int current = id(v);
            if (closed[current]) continue;
            closed[current] = true;
            for (int d = 0; d < 4; d++) {
                Tile t = v.nearby((d + 2) % 4);
                if (t == null || receiver(t, home, shared) || closed[id(t)]) continue;
                int j = id(t);
                if (shared && v.build == null && steps[j] == 1) continue;
                boolean ore = t.overlay().itemDrop != null;
                boolean parallel = shared && !ore && (alongside[j] & (1 << d)) != 0;
                boolean hot = (priceHeat || parallel) && t.floor().attributes.get(mindustry.world.meta.Attribute.heat) > 0;
                int step = 10 + (direction[current] >= 0 && direction[current] != d ? 4 : 0)
                        + (ore ? orePenalty : 0) + (priceHeat && hot ? 60 : 0);
                if (shared && v.build != null && losesInlet(t, v.build, d, access)) step += 20;
                int next = preference[current] + step;
                if (parallel && !hot) next -= PARALLEL;
                if (direction[j] >= 0 && next >= preference[j]) continue;
                // The new belt points to v, which is empty or the actual receiver.
                // It can never point at a previously completed conveyor.
                Building target = shared ? v.build : home;
                if (direction[j] < 0 && (!Site.free(t, conveyor, d, home.team, access)
                        || (shared ? conflict(t, target, home.team) : adjacentBuilding(t, target)))) {
                    closed[j] = true;
                    continue;
                }
                cost[j] = cost[current] + step;
                preference[j] = next;
                steps[j] = steps[current] + 1;
                direction[j] = (byte)d;
                add(t, next);
            }
        }
    }

    // On tied straight exits, leave space for neighbouring lanes on both
    // sides of the first run. Offset is measured at the actual receiving face.
    boolean centered(Tile port) {
        int n=steps(port), d=direction(port);
        if (n<=0 || d<0 || cost(port)!=10*n || !jumps.isEmpty()) return false;
        var face=world.tile(port.x+n*arc.math.geom.Geometry.d4x(d),port.y+n*arc.math.geom.Geometry.d4y(d));
        if (face==null || face.build==null) return false;
        var a=face.build.tile;
        return (d&1)==0 ? face.y==a.y : face.x==a.x;
    }

    private void add(Tile tile, int weight) {
        if (weight < head || weight - head >= WINDOW)
            throw new IllegalStateException("route cost outside queue window");
        buckets[weight & (WINDOW - 1)].add(tile.pos());
        pending++;
    }

    // The whole equal-cost frontier is known before it is consumed. Sort once
    // by signed tile.pos(), as with the old (cost, position) priority queue.
    private Tile remove() {
        while (buckets[head & (WINDOW - 1)].isEmpty()) head++;
        IntSeq bucket = buckets[head & (WINDOW - 1)];
        if (cursor == 0) bucket.sort();
        int pos = bucket.get(cursor++);
        if (cursor == bucket.size) {
            bucket.clear();
            cursor = 0;
        }
        pending--;
        return world.tile(pos);
    }

    private static boolean receiver(Tile t, CoreBuild home, boolean shared) {
        if (t.build == home) return true;
        if (!shared || t.build == null || t.build.items != home.items || t.team() != home.team) return false;
        return coreOf(t.build) != null;
    }

    // A free-standing vault can look just like a linked one. Validate the actual
    // v160.9 forwarding destination and identity, not a radius or capacity estimate.
    static CoreBuild coreOf(Building receiver) {
        if (!receiver.isValid()) return null;
        if (receiver instanceof CoreBuild c) return c;
        if (receiver instanceof StorageBuild s && s.linkedCore instanceof CoreBuild c
                && c.isValid() && c.team == s.team && c.items == s.items) return c;
        return null;
    }

    private boolean conflict(Tile tile, Building receiver, Team team) {
        for (int d = 0; d < 4; d++) {
            var b = tile.nearbyBuild(d);
            if (b == null || b == receiver) continue;
            if (!beside(b.tile, team) || b.tile.nearby(b.rotation) == tile) return true;
        }
        return false;
    }

    // Reserve options for simultaneous orders, which still need separation.
    // On one straight free edge there are ceil(n/2) such slots. One is lost iff the
    // available runs extending to both sides have odd length.
    private static boolean losesInlet(Tile t, Building receiver, int forward, Access access) {
        for (int offset : new int[]{1,3}) {
            boolean odd = false;
            int dir = (forward + offset) % 4;
            for (Tile n = t.nearby(dir); n != null && n.nearbyBuild(forward) == receiver &&
                    !adjacentBuilding(n, receiver) &&
                    Site.free(n, Blocks.conveyor, forward, receiver.team, access); n = n.nearby(dir))
                odd = !odd;
            if (!odd) return false;
        }
        return true;
    }

    private int id(Tile t) { return t.x + t.y * width; }

    static boolean adjacentBuilding(Tile t, Building allowed) {
        for (int d = 0; d < 4; d++) {
            var b = t.nearbyBuild(d);
            if (b != null && b != allowed) return true;
        }
        return false;
    }

    // A separate workspace extends the current tree into disconnected land.
    // Use at most one ordinary, unpowered bridge. Neither end can have any
    // existing neighbor. Final endpoint isolation is checked with the drill.
    private final Map<Tile,Tile> jumps=new IdentityHashMap<>();
    Tile jump(Tile t) { return jumps.get(t); }
    Tile next(Tile t) {
        var landing=jumps.get(t);
        return landing==null ? t.nearby(direction(t)) : landing;
    }
    // Keep a factory's optional crossings out of the shared ground-only search.
    ReturnRoutes withCrossings(CoreBuild home,Access access,mindustry.world.Block belt) {
        var copy=new ReturnRoutes();
        copy.width=width;
        copy.cost=cost.clone();
        copy.steps=steps.clone();
        copy.direction=direction.clone();
        copy.closed=closed.clone();
        copy.lanes.putAll(lanes);
        return copy.extend(home,access,belt) ? copy : this;
    }

    // A single unpowered bridge on a straight section. No raw lane, drill,
    // power connection or other return may touch the unused faces of a pad.
    Tile cross(Tile from,java.util.List<Site> route,java.util.Set<Tile> reserved,Team team,Access access) {
        var to=jump(from);
        if (to==null) return null;
        if (route.isEmpty() || !reserved.add(to)) return null;
        int d=direction(from);
        Tile back=from.nearby((d+2)&3),ahead=to.nearby(d);
        if (route.get(route.size()-1).tile()!=back || ahead==null || ahead.build!=null || reserved.contains(ahead)) return null;
        for (Tile t=from.nearby(d);t!=to;t=t.nearby(d))
            if (t==null || !access.at(t).allowed() || reserved.contains(t)) return null;
        for (Tile pad:new Tile[]{from,to}) for (int i=0;i<4;i++) {
            var t=pad.nearby(i);
            if (t!=null && t!=(pad==from ? back:ahead) && reserved.contains(t)) return null;
        }
        var receiver=new Site(to,Blocks.itemBridge,0);
        var sender=new Site(from,Blocks.itemBridge,0,new arc.math.geom.Point2(to.x-from.x,to.y-from.y));
        if (!receiver.free(team,access) || !sender.free(team,access)) return null;
        receiver.buffer(reserved);
        sender.buffer(reserved);
        reserved.remove(ahead);
        route.add(receiver);
        route.add(sender);
        return ahead;
    }

    boolean extend(CoreBuild home,Access access,mindustry.world.Block belt) {
        var bridge=(mindustry.world.blocks.distribution.ItemBridge)Blocks.itemBridge;
        if (bridge.hasPower || !bridge.isPlaceable() || !bridge.unlockedNowHost() ||
                bridge.isBanned() || !bridge.canBeBuilt()) return false;
        record Step(Tile tile,int total) {}
        var open=new java.util.PriorityQueue<Step>(java.util.Comparator.comparingInt(Step::total)
                .thenComparingInt(s->s.tile().pos()));
        // New seeds are outside the original connected component and cannot
        // serve as landing pads themselves. A landing exits along the jump.
        for (Tile to:world.tiles) {
            int d=direction(to);
            if (d<0 || jumps.containsKey(to) || adjacentBuilding(to,null) ||
                    !Site.free(to,bridge,0,home.team,access)) continue;
            var from=to.nearby((d+2)&3);
            for (int span=2;span<=bridge.range && from!=null;span++) {
                from=from.nearby((d+2)&3);
                if (from==null || direction(from)>=0 || adjacentBuilding(from,null) ||
                        !Site.free(from,bridge,0,home.team,access)) continue;
                int k=id(from);
                jumps.put(from,to);
                cost[k]=cost(to)+10*span;
                direction[k]=(byte)d;
                steps[k]=steps(to)+1;
                open.add(new Step(from,cost[k]));
            }
        }
        if (open.isEmpty()) return false;
        while (!open.isEmpty()) {
            var step=open.remove();
            Tile v=step.tile();
            if (step.total()!=cost(v) || closed[id(v)] && !jumps.containsKey(v)) continue;
            closed[id(v)]=true;
            for (int d=0;d<4;d++) {
                if (jumps.containsKey(v) && d!=direction(v)) continue;
                Tile t=v.nearby((d+2)&3);
                if (t==null || t.build!=null || jumps.containsKey(t)) continue;
                int k=id(t);
                if (closed[k] && direction[k]>=0) continue;
                int next=cost(v)+10+(direction(v)!=d?4:0)+(t.overlay().itemDrop!=null?22:0);
                if (direction[k]>=0 && cost[k]<=next) continue;
                if (direction[k]<0 && (!Site.free(t,belt,d,home.team,access) ||
                        conflict(t,null,home.team))) continue;
                closed[k]=false;
                cost[k]=next;
                steps[k]=steps(v)+1;
                direction[k]=(byte)d;
                open.add(new Step(t,next));
            }
        }
        return true;
    }

    int cost(Tile t) { return cost[id(t)]; }
    int steps(Tile t) { return steps[id(t)]; }
    int direction(Tile t) { return direction[id(t)]; }
}
