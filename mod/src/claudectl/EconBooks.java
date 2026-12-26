package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** The books of our side: what every machine could do and really does, and which belts tie them together. Looks a little at a time. */
public class EconBooks{
    /** why a machine doesn't run at full speed */
    static final int FULL = 0, POWER = 1, DRY = 2, HUNGRY = 3, OFF = 4;
    static final String[] whys = {"output full", "power", "liquid", "input", "switched off"};
    /** samples it takes until the averages are worth something, and over how many they run */
    static final int enough = 15, window = 60;

    static final class Mach{
        final Building b;
        /** at full speed with the overdrive and water of now */
        EconRate full;
        /** share of full speed it really ran at, and shares lost by reason */
        float work;
        final float[] lost = new float[5];
        float scale;
        int n, round;
        boolean wet;
        /** what was missing last */
        @Nullable Item item;
        @Nullable Liquid liquid;

        Mach(Building b){
            this.b = b;
        }

        /** The reason that costs most, -1 when it runs. */
        int why(){
            int best = -1;
            for(int i = 0; i < lost.length; i++) if(lost[i] > 0.05f && (best < 0 || lost[i] > lost[best])) best = i;
            return best;
        }
    }

    /** All machines and belts between which one kind of item moves. The core cuts it: what goes in and what comes out are two lines. */
    static final class Line{
        final Item item;
        final Seq<EconFlow.Node> nodes = new Seq<>(false);
        final Seq<Mach> makers = new Seq<>(false), eaters = new Seq<>(false);
        /** ends that push into the core, and unloaders that take from it */
        final Seq<EconFlow.Node> into = new Seq<>(false), outof = new Seq<>(false);
        /** other kinds share its belts */
        boolean mixed, ammo;
        /** items a minute: what the makers could give, give, what the eaters could take, take */
        float could, gives, wants, takes;
        /** a minute that is stuck before one mouth while another one has room */
        float over;

        Line(Item item){
            this.item = item;
        }

        /** What its mouths can swallow in a minute. */
        float cap(){
            return into.sumf(n -> carries(n.block));
        }

        /** What it brings to the core at full speed. */
        float brings(){
            return ProductionLedger.incoming(could,wants,over,cap());
        }

        /** Estimated from the machines' sampled work, not a core counter. */
        float observed(){
            return ProductionLedger.incoming(gives,takes,over,cap());
        }

        @Override
        public String toString(){
            return item.name + " line of " + nodes.size + (mixed ? " mixed" : "") + ", " + makers.size + " makers " + Budget.amount(gives) + "/" + Budget.amount(could) + ", " + eaters.size + " eaters " + Budget.amount(takes) + "/" + Budget.amount(wants)
                + (into.any() ? ", core gets up to " + Budget.amount(brings()) + " through " + into.size : "") + (outof.any() ? ", from the core through " + outof.size : "") + (ammo ? ", feeds turrets" : "");
        }
    }

    final IntMap<Mach> machs = new IntMap<>();
    /** the last whole picture */
    @Nullable EconFlow flow;
    Seq<Line> lines = new Seq<>();
    /** over everything, items a minute, liquids and power a second: what could be made, is made, could be eaten, is eaten */
    float[] could = new float[0], made, wanted, eaten, lcould, lmade, lwanted, leaten;
    float power, powerCould, powerWanted, powerUsed;
    /** tick of the last whole picture */
    double seen = -1;

    private Seq<Building> todo = new Seq<>();
    private int at, round;
    private double began = -1e9;

    private EconFlow next;
    private Seq<Line> drawn;
    private int stage, item;
    private int[] root;
    /** how far the lines of one item are drawn */
    private int part, node;
    private boolean any;
    private IntMap<Line> by;

    void reset(){
        machs.clear();
        flow = next = null;
        lines = new Seq<>();
        seen = -1;
        todo.clear();
        at = round = stage = 0;
        began = -1e9;
        could = new float[0];
    }

    // ---- what the machines do ----

    static boolean works(Building b){
        return Watch.works(b) || b.block instanceof PowerGenerator || b.block instanceof Pump;
    }

