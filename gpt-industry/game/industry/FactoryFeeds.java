package industry;

import java.util.*;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.production.Drill;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.world;

/** Local raw material for a projected factory. Reuse within one siting pass on an
 * unchanged world. Each call gets fresh reservations and its own spending limit. */
public final class FactoryFeeds {
    // Work limits for one quote. The caller considers longer approaches
    // only after the local sites have all failed.
    private static final int LOCAL = 40, EXTENDED = 96, SPUR = 8;
    private boolean frontier;

    // True only if the last plan reached an open frontier without a candidate pit.
    boolean reachedLimit() { return frontier; }
    private final Team team;
    private final Access access;
    private final int width = world.width();
    private final int[] visited, inspected;
    private final byte[] direction;
    // Valid only for this synchronous siting pass. The caller still owns
    // the changing reserved area, available materials and actual route.
    private final short[] beltChecks;
    private final Map<Item,byte[]> terrain=new IdentityHashMap<>();
    private final Tile[] queue;
    private int pass;
    private final Drill[] drills;
    private final Footprint primary;
    private Footprint footprint;
    private final Item[] drops;
    private final Map<Block, Map<Item,Integer>> costs = new HashMap<>();

    public FactoryFeeds(Team team, Access access) {
        this(team, access, false);
    }

    private final java.util.function.Predicate<Site> compatible;

    public FactoryFeeds(Team team, Access access, boolean blastOnly) {
        this(team,access,blastOnly,s->true);
    }

    FactoryFeeds(Team team, Access access, boolean blastOnly,java.util.function.Predicate<Site> compatible) {
        this.compatible=compatible;
        this.team = team;
        this.access = access;
        drills = blastOnly ? new Drill[]{(Drill) Blocks.blastDrill, (Drill) Blocks.laserDrill}
                : new Drill[]{(Drill) Blocks.mechanicalDrill, (Drill) Blocks.pneumaticDrill};
        primary = blastOnly ? LARGE : SMALL;
        drops = new Item[primary.area];
        int n = width * world.height();
        visited = new int[n];
        inspected = new int[n];
        direction = new byte[n];
        beltChecks = new short[n];
        queue = new Tile[Math.min(n, 1 + 2 * EXTENDED * (EXTENDED + 1))];
    }

    /** Sites start with the last conveyor at the inlet. Rate assumes full power,
     * the quoted water and no congestion, capped at trunk speed in items/s. */
    public record Plan(List<Site> sites, double rate, int drills) {
        public Plan { sites = List.copyOf(sites); }

        /** Other lines can run parallel, but a drill dumps into any accepting neighbor. */
        public void reserve(Set<Tile> reserved) {
            for (Site s : sites) {
                s.occupy(reserved);
                if (!(s.block() instanceof Drill drill)) continue;
                var shape = drill.size == LARGE.size ? LARGE : drill.size == LASER.size ? LASER : SMALL;
                for (int k = 0; k < shape.dx.length; k++) {
                    Tile t = shape.edge(s.tile(), k);
                    if (t != null) reserved.add(t);
                }
            }
        }
    }

    /** The caller reserves the factory, its exposed sides and all other ports.
     * inlet is a new belt pointing at a reserved receiver. Null stock quotes
     * geometry only. A null return means no feasible line found in this search. */
    public Plan plan(Tile inlet, int direction, Item item, double demand,
                     Set<Tile> reserved, Map<Item,Integer> available) {
        return plan(inlet,direction,item,demand,reserved,available,Mode.LOCAL);
    }

    // WET is an optional second quote for a known position. Keep the dry
    // alternative: a local pump can still block a more valuable second inlet.
    enum Mode {
        LOCAL, REFINE, DISTANT, EXTEND, WET, WET_ONE, LONG_ONE, WELL_ONE;
        boolean one() { return this==WET_ONE || this==LONG_ONE || this==WELL_ONE; }
        boolean cool() { return this==WET || one(); }
        int branches() {
            return switch (this) {
                case LOCAL, WET_ONE, LONG_ONE, WELL_ONE -> 0;
                case REFINE, DISTANT -> 1;
                case EXTEND, WET -> Integer.MAX_VALUE;
            };
        }
    }

