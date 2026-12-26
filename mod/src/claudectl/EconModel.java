package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.production.*;

import static mindustry.Vars.*;

/**
 * The factory as a table of lines and machines that settles by itself: every machine runs as fast as its scarcest input and its fullest output allow.
 * "What if" is asked by adding machines to a copy of the part they touch and settling that again.
 */
public class EconModel{
    static final class Pool{
        final Item item;
        /** a minute: what the core takes from here at most, what it gives through unloaders at most, what turrets and others take unseen */
        float cap, outof, over;
        boolean fromCore;
        float supply, demand, give, take;
        /** share of the wish that is met, share of the supply that gets away */
        float met = 1, away = 1;
        @Nullable EconBooks.Line line;
        /** lines and machines that touch each other in any way have the same number */
        int group = -1;

        Pool(Item item){
            this.item = item;
        }
    }

    static final class Unit{
        /** where the inputs come from and the outputs go, null when nothing brings or takes it */
        final Seq<Pool> in = new Seq<>(false, 2), out = new Seq<>(false, 2);
        final FloatSeq eats = new FloatSeq(false, 2), makes = new FloatSeq(false, 2);
        /** share of full speed that power, liquids and switches leave */
        float able = 1;
        /** what the table can't explain: measured speed by settled speed */
        float odd = 1;
        /** runs like this whatever the table says */
        float fixed = -1;
        float run;
        @Nullable EconBooks.Mach mach;
        int group = -1;
    }

    final Seq<Pool> pools = new Seq<>();
    final Seq<Unit> units = new Seq<>();
    final float[] core = new float[content.items().size];
    /** items the core can give out for a while */
    long stocked;

    /** Builds the table a slice at a time. */
    static final class Draft{
        final EconModel m = new EconModel();
        private final EconBooks b;
        private final ObjectMap<EconBooks.Mach, Unit> by = new ObjectMap<>();
        private final ObjectMap<EconBooks.Mach, ObjectSet<Item>> tied = new ObjectMap<>();
        private int stage, at;

        /** @param least below this many the core counts as having none of an item */
        Draft(EconBooks b, int least){
            this.b = b;
            Building core = player.team().core();
            for(Item i : content.items()) if(core.items.get(i) > least) m.stocked |= EconFlow.bit(i);
        }

        boolean step(long until){
            if(stage == 0){
                for(; at < b.lines.size; at++){
                    if((at & 7) == 7 && System.nanoTime() > until) return false;
                    line(b.lines.get(at));
                }
                stage = 1;
                return false;
            }
            if(stage == 1){
                for(var e : by) unit(e.key, e.value);
                m.groups();
                stage = 2;
                return false;
            }
            if(stage == 2){
                if(!m.settle(until)) return false;
                m.odds();
                stage = 3;
                return false;
            }
            return m.settle(until);
        }

        private void line(EconBooks.Line l){
            Pool p = new Pool(l.item);
            p.line = l;
            p.cap = l.cap();
            p.over = l.over;
            p.fromCore = l.outof.any();
            p.outof = p.fromCore ? l.outof.sumf(n -> EconBooks.carries(n.block)) : 0;
            m.pools.add(p);
            for(EconBooks.Mach k : l.makers){
                Unit u = by.get(k, Unit::new);
                u.mach = k;
                u.out.add(p);
                u.makes.add(k.full.item[l.item.id]);
            }
            for(EconBooks.Mach k : l.eaters) if(k.full.item[l.item.id] < 0){
                Unit u = by.get(k, Unit::new);
                u.mach = k;
                u.in.add(p);
                u.eats.add(-k.full.item[l.item.id]);
                tied.get(k, ObjectSet::new).add(l.item);
            }
        }

        private void unit(EconBooks.Mach k, Unit u){
            //a client only guesses what drills do: size, ore and wires say what they can, the lines say what they may
            u.able = k.b.block.sync ? Math.max(0, 1f - k.lost[EconBooks.POWER] - k.lost[EconBooks.DRY] - k.lost[EconBooks.OFF]) : Math.max(0, 1f - k.lost[EconBooks.POWER]);
            boolean missing = false;
            for(Item i : content.items()) if(k.full.item[i.id] < 0 && !(tied.containsKey(k) && tied.get(k).contains(i))) missing = true;
            //somebody carries it there by hand, or it doesn't run at all
            if(missing) u.fixed = k.work;
            m.units.add(u);
        }
    }

    /** @param least below this many the core counts as having none of an item */
    static EconModel of(EconBooks b, int least){
        Draft d = new Draft(b, least);
        while(!d.step(Long.MAX_VALUE));
        return d.m;
    }

    /** The first ones at a belt eat, the last ones starve: only a whole group tells what the table can't explain. */
    private void odds(){
        ObjectIntMap<Pool> index = new ObjectIntMap<>();
        for(int i = 0; i < pools.size; i++) index.put(pools.get(i), i);
        ObjectMap<String, Seq<Unit>> groups = new ObjectMap<>();
        for(Unit u : units){
            Slice.breathe();
            if(u.fixed >= 0 || u.mach.n < EconBooks.enough || !u.mach.b.block.sync) continue;
            StringBuilder k = new StringBuilder(u.mach.b.block.name);
            for(Pool p : u.in) k.append(' ').append(index.get(p));
            for(Pool p : u.out) k.append('>').append(index.get(p));
            groups.get(k.toString(), Seq::new).add(u);
        }
        for(Seq<Unit> g : groups.values()){
            Slice.breathe();
            float work = g.sumf(u -> u.mach.work), run = g.sumf(u -> u.run);
            //it runs though the table says it can't
            if(run < 0.02f * g.size) for(Unit u : g) u.fixed = u.mach.work > 0.1f ? u.mach.work : -1;
            //a maker that waits while everybody after it has enough is no riddle
            else if(!g.first().out.isEmpty() && !g.first().out.contains(p -> p.line.eaters.isEmpty() || p.line.takes < p.line.wants * 0.85f)) continue;
            else for(Unit u : g) u.odd = Math.min(1f, work / run);
        }
    }

