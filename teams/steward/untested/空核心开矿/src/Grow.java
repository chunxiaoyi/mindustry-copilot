package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Gets rich from nothing: digs by hand, puts everything into the next drill that pays back soonest, and goes on until the
 * core is full or nothing is worth it. One step at a time, and always the one that is worth most from here on.
 */
public class Grow extends Algo{
    /** minutes ahead for which stock and income are reckoned up */
    static float ahead = 5f;
    static String policy = "";
    /** switched on by a word, whoever plays */
    private boolean forced;
    /** what it had the unit dig */
    private @Nullable Item hand;
    private double handSince;

    /** One step on the board or just built. */
    private static class Work{
        Dig.Step step;
        String key;
        double since, done;
        float before;
        /** seconds of proof still missing */
        int looks;
        float came;
    }

    private @Nullable Work now, saving;
    private final Seq<Work> fresh = new Seq<>();
    private final Seq<float[]> bad = new Seq<>();
    private int count;
    private double rest = -1;
    private String word = "";
    /** share of what is built with each item, over everything that can be built with what there is */
    private float[] need = {};
    private double needAt = -1e9;

    Grow(){
        super("grow", 10, "opens up ore from nothing, always the step that pays back soonest");
        ready = false;
    }

    @Override
    public void reset(){
        now = saving = null;
        fresh.clear();
        bad.clear();
        hand = null;
        rest = -1;
        need = new float[0];
        needAt = -1e9;
        word = "";
    }

    @Override
    public @Nullable String set(String words){
        String[] w = words.trim().split("\\s+");
        if(w[0].equals("on")){
            forced = true;
            if(w.length > 1) policy = w[1];
            return "grows whoever is here";
        }
        if(w[0].equals("off")){
            forced = false;
            return "grows only when it is alone";
        }
        return null;
    }

    @Override
    public @Nullable String line(){
        return word.isEmpty() ? null : word;
    }

    @Override
    public void stop(){
        drop();
        handOff();
        saving = null;
        word = "";
    }

    /** Takes back what is being built, down to the piece that is half up. */
    private void drop(){
        if(now == null) return;
        Auto.board.drop(now.key);
        Plan.retract(name, now.key);
        if(!player.dead() && player.unit().canBuild()) for(BuildPlan p : now.step.plans){
            if(!(world.build(p.x, p.y) instanceof ConstructBuild c) || c.current != p.block || c.team != player.team() || c.lastBuilder != player.unit()) continue;
            BuildPlan q = new BuildPlan(p.x, p.y);
            Plan.own(q, name + " tidies up");
            player.unit().addBuild(q, false);
        }
        now = null;
    }

    private void handOff(){
        if(hand != null && Pilot.digItem == hand){
            Pilot.digItem = null;
            if(!player.dead()) player.unit().mineTile = null;
        }
        hand = null;
    }

