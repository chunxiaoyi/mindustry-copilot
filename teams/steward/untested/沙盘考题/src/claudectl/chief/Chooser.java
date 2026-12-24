package claudectl.chief;

import arc.util.*;
import claudectl.chief.Brief.*;
import claudectl.chief.Stage.*;
import claudectl.trial.*;
import claudectl.trial.Scenario.*;

import java.util.*;

/**
 * Decides which of the choices to ask for, if any, and when. It plays every choice and doing nothing in the sandbox, once for each guess it had to make, and compares what was promised with what came out.
 * Order of what counts: never what belongs to somebody else or spends what somebody else was promised; then as many promises as possible, kept in full; then doing nothing over doing something, cheap over dear.
 * It asks late enough to have seen what comes, early enough that it still works.
 */
public class Chooser{
    /** ticks from asking to its being carried out, and between two looks */
    public int lag = 3, beat = 15;
    /** what was thought at the last look, for the log */
    public String thoughts = "";

    private final Trial trial;
    private final List<Sight> looks = new ArrayList<>();
    private String notice;
    private int noticeSince;
    /** what was asked for and at which look */
    private final List<int[]> asked = new ArrayList<>();
    /** what we mean to ask for, first at the head, and from which look on */
    private final List<Integer> plan = new ArrayList<>();
    private int planAt, thinkAgain;
    /** the first steps decided on and the look they were set for; a second thought that comes to the same doesn't put them off again */
    private List<Integer> settled = List.of();
    private int settledAt = -1;
    private String known = "";

    public Chooser(Trial trial){ this.trial = trial; }

    /** One look. Returns the choice to ask for now, or -1. */
    public int look(Sight s){
        if(!Objects.equals(notice, s.notice)){ notice = s.notice; noticeSince = s.at; }
        s.noticeSince = noticeSince;
        boolean news = remember(s);
        if(news) settledAt = -1;
        if(news || s.at >= thinkAgain) think();
        if(!plan.isEmpty() && s.at >= planAt){
            int i = plan.remove(0);
            asked.add(new int[]{s.at, i, s.choices.get(i).x(), s.choices.get(i).y()});
            planAt = s.at + beat;
            if(plan.isEmpty()) settledAt = -1;
            return i;
        }
        return -1;
    }

    /** Keeps the looks that showed something new, and always the last one. True when it is worth thinking again. */
    private boolean remember(Sight s){
        StringBuilder t = new StringBuilder(s.order).append('|').append(s.notice).append('|').append(s.markX).append(',').append(s.markY).append('|').append(s.choices);
        for(Sight.Spot p : s.spots) t.append(p.x()).append(',').append(p.y()).append(p.block()).append(p.rotation()).append(';');
        //goods of a kind that wasn't on the belts before are news as well, their moving on is not
        Set<String> riding = new TreeSet<>(), rode = new TreeSet<>();
        for(Sight.Spot p : s.spots) if(!p.load().isEmpty()) riding.add(p.load());
        for(Sight l : looks) for(Sight.Spot p : l.spots) if(!p.load().isEmpty()) rode.add(p.load());
        boolean fresh = !t.toString().equals(known), goods = !rode.containsAll(riding) && !looks.isEmpty();
        boolean ours = fresh && !looks.isEmpty() && onlyOurs(s);
        if(looks.isEmpty()) looks.add(s);
        else{
            if(looks.size() > 1 && !kept) looks.remove(looks.size() - 1);
            looks.add(s);
        }
        kept = looks.size() == 1 || (fresh || goods) && looks.size() < 9;
        known = t.toString();
        return fresh && !ours || goods;
    }
    private boolean kept = true;

    /** Whether all that changed is a place where we asked for something. */
    private boolean onlyOurs(Sight s){
        Sight o = looks.get(looks.size() - 1);
        if(!o.order.equals(s.order) || !o.notice.equals(s.notice) || o.markX != s.markX || o.markY != s.markY || !o.choices.equals(s.choices) || o.spots.size() != s.spots.size()) return false;
        for(int i = 0; i < s.spots.size(); i++){
            Sight.Spot a = o.spots.get(i), z = s.spots.get(i);
            if(a.block().equals(z.block()) && a.rotation() == z.rotation()) continue;
            boolean mine = false;
            for(int[] q : asked) if(Math.abs(q[2] - z.x()) < 5 && Math.abs(q[3] - z.y()) < 5) mine = true;
            if(!mine) return false;
        }
        return true;
    }