    Plan plan(Tile inlet, int direction, Item item, double demand,
              Set<Tile> reserved, Map<Item,Integer> available, Mode mode) {
        frontier = false;
        int reach = mode==Mode.DISTANT || mode==Mode.LONG_ONE ? EXTENDED : LOCAL;
        if (inlet == null || direction < 0 || direction >= 4 || item == null
                || !(demand > 0) || !Double.isFinite(demand) || reserved.contains(inlet)
                || inlet.nearby(direction) == null || !reserved.contains(inlet.nearby(direction))) return null;
        // Compare both belt choices for the large drill before considering a
        // physically confined vein. Failure to quote is never proof of confinement.
        footprint = primary;
        Plan first = quote(inlet, direction, item, demand, reserved, available, reach, mode);
        if (first != null || primary != LARGE) return first;
        footprint = LASER;
        return quote(inlet, direction, item, demand, reserved, available, reach, mode);
    }

    private Plan quote(Tile inlet, int direction, Item item, double demand, Set<Tile> reserved,
                       Map<Item,Integer> available, int reach, Mode mode) {
        Conveyor plain = (Conveyor) Blocks.conveyor, fast = (Conveyor) Blocks.titaniumConveyor;
        // A single standard infeed sustained 240/min on the coupled
        // silicon and alloy lines. Retain it as a lower-rate fallback.
        double basicRate=mode==Mode.LONG_ONE ? Math.min(4,plain.displayedSpeed) : plain.displayedSpeed;
        Plan quick = null;
        if (demand > basicRate || !allowed(plain)) {
            quick = search(inlet, direction, item, demand, reserved, available, fast, reach, mode);
            if (quick != null && quick.rate > basicRate) return quick;
        }
        Plan basic = search(inlet, direction, item, demand, reserved, available, plain, reach, mode);
        if (basic!=null && basic.rate>basicRate) basic=new Plan(basic.sites,basicRate,basic.drills);
        return basic == null || quick != null && quick.rate > basic.rate ? quick : basic;
    }

    private record Pit(Site site, Tile port, double rate) {}

    private Plan search(Tile inlet, int forward, Item item, double demand, Set<Tile> reserved,
                        Map<Item,Integer> available, Conveyor belt, int reach, Mode mode) {
        if (!allowed(belt) || !fits(available, null, belt, 1)
                || !open(inlet, forward, belt, reserved)) return null;
        var types = new ArrayList<Drill>(2);
        for (Drill d : drills)
            if (d.size == footprint.size && allowed(d) && fits(available, d, belt, 1)) types.add(d);
        if (types.isEmpty()) return null;

        // One reverse tree for all potential taps. Inspect a drill anchor when its
        // first edge is reached. No earlier step can run through its footprint.
        pass++;
        queue[0] = inlet;
        visited[id(inlet)] = pass;
        direction[id(inlet)] = (byte) forward;
        var pits = new ArrayList<Pit>();
        byte[] deposits=terrain.computeIfAbsent(item,i->new byte[visited.length]);
        int head = 0, tail = 1, limit = reach, anchors = 0;
        for (int depth = 1; depth <= limit && head < tail; depth++) {
            if (depth == LOCAL && reach == LOCAL && pits.isEmpty()) frontier = true;
            int end = tail;
            while (head < end) {
                Tile v = queue[head++];
                for (int k = 0; k < footprint.dx.length; k++) {
                    Tile a = world.tile(v.x - footprint.dx[k], v.y - footprint.dy[k]);
                    if (a == null || inspected[id(a)] == pass) continue;
                    inspected[id(a)] = pass;
                    if (footprint.contains(a, inlet) || !candidate(a,item,deposits)) continue;
                    if (!clear(a, reserved)) continue;
                    int before = pits.size();
                    for (Drill d : types) {
                        int ore = coverage(a, d, item);
                        if (ore == 0 || !Site.free(a, d, 0, team, access)) continue;
                        var site=new Site(a,d,0);
                        if (d.hasPower && !compatible.test(site)) continue;
                        pits.add(new Pit(site, v, 60.0 * ore / d.getDrillTime(item)));
                        limit = Math.min(limit, depth + 12);
                    }
                    // A newly affordable drill must not shorten our search for ore.
                    if (pits.size() > before) anchors++;
                }
                if (depth == limit || anchors >= 96) continue;
                for (int k = 0; k < 4; k++) {
                    int dir = (direction[id(v)] + k) % 4;
                    Tile t = v.nearby((dir + 2) % 4);
                    if (t == null || visited[id(t)] == pass) continue;
                    visited[id(t)] = pass;
                    if (!open(t, dir, belt, reserved)) continue;
                    direction[id(t)] = (byte) dir;
                    queue[tail++] = t;
                }
            }
            if (anchors >= 96) break;
        }
        var plan = assemble(pits, inlet, belt, demand, available, reserved, mode);
        int branches=mode.branches();
        double target = Math.min(demand, belt.displayedSpeed);
        // Each successful pass adds at least one disjoint paid drill. Reuse
        // neither its footprint nor its cost on the next branch.
        while (branches-- > 0 && plan != null && plan.rate < target) {
            var expanded = addBranch(plan, pits, belt, item, target - plan.rate, reserved, available);
            if (expanded == plan) break;
            plan = expanded;
        }
        return plan;
    }

