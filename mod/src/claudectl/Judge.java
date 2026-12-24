package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;

import static mindustry.Vars.*;

/**
 * Reads what everybody on the board wants to do and says who goes ahead. First everything that is spent already or
 * promised to a goal is taken off the account, then the rest is given out: what would come too late if it waited goes
 * first, after that whatever brings most for what it costs. What doesn't get in anybody's way always goes.
 */
class Judge{
    /** how far a better offer has to be ahead before a running one is told to stop */
    static final float lead = 10f;
    /** the plain way to compare with: deadlines and urgency only, no prices */
    static boolean plain;

    /** promises against what came of them, by who made them: 1 means they keep their word */
    static final ObjectFloatMap<String> trust = new ObjectFloatMap<>();

    static void round(Board board){
        Book.lookAtPower();
        Book.promised.clear();
        Book.kept.clear();
        ObjectIntMap<UnitType> free = new ObjectIntMap<>();
        for(Unit u : player.team().data().units) if(Herd.commandable(u) && Herd.free(u, "steward", 100)) free.increment(u.type);

        Seq<Board.Need> wait = new Seq<>();
        for(Board.Need n : board.all(null)){
            n.rank = rank(board, n);
            if(n.kind == Board.Kind.TELL || n.kind == Board.Kind.HOLD) continue;
            //what has begun can't be unspent, whoever comes later
            if(n.reflex || n.taken != null && n.go() && !stopped(n)){
                ItemSeq cost = cost(n);
                Book.promised.add(cost);
                Book.Grid g = n.power > 0 ? Book.grid(n.grid, n.x, n.y) : null;
                if(g != null) g.draw(n.power, n.seconds);
                int got = n.units > 0 ? take(free, n) : 0;
                if(!n.reflex) n.answer(Board.Say.GO, "", cost, got);
                continue;
            }
            wait.add(n);
        }

        for(Goal g : Goal.open.values()) if(!g.paused) for(ItemStack s : g.reserve) Book.kept.add(s.item, aside(g, s));

        wait.sort((a, b) -> before(board, a, b));
        for(Board.Need n : wait){
            Goal goal = n.goal == null ? null : Goal.open.get(n.goal);
            String no = n.goal != null && goal == null ? "the goal is gone" : goal != null && goal.paused ? "the goal waits" : n.worth == 0f && !plain ? "worth nothing now" : null;
            if(no != null){
                n.answer(Board.Say.STOP, no, null, 0);
                continue;
            }
            ItemSeq cost = cost(n);
            boolean pressing = board.urgency(n) >= 80f, ok = true;
            for(ItemStack s : cost){
                //the thing itself is paid from what was set aside for it
                int own = goal == null ? 0 : Math.min(aside(goal, s.item), s.amount);
                int have = pressing ? Book.left(s.item) : Book.free(s.item) + own;
                if(have >= s.amount) continue;
                if(no == null) no = "waits for " + (s.amount - have) + " " + s.item.name;
                if(!Book.comes(s.item, s.amount)) ok = false;
            }
            Book.Grid grid = n.power > 0 ? Book.grid(n.grid, n.x, n.y) : null;
            if(no == null && n.power > 0 && (grid == null || !grid.bears(n.power, Math.max(n.seconds, 60f)))) no = "waits for power";
            int got = no == null && n.units > 0 ? take(free, n) : 0;
            if(no == null && n.units > 0 && got == 0) no = "no unit is free for it";
            if(no == null){
                //all of it at once, or nothing
                Book.promised.add(cost);
                if(goal != null) for(ItemStack s : cost) Book.kept.remove(s.item, Math.min(Book.kept.get(s.item), Math.min(aside(goal, s.item), s.amount)));
                if(grid != null) grid.draw(n.power, n.seconds);
                n.answer(Board.Say.GO, "", cost, got);
                n.waits = -1;
            }else{
                n.answer(Board.Say.WAIT, no, null, 0);
                //saving up for one thing at a time: it has to be worth it, only material is short, and it comes within the horizon
                if(ok && no.startsWith("waits for ") && !no.equals("waits for power") && n.rank >= 50f && state.tick - n.waits < Book.horizon * 3600f) Book.kept.add(cost);
            }
        }
        //only now: half a round of answers must not count as an answer
        board.beat = state.tick;
    }

