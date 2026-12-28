package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.content.Blocks;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.modules.ItemModule;

import static mindustry.Vars.*;

/** Independent supply lines in an entrusted base. Never alter the old networks. */
public final class Takeover implements Development {
    private Player actor;
    private Unit worker;
    private final WorkArea access;
    private final Consumer<String> log;
    private final ItemModule pool;
    private final Map<Item,Double> installed;
    private final SurveyTurns turns;
    private final boolean expand;
    private Project active;
    private Project suspended;
    private String status = "ready";
    private boolean stopped;
    private CrewDuties solo;

    public Takeover(Player actor, Access access, Consumer<String> log) {
        this(actor, access, log, false);
    }

    public static Takeover expand(Player actor, Access access, Consumer<String> log) {
        return new Takeover(actor, access, log, true);
    }

    private Takeover(Player actor, Access access, Consumer<String> log, boolean expand) {
        this(actor, access, log, expand, new HashMap<>(), new SurveyTurns());
        if (expand) solo=new CrewDuties(actor.team(),access,turns,log);
    }

    Takeover(Player actor, Access access, Consumer<String> log, boolean expand, Map<Item,Double> installed,
             SurveyTurns turns) {
        this.turns = turns;
        this.installed = installed;
        this.expand = expand;
        this.actor = actor;
        this.worker = actor.unit();
        this.access = new WorkArea(access);
        this.log = log;
        var t = actor.team();
        if (actor.dead() || t.core() == null || worker.team != t || !worker.canBuild()
                || worker.plans.size != 0 || worker.stack.amount != 0 || worker.mineTile != null
                || !worker.isFlying() || state.rules.isInfiniteResources(t) || t.rules().cheat
                || t.rules().fillItems || state.rules.instantBuild)
            throw new IllegalArgumentException("requires an idle finite builder");
        pool = t.core().items;
    }

    public String status() { return status; }

    private void change(String message) {
        if (!status.equals(message)) log.accept(status = message);
    }

    private boolean available() {
        return !actor.dead() && actor.unit() == worker && worker.team == actor.team()
                && worker.core() != null && worker.core().items == pool
                && !state.rules.isInfiniteResources(worker.team) && !worker.team.rules().cheat
                && !worker.team.rules().fillItems && !state.rules.instantBuild;
    }

    public void tick(Map<Item,Integer> floors) {
        turns.advance(floors,pool);
        if (solo!=null && !stopped && available()) {
            solo.prepare(List.of(this),floors,true);
            if (solo.busy(actor)) {
                solo.mine(List.of(this),floors);
                return;
            }
        }
        tick(floors, List.of(), null);
        if (solo!=null && !stopped) {
            var due=new HashMap<>(floors);
            reserve(due);
            solo.mine(List.of(this),due);
        }
    }

    boolean committed() { return !stopped && (active != null || suspended != null); }

    boolean idle() { return !stopped && !committed() && worker.stack.amount == 0
            && worker.mineTile == null && worker.plans.isEmpty(); }
    Player pilot() { return actor; }
    Tile mountTarget() { return active.build.sites().get(active.build.completed()).tile(); }
    double mountWork() {
        if (stopped || active==null || active.batch.broken || suspended!=null ||
                worker.mineTile!=null || worker.buildPlan()==null) return 0;
        var sites=active.build.sites();
        double ticks=0;
        for(int n=active.build.completed();n<sites.size();n++) {
            double left=n==active.build.completed() ? 1-worker.buildPlan().progress : 1;
            ticks+=sites.get(n).block().buildTime*left;
        }
        return ticks*state.rules.buildCostMultiplier/state.rules.buildSpeed(worker.team);
    }
    Construction task() {
        return !stopped && active != null && suspended == null && active.build.shareable()
                ? active.build : null;
    }

    int supportStart() {
        return active.build.sites().get(0) == active.line.sites().get(0) ? active.line.equipment() : 0;
    }

    boolean park() {
        if (stopped || !committed()) return false;
        if (active != null) active.build.park();
        if (suspended != null) suspended.build.park();
        change("park " + actor.name);
        return true;
    }

    void resume(Player next) {
        actor = next;
        worker = next.unit();
        if (active != null) active.build.resume(next);
        if (suspended != null) suspended.build.resume(next);
        change("reassigned " + next.name);
    }

    void support(Takeover owner, int split) {
        var part = owner.active;
        var work = part.build.detach(split);
        part.batch.pieces++;
        part.batch.split = true;
        active = new Project(part.batch, work);
        change("assist " + owner.actor.name + " sites=" + work.size());
    }

    void reserve(Map<Item,Integer> budget) {
        if (stopped) return;
        if (active != null) active.build.reserve(budget);
        if (suspended != null) suspended.build.reserve(budget);
    }