    // A selected drill can block the original shortest paths to its neighbours.
    // Look for one short branch around it. The child search sees the
    // trunk as occupied, pays only for new sites and cannot branch again.
    private Plan addBranch(Plan plan, List<Pit> pits, Conveyor belt, Item item, double gap,
                           Set<Tile> reserved, Map<Item,Integer> available) {
        var left = available == null ? null : new HashMap<>(available);
        if (left != null) Materials.bill(plan.sites).forEach((i,n) -> left.merge(i,-n,Integer::sum));
        var blocked = new HashSet<>(reserved);
        for (Site s : plan.sites) s.occupy(blocked);
        var free = new ArrayList<Tile>();
        for (Pit p : pits) if (!any(p.site.tile(), blocked)) free.add(p.site.tile());
        Plan best = null;
        for (Site s : plan.sites) {
            if (free.isEmpty()) break;
            if (s.block() != belt) continue;
            Tile t = s.tile();
            boolean nearby = false;
            for (Tile a : free) if (Math.abs(a.x-t.x) + Math.abs(a.y-t.y) <= SPUR+footprint.size-1) {
                nearby = true;
                break;
            }
            if (!nearby) continue;
            for (int k : new int[]{0,1,3}) {
                int d = (s.direction()+k)&3;
                Tile from = t.nearby((d+2)&3);
                if (from == null || blocked.contains(from)) continue;
                Plan extra = search(from, d, item, gap, blocked, left, belt, SPUR, Mode.LOCAL);
                if (extra != null && (best == null ||
                        extra.rate/extra.sites.size() > best.rate/best.sites.size())) best = extra;
            }
        }
        if (best == null) return plan;
        var expanded = new ArrayList<>(plan.sites);
        expanded.addAll(best.sites);
        return new Plan(expanded, Math.min(belt.displayedSpeed, plan.rate+best.rate), plan.drills+best.drills);
    }

    private Plan assemble(List<Pit> pits, Tile inlet, Conveyor belt, double demand, Map<Item,Integer> available,
                          Set<Tile> reserved, Mode mode) {
        if (pits.isEmpty()) return null;
        var left = available == null ? null : new HashMap<>(available);
        var used = new HashSet<Tile>();
        var trunk = new HashSet<Tile>();
        var machines = new ArrayList<Site>();
        var sites = new ArrayList<Site>();
        double target = Math.min(belt.displayedSpeed, demand), rate = 0;
        while (rate < target && (!mode.one() || machines.isEmpty())) {
            Pit best = null;
            double score = 0;
            for (Pit p : pits) {
                Tile a = p.site.tile();
                if (any(a, used)) continue;
                int length = 0;
                for (Tile t = p.port; !trunk.contains(t); t = t.nearby(direction[id(t)])) {
                    if (used.contains(t)) { length = -1; break; }
                    length++;
                    if (t == inlet) break;
                }
                if (length < 0 || !fits(left, (Drill)p.site.block(), belt, length)) continue;
                // A shared stretch is paid for only once. Don't buy another large
                // drill for its nominal rate when the inlet needs only a fraction.
                // Include the occupied area as well as build effort. Quoting only
                // effort favors cheap slow drills even on the last available ore.
                double area = footprint.area + length;
                double work = (p.site.block().buildTime + length * belt.buildTime)
                        / Math.max(1, Blocks.mechanicalDrill.buildTime);
                double value = Math.min(p.rate, target - rate) / (area + work);
                if (value > score) { score = value; best = p; }
            }
            if (best == null) break;
            int first = sites.size();
            for (Tile t = best.port; trunk.add(t); t = t.nearby(direction[id(t)])) {
                sites.add(new Site(t, belt, direction[id(t)]));
                used.add(t);
                if (t == inlet) break;
            }
            Collections.reverse(sites.subList(first, sites.size()));
            best.site.occupy(used);
            machines.add(best.site);
            rate += best.rate;
            if (left != null) {
                int length = sites.size() - first;
                price(belt).forEach((i, n) -> left.merge(i, -n * length, Integer::sum));
                price(best.site.block()).forEach((i, n) -> left.merge(i, -n, Integer::sum));
            }
            // Try water only after paying for a selected blast drill and its exit.
            // A useful boost may replace another drill. No water search per pit
            // or speculative branch, and none once the belt or consumer is full.
            if (mode.cool() && footprint==LARGE && rate < target) {
                var water = cooling(best.site.tile(), reserved, used, trunk, left, mode==Mode.WELL_ONE);
                if (water.fraction() <= 0) continue;
                rate += best.rate * (water.speedMultiplier() - 1);
                for (Site s : water.sites()) {
                    sites.add(s);
                    s.buffer(used);
                    if (left != null) price(s.block()).forEach((i,n) -> left.merge(i,-n,Integer::sum));
                }
            }
        }
        if (machines.isEmpty()) return null;
        sites.addAll(machines);
        return new Plan(sites, Math.min(rate, belt.displayedSpeed), machines.size());
    }