    /** One look at every machine each second, spread over the ticks in between. */
    void sample(long until){
        if(at >= todo.size){
            //never the same beat twice: drills hand out every 5 ticks, and a look each 60 would always meet them in the same state
            if(state.tick - began < 47 + round * 7 % 23) return;
            began = state.tick;
            if(++round % 30 == 0){
                IntSeq gone = new IntSeq();
                for(var e : machs) if(e.value.round < round - 2) gone.add(e.key);
                for(int i = 0; i < gone.size; i++) machs.remove(gone.items[i]);
            }
            todo.clear();
            for(Building b : player.team().data().buildings) if(works(b)) todo.add(b);
            at = 0;
        }
        for(; at < todo.size; at++){
            if((at & 15) == 15 && System.nanoTime() > until) return;
            Building b = todo.get(at);
            if(b.isValid()) look(b);
        }
    }

    private void look(Building b){
        Mach m = machs.get(b.id);
        if(m == null) machs.put(b.id, m = new Mach(b));
        m.round = round;
        boolean wet = b instanceof Drill.DrillBuild d && EconRate.wet(d);
        if(m.full == null || m.scale != b.timeScale() || m.wet != wet || b instanceof UnitFactory.UnitFactoryBuild || b instanceof PowerGenerator.GeneratorBuild && !(b.block instanceof ConsumeGenerator)){
            m.scale = b.timeScale();
            m.wet = wet;
            m.full = EconRate.of(b);
        }
        float speed;
        int why = -1;
        if(b instanceof Drill.DrillBuild d){
            float full = d.dominantItem == null ? 0 : m.full.item[d.dominantItem.id];
            speed = full <= 0 ? 0 : Math.min(1f, d.lastDrillSpeed * 3600f * b.timeScale() / full);
        }else if(b instanceof PowerGenerator.GeneratorBuild g && b.block instanceof ConsumeGenerator) speed = Math.min(1f, g.productionEfficiency);
        else speed = b.enabled && b.shouldConsume() ? Math.min(1f, b.efficiency) : 0f;
        if(speed < 0.95f){
            if(!b.enabled) why = OFF;
            else if(b.shouldConsume()){
                float least = 1f;
                for(Consume c : b.block.nonOptionalConsumers){
                    float e = c.efficiency(b);
                    if(e >= least) continue;
                    least = e;
                    if(c instanceof ConsumePower) why = POWER;
                    else if(c instanceof ConsumeLiquid l){
                        why = DRY;
                        m.liquid = l.liquid;
                    }else if(c instanceof ConsumeLiquids l){
                        why = DRY;
                        for(LiquidStack s : l.liquids) if(b.liquids.get(s.liquid) < s.amount) m.liquid = s.liquid;
                    }else{
                        why = HUNGRY;
                        m.item = null;
                        if(c instanceof ConsumeItems i) for(ItemStack s : i.items) if(m.item == null && b.items.get(s.item) < s.amount) m.item = s.item;
                    }
                }
            }else why = FULL;
        }
        m.n = Math.min(m.n + 1, window);
        m.work += (speed - m.work) / m.n;
        for(int i = 0; i < m.lost.length; i++) m.lost[i] += ((i == why ? 1f - speed : 0f) - m.lost[i]) / m.n;
    }

    // ---- what the belts do ----

    static boolean core(EconFlow.Node n){
        return n.block instanceof CoreBlock || n.block instanceof StorageBlock && n.build instanceof StorageBlock.StorageBuild s && s.linkedCore != null;
    }

    /** Share of its nominal speed a full belt reaches when things are pushed onto it from the sides: they need a wider gap than the belt leaves (counted, EconBelt and EconSteady). */
    static final float packed = 0.93f;

    /** Items a minute one of these can move on. */
    static float carries(Block b){
        if(b instanceof Conveyor c) return c.displayedSpeed * 60f * packed;
        if(b instanceof BufferedItemBridge i) return i.displayedSpeed * 60f;
        if(b instanceof ItemBridge i) return i.transportTime > 0 ? 3600f / i.transportTime : 660f;
        if(b instanceof Unloader u) return 3600f / u.speed;
        if(b instanceof StackConveyor s) return s.speed * s.itemCapacity * 3600f;
        if(b instanceof Junction j) return j.displayedSpeed * 60f;
        return Float.POSITIVE_INFINITY;
    }

