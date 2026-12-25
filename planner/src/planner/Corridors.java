package planner;

import java.util.*;

/** Compare a batch of executor quotes against the same snapshot. No orders or demolition. */
public final class Corridors {
    private Corridors() {}

    // Each flow is a distinct delivery obligation, including when two share a trunk.
    public record Flow(int from, int to, String cargo) {
        public Flow {
            if (from == to || cargo.isBlank()) throw new IllegalArgumentException("flow");
        }
    }

    /** One rate unit per flow. delivered must be sustainable with ALL quoted flows active. */
    public record Trace(Flow flow, List<Integer> cells, double delivered) {
        public Trace {
            cells = List.copyOf(cells);
            if (!Double.isFinite(delivered) || delivered < 0) throw new IllegalArgumentException("delivery");
        }
    }

    /** Executor-verified nonadjacent connection. List only real landings in the trace. */
    public record Link(int from, int to) {}

    public enum Proof { BUILDABLE, NO_MIXING, PORTS_CLEAR, POWER_AND_CAPACITY, NO_INTERRUPTION }

    /** extras includes supports, access and complete footprints of multi-tile blocks. */
    public record Plan(String id, List<Trace> traces, Set<Integer> extras, Set<Link> links, Set<Proof> proofs) {
        public Plan {
            if (id.isBlank()) throw new IllegalArgumentException("plan id");
            traces = List.copyOf(traces);
            extras = Set.copyOf(extras);
            links = Set.copyOf(links);
            proofs = Set.copyOf(proofs);
        }
    }

    /** One future factory, including its ports. Alternative rotations or shifts cost at most one slot. */
    public record Slot(List<Set<Integer>> placements) {
        public Slot {
            placements = placements.stream().map(Set::copyOf).toList();
            if (placements.isEmpty() || placements.stream().anyMatch(Set::isEmpty))
                throw new IllegalArgumentException("empty placement");
        }
    }

    /** A coarse rectangle for the executor. Exact slot masks include all required access cells. */
    public record Site(String id, Supply.Area bounds, List<Slot> slots) {
        public Site {
            slots = List.copyOf(slots);
            if (id.isBlank()) throw new IllegalArgumentException("site id");
            Objects.requireNonNull(bounds);
        }
    }

    /** One permitted, already occupied ground segment in the same production area. */
    public record Segment(int from, int to, String cargo) {
        public Segment {
            if (cargo.isBlank()) throw new IllegalArgumentException("cargo");
        }
    }
    public record Loss(String site, Supply.Area bounds, int before, int after, long cost) {}

    public record Policy(int minExtra, int maxExtra, double fraction, int slotCost) {
        public Policy {
            if (minExtra < 0 || maxExtra < minExtra || !Double.isFinite(fraction) || fraction < 0 || slotCost < 0)
                throw new IllegalArgumentException("corridor policy");
        }
        public static final Policy DEFAULT = new Policy(3, 12, 0.25, 12);
        double allowance(double direct) {
            return Math.max(minExtra, Math.min(maxExtra, Math.ceil(direct * fraction)));
        }
    }

    public record Score(String id, int occupied, long terrain, int lostSlots, int turns,
                        long perimeter, double travel, double cost, int parallel, List<Loss> losses) {
        public Score {
            losses = List.copyOf(losses);
        }
    }
    public record Result(List<Score> ranked, Map<String, String> rejected) {}
    private record Quote(Score score, Map<Flow, Double> travel) {}

