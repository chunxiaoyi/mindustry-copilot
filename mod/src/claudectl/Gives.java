package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;

import static mindustry.Vars.*;

/**
 * The one check for mixing. Machines, drills, routers and bridge ends push what they have into anything beside them that
 * takes it. So whatever is about to be laid, a belt, a drill or a machine, is asked the same two questions of the same
 * graph: what would run into it here, and what would it run into. The graph holds what stands, what is being built and
 * what is queued, since a press that is only ordered spoils a belt as surely as one that stands.
 */
final class Gives{
    final Grid g;
    private final float made;
    private final int queue;
    private static @Nullable Gives last;

    private Gives(){
        g = new Grid();
        made = state.tick > 0 ? (float)state.tick : 0;
        queue = queued();
    }

    private static int queued(){
        return Pilot.waiting.size + Pilot.held.size + (player.dead() ? 0 : player.unit().plans.size);
    }

    /** Good for a second, as long as nothing was ordered meanwhile. */
    static Gives now(){
        Gives l = last;
        if(l == null || Math.abs(state.tick - l.made) > 60 || l.queue != queued() || l.g.w != world.width() || l.g.h != world.height()) last = l = new Gives();
        return l;
    }

    static void forget(){
        last = null;
    }

    /** What would run into a belt lying here that leads to d and has no business on it. @param bits what the belt carries */
    long into(int x, int y, int d, long bits){
        return g.push(x, y, d) & ~bits;
    }

    /** What a belt has on it, or a machine makes; 0 when that isn't known. */
    long carries(Building b){
        Flow.Node n = g.flow().at(b.tile.x, b.tile.y);
        if(n == null) return 0;
        if(Flow.carrier(n.block)) return n.items;
        return n.block instanceof GenericCrafter c && c.outputItem != null ? Flow.bit(c.outputItem.item) : b instanceof Drill.DrillBuild d && d.dominantItem != null ? Flow.bit(d.dominantItem) : 0;
    }

    /** Whether a block there would hand its goods to a belt, bridge or gate that carries something else, or nothing known. @param but a building it is meant for */
    boolean spoils(Block by, int x, int y, long out, @Nullable IntSet but){
        Flow f = g.flow();
        Flow.Node a = new Flow.Node(by, x, y, 0, null, null, true);
        for(Point2 e : Edges.getEdges(by.size)){
            Flow.Node t = f.at(x + e.x, y + e.y);
            if(t == null || !Flow.carrier(t.block) || but != null && but.contains(Point2.pack(t.x, t.y))) continue;
            if(f.accepts(a, t, out) != 0 && t.items != out) return true;
        }
        return false;
    }

    /** Whether the far end of a bridge that came in direction d would hand its goods to somebody at its sides. */
    boolean leaks(Block bridge, int x, int y, int d, long bits, @Nullable Building goal){
        Flow f = g.flow();
        for(int o = 0; o < 4; o++){
            if(o == (d + 2) % 4) continue;
            Flow.Node t = f.at(x + Geometry.d4x(o), y + Geometry.d4y(o));
            if(t == null || goal != null && t.build == goal) continue;
            if(f.accepts(new Flow.Node(bridge, x, y, o, null, null, true), t, bits) != 0) return true;
        }
        return false;
    }

    /**
     * Before anything is placed: whether goods would meet on a belt that stands or is ordered already, because of these.
     * What a blueprint mixes inside itself is its own business.
     */
    static @Nullable String meets(Seq<BuildPlan> plans, boolean all){
        if(!plans.contains(p -> !p.breaking && p.block != null && Flow.moves(p.block))) return null;
        Flow after = new Flow(plans, null), before = new Flow(null, null);
        ObjectSet<String> old = new ObjectSet<>();
        for(Flow.Meeting m : before.meetings()) old.add(Flow.key(m));
        Flow.Meeting m = after.meetings().find(k -> !old.contains(Flow.key(k)) && (all || !k.at.fresh || !k.by.fresh));
        return m == null ? null : "it would mix: " + Flow.names(m.adds) + " from " + m.by + " with " + Flow.names(m.carries) + " on " + m.at;
    }

    /** What was lost goes back without the pieces that would mix: one belt that found another way meanwhile keeps nothing else waiting. @return how many were left out */
    static int prune(Seq<BuildPlan> plans){
        ObjectSet<String> old = new ObjectSet<>();
        for(Flow.Meeting m : new Flow(null, null).meetings()) old.add(Flow.key(m));
        int left = 0;
        for(int i = 0; i < 12; i++){
            IntSet out = new IntSet();
            for(Flow.Meeting m : new Flow(plans, null).meetings()){
                if(old.contains(Flow.key(m))) continue;
                if(m.by.fresh) out.add(Point2.pack(m.by.x, m.by.y));
                else if(m.at.fresh) out.add(Point2.pack(m.at.x, m.at.y));
            }
            int n = plans.size;
            plans.removeAll(p -> out.contains(Point2.pack(p.x, p.y)));
            if(plans.size == n) break;
            left += n - plans.size;
        }
        if(clean(plans, old)) return left;
        //two that stand would meet because of something further up: piece by piece, what belongs together at once
        Seq<Seq<BuildPlan>> parts = parts(plans);
        parts.sort(p -> -p.size);
        Seq<BuildPlan> good = new Seq<>();
        for(int i = 0; i < parts.size && i < 40; i++){
            good.addAll(parts.get(i));
            if(!clean(good, old)) good.truncate(good.size - parts.get(i).size);
        }
        left += plans.size - good.size;
        plans.clear();
        plans.addAll(good);
        return left;
    }

    private static boolean clean(Seq<BuildPlan> plans, ObjectSet<String> old){
        return !new Flow(plans, null).meetings().contains(m -> !old.contains(Flow.key(m)));
    }

    /** What touches each other. */
    private static Seq<Seq<BuildPlan>> parts(Seq<BuildPlan> plans){
        IntMap<Integer> at = new IntMap<>();
        for(int i = 0; i < plans.size; i++){
            BuildPlan p = plans.get(i);
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) at.put(Point2.pack(x, y), i);
        }
        boolean[] seen = new boolean[plans.size];
        Seq<Seq<BuildPlan>> l = new Seq<>();
        for(int i = 0; i < plans.size; i++) if(!seen[i]){
            Seq<BuildPlan> one = new Seq<>();
            IntSeq go = IntSeq.with(i);
            seen[i] = true;
            while(go.size > 0){
                BuildPlan p = plans.get(go.pop());
                one.add(p);
                for(int x = Plan.lo(p.block, p.x) - 1; x <= Plan.hi(p.block, p.x) + 1; x++) for(int y = Plan.lo(p.block, p.y) - 1; y <= Plan.hi(p.block, p.y) + 1; y++){
                    Integer o = at.get(Point2.pack(x, y));
                    if(o != null && !seen[o]){
                        seen[o] = true;
                        go.add(o);
                    }
                }
            }
            l.add(one);
        }
        return l;
    }
}