    /** A way to go on: choices in the order in which they are asked for, the first one so many ticks from now. */
    private record Way(List<Integer> picks, int delay){}

    /** How a way came out over all guesses: share of guesses in which everything was kept, mean of the promises kept, how far the rest got. */
    private static class Worth{
        double all, sum, full, broke; double value; boolean forbidden; String why = "";
        int[] keptIn;
    }

    private void think(){
        Sight s = looks.get(looks.size() - 1);
        long began = System.nanoTime();
        plan.clear();
        thinkAgain = s.at + 8 * beat;
        Brief b = Reader.read(s);
        Stage st = new Stage(looks, b);
        StringBuilder log = new StringBuilder("t=" + s.at + "\n " + b + "\n ghosts " + st.ghosts.size() + " guesses " + st.guesses);
        try{
            if(s.at + lag >= b.mute || s.choices.isEmpty()) return;
            List<Way> ways = new ArrayList<>();
            ways.add(new Way(List.of(), 0));
            for(Deal d : st.deals) if(!d.nothing) ways.add(new Way(List.of(d.i), 0));
            Map<Way, Worth> worth = weigh(st, ways, log);
            Way idle = ways.get(0), best = best(ways, worth);
            //when one step isn't enough, a second one may help; the better half of the first steps is tried with every other
            if(worth.get(best).all < 1 && st.deals.size() > 1 && s.at + beat + lag < b.mute){
                List<Way> two = new ArrayList<>();
                List<Way> first = new ArrayList<>(ways.subList(1, ways.size()));
                first.removeIf(w -> worth.get(w).forbidden);
                first.sort((x, y) -> Double.compare(worth.get(y).value, worth.get(x).value));
                for(Way w : first.subList(0, Math.min(3, first.size()))) for(Deal d : st.deals) if(!d.nothing && d.forbidden == null && !w.picks.contains(d.i) && two.size() < 9) two.add(new Way(List.of(w.picks.get(0), d.i), 0));
                if(!two.isEmpty()){
                    worth.putAll(weigh(st, two, log));
                    ways.addAll(two);
                    best = best(ways, worth);
                }
            }
            if(best == idle){
                log.append("\n -> idle");
                return;
            }
            plan.addAll(best.picks);
            planAt = settledAt >= 0 && settled.equals(best.picks) ? Math.max(settledAt, s.at) : when(st, ways, worth, best, log);
            settled = best.picks; settledAt = planAt;
            log.append("\n -> ").append(best.picks).append(" at ").append(planAt);
            thinkAgain = Math.max(planAt, s.at + beat);
        }finally{ thoughts = log.append("\n ").append((System.nanoTime() - began) / 1000000).append(" ms").toString(); }
    }

    private Way best(List<Way> ways, Map<Way, Worth> worth){
        Way best = ways.get(0);
        for(Way w : ways) if(!worth.get(w).forbidden && worth.get(w).value > worth.get(best).value + 1e-9) best = w;
        return best;
    }