    /** Slots must be independently usable. Pre-existing obstructions already eliminated some placements. */
    private static Site available(Regions.Terrain map, Site site, Set<Integer> used, Runnable breath) {
        var valid = new ArrayList<Slot>();
        var box = site.bounds;
        int w = map.width();
        if (box.x() > w - box.width() || box.y() > map.height() - box.height())
            throw new IllegalArgumentException("site bounds");
        for (Slot slot : site.slots) {
            var free = new ArrayList<Set<Integer>>();
            for (var shape : slot.placements) {
                breath.run();
                boolean blocked = false;
                for (int cell : shape) {
                    if (cell < 0 || cell%w < box.x() || cell%w >= box.x()+box.width()
                            || cell/w < box.y() || cell/w >= box.y()+box.height())
                        throw new IllegalArgumentException("slot bounds");
                    blocked |= map.blocked()[cell];
                }
                if (blocked) continue;
                if (!Collections.disjoint(used, shape)) throw new IllegalArgumentException("overlapping slots");
                free.add(shape);
            }
            if (!free.isEmpty()) {
                valid.add(new Slot(free));
                free.forEach(used::addAll);
            }
        }
        return new Site(site.id, box, valid);
    }

    /** Translate verified ground steps to possible adjacent steps. Never mark the occupied cells usable. */
    private static Set<Segment> adjacent(Regions.Terrain map, Set<Segment> existing, Runnable breath) {
        int w = map.width(), n = map.blocked().length;
        var beside = new HashSet<Segment>();
        for (var edge : existing) {
            breath.run();
            int a = edge.from, b = edge.to;
            if (a < 0 || a >= n || b < 0 || b >= n || !map.blocked()[a] || !map.blocked()[b]
                    || Math.abs(a%w-b%w) + Math.abs(a/w-b/w) != 1)
                throw new IllegalArgumentException("stale or invalid corridor");
            if (a/w == b/w) {
                if (a >= w) beside.add(new Segment(a-w, b-w, edge.cargo));
                if (a < n-w) beside.add(new Segment(a+w, b+w, edge.cargo));
            } else {
                if (a%w > 0) beside.add(new Segment(a-1, b-1, edge.cargo));
                if (a%w < w-1) beside.add(new Segment(a+1, b+1, edge.cargo));
            }
        }
        return beside;
    }

    private static Quote evaluate(Regions.Terrain map, Map<Flow, Double> need, List<Site> sites,
                                  Set<Segment> beside, Plan plan,
                                  Policy policy, Map<String, String> rejected, Runnable breath) {
        var missing = EnumSet.allOf(Proof.class);
        missing.removeAll(plan.proofs);
        if (!missing.isEmpty()) {
            rejected.put(plan.id, "missing " + missing);
            return null;
        }
        int w = map.width(), n = map.blocked().length;
        var footprint = new HashSet<>(plan.extras);
        var parallel = new HashSet<Link>();
        var travel = new HashMap<Flow, Double>();
        double total = 0;
        int bends = 0;
        for (Trace t : plan.traces) {
            var cells = t.cells;
            Flow f = t.flow;
            if (!need.containsKey(f) || travel.containsKey(f) || t.delivered < need.get(f)
                    || cells.size() < 2 || cells.get(0) != f.from || cells.get(cells.size()-1) != f.to) {
                rejected.put(plan.id, "delivery or endpoints");
                return null;
            }
            var visited = new HashSet<Integer>();
            int dx = 0, dy = 0;
            double distance = 0;
            for (int i = 0; i < cells.size(); i++) {
                if ((i & 63) == 0) breath.run();
                int b = cells.get(i);
                if (b < 0 || b >= n || !visited.add(b)) {
                    rejected.put(plan.id, "loop or out of bounds");
                    return null;
                }
                footprint.add(b);
                if (i == 0) continue;
                int a = cells.get(i-1), x = b%w - a%w, y = b/w - a/w;
                if (!beside.isEmpty() && beside.contains(new Segment(a, b, f.cargo)))
                    parallel.add(new Link(a, b));
                if (Math.abs(x) + Math.abs(y) != 1 && !plan.links.contains(new Link(a, b))) {
                    rejected.put(plan.id, "unverified span");
                    return null;
                }
                if (i > 1 && ((long)x*dy != (long)y*dx || (long)x*dx + (long)y*dy <= 0)) {
                    bends++;
                    distance += 0.5;
                }
                distance += Math.hypot(x, y);
                dx = x;
                dy = y;
            }
            travel.put(f, distance);
            total += distance;
        }
        if (travel.size() != need.size()) {
            rejected.put(plan.id, "missing destination");
            return null;
        }
        long rent = 0, perimeter = 4L * footprint.size();
        for (int c : footprint) {
            if (c < 0 || c >= n || map.blocked()[c]) {
                rejected.put(plan.id, "blocked footprint");
                return null;
            }
            if (map.rent()[c] < 0) throw new IllegalArgumentException("negative terrain cost");
            rent += map.rent()[c];
            if (c%w != 0 && footprint.contains(c-1)) perimeter -= 2;
            if (c >= w && footprint.contains(c-w)) perimeter -= 2;
        }
        int lost = 0;
        var losses = new ArrayList<Loss>();
        for (Site site : sites) {
            int count = 0;
            for (Slot slot : site.slots) {
                breath.run();
                if (slot.placements.stream().noneMatch(shape -> Collections.disjoint(shape, footprint))) count++;
            }
            if (count == 0) continue;
            int before = site.slots.size();
            losses.add(new Loss(site.id, site.bounds, before, before-count, (long)count * policy.slotCost));
            lost += count;
        }
        // A shared edge removes two exposed sides from the combined perimeter.
        double cost = footprint.size() + (double)rent + lost * (double)policy.slotCost
                + bends + perimeter * 0.25 - parallel.size() * 0.5;
        return new Quote(new Score(plan.id, footprint.size(), rent, lost, bends, perimeter, total, cost,
                parallel.size(), losses), travel);
    }