    private Map<Item,Integer> quoteFloors(Map<Item,Integer> earlier, List<Takeover> team) {
        // A replacement bid is new, even when the pilot keeps a place in
        // front of another builder. Its position does not grant first claim.
        if (team.isEmpty()) return earlier;
        int start = team.indexOf(this);
        if (start < 0) throw new IllegalStateException("pilot missing from crew");
        var all = new HashMap<>(earlier);
        for (int i = start; i < team.size(); i++) team.get(i).reserve(all);
        return all;
    }

    Item selfPayment() {
        if (stopped || active == null || active.batch.broken || active.line.infrastructure()) return null;
        Item item = active.line.item();
        return active.build.owes(item) ? item : null;
    }

    void tick(Map<Item,Integer> floors, List<Takeover> team, PaymentRisk risk) {
        if (stopped) return;
        if (!available() || (active == null && (worker.plans.size > 0 || worker.mineTile != null
                || worker.stack.amount != 0)) || floors.values().stream().anyMatch(n -> n < 0)) {
            log.accept("audit available="+available()+" cargo="+worker.stack+" mining="+worker.mineTile+
                    " plans="+worker.plans.size+" body="+worker.id);
            stop("authority or rules changed");
            return;
        }
        if (suspended != null && suspended.batch.broken) {
            suspended.build.cancel("another segment lost");
            suspended = null;
            turns.recheck();
        }
        Item shortage = suspended == null ? null : suspended.build.blockedBy(floors);
        if (active == null && suspended != null && shortage == null) {
            active = suspended;
            suspended = null;
            change("resume " + active.line.item());
        }
        if (active == null) {
            floors = quoteFloors(floors, team);
            turns.observeDrills(worker,log);
            if (!turns.claim(worker, shortage, floors)) return;
        }
        access.refresh(worker);
        turns.hangars.protect(access);
        if (suspended != null) {
            access.exclude(suspended.batch.footprint);
            access.exclude(suspended.batch.perimeter);
        }
        if (active == null) {
            // Forecasts affect bids only. A peer's promised output cannot pay for a new line.
            // The crew passes the cost of older commitments separately in the spending limit.
            var supply = new HashMap<>(installed);
            var seen = new HashSet<Batch>();
            var support=ProductionPlan.Support.NONE;
            for (Takeover peer : team) {
                if (peer == this || peer.stopped) continue;
                if (peer.active != null && seen.add(peer.active.batch)) {
                    access.exclude(peer.active.batch.footprint);
                    access.exclude(peer.active.batch.perimeter);
                    if (!peer.active.batch.broken) support=turns.plan.support(support,peer.active.line);
                    if (!peer.active.batch.broken && !peer.active.line.infrastructure())
                        supply.merge(peer.active.line.item(), peer.active.line.rate(), Double::sum);
                }
                if (peer.suspended != null) {
                    access.exclude(peer.suspended.batch.footprint);
                    access.exclude(peer.suspended.batch.perimeter);
                }
            }
            var decision=new Investment(worker,access,turns,supply,floors,expand,log,this::change);
            var offset = shortage==null && risk!=null ? risk.exposure(team,floors,log) : Map.<Item,Integer>of();
            var order=decision.next(shortage,installed.keySet(),seen.isEmpty(),support,offset);
            if (order==null) return;
            active = new Project(new Batch(order), order.sites());
        }
        if (active.batch.broken) {
            active.build.cancel("another segment lost");
            active = null;
            turns.recheck();
            return;
        }
        var line = active.line;
        if (active.batch.store!=null && !active.batch.store.clear(worker.team,pool)) {
            stop("factory storage changed");
            return;
        }
        if (line.grid() != null && !turns.power.safe(line.grid(), worker.team)) {
            stop("grid changed");
            return;
        }
        if (ReturnRoutes.coreOf(line.receiver()) == null || line.receiver().items != pool ||
                line.second()!=null && (ReturnRoutes.coreOf(line.second())==null || line.second().items!=pool ||
                        line.second().team!=worker.team)) {
            stop("receiver detached");
            return;
        }
        for (int i = 0; i < active.build.completed(); i++) {
            if (!active.build.sites().get(i).installed(worker.team)) {
                stop("completed site lost");
                return;
            }
        }
        for (Tile t : active.batch.perimeter) {
            if (t.build != null && !line.receivesAt(t.build) && !turns.routes.beside(t, worker.team)) {
                // Only verified adjacent thermals can share an edge.
                // safe() above still checks the complete electrical network.
                if (line.grid()!=null && turns.power.adjacentStation(t.build,worker.team) &&
                        active.batch.touchesOnlyThermals(t)) continue;
                log.accept("neighbor at="+t.x+","+t.y+" block="+t.block()+" order="+line.item());
                stop("new neighbor");
                return;
            }
        }
        active.build.tick(floors);
        // Only yield after a real shortfall and an unsuccessful local supply search.
        // Keep one interrupted worksite. Never abandon partial payments or nest diversions.
        if (expand && suspended == null && active.build.blockedBy(floors) != null) {
            var due=new HashMap<Item,Integer>();
            active.build.reserve(due);
            turns.evidence.record(turns.clock(),log,new Materials.Funding(worker,worker.core(),access,floors),
                    "supply",line.blueprint()!=null ? line.blueprint() : "line-"+line.item(),line.sites().get(0).tile(),due);
            if (active.build.started() || active.batch.split) {
                change("suspend " + line.item() + " for " + active.build.blockedBy(floors));
                // An external shortfall invalidates the follow-up budget.
                // Keep the partially built order and its own grid claim.
                turns.plan.interrupted(line,turns.clock(),log);
                suspended = active;
            } else {
                // Flying toward a quote does not create an unpaid construction site.
                abandon(active.batch);
                change("reprice " + line.item() + " for " + active.build.blockedBy(floors));
            }
            active = null;
            turns.recheck();
        }
    }

