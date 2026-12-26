package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** A blueprint of the library, read once: what it eats and gives, and on which tiles belts, pipes and wires have to meet it. */
public class EconPrint{
    /** A tile outside the machines where one belt or pipe has to end or begin. */
    static final class Port{
        final BuildPlan at;
        final @Nullable Item item;
        final @Nullable Liquid liquid;
        final float rate;
        /** share of the machines that want this and get it from here */
        float share;
        /** belts along the edge that gather for this one, this one not included */
        final Seq<BuildPlan> run = new Seq<>();
        /** belts, and directions through junctions, that this fills */
        final IntSet lanes = new IntSet();

        Port(BuildPlan at, Item item, Liquid liquid, float rate){
            this.at = at;
            this.item = item;
            this.liquid = liquid;
            this.rate = rate;
        }

        @Override
        public String toString(){
            return (item != null ? item.name : liquid.name) + " " + Budget.amount(rate) + (item != null ? "/min" : "/s") + " @ " + at.x + "," + at.y + Plan.arrows[at.rotation] + (share < 0.995f ? " " + (int)(share * 100) + "%" : "");
        }
    }

    final Schematic source;
    final String name;
    int w, h;
    /** relative to 0,0, only what a player can put up */
    Seq<BuildPlan> plans = new Seq<>();
    /** at full speed, all of it together: positive is left over */
    final EconRate rate = new EconRate();
    /** what the machines inside lack when nothing is brought: per minute, and liquids per second */
    final float[] lack = new float[content.items().size], thirst = new float[content.liquids().size];
    ItemSeq cost = new ItemSeq();
    float effort;
    final Seq<Port> in = new Seq<>(), out = new Seq<>(), wet = new Seq<>();
    /** has unloaders that are meant to touch the core */
    boolean atCore;
    final ObjectMap<BuildPlan, Item> digging = new ObjectMap<>();
    /** why it can't be set up without a human, null when it can */
    @Nullable String trouble;
    boolean read;

    static final int pad = 3;

    EconPrint(Schematic s){
        source = s;
        name = s.name().trim().replaceAll("\\s+", " ");
    }

    /** Whether it needs no liquid from outside. Pumps in it count, they only fit on their liquid. */
    boolean dry(){
        float pumps = 0;
        for(BuildPlan p : plans) if(p.block instanceof Pump k && !(k instanceof SolidPump)) pumps += k.pumpAmount * k.size * k.size * 60f;
        float miss = 0;
        for(Liquid l : content.liquids()) miss += Math.max(0, -rate.liquid[l.id]);
        return miss <= pumps * 1.02f + 0.5f;
    }

    /** Everything but the ports, cheap. */
    void look(){
        w = source.width;
        h = source.height;
        for(int k = 0; k < source.tiles.size; k++){
            Schematic.Stile t = source.tiles.get(k);
            Block b = t.block;
            //sources only mark where something has to come in
            if(b instanceof ItemSource || b instanceof LiquidSource || b instanceof PowerSource || b instanceof ItemVoid || b instanceof LiquidVoid) continue;
            if(b instanceof CoreBlock){
                trouble = "holds a core";
                return;
            }
            if(!b.isVisible() && !b.isPlaceable()){
                trouble = "holds " + b.name + ", which nobody can place";
                return;
            }
            plans.add(new BuildPlan(t.x, t.y, t.rotation, b, t.config));
        }
        for(BuildPlan p : plans){
            rate.plus(p.block, EconRate.boost(plans, p), null, 0, false);
            for(ItemStack i : p.block.requirements) cost.add(i.item, i.amount);
            effort += p.block.buildTime;
        }
        //without a map there are no drills
    }

    static Seq<BuildPlan> shifted(Seq<BuildPlan> l, int dx, int dy){
        return l.map(p -> new BuildPlan(p.x + dx, p.y + dy, p.rotation, p.block, p.config));
    }

    EconFlow alone(@Nullable Seq<BuildPlan> more, @Nullable Seq<BuildPlan> feeds){
        Seq<BuildPlan> l = plans;
        if(more != null){
            l = new Seq<>(plans);
            l.addAll(more);
        }
        return new EconFlow(l, -pad, -pad, w + pad - 1, h + pad - 1, false, 0, digging, feeds);
    }