    /** Cap extra travel per delivery against the shortest jointly feasible bundle, never a blocked shortcut. */
    public static Result rank(Regions.Terrain map, Map<Flow, Double> need, List<Slot> slots, List<Plan> plans,
                              Policy policy, Runnable breath) {
        var whole = new Supply.Area(0, 0, map.width(), map.height());
        return rank(map, need, List.of(new Site("map", whole, slots)), Set.of(), plans, policy, breath);
    }

    public static Result rank(Regions.Terrain map, Map<Flow, Double> need, List<Site> sites, Set<Segment> existing,
                              List<Plan> plans, Policy policy, Runnable breath) {
        if (need.isEmpty() || need.values().stream().anyMatch(d -> !(d > 0) || !Double.isFinite(d)))
            throw new IllegalArgumentException("demand");
        var used = new HashSet<Integer>();
        var open = new TreeMap<String, Site>();
        for (var site : sites) {
            if (open.put(site.id, available(map, site, used, breath)) != null)
                throw new IllegalArgumentException("duplicate site");
        }
        var available = List.copyOf(open.values());
        var beside = adjacent(map, existing, breath);
        var ids = new HashSet<String>();
        var rejected = new TreeMap<String, String>();
        var safe = new ArrayList<Quote>();
        for (Plan p : plans) {
            breath.run();
            if (!ids.add(p.id)) throw new IllegalArgumentException("duplicate plan");
            Quote quote = evaluate(map, need, available, beside, p, policy, rejected, breath);
            if (quote != null) safe.add(quote);
        }
        var order = Comparator.comparingDouble(Score::cost).thenComparingDouble(Score::travel).thenComparing(Score::id);
        var direct = safe.stream().min(Comparator.comparingDouble((Quote q) -> q.score.travel)
                .thenComparing(Quote::score, order)).orElse(null);
        var ranked = new ArrayList<Score>();
        for (Quote q : safe) {
            boolean detour = false;
            for (Flow f : need.keySet()) {
                double base = direct.travel.get(f);
                if (q.travel.get(f) > base + policy.allowance(base)) detour = true;
            }
            if (detour) rejected.put(q.score.id, "detour");
            else ranked.add(q.score);
        }
        ranked.sort(order);
        return new Result(List.copyOf(ranked), Map.copyOf(rejected));
    }
}
