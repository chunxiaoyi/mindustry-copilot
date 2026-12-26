import java.util.*;
import planner.Regions;
import planner.Supply;
import planner.Corridors;
import planner.Corridors.*;

final class CorridorsTest extends PlannerTest {
    static final Set<Proof> ok = EnumSet.allOf(Proof.class);
    static final int w = 13;
    static final Flow glass = new Flow(4*w+1, 4*w+11, "metaglass");

    static Trace row(Flow flow, int y) {
        var cells = new ArrayList<Integer>();
        int at = flow.from();
        cells.add(at);
        while (at/w != y) cells.add(at += Integer.signum(y - at/w)*w);
        while (at%w != flow.to()%w) cells.add(++at);
        while (at != flow.to()) cells.add(at += Integer.signum(flow.to() - at)*w);
        return new Trace(flow, cells, 11.25);
    }

    static Plan plan(String id, Trace... traces) {
        return new Plan(id, List.of(traces), Set.of(), Set.of(), ok);
    }

    static Slot pad(int x, int y) {
        int i = y*w+x;
        return new Slot(List.of(Set.of(i, i+1, i+w, i+w+1)));
    }

    static Result rank(Regions.Terrain map, List<Slot> slots, Plan... plans) {
        return Corridors.rank(map, Map.of(glass, 10d), slots, List.of(plans), Policy.DEFAULT, () -> {});
    }

    static void run() {
        secondLine();
        var map = new Regions.Terrain(w, 9, new boolean[9*w], new int[9*w]);
        var slots = List.of(pad(2,4), pad(5,3), pad(8,4));
        var direct = plan("direct", row(glass, 4));
        var close = plan("close", row(glass, 3));
        var far = plan("far", row(glass, 2));
        var r = rank(map, slots, direct, far, close);
        check(r.ranked().get(0).id().equals("close") && r.ranked().get(0).lostSlots() == 1,
                "let one site go to keep two whole");
        check(r.ranked().get(1).lostSlots() == 3 && "detour".equals(r.rejected().get("far")),
                "do not go round the world to save the last site");
        check(r.equals(rank(map, slots, far, close, direct)), "stable order");
        check(rank(map, List.of(), direct, close).ranked().get(0).id().equals("direct"), "take the easy path");
        var shift = new Slot(List.of(Set.of(55,56), Set.of(68,69)));
        check(rank(map, List.of(shift), direct).ranked().get(0).lostSlots() == 0, "rotate or shift");
        map.blocked()[68] = true;
        check(rank(map, List.of(shift), direct).ranked().get(0).lostSlots() == 1, "blocked alternative");
        check(rank(map, List.of(pad(2,4)), direct).ranked().get(0).lostSlots() == 0, "no double charging");
        map.blocked()[68] = false;
        rejected(() -> rank(map, List.of(pad(2,4), pad(3,4)), direct));

        map.rent()[57] = 9;
        check(rank(map, List.of(), direct, close).ranked().get(0).id().equals("close"), "spare ore");
        check(rank(map, List.of(), direct, far).ranked().get(0).terrain() == 9, "ordinary ore is not a ban");
        map.blocked()[57] = true;
        check(rank(map, slots, direct, far).ranked().get(0).id().equals("far"), "blocked shortcut not a baseline");
        var span = new Trace(glass, List.of(53,54,55,59,60,61,62,63), 10);
        var bridge = new Plan("bridge", List.of(span), Set.of(55, 59), Set.of(new Link(55,59)), ok);
        var pier = new Plan("pier", bridge.traces(), Set.of(57), bridge.links(), ok);
        var spans = rank(map, List.of(), bridge, pier, plan("gap", span));
        check(spans.ranked().size() == 1 && spans.ranked().get(0).occupied() == 8
                && spans.ranked().get(0).terrain() == 0, "only landings and actual support cells");
        check(spans.rejected().size() == 2 && map.blocked()[57], "bad pier, unverified link, no mutation");
        map.blocked()[57] = false;
        map.rent()[57] = 0;
        var other = new Flow(6*w+1, 6*w+11, "metaglass");
        var pair = Map.of(glass, 10d, other, 10d);
        var near = plan("near", row(glass, 4), row(other, 5));
        var apart = plan("apart", row(glass, 4), row(other, 7));
        int[] calls = {0};
        var lines = Corridors.rank(map, pair, List.of(), List.of(apart, near, direct), Policy.DEFAULT, () -> calls[0]++);
        check(lines.ranked().get(0).id().equals("near") && calls[0] > 3, "compact parallel belts");
        check(lines.rejected().containsKey("direct"), "do not drop a downstream branch");
        // Both take the same trunk. Charge its land once but verify delivery twice.
        var through = new Trace(other, row(other, 4).cells(), 10.5);
        var shared = new Plan("shared", List.of(row(glass, 4), through), Set.of(54, 65, 66), Set.of(), ok);
        var full = Map.of(glass, 10.5, other, 10.5);
        var packed = Corridors.rank(map, full, List.of(), List.of(shared), Policy.DEFAULT, () -> {});
        check(packed.ranked().get(0).occupied() == 16, "shared area plus one extra packer cell");
        var tight = plan("tight", new Trace(glass, row(glass, 4).cells(), 10), through);
        check(Corridors.rank(map, full, List.of(), List.of(tight), Policy.DEFAULT, () -> {}).ranked().isEmpty(),
                "cannot borrow the other port's headroom");
        var weak = new Trace(glass, row(glass,4).cells(), 9.99);
        check(rank(map, List.of(), plan("weak", weak)).ranked().isEmpty(), "downstream rate floor");
        var loop = new Trace(glass, List.of(53,54,53,54,55,56,57,58,59,60,61,62,63), 11);
        check(rank(map, List.of(), plan("loop", loop)).ranked().isEmpty(), "loop");
        for (Proof proof : ok) {
            var missing = EnumSet.copyOf(ok);
            missing.remove(proof);
            var unknown = new Plan("unknown", direct.traces(), Set.of(), Set.of(), missing);
            check(rank(map, List.of(), unknown).ranked().isEmpty(), "cannot relax " + proof);
        }
        var wrap = new Flow(12,13,"water");
        check(Corridors.rank(map, Map.of(wrap, 1d), List.of(), List.of(plan("wrap",
                new Trace(wrap, List.of(12,13), 2))), Policy.DEFAULT, () -> {}).ranked().isEmpty(), "row wrap");
        rejected(() -> rank(map, slots, direct, direct));
        rejected(() -> new Policy(5, 3, 0.25, 10));
        check(Corridors.rank(map, Map.of(glass, 10d), slots, List.of(direct, close),
                new Policy(0, 0, 0, 12), () -> {}).ranked().size() == 1, "adjustable detour budget");
        rejected(() -> new Trace(glass, List.of(53,63), Double.NaN));
    }

