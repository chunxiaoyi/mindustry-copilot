package claudectl.chief;

import claudectl.chief.Brief.*;
import claudectl.chief.Stage.*;
import claudectl.trial.Scenario.*;

import java.util.*;

/**
 * Reasoning without numbers, for what the sandbox can't tell apart. Worth less than any promise seen kept in the sandbox, so it only decides between ways that came out alike or when nothing could be played.
 */
class Plain{
    static double sense(Stage st, Deal d, int at){
        double v = 0;
        String info = d.c.info().toLowerCase(Locale.ROOT);
        //what stands on ground that will be lost doesn't last, unless its work is done by then
        for(News n : st.b.news){
            if(!n.kind.equals("lost") || n.ref == null) continue;
            for(Pos p : st.pick(n.ref, null)) if(near(p, d)) for(int t : n.at){
                int ready = at;
                for(Act a : d.acts) ready = Math.max(ready, at + a.at());
                if(t > at && t <= ready + 60) v -= 1.5; else if(t > at) v -= 0.4;
            }
        }
        //a remark that names a fault speaks against, one that names a supply speaks for
        for(String w : info.split("[^a-z-]+")){
            if(w.matches("blocked|jammed|clogged|unpowered|disconnected|dead-end|obstructed|broken|empty|unfed|unlinked|contaminated|exposed|unsafe|risky")) v -= 0.3;
            if(w.matches("powered|fed|continuous|steady|intact|connected|restore|restores|safe|protected|covered|ready|direct|spare|unclaimed|free")) v += 0.1;
        }
        //something is wanted that the visible world gives no measure for: an offer that speaks of the same things is better than none
        boolean blind = st.goals.isEmpty() || st.goals.stream().anyMatch(g -> g.dead);
        if(blind && !st.b.wants.isEmpty() && shares(st, info + " " + d.c.object())) v += 0.3;
        return v;
    }

    private static boolean near(Pos p, Deal d){ return Math.abs(p.x() - d.c.x()) < 2 && Math.abs(p.y() - d.c.y()) < 2; }

    private static boolean shares(Stage st, String text){
        Set<String> want = new HashSet<>();
        for(String w : (st.now.order + " " + st.now.notice).toLowerCase(Locale.ROOT).split("[^a-z]+")) if(w.length() > 3) want.add(w);
        for(String w : text.toLowerCase(Locale.ROOT).split("[^a-z]+")) if(w.length() > 3 && want.contains(w)) return true;
        return false;
    }
}
