package industry;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Call;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.modules.ItemModule;

import static mindustry.Vars.*;

/** The same one-seat payer and builder handles the initial line and permitted repairs. */
final class Construction {
    enum State { ACTIVE, BUILT, STOPPED }
    private State stateOfWork = State.ACTIVE;
    private Player actor;
    private Unit worker;
    private Unit previousBuilder;
    private final CoreBuild home;
    private final ItemModule pool;
    private final Access access;
    private final Consumer<String> log;
    private final float costMultiplier;
    private final ConstructionCosts costs;
    private List<Site> sites;
    private int cursor;
    private BuildPlan active;
    private ConstructBuild work;
    private boolean queued;
    private float surveyWait;
    private Tile mine;
    private float depositWait;
    private boolean returning;
    private boolean pendingFrame;
    private Map<Item,Integer> deferred;
    private boolean previousBuilding;
    private Item awaitingSupply;
    private boolean siteDenied;
    private String status = "";

    Construction(Player actor, Access access, Consumer<String> log, List<Site> sites) {
        this(actor, access, log, sites, actor.team().core());
    }

    Construction(Player actor, Access access, Consumer<String> log, List<Site> sites, CoreBuild receiver) {
        this.sites = sites;
        this.costs = new ConstructionCosts(sites);
        this.actor = actor;
        this.worker = actor.unit();
        this.home = receiver;
        this.pool = receiver.items;
        this.access = access;
        this.log = log;
        this.costMultiplier = state.rules.buildCostMultiplier;
    }

    State result() { return stateOfWork; }
    boolean owes(Item item) { return costs.remaining.getOrDefault(item,0) > 0; }
    boolean started() { return cursor > 0 || work != null; }
    int completed() { return cursor; }
    List<Site> sites() { return sites; }
    boolean shareable() {
        return !pendingFrame && stateOfWork == State.ACTIVE && queued && cursor+1 < sites.size();
    }

    // Only transfer untouched sites between frames. Keep the current site and its
    // exact native instalments with its builder. The second ledger starts at full cost.
    List<Site> detach(int split) {
        if (!shareable() || split <= cursor || split >= sites.size())
            throw new IllegalStateException("cannot partition construction");
        var tail = sites.subList(split, sites.size());
        Materials.bill(tail).forEach((item, n) -> costs.remaining.merge(item, -n, Math::addExact));
        sites = sites.subList(0, split);
        return tail;
    }

    void park() {
        if (pendingFrame) throw new IllegalStateException("payment outstanding");
        withdrawPlan();
        if (worker.mineTile == mine) worker.mineTile = null;
        mine = null;
        returning = false;
        if (work != null && previousBuilder == null) previousBuilder = worker;
    }

    void resume(Player next) {
        actor = next;
        worker = next.unit();
    }
    boolean siteDenied() { return siteDenied; }
    void reserve(Map<Item,Integer> pending) {
        costs.remaining.forEach((item, due) -> {
            if (due > 0) pending.merge(item, due, Math::addExact);
        });
    }

    // Only exposed after withdrawing the native plan, with empty hands and no mining target.
    // What another participant did with the pool cannot change our unpaid bill.
    Item blockedBy(Map<Item,Integer> floors) {
        return awaitingSupply != null &&
                Materials.deficit(awaitingSupply, costs.remaining.get(awaitingSupply), home, floors) > 0
                ? awaitingSupply : null;
    }

    void cancel(String why) {
        if (stateOfWork == State.ACTIVE) stop(why);
    }

    private void change(String next) {
        if (!next.equals(status)) log.accept(status = next);
    }

    private void stop(String why) {
        stateOfWork = State.STOPPED;
        // Loss of a borrowed unit also revokes our right to change its queue.
        if(actor.dead() || actor.unit()!=worker || worker.controller()!=actor) {
            change("stop " + why);
            return;
        }
        withdrawPlan();
        restoreNative();
        if (mine != null && worker.mineTile == mine) worker.mineTile = null;
        change("stop " + why);
    }

    private void withdrawPlan() {
        if (active != null) worker.plans.remove(active, true);
        queued = false;
    }

    private boolean cleared(Map<Item,Integer> floors) {
        if (actor.dead() || actor.unit() != worker || actor.team() != home.team || worker.team != home.team
                || worker.core() == null || worker.core().items != pool || home.items != pool
                || state.rules.isInfiniteResources(worker.team) || worker.team.rules().cheat
                || worker.team.rules().fillItems || state.rules.instantBuild
                || !home.isValid() || worker.plans.size > 1 || worker.buildPlan() != (queued ? active : null)
                || worker.mineTile != null && worker.mineTile != mine || costMultiplier != state.rules.buildCostMultiplier
                || floors.values().stream().anyMatch(i -> i < 0)) {
            stop("authority or rules changed");
            return false;
        }
        var s = sites.get(cursor);
        var t = s.tile();
        // A native AI can debit our own worksite without changing lastBuilder.
        // Re-read this verified site's unpaid items before either affordability check.
        if (work != null && (t.build != work || !ourSite(s, work) || !costs.record(s, work))) {
            stop("construction lost " + s);
            return false;
        }
        // A high-value plan is no authority to spend. Recheck even partially built footprints.
        for (int i = cursor; i < sites.size(); i++) {
            Site step = sites.get(i);
            if (i > cursor && (!step.empty() || step.block().isBanned())) {
                siteDenied = true;
                stop("occupied ahead " + step);
                return false;
            }
            var check = step.access(access);
            if (check.allowed()) continue;
            if (check.state() == Access.State.FORBIDDEN) {
                siteDenied = true;
                stop("build " + step + " " + check);
            } else {
                withdrawPlan();
                worker.mineTile = null;
                change("hold " + step + " " + check);
            }
            return false;
        }
        if (s.block().isBanned() || work == null && !s.free(worker.team, access)) {
            siteDenied = true;
            stop("site changed " + s);
            return false;
        }

        return true;
    }