    static void secondLine() {
        var map = new Regions.Terrain(w, 9, new boolean[w*9], new int[w*9]);
        var old = new HashSet<Segment>();
        for (int x = 1; x <= 11; x++) {
            int c = 4*w+x;
            map.blocked()[c] = true;
            if (x < 11) old.add(new Segment(c, c+1, "metaglass"));
        }
        var flow = new Flow(6*w+1, 6*w+11, "metaglass");
        var need = Map.of(flow, 10d);
        var near = plan("near", row(flow, 5));
        var apart = plan("apart", row(flow, 7));
        var direct = plan("straight", row(flow, 6));
        var choices = List.of(apart, near);
        var best = Corridors.rank(map, need, List.of(), old, choices, Policy.DEFAULT, () -> {}).ranked().get(0);
        check(best.id().equals("near") && best.parallel() == 10, "follow an earlier approved corridor");
        var reverse = new HashSet<Segment>();
        var other = new HashSet<Segment>();
        for (var e : old) {
            reverse.add(new Segment(e.to(), e.from(), e.cargo()));
            other.add(new Segment(e.from(), e.to(), "lead"));
        }
        for (var set : List.of(reverse, other)) {
            var scores = Corridors.rank(map, need, List.of(), set, choices, Policy.DEFAULT, () -> {}).ranked();
            check(scores.stream().allMatch(s -> s.parallel() == 0), "no opposite or foreign bonus");
        }
        var site = new Site("kilns", new Supply.Area(2,4,8,4), List.of(pad(2,4), pad(5,6), pad(8,6)));
        var result = Corridors.rank(map, need, List.of(site), old,
                List.of(near, direct, plan("overwrite",row(flow,4))), Policy.DEFAULT, () -> {});
        check(result.ranked().get(0).id().equals("near") && result.ranked().get(0).losses().isEmpty(),
                "previously lost slot is free to skirt");
        check(result.ranked().get(1).losses().equals(List.of(new Loss("kilns", site.bounds(), 2, 0, 24))),
                "report only newly lost capacity with its rectangle");
        check(result.rejected().containsKey("overwrite"), "corridor reservation is not permission to replace");
        var tooFar = Corridors.rank(map, need, List.of(site), old, List.of(direct, near),
                new Policy(1,1,0,12), () -> {});
        check(tooFar.rejected().containsKey("near"), "do not chase an existing corridor beyond budget");
        rejected(() -> Corridors.rank(map, need, List.of(site,site), old, choices, Policy.DEFAULT, () -> {}));
        rejected(() -> Corridors.rank(map, need, List.of(new Site("bad",new Supply.Area(0,0,1,1),site.slots())),
                old, choices, Policy.DEFAULT, () -> {}));
        map.blocked()[4*w+3] = false;
        rejected(() -> Corridors.rank(map, need, List.of(), old, choices, Policy.DEFAULT, () -> {}));
    }
}