    private static boolean stopped(Board.Need n){
        if(n.goal == null) return false;
        Goal g = Goal.open.get(n.goal);
        return g == null || g.paused;
    }

    /** How much of what a goal needs has to lie there already, because it wouldn't come back in time. */
    private static int aside(Goal g, ItemStack s){
        float back = g.deadline < 0 ? 0f : Math.max(0f, (Ctl.digest.perMinute(s.item) - Ctl.digest.spentPerMinute(s.item)) * 0.5f * (float)(g.deadline - state.tick) / 3600f);
        return Math.max(0, s.amount - (int)back);
    }

    private static int aside(Goal g, Item i){
        int n = g.reserve.get(i);
        return n == 0 ? 0 : aside(g, new ItemStack(i, n));
    }

    /** Whether a is dealt with before b. */
    private static int before(Board board, Board.Need a, Board.Need b){
        boolean ua = board.urgency(a) >= 80f, ub = board.urgency(b) >= 80f;
        if(ua != ub) return ua ? -1 : 1;
        if(!ua){
            float sa = slack(a), sb = slack(b);
            if(sa != sb) return Float.compare(sa, sb);
        }
        return -Float.compare(standing(a), standing(b));
    }

    private static float slack(Board.Need n){
        Goal g = n.goal == null ? null : Goal.open.get(n.goal);
        return g == null ? Float.POSITIVE_INFINITY : g.slack(n.seconds * 60f);
    }

    /** Its rank, a little more for what runs already and for what has waited long. */
    private static float standing(Board.Need n){
        return n.rank + (n.say == Board.Say.GO ? lead : n.waits >= 0 ? Math.min(20f, (float)(state.tick - n.waits) / 1800f) : 0f);
    }

    static ItemSeq cost(Board.Need n){
        ItemSeq s = new ItemSeq();
        if(n.items != null) s.add(n.items);
        if(n.kind == Board.Kind.SUPPLY && n.item != null && n.amount > 0) s.add(n.item, n.amount);
        for(BuildPlan p : n.plans){
            if(p.breaking || p.block == null) continue;
            Building b = world.build(p.x, p.y);
            if(b != null && b.block == p.block) continue;
            float part = b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c && c.current == p.block ? 1f - c.progress : 1f;
            for(ItemStack i : p.block.requirements) s.add(i.item, Mathf.ceil(i.amount * state.rules.buildCostMultiplier * part));
        }
        return s;
    }

    private static int take(ObjectIntMap<UnitType> free, Board.Need n){
        int got = 0;
        for(UnitType t : content.units()){
            if(got >= n.units) break;
            if(n.unit != null && n.unit != t) continue;
            int have = Math.min(free.get(t), n.units - got);
            if(have <= 0) continue;
            free.increment(t, -have);
            got += have;
        }
        return got;
    }

    /** 50 when it brings just what it costs, 10 more for each doubling, up to 10 more or less by how urgent it is. A step stands where its goal stands. */
    static float rank(Board board, Board.Need n){
        float u = board.urgency(n);
        Goal g = n.goal == null ? null : Goal.open.get(n.goal);
        if(g != null) return Math.max(u, g.urgency);
        if(n.worth < 0f || plain) return u;
        float hands = 0f;
        for(BuildPlan p : n.plans) if(p.block != null) hands += p.block.buildTime / 60f;
        float cost = 1f + Book.value(cost(n)) + hands + Book.power(Math.max(0f, n.power));
        if(n.units > 0){
            UnitType t = n.unit != null ? n.unit : player.team().data().units.any() ? player.team().data().units.first().type : null;
            //holding a unit for the whole horizon costs a tenth of it
            if(t != null) cost += n.units * Book.value(t) * 0.1f * Mathf.clamp(n.seconds / 60f / Book.horizon, 0.02f, 1f);
        }
        float r = 50f + 10f * Mathf.log2(Math.max(0.001f, n.worth * trust.get(n.by, 1f)) / cost) + (u - 50f) / 5f;
        return Mathf.clamp(r, 1f, 99f);
    }

    /** What came of an offer that was accepted; from then on its poster is believed a little more or less. */
    static void kept(String by, float promised, float came){
        if(promised <= 0) return;
        float t = trust.get(by, 1f), r = Mathf.clamp(came / promised, 0.1f, 2f);
        trust.put(by, Mathf.clamp(t * 0.8f + r * 0.2f, 0.2f, 1.5f));
    }
}