    // ---- one round ----

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        if(!forced && Role.now != Role.ALONE || core == null || state.rules.infiniteResources){
            if(now != null || hand != null) stop();
            return;
        }
        if(player.dead()) return;
        for(Board.Need n : board.needs.values()) if(!n.by.equals(name) && n.kind != Board.Kind.TELL && board.urgency(n) >= 80f){
            if(now != null) Auto.log(name, n + " is urgent", "steps aside");
            drop();
            word = "waits, " + n.what;
            return;
        }
        if(now != null && !tend(board, core)) return;
        proof();
        if(state.tick < rest) return;
        think(board, core);
    }

    static boolean stands(BuildPlan p){
        Building b = world.build(p.x, p.y);
        return b != null && b.block == p.block && b.team == player.team() && (!p.block.rotate || b.rotation == p.rotation);
    }

    private static boolean queued(BuildPlan p){
        for(BuildPlan q : player.unit().plans) if(!q.breaking && q.x == p.x && q.y == p.y && q.block == p.block) return true;
        return false;
    }

    /** @return whether there is time for the next one */
    private boolean tend(Board board, CoreBuild core){
        Work w = now;
        Seq<BuildPlan> open = w.step.plans.select(p -> !stands(p));
        if(open.isEmpty()){
            w.done = state.tick;
            fresh.add(w);
            board.drop(w.key);
            now = null;
            return true;
        }
        String no = null;
        for(BuildPlan p : open) if(no == null && !queued(p) && !(world.build(p.x, p.y) instanceof ConstructBuild c && c.current == p.block)) no = Plan.whyNot(p.block, p.x, p.y, p.rotation, null, name);
        Board.Need n = board.get(w.key);
        if(no == null && state.tick - w.since > 60 * (20 + 3 * w.step.hands)) no = "it takes too long";
        if(no == null && (n == null || n.taken == null) && state.tick - w.since > 60 * 4) no = "nobody takes it up";
        if(no != null){
            Auto.log(name, w.step + ": " + no, "dropped it");
            if(!no.startsWith("nobody")) bad.add(new float[]{w.step.x, w.step.y, 2f});
            drop();
            return true;
        }
        post(board, w);
        dig(core, null);
        return false;
    }

    private void post(Board board, Work w){
        BuildPlan at = w.step.plans.peek();
        Board.Need n = board.post(name, w.key, Board.Kind.BUILD, at.x, at.y, 40, every * 6 + 60, w.step.toString());
        if(n.plans.isEmpty()) n.plans.set(w.step.plans);
        n.bid(Book.flow(w.step.item, w.step.gain));
        n.seconds = w.step.hands;
    }

    /** Whether what was promised comes. */
    private void proof(){
        if(fresh.isEmpty()) return;
        Dig.Net net = null;
        for(Work w : fresh.copy()){
            float age = (float)(state.tick - w.done) / 60f;
            if(age < w.step.seconds + 5 || w.looks > 0 && (state.tick - w.since) < 60) continue;
            if(net == null) net = new Dig.Net(name);
            float g = 0;
            for(BuildPlan p : w.step.plans) if(p.block instanceof Drill d && world.build(p.x, p.y) instanceof Drill.DrillBuild b && b.block == d && net.pipes.values().toSeq().contains(q -> q.drills.contains(f -> f.build == b))) if(b.items.total() < d.itemCapacity) g += Dig.perMinute(d, w.step.item, b.dominantItems);
            w.came += Math.min(g, w.step.gain * 2f);
            w.looks++;
            w.since = state.tick;
            if(age < w.step.seconds + 20) continue;
            float came = w.came / w.looks;
            fresh.remove(w);
            if(came < w.step.gain * 0.5f){
                Auto.log(name, w.step + " brings only " + Math.round(came) + " a minute", "won't dig there again");
                bad.add(new float[]{w.step.x, w.step.y, 6f});
            }
        }
    }

    // ---- what is worth how much ----

    /** What the things that can be built now, or soon, are made of. Every block counts the same, a wall as much as a reactor. */
    private void needs(CoreBuild core){
        if(need.length == content.items().size && state.tick - needAt < 1800) return;
        needAt = state.tick;
        need = new float[content.items().size];
        Bits got = new Bits();
        for(Item i : content.items()) if(core.items.get(i) > 0 || Dig.wanted(i) && indexer.hasOre(i) && (byHand(i) || Dig.drills(i, k -> core.items.get(k)).any())) got.set(i.id);
        float sum = 0;
        for(Block b : content.blocks()){
            if(b.requirements.length == 0 || Plan.available(b) != null || Structs.contains(b.requirements, s -> !got.get(s.item.id))) continue;
            float all = 0;
            for(ItemStack s : b.requirements) all += s.amount * Book.base(s.item);
            for(ItemStack s : b.requirements) need[s.item.id] += s.amount * Book.base(s.item) / all;
            sum++;
        }
        for(int i = 0; i < need.length; i++) need[i] /= Math.max(1f, sum);
    }

    private static boolean byHand(Item i){
        return player.unit().type.mineFloor && player.unit().canMine(i) && indexer.hasOre(i);
    }

    /** per minute, digging by hand */
    private float hands(Item i, CoreBuild core){
        UnitType t = player.unit().type;
        Tile o = indexer.findClosestOre(core.x, core.y, i);
        if(o == null) return 0f;
        Miners.Vein v = new Miners.Vein();
        v.item = i;
        v.dst = Math.max(0, core.dst(o) - t.mineRange * 0.6f);
        return Miners.rate(t, v);
    }

    /** income by drills, a minute */
    private float[] flows(Dig.Net net){
        float[] f = new float[content.items().size];
        for(Dig.Pipe p : net.pipes.values()) for(Flow.Node n : p.drills){
            Item i = Flow.digs((Drill)n.block, n.x, n.y);
            if(i != null) f[i.id] += Dig.Net.rate((Drill)n.block, n);
        }
        return f;
    }

    private void think(Board board, CoreBuild core){
        double DBG = state.tick; Dig.DBG = new StringBuilder();
        needs(core);
        Dig.Net net = new Dig.Net(name);
        net.bad.addAll(bad);
        for(Item i : content.items()) if(byHand(i) && Dig.wanted(i)) reserve(net, i);
        int n = content.items().size, cap = core.storageCapacity;
        float[] flow = flows(net), byHand = new float[n], will = new float[n], u = new float[n];
        for(Item i : content.items()) if(need[i.id] > 0 && byHand(i) && Dig.wanted(i)) byHand[i.id] = hands(i, core);
        for(int i = 0; i < n; i++) will[i] = core.items.get(i) + flow[i] * ahead;
        //our own unit goes where it is needed most, so its minutes level out what the drills don't
        for(int k = 0; k < 20; k++){
            int best = -1;
            for(int i = 0; i < n; i++) if(byHand[i] > 0 && will[i] < cap && (best < 0 || need[i] / (will[i] + 1) > need[best] / (will[best] + 1))) best = i;
            if(best >= 0) will[best] += byHand[best] * ahead / 20f;
        }
        float k0 = cap * 0.02f;
        for(int i = 0; i < n; i++) u[i] = will[i] >= cap ? need[i] / cap * 0.05f : need[i] / (will[i] + k0);

        Seq<Dig.Step> all = new Seq<>();
        for(Item i : content.items()) if(need[i.id] > 0 && core.items.get(i) < cap * 0.97f && Dig.wanted(i)) all.addAll(Dig.steps(net, i, k -> purse(board, core, k), true));
        Dig.Step best = null;
        float low = Float.MAX_VALUE, wait = 0;
        float[] have = new float[n];
        for(Item i : content.items()) have[i.id] = purse(board, core, i);
        boolean roll = policy.startsWith("roll");
        float horizon = roll ? Float.parseFloat(policy.substring(4)) : 0, beta = policy.startsWith("pm") ? Float.parseFloat(policy.substring(2)) : 0;
        Seq<Dig.Step> good = new Seq<>();
        for(Dig.Step s : all){
            float w = wait(have, s, flow, byHand), back = back(s, u, byHand, beta);
            if(back(s, u, byHand, 0) > Book.horizon) continue;
            good.add(s);
            if(!roll && w + back < low){
                low = w + back;
                best = s;
                wait = w;
            }
        }
        if(roll){
            for(Dig.Step s : good){
                float v = -play(s, good, have, flow, byHand, u, horizon, cap);
                if(v < low){
                    low = v;
                    best = s;
                    wait = wait(have, s, flow, byHand);
                }
            }
        }
        if(best == null){
            saving = null;
            rest = state.tick + 300;
            StringBuilder dd = Dig.DBG; for(Dig.Pipe q : net.pipes.values()) if(q.next == null) dd.append(q.n + " load " + q.load + " room " + q.room + " ours " + q.ours + " items " + Flow.names(q.n.items) + " deed " + Deed.why(q.n.build) + "; ");
            for(Dig.Pipe q : net.pipes.values()) if(!q.ours && (q.next == null || q.next.ours)) dd.append("NOT " + q.n + " " + Deed.why(q.n.build) + " by " + Deed.by(q.n.build) + " from " + q.n.from + " " + Flow.names(q.n.items));
            Auto.log("dbg", "none of " + all.size + " edges " + net.edges + "/" + net.most + " " + dd, "took " + (int)(state.tick - DBG));
            word = "nothing more to open up that would pay";
            dig(core, u);
            return;
        }
        if(wait > 0.001f){
            word = "saves up for " + best;
            Item lack = null;
            for(ItemStack q : best.cost) if(purse(board, core, q.item) < q.amount && byHand[q.item.id] > 0) lack = q.item;
            aim(core, lack);
            rest = state.tick + Mathf.clamp(wait * 3600f, 10, 120);
            Auto.log("dbg", "wait " + wait * 60 + " for " + best + " cost " + best.cost, "took " + (int)(state.tick - DBG) + " stock " + core.items.get(Items.copper) + "," + core.items.get(Items.lead) + " hand " + hand);
            return;
        }
        Work w = now = new Work();
        w.step = best;
        w.key = name + ":" + ++count;
        w.since = state.tick;
        word = best.toString();
        post(board, w);
        dig(core, u);
        Auto.log(name, (int)(state.tick - DBG) + "ticks stock " + core.items.get(Items.copper) + "," + core.items.get(Items.lead) + " " + all.size + " ways, back in " + Strings.autoFixed(low * 60, 2) + " s", best.toString());
    }

    private int purse(Board board, CoreBuild core, Item i){
        return board.led() ? Book.free(i) : core.items.get(i);
    }

    /** Minutes until it has brought in what it took. */
    private static float back(Dig.Step s, float[] u, float[] byHand, float beta){
        float g = s.gain * u[s.item.id] * (s.item == Items.copper ? 1 + beta : 1), c = 0, most = 0;
        for(ItemStack q : s.cost) c += q.amount * u[q.item.id];
        for(int i = 0; i < u.length; i++) most = Math.max(most, byHand[i] * u[i]);
        c += s.hands / 60f * most + s.edge * 15f * u[Items.copper.id];
        return c / Math.max(1e-9f, g) + s.seconds / 60f;
    }

    /** Minutes until it can be paid, with our own unit digging what is short. */
    private static float wait(float[] have, Dig.Step s, float[] flow, float[] byHand){
        float t = 0;
        for(int k = 0; k < 5; k++){
            float miss = 0, help = 1;
            for(ItemStack q : s.cost){
                int i = q.item.id;
                float m = q.amount - have[i];
                if(m - flow[i] * t <= 0) continue;
                if(byHand[i] <= 0){
                    if(flow[i] <= 0) return 1000f;
                    miss = Math.max(miss, m / flow[i]);
                    continue;
                }
                miss += m / byHand[i];
                help += flow[i] / byHand[i];
            }
            float next = miss / help;
            if(next <= t + 0.0001f) break;
            t = next;
        }
        return t;
    }

    /** What lies in the core in the end when this comes first and then whatever pays back soonest. */
    private float play(Dig.Step first, Seq<Dig.Step> all, float[] have, float[] flow, float[] byHand, float[] u, float horizon, int cap){
        float[] s = have.clone(), f = flow.clone();
        Seq<Dig.Step> left = new Seq<>(all);
        float t = 0;
        Dig.Step next = first;
        while(next != null){
            float w = wait(s, next, f, byHand);
            if(t + w > horizon) break;
            t += w + next.hands / 60f;
            //what the unit dug in that time is what was short
            for(int i = 0; i < s.length; i++) s[i] += f[i] * (w + next.hands / 60f);
            for(ItemStack q : next.cost) s[q.item.id] = Math.max(0, s[q.item.id] - q.amount);
            f[next.item.id] += next.gain;
            s[next.item.id] -= next.gain * Math.max(0, next.seconds - next.hands) / 60f;
            Dig.Step n = next;
            left.removeAll(o -> o == n || o.item == n.item && Math.abs(o.x - n.x) + Math.abs(o.y - n.y) < 14);
            next = null;
            float low = Float.MAX_VALUE;
            for(Dig.Step o : left){
                float v = wait(s, o, f, byHand) + back(o, u, byHand, 0);
                if(v < low){
                    low = v;
                    next = o;
                }
            }
            Slice.breathe();
        }
        float v = 0, hand = 0, rest = Math.max(0, horizon - t);
        for(int i = 0; i < s.length; i++){
            hand = Math.max(hand, byHand[i] * u[i]);
            v += u[i] * (s[i] + f[i] * rest);
        }
        return v + hand * rest;
    }

    /** One tile of each kind stays free for our own unit: that is worth more than a drill there. */
    private void reserve(Dig.Net net, Item i){
        Tile best = null;
        float low = Float.MAX_VALUE;
        int r = (int)((mineTransferRange + player.unit().type.mineRange * 0.6f) / 8f);
        CoreBuild c = net.core;
        for(int x = Math.max(1, c.tile.x - r); x <= Math.min(world.width() - 2, c.tile.x + r); x++) for(int y = Math.max(1, c.tile.y - r); y <= Math.min(world.height() - 2, c.tile.y + r); y++){
            Tile t = world.rawTile(x, y);
            if(t.drop() != i || t.block() != Blocks.air || t.build != null) continue;
            float d = Mathf.dst(x, y, c.tile.x, c.tile.y);
            if(d > r) continue;
            int near = 0;
            for(int a = -1; a <= 1; a++) for(int b = -1; b <= 1; b++) if(world.rawTile(x + a, y + b).drop() == i && world.rawTile(x + a, y + b).build == null) near++;
            float v = near * 10 + d;
            if(v < low){
                low = v;
                best = t;
            }
        }
        if(best != null) net.kept.add(best.x + best.y * world.width());
    }

    // ---- by hand ----

    private void dig(CoreBuild core, @Nullable float[] u){
        if(u == null) return;
        Item best = null;
        float top = 0;
        for(Item i : content.items()){
            if(u[i.id] <= 0 || !byHand(i) || !Dig.wanted(i) || core.items.get(i) >= core.storageCapacity) continue;
            float v = u[i.id] * hands(i, core) * (i == hand ? 1.2f : 1f);
            if(v > top){
                top = v;
                best = i;
            }
        }
        aim(core, best);
    }

    private void aim(CoreBuild core, @Nullable Item i){
        //somebody at the keyboard told it to dig something: that goes first
        if(Pilot.digItem != null && Pilot.digItem != hand) return;
        if(i == null && hand == null || i != null && i == hand && Pilot.digItem == i) return;
        if(i == null){
            handOff();
            return;
        }
        hand = i;
        handSince = state.tick;
        Pilot.digItem = i;
        Pilot.digTile = null;
    }
}