    /** Plays the ways under every guess. Without a sandbox only the plain reasoning is left. */
    private Map<Way, Worth> weigh(Stage st, List<Way> ways, StringBuilder log){
        Map<Way, Worth> out = new LinkedHashMap<>();
        for(Way w : ways) out.put(w, new Worth());
        Sight s = st.now;
        int n = 0;
        for(Guess g : st.guesses){
            Scenario c = st.scene(g, s.until);
            for(Way w : ways) c.options.add(new Option(w.toString(), acts(st, w), rowed(st, w)));
            c.budgetMs = 9000;
            Result r = trial == null ? null : trial.run(c);
            if(r == null || r.error != null){ log.append("\n no sandbox: ").append(r == null ? trial == null ? "" : trial.lastError : r.error); continue; }
            n++;
            Run rest = r.runs.get(0);
            for(int i = 0; i < ways.size(); i++){
                Worth z = out.get(ways.get(i));
                Run q = r.runs.get(i);
                if(q.error != null || q.cut){ log.append("\n run ").append(q.name).append(q.cut ? " cut" : q.error); continue; }
                boolean all = true;
                StringBuilder how = new StringBuilder();
                for(Goal o : st.goals){
                    if(o.dead){ all = false; how.append(" ?"); continue; }
                    double k = Stage.kept(o, q);
                    z.sum += k / st.goals.size();
                    if(k >= 1) z.full += 1.0 / st.goals.size(); else all = false;
                    //what is promised to somebody must not get worse by what we do
                    if((o.want.kind == Kind.paid || o.want.kind == Kind.keep && o.want.always) && k < 1 && Stage.kept(o, rest) >= 1) z.broke++;
                    how.append(' ').append(Strings.fixed((float)k, 2));
                }
                if(all && !st.goals.isEmpty()) z.all++;
                z.why += " |" + how;
            }
        }
        for(Way w : ways){
            Worth z = out.get(w);
            if(n > 0){ z.all /= n; z.sum /= n; z.full /= n; z.broke /= n; }
            double plain = 0, cost = 0;
            for(int i : w.picks){
                Deal d = st.deals.get(i);
                if(d.forbidden != null){ z.forbidden = true; z.why += " " + d.forbidden; }
                plain += Plain.sense(st, d, s.at + lag + w.delay);
                cost += 0.01 + 0.0002 * Math.min(d.cost, 200);
            }
            if(z.broke > 0.5){ z.forbidden = true; z.why += " breaks a promise"; }
            z.value = 10 * z.all + 4 * z.full + 2 * z.sum + (z.all >= 1 ? 0 : plain) - cost;
            log.append("\n  ").append(w).append(" all ").append(Strings.fixed((float)z.all, 2)).append(" value ").append(Strings.fixed((float)z.value, 3)).append(z.forbidden ? " NO" : "").append(z.why);
        }
        return out;
    }

    private boolean rowed(Stage st, Way w){ return w.picks.size() == 1 && st.deals.get(w.picks.get(0)).row; }

    /** What was asked for before, then this way's steps at their times. */
    private List<Act> acts(Stage st, Way w){
        List<Act> all = new ArrayList<>();
        for(int[] q : asked) for(Deal d : st.deals) if(d.c.x() == q[2] && d.c.y() == q[3] && d.i == q[1]) for(Act a : d.acts) all.add(a.at(a.at() + q[0] + lag));
        int t = st.now.at + lag + w.delay;
        for(int i : w.picks){
            for(Act a : st.deals.get(i).acts) all.add(a.at(a.at() + t));
            t += beat;
        }
        return all;
    }

    /**
     * The look at which to ask. The last one at which it still brings the same is found by playing it later and later. Between now and then waiting costs nothing and may show more, so a part of that time is
     * used: a small part when the case is clear, most of it when two choices look alike or the texts speak of something that isn't visible yet.
     */
    private int when(Stage st, List<Way> ways, Map<Way, Worth> worth, Way best, StringBuilder log){
        Sight s = st.now;
        int end = Math.min(st.b.mute, s.until) - lag - 1;
        double value = worth.get(best).value;
        boolean open = st.b.waiting;
        for(Way w : ways) if(w != best && !w.picks.isEmpty() && !worth.get(w).forbidden && w.picks.size() == best.picks.size() && !w.picks.containsAll(best.picks) && Math.abs(worth.get(w).value - value) < 0.05) open = true;
        List<Way> later = new ArrayList<>();
        for(int d : new int[]{beat, 2 * beat, 4 * beat, 8 * beat, 12 * beat, 16 * beat, 24 * beat, 32 * beat}) if(s.at + d < end) later.add(new Way(best.picks, d));
        int last = s.at;
        if(!later.isEmpty()){
            Map<Way, Worth> w = weigh(st, later, new StringBuilder());
            for(Way l : later){ if(w.get(l).forbidden || w.get(l).value < value - 0.05) break; last = s.at + l.delay; }
        }
        int slack = last - s.at;
        int wait = open ? (int)(slack * 0.65f) : Math.min((int)(slack * 0.3f), 6 * beat);
        log.append("\n works until ").append(last).append(open ? ", undecided" : "");
        return s.at + wait / beat * beat;
    }
}
