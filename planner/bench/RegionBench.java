package claudectl;

import arc.struct.*;
import arc.util.serialization.Jval;
import mindustry.content.*;
import mindustry.world.*;
import mindustry.type.Item;
import planner.Regions;

import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

import static mindustry.Vars.*;

/** Isolated benchmark only. Keep the existing Steward, Spot.tie, budget and construction checks. */
public class RegionBench {
    public static void main(String[] args) throws Exception {
        Rig.main(args, RegionBench::run);
    }

    private static void audit() throws Exception {
        var sheets = Jval.read(Files.readString(Path.of("data/blueprints/library/blueprints.json")));
        if (!Shelf.trouble.isEmpty() || Shelf.prints.size != sheets.get("items").asArray().size)
            throw new AssertionError("incomplete shelf");
        for (var sheet : sheets.get("items").asArray()) {
            var p = Shelf.prints.find(b -> b.name.equals(sheet.getString("name")));
            if (p == null || p.makes == null || !p.makes.name.equals(sheet.getString("makes"))
                    || !(p.rate() > 0) || p.rate() != sheet.get("out").get(p.makes.name).asFloat()
                    || p.plan.width != sheet.get("size").asArray().get(0).asInt()
                    || p.plan.height != sheet.get("size").asArray().get(1).asInt())
                throw new AssertionError(sheet.getString("id"));
            String why = p.core ? "touch-core" : Spot.cant(p);
            System.out.println("SHEET " + sheet.getString("id") + " " + p.makes.name + " " + p.rate()
                    + " " + (why == null ? "candidate" : why.substring(why.startsWith(p.name) ? p.name.length() : 0)));
        }
    }

    /** Test-only bridge from the current game to read-only planner inputs. */
    private static Seq<int[]> propose(Spot spot) {
        var core = player.team().core();
        int w = world.width(), h = world.height();
        boolean[] blocked = new boolean[w*h], home = new boolean[w*h];
        int[] rent = new int[w*h];
        Map<Item, boolean[]> sources = new HashMap<>();
        for (var input : spot.print.in) {
            Item item = input.key;
            boolean fromCore = Spot.fromCore(item) && spot.edge && core.items.get(item) > 200
                    && Plan.available(Blocks.unloader) == null;
            sources.put(item, fromCore ? home : new boolean[w*h]);
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y*w + x;
            var t = world.tile(x, y);
            blocked[i] = t.build != null || t.block() != Blocks.air && !t.block().alwaysReplace
                    || !Build.validPlaceIgnoreUnits(Blocks.copperWall, player.team(), x, y, 0, true, true);
            if (blocked[i]) continue;
            Item item = t.drop();
            boolean[] source = sources.get(item);
            if (source != null && source != home) source[i] = true;
            // Prefer ordinary ground to buildable ore. Deliberately no inferred oil supply.
            rent[i] = item == null ? 0 : item == Items.sand ? 1 : 4;
            if (t.floor().isLiquid) rent[i] += 2;
        }
        for (var e : Edges.getEdges(core.block.size)) {
            int x = core.tile.x + e.x, y = core.tile.y + e.y;
            if (x >= 0 && y >= 0 && x < w && y < h) home[y*w+x] = true;
        }
        var layouts = new ArrayList<Regions.Layout>();
        for (int turn = 0; turn < (spot.print.turns ? 4 : 1); turn++) {
            var laid = Shelf.turned(spot.print, turn);
            var ports = new ArrayList<Regions.Port>();
            for (var port : laid.ports) {
                if (port.out.size > 0) ports.add(new Regions.Port(port.x, port.y, home, 1));
                if (port.in.size > 0) {
                    // For interchangeable inputs both may swap in Spot. Value the whole pool symmetrically.
                    if (port.pool == 0) ports.add(new Regions.Port(port.x, port.y, sources.get(port.in.keys().next()), 1));
                    else {
                        var group = laid.ports.select(a -> a.pool == port.pool);
                        for (var peer : group) for (var input : peer.in)
                            ports.add(new Regions.Port(port.x, port.y, sources.get(input.key), 1d / group.size));
                    }
                }
            }
            layouts.add(new Regions.Layout(laid.x1 + 1, laid.y1 + 1, turn, ports));
        }
        Seq<int[]> result = new Seq<>();
        var terrain = new Regions.Terrain(w, h, blocked, rent);
        // Leave one cell around the footprint for ports. Spot will test the actual routes.
        for (var p : Regions.rank(terrain, layouts, 1, 24, () -> {}))
            result.add(new int[]{p.x(), p.y(), p.turn()});
        return result;
    }

    /** Test only. Both searches run serially in the original lane. Only one result reaches Steward. */
    private static class Compare extends Spot {
        final Spot original, challenger;
        boolean checked, changed;