    /** Bits of the items a machine can't run without and that nothing brings; a burner that takes anything counts as lacking all of it. */
    static long lacks(EconFlow.Node n){
        if(!(n.block instanceof GenericCrafter || n.block instanceof Separator || n.block instanceof PowerGenerator)) return 0;
        long got = EconFlow.gets(n), miss = 0;
        for(Consume c : n.block.consumers){
            //the last one only blows up on what it finds, it eats nothing
            if(c.optional || c.booster || c instanceof ConsumeItemExplode) continue;
            if(c instanceof ConsumeItems i) for(ItemStack s : i.items) miss |= EconFlow.bit(s.item) & ~got;
            else if(c instanceof ConsumeItemFilter f){
                long any = 0;
                for(Item i : EconFlow.items()) if(f.filter.get(i)) any |= EconFlow.bit(i);
                if((any & got) == 0) miss |= any;
            }
        }
        return miss;
    }

    /** Finds the ports. Takes some milliseconds. */
    void read(){
        read = true;
        if(trouble != null) return;
        Block belt = mindustry.content.Blocks.titaniumConveyor;
        for(BuildPlan p : plans) if(p.block instanceof LaunchPad || p.block instanceof UnitFactory || p.block instanceof Reconstructor){
            trouble = "makes units";
            return;
        }
        boolean[][] taken = new boolean[w + 2 * pad][h + 2 * pad];
        for(BuildPlan p : plans) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) if(x >= -pad && y >= -pad && x < w + pad && y < h + pad) taken[x + pad][y + pad] = true;
        EconFlow base = alone(null, null);
        //drills dig what the machines beside them lack
        for(BuildPlan p : plans) if(p.block instanceof Drill d){
            Item best = null;
            float most = 0;
            for(Item i : EconFlow.items()) if(i.hardness <= d.tier && content.blocks().contains(b -> b instanceof mindustry.world.blocks.environment.Floor f && f.itemDrop == i && !f.wallOre)){
                digging.put(p, i);
                EconFlow f = alone(null, null);
                float got = 0;
                for(int k = 0; k < f.nodes.size; k++){
                    EconFlow.Node n = f.nodes.get(k), o = base.at(n.x, n.y);
                    if((lacks(o) & EconFlow.bit(i)) != 0 && (lacks(n) & EconFlow.bit(i)) == 0) got -= Math.min(0, EconRate.of(n.block, 1f, null, 0, false).item[i.id]);
                }
                if(got > most){
                    most = got;
                    best = i;
                }
            }
            if(best == null) digging.remove(p);
            else digging.put(p, best);
        }
        if(digging.size > 0) base = alone(null, null);

        boolean burns = false;
        for(EconFlow.Node n : base.nodes){
            long l = lacks(n);
            if(l == 0) continue;
            EconRate r = EconRate.of(n.block, boost(n), null, 0, false);
            if(r.either.size > 0) burns = true;
            for(Item i : EconFlow.items()) if((l & EconFlow.bit(i)) != 0 && r.item[i.id] < 0) lack[i.id] -= r.item[i.id];
        }
        for(BuildPlan p : plans) if(p.block instanceof Unloader){
            EconFlow.Node u = base.at(p.x, p.y);
            if(u != null && u.items == 0) atCore = true;
        }
        if(burns) trouble = "burns fuel that has to be brought: " + base.nodes.select(n -> lacks(n) != 0 && EconRate.of(n.block, 1f, null, 0, false).either.size > 0).toString(" ");