    /** Goes on with the next picture. @return true when a new one is ready */
    boolean look(long until){
        if(next == null){
            next = EconFlow.slowly(null, 0);
            stage = 0;
        }
        if(stage == 0){
            if(!next.step(until)) return false;
            stage = 1;
            item = 0;
            drawn = new Seq<>();
            for(int i = 0; i < next.nodes.size; i++) next.nodes.get(i).at = i;
            part = 0;
            root = new int[next.nodes.size];
            return false;
        }
        for(; item < content.items().size; item++){
            if(System.nanoTime() > until || !draw(content.item(item), until)) return false;
        }
        flow = next;
        next = null;
        by = null;
        root = null;
        lines = drawn;
        drawn = null;
        seen = state.tick;
        sum();
        return true;
    }

    private int find(int i){
        while(root[i] != i) i = root[i] = root[root[i]];
        return i;
    }

    /** @return false when it has to go on next time */
    private boolean draw(Item i, long until){
        long bit = EconFlow.bit(i);
        Seq<EconFlow.Node> all = next.nodes;
        if(part == 0){
            for(int k = 0; k < root.length; k++) root[k] = k;
            any = false;
            by = new IntMap<>();
            part = 1;
            node = 0;
        }
        if(part == 1){
            for(; node < all.size; node++){
                if((node & 255) == 255 && System.nanoTime() > until) return false;
                EconFlow.Node n = all.get(node);
                if(core(n)) continue;
                for(int j = 0; j < n.from.size; j++) if((n.fromItems.get(j) & bit) != 0 && !core(n.from.get(j))){
                    root[find(node)] = find(n.from.get(j).at);
                    any = true;
                }
                //an unloader takes from what stands beside it
                if(n.block instanceof Unloader && (n.items & bit) != 0) for(EconFlow.Node o : next.near(n)) if((o.holds & bit) != 0 && !core(o) && o.block.unloadable){
                    root[find(node)] = find(o.at);
                    any = true;
                }
            }
            part = 2;
            node = 0;
        }
        for(; node < all.size; node++){
            if((node & 255) == 255 && System.nanoTime() > until) return false;
            collect(i, bit, all.get(node), node);
        }
        for(Line l : by.values()){
            for(Mach m : l.makers){
                l.could += m.full.item[i.id];
                l.gives += m.full.item[i.id] * m.work;
            }
            for(Mach m : l.eaters){
                float r = -Math.min(0, m.full.item[i.id]);
                for(var e : m.full.either) if((e.key & bit) != 0) r -= e.value;
                l.wants += r;
                l.takes += r * m.work;
            }
            if(l.into.size > 1 && l.into.size <= 16) l.over = over(l, bit);
            drawn.add(l);
        }
        part = 0;
        return true;
    }

    private void collect(Item i, long bit, EconFlow.Node n, int k){
        if(core(n)){
            for(int j = 0; j < n.from.size; j++) if((n.fromItems.get(j) & bit) != 0 && !core(n.from.get(j))) line(by, i, n.from.get(j).at).into.add(n.from.get(j));
            return;
        }
        boolean moves = EconFlow.carrier(n.block) || n.block instanceof Unloader || n.block instanceof StorageBlock;
        if(moves ? (n.items & bit) == 0 && (n.holds & bit) == 0 : !any) return;
        if(moves){
            Line l = line(by, i, k);
            l.nodes.add(n);
            if(EconFlow.belt(n.block) && n.items != bit) l.mixed = true;
            if(n.block instanceof Unloader && next.near(n).contains(o -> core(o) && (o.holds & bit) != 0)) l.outof.add(n);
            return;
        }
        Mach m = n.build == null ? null : machs.get(n.build.id);
        if(m == null || m.full == null){
            if(n.block instanceof ItemTurret && (EconFlow.gets(n) & bit) != 0) line(by, i, k).ammo = true;
            return;
        }
        float r = m.full.item[i.id];
        if(r > 0) line(by, i, k).makers.add(m);
        boolean gets = (EconFlow.gets(n) & bit) != 0;
        if(gets && (r < 0 || m.full.either.size > 0)) line(by, i, k).eaters.add(m);
    }