    private static final Access.Check SEPARATE = new Access.Check(Access.State.FORBIDDEN,
            "near another planned intake", "choose an isolated water path");

    // DrillWater checks live neighbours. Also keep the pump and pipes off
    // planned oil, other drills and previous water lines. Belts cannot take water.
    private DrillWater.Plan cooling(Tile drill, Set<Tile> reserved, Set<Tile> used,
                                    Set<Tile> trunk, Map<Item,Integer> left, boolean allowWell) {
        Access isolated = t -> {
            if (reserved.contains(t)) return SEPARATE;
            for (int d = 0; d < 4; d++) {
                Tile n = t.nearby(d);
                if (n == null || LARGE.contains(drill,n)) continue;
                if (reserved.contains(n) || used.contains(n) && !trunk.contains(n)) return SEPARATE;
            }
            return access.at(t);
        };
        var natural=DrillWater.plan(drill, used, team, isolated, left);
        if (!allowWell || natural.fraction()>0) return natural;
        if (left!=null) for (var e:price(Blocks.waterExtractor).entrySet())
            if (left.getOrDefault(e.getKey(),0)<e.getValue()) return natural;
        var well=DrillWater.well(drill,used,team,isolated);
        return well.fraction()>0 && compatible.test(well.sites().get(0)) ? well : natural;
    }

    private boolean fits(Map<Item,Integer> left, Drill drill, Conveyor belt, int length) {
        if (left == null) return true;
        Map<Item,Integer> extra = drill == null ? Map.of() : price(drill);
        for (var e : extra.entrySet()) if (left.getOrDefault(e.getKey(), 0) < e.getValue()) return false;
        for (var e : price(belt).entrySet())
            if (left.getOrDefault(e.getKey(), 0) < length * e.getValue() + extra.getOrDefault(e.getKey(), 0))
                return false;
        return true;
    }

    private Map<Item,Integer> price(Block b) {
        return costs.computeIfAbsent(b, block -> {
            var cost = new HashMap<Item,Integer>();
            Materials.add(cost, block, 1);
            return cost;
        });
    }

    private static boolean allowed(Block b) {
        return b.isPlaceable() && b.unlockedNowHost() && !b.isBanned() && b.canBeBuilt();
    }

    private int id(Tile t) { return t.x + t.y * width; }
    private static final Footprint SMALL = new Footprint(2), LASER = new Footprint(3), LARGE = new Footprint(4);

    // Engine anchor offsets are [0,1] for a starter and [-1,2] for a blast drill.
    // The same perimeter supplies the inverse search and the no-mixing reserve.
    private static final class Footprint {
        final int size, area, lo, hi;
        final int[] dx, dy;

        Footprint(int size) {
            this.size = size;
            area = size*size;
            lo = -(size-1)/2;
            hi = lo + size-1;
            dx = new int[4*size];
            dy = new int[4*size];
            for (int i=0; i<size; i++) {
                dx[i] = dy[2*size+i] = lo-1;
                dx[size+i] = dy[3*size+i] = hi+1;
                dy[i] = dy[size+i] = dx[2*size+i] = dx[3*size+i] = lo+i;
            }
        }

        Tile edge(Tile a, int k) { return world.tile(a.x+dx[k], a.y+dy[k]); }

        boolean inBounds(Tile a) {
            return a.x+lo>=0 && a.y+lo>=0 && a.x+hi<world.width() && a.y+hi<world.height();
        }

        boolean contains(Tile a, Tile t) {
            return t.x>=a.x+lo && t.x<=a.x+hi && t.y>=a.y+lo && t.y<=a.y+hi;
        }
    }