    private boolean localSeat() {
        return !net.client() && !actor.dead() && actor.unit() == worker && worker.controller() == actor &&
                (!net.active() && actor == player && worker.isLocal() && !worker.isRemote()
                 || OfflineCrew.owns(actor) && !worker.isLocal() && worker.isRemote()
                    && worker.lastUpdated() == 0);
    }

    private void restoreNative() {
        if (deferred != null && localSeat()) worker.updateBuilding(previousBuilding);
        deferred = null;
    }

    public void tick(Map<Item,Integer> floors) {
        if (stateOfWork != State.ACTIVE) return;
        if (pendingFrame) throw new IllegalStateException("previous tick not settled");
        awaitingSupply = null;
        if (!cleared(floors)) return;
        depositWait -= arc.util.Time.delta;
        surveyWait -= arc.util.Time.delta;
        var s = sites.get(cursor);
        var t = s.tile();

        // Hold the whole unpaid bill. Only the current block can be partially paid.
        Item need = null;
        int count = 0;
        boolean reserved = false;
        for (var entry : costs.remaining.entrySet()) {
            Item item = entry.getKey();
            int due = entry.getValue();
            if (due > 0 && floors.getOrDefault(item, 0) > 0) reserved = true;
            int missing = Materials.deficit(item, due, home, floors);
            if (missing > 0) {
                need = item;
                count = missing;
                break;
            }
        }
        if (need != null || worker.stack.amount > 0) {
            withdrawPlan();
            gather(need, count);
            return;
        }
        if (reserved && !localSeat()) {
            stop("protected construction requires an owned seat");
            return;
        }
        worker.mineTile = mine = null;
        returning = false;
        change("build " + s);
        Flight.approach(worker, t, worker.type.buildRange * .8f);
        if (!queued) {
            if (active == null) costs.begin(s);
            active = s.plan();
            worker.addBuild(active);
            queued = true;
        }
        pendingFrame = true; // a free block can finish without any debit
        if (reserved) {
            deferred = floors;
            previousBuilding = worker.updateBuilding();
        }
        worker.updateBuilding(!reserved);
    }

    // In v160.9 a disabled build pass validates the queue but advances neither the build
    // counter nor construction. Run exactly one enabled pass after the other world writers.
    private boolean guardedPass() {
        if (!localSeat() || worker.updateBuilding()) {
            stop("protected seat changed");
            return false;
        }
        try {
            if (!cleared(deferred)) return false;
            for (var entry : costs.remaining.entrySet()) {
                if (Materials.deficit(entry.getKey(), entry.getValue(), home, deferred) > 0) {
                    withdrawPlan();
                    change("hold awaiting payment " + entry.getKey().name);
                    return false;
                }
            }
            worker.updateBuilding(true);
            worker.updateBuildLogic();
            return true;
        } finally {
            restoreNative();
        }
    }

    private boolean ourSite(Site s, ConstructBuild b) {
        return b.tile == s.tile() && b.team == worker.team && b.current == s.block()
                && (b.lastBuilder == worker || b == work && previousBuilder != null
                    && b.lastBuilder == previousBuilder) && !b.activeDeconstruct;
    }

    public void settle() {
        if (stateOfWork != State.ACTIVE || !pendingFrame) return;
        pendingFrame = false;
        if (deferred != null && !guardedPass()) return;
        Site s = sites.get(cursor);
        if (s.tile().build instanceof ConstructBuild b) {
            if (work != null && b != work || !ourSite(s, b) || !costs.record(s, b)) {
                stop("unverified construction " + s);
                return;
            }
            work = b;
            if (b.lastBuilder == worker) previousBuilder = null;
            return;
        }
        if (!s.installed(worker.team)) {
            if (work != null) stop("construction lost " + s);
            return;
        }
        if (active.progress < 1f || !costs.record(s, null)) {
            stop("unverified completion " + s);
            return;
        }
        work = null;
        previousBuilder = null;
        withdrawPlan();
        active = null;
        if (++cursor == sites.size()) {
            stateOfWork = State.BUILT;
            change("constructed");
        }
    }

    private void gather(Item item, int count) {
        var held = worker.stack;
        if (held.amount > 0 && (returning || item != held.item || held.amount >= count || !worker.acceptsItem(item))) {
            change("deposit " + held.item.name);
            returning = true;
            worker.mineTile = null;
            if (Flight.approach(worker, home, itemTransferRange * .8f) && depositWait <= 0) {
                try {
                    Call.transferInventory(actor, home);
                } catch (mindustry.net.ValidateException denied) {
                    change("hold deposit " + denied.getMessage());
                }
                depositWait = Math.max(1f, 60f * state.rules.itemDepositCooldown);
            }
            return;
        }
        returning = false;
        if (mine == null || !access.at(mine).allowed() || worker.getMineResult(mine) != item || !worker.validMine(mine, false)) {
            worker.mineTile = null;
            mine = surveyWait > 0 ? null : Materials.nearest(worker, home, item, access);
            if (mine == null && surveyWait <= 0) surveyWait = 60;
        }
        if (mine == null) {
            worker.mineTile = null;
            if (held.amount == 0) awaitingSupply = item;
            change("hold awaiting supply " + item.name);
            return;
        }
        change("mine " + item.name + "@" + mine.x + "," + mine.y + " for " + sites.get(cursor)
                + " " + new Access.Check(Access.State.WAITING, "unpaid " + item.name, "after receipt"));
        worker.mineTile = Flight.approach(worker, mine, worker.type.mineRange * .8f) ? mine : null;
    }
}