    /** Drills that stand between two belts make one line of them, but each belt still only takes its own share. */
    private float over(Line l, long bit){
        ObjectIntMap<EconFlow.Node> ends = new ObjectIntMap<>();
        for(int k = 0; k < l.into.size; k++){
            Seq<EconFlow.Node> open = Seq.with(l.into.get(k));
            ends.put(open.first(), ends.get(open.first(), 0) | 1 << k);
            for(int q = 0; q < open.size; q++){
                EconFlow.Node n = open.get(q);
                for(int j = 0; j < n.from.size; j++){
                    EconFlow.Node o = n.from.get(j);
                    if((n.fromItems.get(j) & bit) == 0 || core(o) || (ends.get(o, 0) & 1 << k) != 0) continue;
                    ends.put(o, ends.get(o, 0) | 1 << k);
                    open.add(o);
                }
            }
        }
        float[] only = new float[l.into.size];
        for(Mach m : l.makers){
            EconFlow.Node n = next.at(m.b.tile.x, m.b.tile.y);
            int e = n == null ? 0 : ends.get(n, 0);
            if(e != 0 && (e & e - 1) == 0) only[Integer.numberOfTrailingZeros(e)] += m.full.item[l.item.id] * m.work;
        }
        float r = 0;
        for(int k = 0; k < only.length; k++) r += Math.max(0, only[k] - carries(l.into.get(k).block));
        return r;
    }

    private Line line(IntMap<Line> by, Item i, int k){
        int r = find(k);
        Line l = by.get(r);
        if(l == null) by.put(r, l = new Line(i));
        return l;
    }

    private void sum(){
        int n = content.items().size, q = content.liquids().size;
        could = new float[n];
        made = new float[n];
        wanted = new float[n];
        eaten = new float[n];
        lcould = new float[q];
        lmade = new float[q];
        lwanted = new float[q];
        leaten = new float[q];
        power = powerCould = powerWanted = powerUsed = 0;
        for(Mach m : machs.values()){
            if(m.full == null || !m.b.isValid()) continue;
            for(int i = 0; i < n; i++){
                float r = m.full.item[i];
                if(r > 0){
                    could[i] += r;
                    made[i] += r * m.work;
                }else if(r < 0){
                    wanted[i] -= r;
                    eaten[i] -= r * m.work;
                }
            }
            for(int i = 0; i < q; i++){
                float r = m.full.liquid[i];
                if(r > 0){
                    lcould[i] += r;
                    lmade[i] += r * m.work;
                }else if(r < 0){
                    lwanted[i] -= r;
                    leaten[i] -= r * m.work;
                }
            }
            if(m.full.power > 0){
                powerCould += m.full.power;
                power += m.full.power * m.work;
            }else powerWanted -= m.full.power;
        }
        ObjectSet<PowerGraph> graphs = new ObjectSet<>();
        for(Mach m : machs.values()) if(m.b.power != null && m.b.isValid() && graphs.add(m.b.power.graph)) powerUsed += Math.min(EconSite.made(m.b.power.graph), EconSite.made(m.b.power.graph) - EconSite.spare(m.b.power.graph));
    }

    /** What the core gets a minute at the speed of now, without what is taken out again. */
    float income(Item i){
        float r = 0;
        for(Line l : lines) if(l.item == i && l.into.any()) r += l.observed();
        return r;
    }

    /** One machine more of the same kind would do how much, for reports: "3 laser-drills". */
    static String times(float rate, Block k, Item i, int ores){
        float one = k instanceof Drill d ? EconRate.digs(d, i, ores, false) : Math.abs(EconRate.of(k, 1f, null, 0, false).item[i.id]);
        return one <= 0 ? "?" : Mathf.ceil(rate / one) + " " + k.name;
    }
}
