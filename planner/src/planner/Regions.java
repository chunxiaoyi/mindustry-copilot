package planner;

import java.util.*;

/** Ranks whole-map regions. Costs are belt-tile equivalents. Never issues a build order. */
public final class Regions {
    private Regions() {}

    /** Row major, y=0 at the bottom. Occupied and protected cells are both blocked.
     * rent is a nonnegative opportunity cost for occupying a cell, not a routing cost. */
    public record Terrain(int width, int height, boolean[] blocked, int[] rent) {
        public Terrain {
            int n = Math.multiplyExact(width, height);
            if (width <= 0 || height <= 0 || blocked.length != n || rent.length != n)
                throw new IllegalArgumentException("terrain dimensions");
        }
    }

    /** One rotated blueprint. Distances start at the outside port tiles. Supply
     * masks are shared between rotations by reference, and must stay read-only. */
    public record Port(int dx, int dy, boolean[] supply, double weight) {
        public Port {
            if (!(weight > 0) || !Double.isFinite(weight)) throw new IllegalArgumentException("port weight");
        }
    }

    public record Layout(int width, int height, int turn, List<Port> ports) {
        public Layout {
            ports = List.copyOf(ports);
            if (width <= 0 || height <= 0 || turn < 0 || turn > 3 || ports.isEmpty())
                throw new IllegalArgumentException("layout");
        }
    }

    /** Lower-left corner after rotation. Inclusive footprint, no implicit shift or demolition. */
    public record Pick(int x, int y, int turn, int width, int height, double cost) {}

    /** An executor's estimate for the entire connected site, including mines, lines and grid. */
    public record Quote(double rate, double materialValue, int pieces, double power) {
        public Quote {
            if (!Double.isFinite(rate) || rate <= 0 || !Double.isFinite(materialValue)
                    || materialValue < 0 || pieces <= 0 || !Double.isFinite(power) || power < 0)
                throw new IllegalArgumentException("invalid quote");
        }
    }

    /** Compare only still-valid quotes. Avoid trading away a known working plan on a proxy distance. */
    public static boolean improves(Quote current, Quote alternative, double demand) {
        if (!(demand > 0) || !Double.isFinite(demand)) throw new IllegalArgumentException("demand");
        double a = Math.min(current.rate, demand), b = Math.min(alternative.rate, demand);
        return b >= a && alternative.materialValue <= current.materialValue
                && alternative.pieces <= current.pieces && alternative.power <= current.power
                && (b > a || alternative.materialValue < current.materialValue
                || alternative.pieces < current.pieces || alternative.power < current.power);
    }

    private static final Comparator<Pick> ORDER = Comparator.comparingDouble(Pick::cost)
            .thenComparingInt(Pick::y).thenComparingInt(Pick::x).thenComparingInt(Pick::turn);

    /** Multi-source unweighted path lengths. Ignore bridges and crossings at this stage.
     * The executor must check whether the actual paths coexist after placement. */
    private static int[] distance(Terrain map, boolean[] seeds, int[] queue, Runnable breath) {
        int w = map.width, n = queue.length;
        if (seeds.length != n) throw new IllegalArgumentException("supply dimensions");
        int[] d = new int[n];
        int end = 0;
        for (int i = 0; i < n; i++) {
            if ((i & 255) == 0) breath.run();
            if (seeds[i] && !map.blocked[i]) queue[end++] = i;
            else d[i] = -1;
        }
        for (int head = 0; head < end; head++) {
            if ((head & 255) == 0) breath.run();
            int i = queue[head], x = i % w;
            for (int dir = 0; dir < 4; dir++) {
                int next = switch (dir) {
                    case 0 -> x > 0 ? i - 1 : -1;
                    case 1 -> x < w - 1 ? i + 1 : -1;
                    case 2 -> i - w;
                    default -> i + w;
                };
                if (next < 0 || next >= n || d[next] >= 0 || map.blocked[next]) continue;
                d[next] = d[i] + 1;
                queue[end++] = next;
            }
        }
        return d;
    }