        Compare(Spot original, Field places, Seq<int[]> proposals) throws IllegalAccessException {
            super(original.print, original.want, original.purse);
            this.original = original;
            challenger = new Spot(print, want, purse);
            challenger.edge = original.edge;
            places.set(challenger, proposals);
        }

        static Regions.Quote quote(Site s) {
            return new Regions.Quote(s.rate, Book.value(s.cost), s.all().size, s.power);
        }

        @Override boolean step() {
            if (!checked && !original.step()) return false;
            checked = true;
            if (!challenger.step()) return false;
            // Revalidate the original after the alternative has finished.
            if (!original.step()) {
                checked = false;
                return false;
            }
            changed = challenger.found != null && (original.found == null ||
                    Regions.improves(quote(original.found), quote(challenger.found), want));
            found = changed ? challenger.found : original.found;
            why = original.why + " / " + challenger.why;
            tried = original.tried + challenger.tried;
            return over = true;
        }

        @Override void drop() {
            original.drop();
            challenger.drop();
        }
    }

    private static void run(ObjectMap<String, String> options) throws Exception {
        Rig.open(options);
        Want.shelf("data/blueprints/library");
        if (options.containsKey("audit")) {
            audit();
            return;
        }
        boolean compare = options.get("arm").equals("compare");
        boolean planned = compare || options.get("arm").equals("regions");
        Want.stock(1, Items.metaglass);
        Steward.edgeFree = true; // Both arms may use the same core edge.
        Steward.mouth = s -> { if (options.containsKey("debug")) System.out.println("LOG " + s); };
        Steward steward = new Steward();
        Auto.add(new Crew());
        Auto.add(steward);
        steward.on = true;
        Rig.run(3);
        var core = player.team().core();
        if (core.items.get(Items.metaglass) != 0 || steward.hear(null, "need metaglass", true) == null
                || steward.jobs.isEmpty() || steward.jobs.first().item != Items.metaglass)
            throw new AssertionError("bad fixture");
        // Test seam for the private corner list only. No changes to the mod or to the player's installation.
        Field places = Spot.class.getDeclaredField("places");
        places.setAccessible(true);
        int first = -1, proposals = 0, accepted = 0, horizon = 300 * 60;
        long nanos = 0;
        int substitutions = 0;
        Spot seen = null;
        for (int tick = 1; tick <= horizon; tick++) {
            Rig.step();
            if (options.containsKey("debug") && tick % 3600 == 0) reportGrid(tick);
            if (!steward.jobs.isEmpty()) {
                var job = steward.jobs.first();
                if (planned && job.state == Steward.State.SITE && job.spot != seen) {
                    seen = job.spot;
                    if (places.get(seen) != null) throw new AssertionError("late injection");
                    long start = System.nanoTime();
                    Seq<int[]> candidates = propose(seen);
                    nanos += System.nanoTime() - start;
                    proposals += candidates.size;
                    if (compare) {
                        job.spot = seen = new Compare(seen, places, candidates);
                    } else places.set(seen, candidates);
                }
                if (seen instanceof Compare probe && probe.changed) {
                    substitutions++;
                    probe.changed = false;
                }
                if (job.site != null) accepted = 1;
            }
            if (first < 0 && core.items.get(Items.metaglass) > 0) first = tick;
        }
        int jams = new Flow(null, null).jams().count(j ->
                j.at.build != null && (Flow.present(j.at.build) & j.stuck) != 0);
        int count = core.items.get(Items.metaglass);
        if (options.containsKey("debug")) {
            for (var job : steward.jobs) System.out.println("END " + job.state + " " + job.what + " " + job.last);
            System.out.println(Auto.diary(12));
        }
        System.out.printf(Locale.ROOT, "RESULT %s %s %s %d %d %d %d %d %.2f %d%n",
                options.get("case"), options.get("seed"), options.get("arm"),
                first, count, jams, proposals, accepted, nanos / 1e6, substitutions);
    }

    private static void reportGrid(int tick) {
        var kiln = player.team().data().buildings.find(b -> b.block == Blocks.kiln);
        if (kiln == null) return;
        var g = kiln.power.graph;
        var r = state.rules;
        double env = mindustry.world.meta.Attribute.light.env();
        double light = r.lighting ? 1 - r.ambientLight.a : 1;
        System.out.printf(Locale.ROOT,
                "GRID tick=%d delta=%.2f solarMultiplier=%.3f light=%.3f env=%.3f " +
                "solarFactor=%.3f producers=%d first=%s made/s=%.3f need/s=%.3f%n",
                tick, arc.util.Time.delta, r.solarMultiplier, light, env, r.solarMultiplier * Math.max(0, light + env),
                g.producers.size, g.producers.isEmpty() ? "-" : g.producers.first().block.name,
                g.getPowerProduced() * 60, g.getPowerNeeded() * 60);
    }
}