        Seq<Item> want = content.items().select(i -> lack[i.id] > 0);
        Seq<Seq<Port>> choice = new Seq<>();
        for(Item i : want){
            Seq<Port> l = new Seq<>();
            float most = 0;
            for(int x = -1; x <= w; x++) for(int y = -1; y <= h; y++){
                if(taken[x + pad][y + pad]) continue;
                for(int d = 0; d < 4; d++){
                    EconFlow.Node n = base.at(x + Geometry.d4x(d), y + Geometry.d4y(d));
                    if(n == null || !takes(base, belt, x, y, d, n, EconFlow.bit(i))) continue;
                    BuildPlan in = new BuildPlan(x, y, d, belt, i);
                    EconFlow f = alone(Seq.with(in), Seq.with(in));
                    float got = 0;
                    for(EconFlow.Node m : f.nodes) if((lacks(m) & EconFlow.bit(i)) == 0){
                        EconFlow.Node o = base.at(m.x, m.y);
                        if(o != null && (lacks(o) & EconFlow.bit(i)) != 0) got -= EconRate.of(m.block, boost(m), null, 0, false).item[i.id];
                    }
                    float share = got / lack[i.id];
                    most = Math.max(most, share);
                    //a line that runs into something that doesn't take it stops for good
                    if(share < 0.99f || f.jams().size > base.jams().size) continue;
                    Port q = new Port(in, i, null, lack[i.id]);
                    q.share = share;
                    lanes(f, EconFlow.bit(i), q.lanes);
                    l.add(q);
                }
            }
            if(l.isEmpty() && trouble == null) trouble = most <= 0 ? "no belt can bring its " + i.name : "one belt of " + i.name + " only reaches " + (int)(most * 100) + "% of it";
            choice.add(l);
        }
        //two kinds in one lane only run as long as both come in the right measure
        if(trouble == null && !combine(choice, 0)) trouble = "wants " + want.toString(" and ", i -> i.name) + " mixed on one belt";
        Seq<BuildPlan> feeds = in.map(q -> q.at);
        if(in.size > 0 && trouble == null){
            EconFlow f = alone(feeds, feeds);
            if(f.jams().size > base.jams().size) trouble = "jams when fed";
            for(EconFlow.Node n : f.nodes) if(trouble == null && lacks(n) != 0) trouble = n.block.name + " gets no " + EconFlow.names(lacks(n));
        }