    private boolean open(Tile t, int d, Conveyor belt, Set<Tile> reserved) {
        if (reserved.contains(t)) return false;
        int at=id(t), bit=1<<(d+(belt==Blocks.conveyor ? 0:4));
        if ((beltChecks[at]&bit)==0) {
            beltChecks[at]|=bit;
            if (!ReturnRoutes.adjacentBuilding(t,null) && Site.free(t,belt,d,team,access))
                beltChecks[at]|=bit<<8;
        }
        return (beltChecks[at]&(bit<<8))!=0;
    }

    // One pair of bits per footprint size. In particular, a failed blast
    // bid never counts as evidence of a physically confined laser deposit.
    private boolean candidate(Tile a,Item item,byte[] deposits) {
        int at=id(a), bit=footprint==LASER ? 4:1;
        if ((deposits[at]&bit)==0) {
            deposits[at]|=bit;
            if (footprint.inBounds(a) && hasOre(a,item) && (footprint!=LASER || !hasBlastRoom(a,item)))
                deposits[at]|=bit<<1;
        }
        return (deposits[at]&(bit<<1))!=0;
    }

    // Check every 4x4 rectangle intersecting a target tile of this 3x3.
    // Err on the side of preserving a future 4x4. A mixed drop, ban, missing
    // money, power, route, permission or reservation cannot shrink the terrain.
    private static boolean hasBlastRoom(Tile a, Item target) {
        for (int x=a.x+LASER.lo-LARGE.hi; x<=a.x+LASER.hi-LARGE.lo; x++) {
            next: for (int y=a.y+LASER.lo-LARGE.hi; y<=a.y+LASER.hi-LARGE.lo; y++) {
                Tile anchor = world.tile(x,y);
                if (anchor == null || !LARGE.inBounds(anchor)) continue;
                boolean touches = false;
                for (int i=x+LARGE.lo; i<=x+LARGE.hi; i++)
                    for (int j=y+LARGE.lo; j<=y+LARGE.hi; j++) {
                        Tile cell = world.tile(i,j);
                        if (!cell.floor().placeableOn || cell.floor().isDeep() ||
                                cell.block()!=Blocks.air && !cell.block().alwaysReplace &&
                                (cell.build==null || cell.team()!=Team.derelict)) continue next;
                        if (!touches && LASER.contains(a,cell) && cell.drop()==target) touches = true;
                    }
                if (touches) return true;
            }
        }
        return false;
    }

    private boolean any(Tile a, Set<Tile> cells) {
        for (int x=a.x+footprint.lo; x<=a.x+footprint.hi; x++)
            for (int y=a.y+footprint.lo; y<=a.y+footprint.hi; y++)
                if (cells.contains(world.tile(x,y))) return true;
        return false;
    }

    private boolean hasOre(Tile a, Item item) {
        for (int x=a.x+footprint.lo; x<=a.x+footprint.hi; x++)
            for (int y=a.y+footprint.lo; y<=a.y+footprint.hi; y++)
                if (world.tile(x,y).drop()==item) return true;
        return false;
    }

    private boolean clear(Tile a, Set<Tile> reserved) {
        if (any(a, reserved)) return false;
        for (int k = 0; k < footprint.dx.length; k++) {
            Tile t = footprint.edge(a, k);
            if (t != null && (reserved.contains(t) || t.build != null)) return false;
        }
        for (int x=a.x+footprint.lo; x<=a.x+footprint.hi; x++)
            for (int y=a.y+footprint.lo; y<=a.y+footprint.hi; y++)
                if (world.tile(x,y).floor().attributes.get(Attribute.heat) > 0) return false;
        return true;
    }

    // Match v160.9 Drill.countOre: a single ordinary ore can beat fifteen sand
    // tiles, and mechanical and pneumatic drills can select different products.
    private int coverage(Tile a, Drill drill, Item item) {
        int count = 0, n = 0;
        for (int x=a.x+footprint.lo; x<=a.x+footprint.hi; x++)
            for (int y=a.y+footprint.lo; y<=a.y+footprint.hi; y++) {
                Tile t = world.tile(x,y);
                if (!drill.canMine(t)) continue;
                Item ore = drill.getDrop(t);
                if (ore == item) count++;
                else if (ore != null && ore.lowPriority == item.lowPriority) drops[n++] = ore;
                else if (ore != null && item.lowPriority) return 0;
            }
        if (count == 0) return 0;
        for (int i=0; i<n && n-i>=count; i++) {
            Item other = drops[i];
            int hits = 1;
            for (int j=i+1; j<n; j++) if (drops[j] == other) hits++;
            if (hits > count || hits == count && other.id > item.id) return 0;
        }
        return count;
    }
}
