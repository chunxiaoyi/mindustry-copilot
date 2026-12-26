import planner.Regions;
import planner.Supply;

import java.util.*;

public class PlannerTest {
    static int checks;
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        checks++;
    }

    static void rejected(Runnable test) {
        try {
            test.run();
            throw new AssertionError("invalid input accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    static Supply.Option route(String id, int x, double oil, double seconds, double rent) {
        return new Supply.Option(id, new Supply.Area(x, 2, 3, 3), Set.of(id), Map.of("copper", 10),
                20, Map.of("liquid", oil, "ore", 12d), seconds, rent);
    }

    static void supply() {
        var recipe = new Supply.Recipe(60, Map.of("liquid", 10d, "ore", 12d));
        var budget = new Supply.Budget(Map.of("copper", 10), Set.of("local", "remote"), 20d);
        var local = route("local", 2, 10, 4, 10);
        var remote = route("remote", 18, 15, 5, 0);
        var slow = route("remote", 18, 15, 80, 0);
        var weak = route("remote", 18, 2, 1, 0);
        var none = route("remote", 18, 0, 1, 0);
        var only = Supply.choose(recipe, 60, 300, budget, List.of(local), () -> {});
        var both = Supply.choose(recipe, 60, 300, budget, List.of(local, remote), () -> {});
        check(only.best().orElseThrow().option() == local, "reserve sole source");
        check(both.best().orElseThrow().option() == remote, "spare flexible site");
        for (var alt : List.of(weak, slow, none)) {
            var pair = Supply.choose(recipe, 60, 300, budget, List.of(alt, local), () -> {});
            check(pair.best().orElseThrow().option() == local, "insufficient or late alternative");
        }
        var reduced = Supply.choose(recipe, 60, 300, budget, List.of(weak), () -> {}).best().orElseThrow();
        check(reduced.bottleneck().equals("liquid") && reduced.perMinute() == 12, "liquid limit");
        check(Supply.choose(recipe, 60, 300, budget, List.of(none), () -> {}).best().isEmpty(), "outage");
        for (var unavailable : List.of(new Supply.Budget(null, null, null),
                new Supply.Budget(Map.of(), budget.availableBlocks(), 100d),
                new Supply.Budget(budget.spendable(), Set.of(), 100d),
                new Supply.Budget(budget.spendable(), budget.availableBlocks(), null),
                new Supply.Budget(budget.spendable(), budget.availableBlocks(), 19d),
                new Supply.Budget(Map.of("copper", 9), budget.availableBlocks(), 20d))) {
            var answer = Supply.choose(recipe, 60, 300, unavailable, List.of(local), () -> {});
            check(answer.best().isEmpty() && answer.rejected().containsKey("local"), "reject unavailable");
        }
        rejected(() -> route("bad", 2, Double.NaN, 0, 0));
        rejected(() -> Supply.choose(recipe, 1, 300, budget, List.of(local, local), () -> {}));

        // The same unrelated earlier factory moves only when its preferred site is needed later.
        int w = 24, n = w * 8;
        var ground = new Regions.Terrain(w, 8, new boolean[n], new int[n]);
        var seed = new boolean[n];
        seed[3*w + 1] = true;
        var layouts = List.of(new Regions.Layout(3, 3, 0, List.of(new Regions.Port(-1, 1, seed, 1))));
        var scarce = Supply.protect(ground, only.best().get().option().reserve());
        var ample = Supply.protect(ground, both.best().get().option().reserve());
        var a = Regions.rank(scarce, layouts, 1, 1, () -> {}).get(0);
        var b = Regions.rank(ample, layouts, 1, 1, () -> {}).get(0);
        check(a.x() >= 5 || a.y() >= 5, "avoid reserved source");
        check(b.x() == 2 && b.y() == 2, "release local land");
        check(!ground.blocked()[2*w+2], "do not mutate snapshot");
        rejected(() -> Supply.protect(ground, new Supply.Area(w - 1, 0, 2, 1)));
    }

    static void regions() {
        int w = 200, h = 12;
        var map = new Regions.Terrain(w, h, new boolean[w*h], new int[w*h]);
        var home = new boolean[w*h];
        var mine = new boolean[w*h];
        home[4*w + 3] = true;
        mine[4*w + 192] = true;
        var layout = new Regions.Layout(2, 4, 1,
                List.of(new Regions.Port(-1, 1, home, 1), new Regions.Port(2, 1, mine, 4)));
        int[] calls = {0};
        var picks = Regions.rank(map, List.of(layout), 1, 10, () -> calls[0]++);
        var first = picks.get(0);
        check(first.x() == 190 && first.y() == 3 && first.turn() == 1, "global, rotated, weighted");
        check(picks.size() == 10 && calls[0] > 10, "bounded and cooperative");
        check(picks.equals(Regions.rank(map, List.of(layout), 1, 10, () -> {})), "stable ordering");
        map.rent()[first.y()*w + first.x()] = 100;
        check(!Regions.rank(map, List.of(layout), 1, 10, () -> {}).get(0).equals(first), "terrain cost");
        for (int y = 0; y < h; y++) map.blocked()[y*w + 100] = true;
        check(Regions.rank(map, List.of(layout), 1, 10, () -> {}).isEmpty(), "no route across walls");
        rejected(() -> Regions.rank(map, List.of(layout), 0, 10, () -> {}));
        rejected(() -> new Regions.Terrain(w, h, home, new int[2]));
        var baseline = new Regions.Quote(60, 200, 50, 100);
        check(!Regions.improves(baseline, baseline, 60), "ties stay put");
        check(!Regions.improves(baseline, new Regions.Quote(60, 199, 100, 100), 60), "more construction");
        check(!Regions.improves(baseline, new Regions.Quote(55, 199, 49, 99), 60), "lost production");
        check(Regions.improves(baseline, new Regions.Quote(55, 199, 49, 99), 50), "satisfies demand");
    }

    public static void main(String[] args) {
        supply();
        regions();
        CorridorsTest.run();
        System.out.println(checks + " planner checks passed");
    }
}
