package industry;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/**
 * Explicitly entrusted fresh solo opening. Call tick and settle around each native game tick.
 * Only this job may spend construction materials inside a frame. Changes between frames
 * are allowed. A concurrent base needs separate payment and delivery attribution.
 */
public final class Opening implements Development {
    private final Player actor;
    private final Unit worker;
    private final CoreBuild home;
    private final Access access;
    private final Consumer<String> log;
    private Access.Check deferred;
    private float retryAfter;
    private List<Site> line;
    private Construction job;
    private boolean stopped;
    private String status = "ready";
    private int before;
    private boolean waitingReceipt;

    // Only the explicitly entrusted bootstrap can hand-build a first press.
    // The current host cannot certify a transition in a mid-game loadout.
    // Fail closed on richer or unfamiliar inventories, even on a blank map.
    static boolean basicLoadout(CoreBuild core) {
        if (core == null) return false;
        for (Item i : content.items()) if (core.items.has(i) && i != Items.copper && i != Items.lead &&
                i != Items.graphite && i != Items.coal && i != Items.sand && i != Items.scrap) return false;
        return true;
    }

    public Opening(Player actor, Access access, Consumer<String> log) {
        this.actor = actor;
        this.worker = actor.unit();
        this.home = actor.team().core();
        this.access = access;
        this.log = log;
        if (!basicLoadout(home) || actor.dead() || worker.plans.size != 0 || worker.mineTile != null
                || worker.stack.amount != 0 || !worker.canBuild() || !worker.isFlying()
                || actor.team().data().buildings.contains(b -> b != home)
                || state.rules.isInfiniteResources(actor.team()) || actor.team().rules().cheat)
            throw new IllegalArgumentException("requires a fresh finite solo opening");
    }

    public String status() { return status; }

    private void change(String next) {
        if (!next.equals(status)) log.accept(status = next);
    }

    public void tick(Map<Item,Integer> floors) {
        if (stopped) return;
        before = home.items.get(Items.graphite);
        if (job == null) {
            if (actor.dead() || actor.unit() != worker || worker.core() != home || !home.isValid()
                    || worker.buildPlan() != null || worker.mineTile != null || worker.stack.amount > 0) {
                stopped = true;
                change("stop authority changed");
                return;
            }
            retryAfter -= arc.util.Time.delta;
            if (retryAfter > 0) return;
            if (line == null) survey(floors);
            else inspect();
        }
        if (job != null) job.tick(floors);
    }

    private void survey(Map<Item,Integer> floors) {
        deferred = null;
        var survey = new GraphiteSurvey(worker, home, floors, t -> {
            var check = access.at(t);
            if (check.state() == Access.State.UNKNOWN || check.state() == Access.State.WAITING)
                deferred = check;
            return check;
        });
        var offer = survey.search();
        log.accept(survey.summary());
        if (offer == null) {
            if (deferred == null) {
                stopped = true;
                change("stop no feasible opening in search");
            } else {
                change("survey deferred " + deferred);
                retryAfter = 120;
            }
            return;
        }
        line = offer.sites();
        job = new Construction(actor, access, this::change, line);
    }

    private void inspect() {
        retryAfter = 30;
        for (Site s : line) {
            if (s.installed(worker.team)) continue;
            if (s.block() != Blocks.conveyor || s.tile().block() != Blocks.air
                    || hasForeignNeighbor(s)) {
                change("hold changed layout " + s);
                return;
            }
            var permit = access.rebuild(s);
            if (!permit.allowed()) {
                change("hold repair " + s + " " + permit);
                return;
            }
            // Check separate reconstruction authority on every payment frame too.
            Access repair = t -> {
                var land = access.at(t);
                return land.allowed() && t == s.tile() ? access.rebuild(s) : land;
            };
            change("repair " + s);
            job = new Construction(actor, repair, this::change, List.of(s));
            return;
        }
    }

    private boolean hasForeignNeighbor(Site s) {
        for (int d = 0; d < 4; d++) {
            var b = s.tile().nearbyBuild(d);
            if (b == null || b == home) continue;
            if (line.stream().noneMatch(p -> p.tile() == b.tile && p.installed(worker.team))) return true;
        }
        return false;
    }

    public void settle() {
        if (stopped) return;
        if (job != null) {
            job.settle();
            if (job.result() == Construction.State.STOPPED) {
                stopped = true;
                return;
            }
            if (job.result() == Construction.State.BUILT) {
                job = null;
                waitingReceipt = true;
            }
        }
        if (waitingReceipt && home.items.get(Items.graphite) > before) {
            waitingReceipt = false;
            change("receipt observed");
        }
    }
}
