package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Player;
import mindustry.game.Team;
import mindustry.type.Item;

import static mindustry.Vars.net;

/** Server-owned core pilots share one pool. Each worker has a distinct segment.
 * Survey sequentially, fly and build concurrently. Only change crew between payments. */
public final class Swarm implements Development {
    private final Team team;
    private final Access access;
    private final Consumer<String> log;
    private final Map<Player,Takeover> assignments = new IdentityHashMap<>();
    private final Map<Item,Double> installed = new HashMap<>();
    private final SurveyTurns turns = new SurveyTurns();
    private int serial;
    private final List<Takeover> workers = new ArrayList<>();
    private final Deque<Takeover> paused = new ArrayDeque<>();
    private boolean stopped;
    private boolean pending;
    private final PaymentRisk risk = new PaymentRisk();
    private final CrewDuties duties;

    public Swarm(List<Player> workers, Access access, Consumer<String> log) {
        if (workers.isEmpty()) throw new IllegalArgumentException("expected commissioned pilots");
        team = workers.get(0).team();
        this.access = access;
        this.log = log;
        duties=new CrewDuties(team,access,turns,log);
        resize(workers);
    }

    public boolean busy(Player actor) {
        var order = assignments.get(actor);
        return order != null && (order.committed() || duties.busy(actor));
    }

    /** Membership changes happen between world frames. Retain the identity, partial
     * payments and priority of every continuing order, including when a seat is added. */
    public void resize(List<Player> next) {
        if (pending || stopped) throw new IllegalStateException("not between active frames");
        var updated = new IdentityHashMap<Player,Takeover>();
        for (Player p : next) {
            if (!eligible(p) || updated.containsKey(p))
                throw new IllegalArgumentException("expected distinct commissioned pilots");
            var order = assignments.get(p);
            if (order == null) {
                String prefix = "pilot=" + (++serial) + " ";
                order = new Takeover(p, access, s -> log.accept(prefix + s), true, installed, turns);
            }
            updated.put(p, order);
        }
        duties.roster(next);
        // Park in priority order, independent of hash iteration or the caller's list order.
        for (var it = workers.iterator(); it.hasNext();) {
            var order = it.next();
            if (updated.containsKey(order.pilot())) continue;
            it.remove();
            duties.retire(order.pilot());
            if (order.park()) paused.addLast(order);
            else order.stop("pilot retired");
            turns.recheck();
        }
        for (Player p : next) if (!assignments.containsKey(p)) workers.add(updated.get(p));
        assignments.clear();
        assignments.putAll(updated);
    }

    private boolean eligible(Player p) {
        return !net.client() && team.core() != null && OfflineCrew.owns(p) && p.team() == team
                && p.unit().controller() == p && p.unit().lastUpdated() == 0;
    }

    private boolean valid() {
        for (var p : assignments.keySet()) if (!eligible(p)) return false;
        return true;
    }

    @Override public void tick(Map<Item,Integer> floors) {
        if (stopped) return;
        if (pending) throw new IllegalStateException("previous frame not settled");
        if (!valid()) {
            stop();
            return;
        }
        // Stable order: finish existing commitments before issuing new ones. Each later
        // pilot sees the outstanding balance of earlier orders, never their original bill.
        turns.advance(floors,team.core()==null ? null : team.core().items);
        var dues=new HashMap<>(floors);
        for (var w:workers) w.reserve(dues);
        for (var w:paused) w.reserve(dues);
        duties.prepare(workers,dues,paused.isEmpty());
        for (int i = 0; !paused.isEmpty() && i < workers.size(); i++) {
            var free = workers.get(i);
            if (!free.idle() || duties.busy(free.pilot())) continue;
            var order = paused.removeFirst();
            order.resume(free.pilot());
            assignments.put(free.pilot(), order);
            workers.set(i, order);
        }
        workers.sort(Comparator.comparing(w -> !w.committed()));
        if (risk.observe(team.core()==null ? null : team.core().items,workers,paused)) turns.recheck();
        var protectedStock = new HashMap<>(floors);
        var budget = Map.copyOf(protectedStock);
        for (var worker : workers) {
            if (duties.busy(worker.pilot())) continue;
            worker.tick(budget, workers, risk);
            if (worker.committed()) {
                worker.reserve(protectedStock);
                budget = Map.copyOf(protectedStock);
            }
        }
        risk.snapshot(workers,paused,protectedStock,floors);
        for(var w:paused) w.reserve(protectedStock);
        duties.mine(workers,protectedStock);
        pending = true;
    }

    @Override public void settle() {
        if (!pending || stopped) return;
        pending = false;
        if (!valid()) {
            stop();
            return;
        }
        for (var worker : workers) worker.settle();
        if (paused.isEmpty() && (turns.spareCapacity() || turns.power.hasFutureSurplus()))
            CrewSupport.dispatch(workers,duties);
        duties.mounts(workers);
    }

    public void stop() {
        if (stopped) return;
        stopped = true;
        duties.stop();
        paused.clear();
        for (var w : workers) w.stop("swarm released");
        for (var w:workers) if (OfflineCrew.mounted(w.pilot())) OfflineCrew.returnToCore(w.pilot());
    }

    @Override public String status() {
        if (stopped) return "stopped";
        var status = new StringJoiner(" | ");
        for (var worker : workers) status.add(worker.status());
        return status.toString();
    }
}