    /** Numbers what hangs together. */
    private void groups(){
        int next = 0;
        ObjectMap<Pool, Seq<Unit>> at = new ObjectMap<>();
        for(Unit u : units){
            for(Pool p : u.in) at.get(p, Seq::new).add(u);
            for(Pool p : u.out) at.get(p, Seq::new).add(u);
        }
        Seq<Pool> open = new Seq<>();
        for(Pool first : pools) if(first.group < 0){
            first.group = next;
            open.add(first);
            while(open.any()){
                Slice.breathe();
                Seq<Unit> l = at.get(open.pop());
                if(l != null) for(Unit u : l) if(u.group < 0){
                    u.group = next;
                    for(Pool p : u.in) if(p.group < 0){
                        p.group = next;
                        open.add(p);
                    }
                    for(Pool p : u.out) if(p.group < 0){
                        p.group = next;
                        open.add(p);
                    }
                }
            }
            next++;
        }
    }

    /** A copy of the groups that change, all it takes to ask "what if": the rest stays as it is and only counts in the core's numbers. Null copies everything. */
    EconModel part(@Nullable IntSet touched){
        EconModel m = new EconModel();
        m.rest = core.clone();
        ObjectMap<Pool, Pool> to = new ObjectMap<>();
        for(Pool p : pools) if(touched == null || touched.contains(p.group)){
            Pool q = new Pool(p.item);
            q.cap = p.cap;
            q.over = p.over;
            q.outof = p.outof;
            q.fromCore = p.fromCore;
            q.line = p.line;
            q.group = p.group;
            to.put(p, q);
            m.pools.add(q);
            m.rest[p.item.id] -= net(p);
        }
        for(Unit u : units) if(touched == null || touched.contains(u.group)){
            Unit v = new Unit();
            v.able = u.able;
            v.odd = u.odd;
            v.fixed = u.fixed;
            v.mach = u.mach;
            v.group = u.group;
            for(Pool p : u.in) v.in.add(to.get(p));
            for(Pool p : u.out) v.out.add(to.get(p));
            v.eats.addAll(u.eats);
            v.makes.addAll(u.makes);
            m.units.add(v);
        }
        m.stocked = stocked;
        return m;
    }

    /** What the core gets out of a line a minute, less than nothing when it feeds it. */
    private static float net(Pool p){
        float left = p.give - p.take;
        return left > 0 ? Math.min(p.cap, Math.max(0, left - p.over)) : p.fromCore ? Math.max(-p.outof, left) : 0;
    }

    /** what the core gets from groups that aren't in here */
    private @Nullable float[] rest;
    private int round;

    @Nullable Pool pool(EconBooks.Line l){
        return pools.find(p -> p.line == l);
    }

    void settle(){
        round = 0;
        settle(Long.MAX_VALUE);
    }

    /** @return false when it has to go on next time */
    private boolean settle(long until){
        if(round == 0) for(Pool p : pools) p.met = p.away = 1;
        for(int k = 0; round < 24; round++, k++){
            if(k > 0 && System.nanoTime() > until) return false;
            Slice.breathe();
            for(Pool p : pools) p.supply = p.demand = p.give = p.take = 0;
            for(Unit u : units){
                float in = 1, away = 1;
                for(Pool p : u.in) in = Math.min(in, p.met);
                for(Pool p : u.out) away = Math.min(away, p.away);
                u.run = u.fixed >= 0 ? u.fixed : Math.min(in, away) * u.able * u.odd;
                float can = u.fixed >= 0 ? u.fixed : u.able * u.odd;
                for(int i = 0; i < u.out.size; i++){
                    //what it could give if this one output were free
                    float others = 1;
                    for(Pool p : u.out) if(p != u.out.get(i)) others = Math.min(others, p.away);
                    u.out.get(i).supply += u.makes.get(i) * (u.fixed >= 0 ? can : can * Math.min(in, others));
                    u.out.get(i).give += u.makes.get(i) * u.run;
                }
                for(int i = 0; i < u.in.size; i++){
                    float others = away;
                    for(Pool p : u.in) if(p != u.in.get(i)) others = Math.min(others, p.met);
                    u.in.get(i).demand += u.eats.get(i) * (u.fixed >= 0 ? can : can * others);
                    u.in.get(i).take += u.eats.get(i) * u.run;
                }
            }
            for(Pool p : pools){
                float s = p.supply + (p.fromCore && (stocked & EconFlow.bit(p.item)) != 0 ? p.outof : 0);
                float met = p.demand <= 0.01f ? 1 : Math.min(1, s / p.demand);
                float use = Math.min(p.demand, s) + p.cap;
                float away = p.supply <= 0.01f || p.line != null && p.line.ammo ? 1 : Math.min(1, use / p.supply);
                //half steps, or two that wait for each other swing for good
                p.met += (met - p.met) * 0.7f;
                p.away += (away - p.away) * 0.7f;
            }
        }
        round = 0;
        if(rest == null) java.util.Arrays.fill(core, 0);
        else System.arraycopy(rest, 0, core, 0, core.length);
        for(Pool p : pools) core[p.item.id] += net(p);
        return true;
    }
}