    private static long sum(long[] prefix, int stride, int x, int y, int width, int height) {
        int a = y * stride + x, b = a + height * stride;
        return prefix[b + width] - prefix[b] - prefix[a + width] + prefix[a];
    }

    /** Keep different neighborhoods in the shortlist even when the best one has many equal corners.
     * Each mask contains the source cells of one material, or the accepting edge of the destination. */
    public static List<Pick> rank(Terrain map, List<Layout> layouts, int margin, int limit, Runnable breath) {
        if (margin < 0 || limit < 1) throw new IllegalArgumentException("rank bounds");
        int w = map.width, h = map.height, stride = w + 1;
        int[] queue = new int[w * h];
        long[] obstacles = new long[Math.multiplyExact(stride, h + 1)], rent = new long[obstacles.length];
        for (int y = 0; y < h; y++) {
            long occupied = 0, cost = 0;
            for (int x = 0; x < w; x++) {
                if ((x & 255) == 0) breath.run();
                int i = y * w + x, p = (y + 1) * stride + x + 1;
                if (map.rent[i] < 0) throw new IllegalArgumentException("negative rent");
                if (map.blocked[i]) occupied++;
                cost += map.rent[i];
                obstacles[p] = obstacles[p - stride] + occupied;
                rent[p] = rent[p - stride] + cost;
            }
        }

        var distances = new IdentityHashMap<boolean[], int[]>();
        // One candidate per neighborhood and turn, then a bounded heap across neighborhoods.
        var top = new PriorityQueue<Pick>(ORDER.reversed());
        for (Layout layout : layouts) {
            int pw = layout.width, ph = layout.height;
            if ((long)pw + 2L * margin > w || (long)ph + 2L * margin > h) continue;
            int n = layout.ports.size();
            int[][] ds = new int[n][];
            int[] offsets = new int[n];
            double[] weights = new double[n];
            for (int k = 0; k < n; k++) {
                Port p = layout.ports.get(k);
                if (p.dx < -margin || p.dx >= pw + margin || p.dy < -margin || p.dy >= ph + margin)
                    throw new IllegalArgumentException("port beyond margin");
                offsets[k] = p.dx + w * p.dy;
                weights[k] = p.weight;
                ds[k] = distances.computeIfAbsent(p.supply, mask -> distance(map, mask, queue, breath));
            }
            int span = Math.max(4, Math.min(pw, ph));
            for (int by = margin; by <= h - ph - margin; by += span) {
                for (int bx = margin; bx <= w - pw - margin; bx += span) {
                    Pick best = null;
                    int lastX = Math.min(bx + span - 1, w - pw - margin);
                    int lastY = Math.min(by + span - 1, h - ph - margin);
                    for (int y = by; y <= lastY; y++) {
                        columns: for (int x = bx; x <= lastX; x++) {
                            if (((x - bx) & 63) == 0) breath.run();
                            if (sum(obstacles, stride, x - margin, y - margin,
                                    pw + 2 * margin, ph + 2 * margin) != 0) continue;
                            double cost = sum(rent, stride, x, y, pw, ph);
                            for (int k = 0; k < n; k++) {
                                int steps = ds[k][y * w + x + offsets[k]];
                                if (steps < 0) continue columns;
                                cost += steps * weights[k];
                            }
                            if (best == null || cost < best.cost)
                                best = new Pick(x, y, layout.turn, pw, ph, cost);
                        }
                    }
                    if (best != null && (top.size() < limit || ORDER.compare(best, top.element()) < 0)) {
                        if (top.size() == limit) top.remove();
                        top.add(best);
                    }
                }
            }
        }
        var result = new ArrayList<>(top);
        result.sort(ORDER);
        return List.copyOf(result);
    }
}
