package industry;

import java.util.List;
import mindustry.gen.Unit;

import static mindustry.Vars.state;

/** Share a contiguous suffix only when both portions can finish sooner than
 * the original order. No helper chases a builder or travels to a duplicate site. */
final class CrewSupport {
    private CrewSupport() {}

    static void dispatch(List<Takeover> workers,CrewDuties duties) {
        Takeover helper = null;
        for (var w : workers) if (w.idle() && !duties.busy(w.pilot())) { helper = w; break; }
        if (helper == null) return;
        var spare = helper.pilot().unit();
        Takeover owner = null;
        int cut = -1;
        double saved = 0;
        for (var candidate : workers) {
            var job = candidate.task();
            if (job == null) continue;
            var lead = candidate.pilot().unit();
            var sites = job.sites();
            int first = job.completed();
            double speed = state.rules.buildSpeed(lead.team);
            double a = speed * lead.type.buildSpeed, b = speed * spare.type.buildSpeed;
            if (a <= 0 || b <= 0) continue;
            double solo = travel(lead, sites.get(first));
            for (int i = first; i < sites.size(); i++) solo += duration(sites.get(i), a);
            double left = solo, right = 0;
            for (int i = sites.size()-1; i > first && i >= candidate.supportStart(); i--) {
                var site = sites.get(i);
                left -= duration(site, a);
                right += duration(site, b);
                // Do not send pilots across the map to save a handful of frames.
                double flight = travel(spare, site);
                double gain = solo - Math.max(left, right + flight) - flight * .5;
                if (gain > saved) {
                    owner = candidate;
                    cut = i;
                    saved = gain;
                }
            }
        }
        if (owner != null) {
            helper.support(owner, cut);
            workers.remove(helper);
            workers.add(workers.indexOf(owner) + 1, helper);
        }
    }

    private static double duration(Site site, double speed) {
        return Math.max(1, Math.ceil(site.block().buildTime / speed));
    }

    private static double travel(Unit unit, Site site) {
        // Current strafe speed is a poor estimate for an entire trip after turning.
        return Math.max(0, unit.dst(site.tile()) - .8 * unit.type.buildRange)
                / (unit.type.speed * unit.speedMultiplier());
    }
}