    private static final class Batch {
        final IndustryOrder line;
        int pieces = 1;
        boolean split;
        boolean broken;
        final List<ReturnRoutes.Belt> belts = new ArrayList<>();
        final Set<Tile> footprint = new HashSet<>();
        final Set<Tile> perimeter = new HashSet<>();
        final Set<Tile> thermal = new HashSet<>();
        final LocalStore.Guard store;

        boolean touchesOnlyThermals(Tile t) {
            for (int i=0;i<4;i++) {
                Tile n=t.nearby(i);
                if (footprint.contains(n) && !thermal.contains(n)) return false;
            }
            return true;
        }

        Batch(IndustryOrder line) {
            this.line = line;
            for (var site : line.sites()) {
                site.occupy(footprint);
                if (site.block()==Blocks.thermalGenerator) site.occupy(thermal);
            }
            store=line.design()!=null && (line.design().store()!=null || line.design().integrated()!=null ||
                    line.design().bulk()!=null) ?
                    new LocalStore.Guard(line.sites()) : null;
            for (Tile t : footprint) for (int d = 0; d < 4; d++) {
                Tile n = t.nearby(d);
                if (n != null && !footprint.contains(n)) perimeter.add(n);
            }
        }
    }

    private final class Project {
        final Batch batch;
        final IndustryOrder line;
        final Construction build;

        Project(Batch batch, List<Site> part) {
            this.batch = batch;
            this.line = batch.line;
            build = new Construction(actor, access, Takeover.this::change,
                    part, ReturnRoutes.coreOf(line.receiver()));
        }
    }

    private void abandon(Batch batch) {
        if (batch.broken) return;
        if (batch.line.training()!=null) turns.hangars.finished(batch.line,false,log);
        turns.plan.finished(batch.line,false,turns.clock(),log);
        turns.power.drop(batch.line.grid());
        batch.broken = true;
    }

    void stop(String why) {
        if (solo!=null) solo.stop();
        if (active != null) abandon(active.batch);
        if (suspended != null) abandon(suspended.batch);
        if (active != null) active.build.cancel(why);
        if (suspended != null) suspended.build.cancel(why);
        change("stop " + why);
        stopped = true;
    }

    public void settle() {
        if (stopped || active == null) return;
        int before = active.build.completed();
        active.build.settle();
        if (active.batch.store!=null && !active.batch.store.clear(worker.team,pool)) {
            stop("factory storage changed");
            return;
        }
        if (expand && before < active.build.completed()) {
            var site = active.build.sites().get(before);
            var b = site.tile().build;
            if (b.block == Blocks.conveyor || b.block == Blocks.titaniumConveyor)
                active.batch.belts.add(new ReturnRoutes.Belt(b, b.id, b.team, site));
        }
        if (expand && active.build.siteDenied()) {
            abandon(active.batch);
            // Revocation concerns this footprint. Leave any part-built site untouched.
            // The next survey and each construction pass use the latest permissions.
            active = null;
            turns.recheck();
        } else if (expand && active.build.result() == Construction.State.BUILT) {
            if (--active.batch.pieces == 0 && !active.batch.broken) {
                // A finished helper no longer checks its own segment. A
                // changed receiver must not commission the whole line.
                for (var site:active.line.sites()) if (!site.installed(worker.team)) {
                    stop("completed site changed " + site);
                    return;
                }
                boolean connected=active.line.grid()==null || turns.power.remember(active.line.grid());
                turns.plan.finished(active.line,connected,turns.clock(),log);
                if (active.line.training()!=null) turns.hangars.finished(active.line,connected,log);
                else if (connected) {
                    if (active.line.powerOnly()) log.accept("power connected tick="+turns.clock());
                    else installed.merge(active.line.item(), active.line.rate(), Double::sum);
                } else log.accept("unlinked power at " + active.line.sites().get(0));
                if (active.line.blueprint() == null) turns.routes.openLanes(active.batch.belts);
                turns.recheck();
            }
            active = null;
        } else if (active.build.result() != Construction.State.ACTIVE) {
            abandon(active.batch);
            if (suspended != null) abandon(suspended.batch);
            stopped = true;
        }
    }
}