        //where the products leave
        EconFlow full = alone(feeds, feeds);
        for(Item i : EconFlow.items()){
            if(rate.item[i.id] <= 0.5f || lack[i.id] > 0) continue;
            Port best = null;
            for(int x = -1; x <= w; x++) for(int y = -1; y <= h; y++){
                if(taken[x + pad][y + pad] || feeds.contains(at(x, y))) continue;
                for(int d = 0; d < 4; d++){
                    //something of the blueprint behind or beside, the way on is free
                    BuildPlan o = new BuildPlan(x, y, d, belt);
                    Seq<BuildPlan> more = new Seq<>(feeds);
                    more.add(o);
                    boolean touches = false;
                    for(int k = 0; k < 4; k++) if(k != d) touches |= base.at(x + Geometry.d4x(k), y + Geometry.d4y(k)) != null;
                    if(!touches || base.at(x + Geometry.d4x(d), y + Geometry.d4y(d)) != null) continue;
                    EconFlow f = alone(more, feeds);
                    EconFlow.Node b = f.at(x, y);
                    if(b.items != EconFlow.bit(i)) continue;
                    float share = reach(f, b, i);
                    if(best == null || share > best.share + 0.01f){
                        best = new Port(o, i, null, rate.item[i.id]);
                        best.share = share;
                    }
                }
            }
            //a belt along a whole side gathers from more machines than one that only starts there
            for(int side = 0; side < 4 && (best == null || best.share < 0.99f); side++) for(int way = -1; way <= 1; way += 2){
                boolean flat = side < 2;
                int len = flat ? w : h, off = side % 2 == 0 ? -1 : flat ? h : w, d = flat ? way > 0 ? 0 : 2 : way > 0 ? 1 : 3;
                Seq<BuildPlan> run = new Seq<>();
                for(int k = 0; k < len; k++){
                    int c = way > 0 ? k : len - 1 - k, x = flat ? c : off, y = flat ? off : c;
                    //it may only run where nothing is in the way, from the first machine that has something for it
                    if(taken[x + pad][y + pad] || feeds.contains(at(x, y))){
                        run.clear();
                        break;
                    }
                    run.add(new BuildPlan(x, y, d, belt));
                }
                if(run.isEmpty()) continue;
                Seq<BuildPlan> more = new Seq<>(feeds);
                more.addAll(run);
                EconFlow f = alone(more, feeds);
                while(run.any() && f.at(run.first().x, run.first().y).items == 0) run.remove(0);
                if(run.isEmpty() || run.contains(b -> f.at(b.x, b.y).items != EconFlow.bit(i))) continue;
                BuildPlan end = run.peek();
                float share = reach(f, f.at(end.x, end.y), i);
                if(best != null && share <= best.share + 0.05f) continue;
                //stop behind the last machine that adds something
                while(run.size > 1 && reach(f, f.at(run.get(run.size - 2).x, run.get(run.size - 2).y), i) >= share - 0.001f) run.pop();
                best = new Port(run.pop(), i, null, rate.item[i.id]);
                best.share = share;
                best.run.addAll(run);
            }
            if(best != null) out.add(best);
        }
    }

    /** Picks one port for each item so that no lane gets two kinds. */
    private boolean combine(Seq<Seq<Port>> choice, int k){
        if(k == choice.size) return true;
        for(Port q : choice.get(k)){
            boolean free = true;
            for(Port o : in) if(o.at.x == q.at.x && o.at.y == q.at.y || meet(o.lanes, q.lanes)) free = false;
            if(!free) continue;
            in.add(q);
            if(combine(choice, k + 1)) return true;
            in.pop();
        }
        return false;
    }

    private static boolean meet(IntSet a, IntSet b){
        var it = a.iterator();
        while(it.hasNext) if(b.contains(it.next())) return true;
        return false;
    }

    private void lanes(EconFlow f, long item, IntSet to){
        for(EconFlow.Node n : f.nodes){
            if((n.items & item) == 0) continue;
            int at = (n.x + pad + (n.y + pad) * (w + 2 * pad)) * 5;
            if(n.block instanceof Junction){
                //the lanes of a junction don't touch each other
                for(int j = 0; j < n.from.size; j++) if((n.fromItems.get(j) & item) != 0) to.add(at + 1 + Math.max(0, EconFlow.dir(n.from.get(j), n)));
            }else if(EconFlow.belt(n.block)) to.add(at);
        }
    }

    private float boost(EconFlow.Node n){
        return EconRate.boost(plans, new BuildPlan(n.x, n.y, n.rot, n.block));
    }

    private static arc.func.Boolf<BuildPlan> at(int x, int y){
        return p -> p.x == x && p.y == y;
    }

    private static boolean takes(EconFlow f, Block belt, int x, int y, int d, EconFlow.Node n, long item){
        return f.accepts(new EconFlow.Node(belt, x, y, d, null, null, true), n, item) != 0;
    }

    /** Which share of the makers of an item this belt can be reached from. */
    private float reach(EconFlow f, EconFlow.Node belt, Item i){
        ObjectSet<EconFlow.Node> seen = new ObjectSet<>();
        Seq<EconFlow.Node> open = Seq.with(belt);
        float got = 0, all = 0;
        for(int k = 0; k < open.size; k++){
            EconFlow.Node n = open.get(k);
            if(!seen.add(n)) continue;
            for(int j = 0; j < n.from.size; j++) if((n.fromItems.get(j) & EconFlow.bit(i)) != 0) open.add(n.from.get(j));
        }
        for(EconFlow.Node n : f.nodes){
            float r = EconRate.of(n.block, 1f, null, 0, false).item[i.id];
            if(r <= 0) continue;
            all += r;
            if(seen.contains(n)) got += r;
        }
        return all == 0 ? 0 : got / all;
    }

    @Override
    public String toString(){
        StringBuilder s = new StringBuilder(name).append(' ').append(w).append('x').append(h);
        if(atCore) s.append(" core");
        s.append(" in: ").append(in.toString("; ")).append(" out: ").append(out.toString("; "));
        Seq<String> l = new Seq<>();
        for(Item i : EconFlow.items()) if(lack[i.id] > 0) l.add(i.name + " " + Budget.amount(lack[i.id]));
        s.append(" lacks: ").append(l.toString(", "));
        l.clear();
        for(Liquid i : content.liquids()) if(rate.liquid[i.id] < -0.05f) l.add(i.name + " " + Budget.amount(-rate.liquid[i.id]));
        s.append(" thirst: ").append(l.toString(", ")).append(" power ").append((int)rate.power);
        if(digging.size > 0) s.append(" digs ").append(digging.values().toSeq().toString(" ", i -> i.name));
        if(trouble != null) s.append(" !! ").append(trouble);
        return s.toString();
    }
}
