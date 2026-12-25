import arc.util.Time;
import java.util.*;
import mindustry.content.Items;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.world.Block;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.sandbox.ItemSource.ItemSourceBuild;
import planner.*;
import planner.Corridors.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Isolated component test. Fixed sources and drained containers, no worker or build-time claims. */
public class BeltBench {
    static final int W = 48, H = 24, left = 6, right = 38;
    static final Flow second = new Flow(12*W+left, 12*W+right, "metaglass");

    static Plan route(String id, int row) {
        var path = new ArrayList<Integer>();
        for (int x=left; x<=right; x++) {
            if (row != 12 && x == left+2) path.add(12*W+x);
            path.add((x>=left+2 && x<=right-2 ? row : 12)*W+x);
            if (row != 12 && x == right-2) path.add(12*W+x);
        }
        return new Plan(id, List.of(new Trace(second, path, 10)), Set.of(), Set.of(), EnumSet.allOf(Proof.class));
    }

    static Building put(int x, int y, Block block, int turn) {
        if (world.build(x,y) != null) throw new AssertionError("overlap");
        world.tile(x,y).setBlock(block, Team.sharded, turn);
        return world.build(x,y);
    }

    static Building terminals(int y) {
        ((ItemSourceBuild)put(left-1,y,itemSource,0)).outputItem = Items.metaglass;
        return put(right+1,y,container,0);
    }

    static int[] measure(Building... bins) {
        int[] totals = new int[bins.length];
        for (int t=-600;t<3600;t++) {
            Time.delta = 1;
            Time.update();
            Groups.build.update();
            Groups.updatePooling();
            for (int i=0;i<bins.length;i++) {
                if (t>=0) totals[i] += bins[i].items.get(Items.metaglass);
                bins[i].items.clear();
            }
        }
        return totals;
    }

    static void run() {
        logic.reset();
        world.beginMapLoad();
        world.resize(W,H).fill();
        for (var tile : world.tiles) tile.setFloor((Floor)stone);
        world.endMapLoad();
        var map = new Regions.Terrain(W,H,new boolean[W*H],new int[W*H]);
        var existing = new HashSet<Segment>();
        for (int x=left; x<=right; x++) {
            put(x,10,titaniumConveyor,0);
            int a = 10*W+x;
            map.blocked()[a] = true;
            if (x<right) existing.add(new Segment(a,a+1,"metaglass"));
        }
        var old = terminals(10);
        int before = measure(old)[0];
        var plans = List.of(route("straight",12),route("alongside",11),route("away",13));
        var scores = Corridors.rank(map,Map.of(second,10d),List.of(),existing,plans,Policy.DEFAULT,()->{});
        var best = scores.ranked().get(0);
        if (!best.id().equals("alongside")) throw new AssertionError(best);
        var path = plans.stream().filter(p -> p.id().equals(best.id())).findFirst().orElseThrow().traces().get(0).cells();
        for (int i=0;i<path.size();i++) {
            int a=path.get(i), diff=i+1<path.size() ? path.get(i+1)-a : 1;
            put(a%W,a/W,titaniumConveyor,diff==W ? 1 : diff==-W ? 3 : 0);
        }
        int[] after = measure(old,terminals(12));
        System.out.println("BELTS " + best.id() + " parallel=" + best.parallel() +
                " before=" + before + " after=" + Arrays.toString(after) + " glass/min");
        if (after[0] < before || Math.min(after[0],after[1]) < 600) throw new AssertionError("delivery");
    }

    public static void main(String[] args) {
        try {
            MapDump.boot();
            Time.setDeltaProvider(()->1f);
            run();
            System.out.flush();
            Runtime.getRuntime().halt(0);
        } catch (Throwable t) {
            t.printStackTrace();
            Runtime.getRuntime().halt(1);
        }
    }
}
