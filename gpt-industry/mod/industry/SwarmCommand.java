package industry;

import arc.util.Log;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.net.ValidateException;
import mindustry.type.Item;

import static mindustry.Vars.*;

/** One explicitly commissioned session. Only our own independent pilots count as assistants. */
public final class SwarmCommand {
    public static final String HELP = "/swarm 查询，/swarm it 预留一席后补满，/swarm N 固定正整数，/swarm stop 停止";
    private static final int UNLIMITED_AUTO = 8;
    private final List<Player> pilots = new ArrayList<>(), returning = new ArrayList<>();
    private final Map<Item,Integer> floors;
    private Player owner;
    private Team team;
    private Swarm swarm;
    private boolean automatic, server, pending, changing;
    private int requested, serial;
    private double lastFinish = -1;
    private int completed;
    private final Map<Player,Double> nextDeposit = new IdentityHashMap<>();
    private String result = "工业助手已停止。";

    public SwarmCommand() { this(Map.of()); }
    public SwarmCommand(Map<Item,Integer> floors) { this.floors = Map.copyOf(floors); }

    private boolean eligible(Team t) {
        var r = state.rules;
        return !state.gameOver && !state.isEditor() && t != Team.derelict && t.core() != null
                && !r.waves && !r.pvp && !r.attackMode && !r.instantBuild && !r.isInfiniteResources(t)
                && !t.rules().cheat && !t.rules().fillItems && state.enemies == 0
                && !state.teams.getActive().contains(d -> d.team != t && d.team != Team.derelict && d.cores.any())
                && !Groups.unit.contains(u -> u.team != t && u.team != Team.derelict && !u.dead);
    }

    public String command(Player caller, String... args) {
        if (!OfflineCrew.mayCommand(caller)) return "仅限本机服主或已授权的在线管理员。";
        if (args.length == 0) return status();
        if (args.length != 1) return HELP;
        String arg = args[0];
        if ("stop".equalsIgnoreCase(arg)) {
            stop();
            return status();
        }
        boolean auto = "it".equalsIgnoreCase(arg);
        int count = 0;
        if (!auto) {
            if (!arg.matches("[1-9][0-9]{0,9}")) return HELP;
            try { count = Integer.parseInt(arg); }
            catch (NumberFormatException tooLarge) { return HELP; }
        }
        if (owner != null && owner != caller) return "其他玩家已委托助手，切换委托前请先停止。";
        if (caller.dead() || caller.unit().controller() != caller || !eligible(caller.team()))
            return "需要玩家在场、有限资源、无敌军且关闭波次和瞬建。";
        if (owner == null) {
            owner = caller;
            team = caller.team();
            server = net.server();
        }
        automatic = auto;
        requested = count;
        reconcile();
        return status();
    }

    private record Capacity(int limit, int others) {
        int room() { return limit <= 0 ? Integer.MAX_VALUE : Math.max(0, limit - 1 - others); }
    }

    private Capacity capacity() {
        int others = Groups.player.size() - pilots.size() - returning.size();
        // PlayerConnect fires after assigning con.player, before connectConfirm adds it to Groups.
        if (net.server()) for (var c : net.getConnections()) {
            var p = c.player;
            if (p != null && p.con == c && !p.isAdded() && c.isConnected() && !c.kicked && !c.hasDisconnected)
                others++;
        }
        return new Capacity(netServer.admins.getPlayerLimit(), Math.max(0, others));
    }

    private int target(Capacity cap) {
        if (automatic) return cap.limit <= 0 ? UNLIMITED_AUTO : cap.room();
        return Math.min(requested, cap.room());
    }

    // This is a completion clock. It makes no claim about ongoing effort or receipts.
    void finished(Player pilot) {
        if (owner == null || pilot == null || !OfflineCrew.owns(pilot) || !pilots.contains(pilot)) return;
        lastFinish = state.tick;
        completed++;
    }

    public String status() {
        if (owner == null) return result;
        if (!automatic && requested == 0) return "施工已停止，" + returning.size() + " 席携料等待交还。";
        Capacity cap = capacity();
        String mode = automatic ? (cap.limit > 0 ? "自动" : "自动默认 " + UNLIMITED_AUTO)
                : "固定请求 " + requested;
        String budget = cap.limit > 0 ? "上限 " + cap.limit + "，预留 1" : "无人数上限";
        int busy = swarm == null ? 0 : (int)pilots.stream().filter(swarm::busy).count();
        long mining = pilots.stream().filter(p -> !p.dead() && p.unit().mineTile != null).count();
        String progress = lastFinish < 0 ? "尚无完工" :
                "完工 " + completed + " 次，距上次完工 " + (long)Math.max(0, (state.tick-lastFinish)/60) + " 秒";
        return mode + "，" + budget + "，其他玩家 " + cap.others + "，目标 " + target(cap)
                + "，在岗 " + pilots.size() + "，有工位 " + busy + "，手采 " + mining
                + "，返仓 " + returning.size() + "，" + progress;
    }

    private boolean valid() {
        if (server != net.server() || !OfflineCrew.mayCommand(owner) || owner.team() != team || !eligible(team))
            return false;
        for (var p : pilots) if (!OfflineCrew.owns(p) || p.team() != team) return false;
        for (var p : returning) if (!OfflineCrew.owns(p) || p.team() != team) return false;
        return true;
    }

    /** Server join notifications and paused frames count too. Never edit a roster mid payment. */
    public void reconcile() {
        if (owner == null || changing || pending) return;
        changing = true;
        try {
            if (!valid()) {
                reset();
                result = "授权、席位或游戏条件已变化，助手已停用。";
                return;
            }
            Capacity cap = capacity();
            int wanted = Math.min(target(cap), Math.max(0, cap.room() - returning.size()));
            if (pilots.size() > wanted) shrink(wanted);
            // A full server must be able to admit a real player even with goods in transit.
            while (pilots.size() + returning.size() > cap.room()) {
                var p = returning.stream().filter(this::canReturnHere).findFirst()
                        .orElse(returning.get(returning.size() - 1));
                returning.remove(p);
                nextDeposit.remove(p);
                OfflineCrew.release(p);
            }
            if (!automatic && requested == 0 && returning.isEmpty()) { reset(); return; }
            if (pilots.size() < wanted) {
                // Bound work per update, never the requested roster. Large hosts grow in batches.
                int count = Math.min(64, wanted - pilots.size());
                for (int i = 0; i < count; i++) pilots.add(OfflineCrew.spawn(owner, ++serial));
                if (swarm == null)
                    swarm = new Swarm(pilots, tile -> Access.OPEN, message -> Log.debug("[industry] @", message));
                else swarm.resize(List.copyOf(pilots));
            }
        } catch (RuntimeException e) {
            reset();
            result = "席位异常，已停止。";
            Log.err(e);
        } finally {
            changing = false;
        }
    }

    private boolean canReturnHere(Player p) {
        var u = p.unit();
        var c = u.closestCore();
        return u.stack.amount == 0 || c != null && c.team == team && c.items == team.core().items
                && u.within(c, itemTransferRange) && p.within(c, itemTransferRange)
                && c.storageCapacity - c.items.get(u.stack.item) >= u.stack.amount;
    }

    private void shrink(int wanted) {
        var retiring = new ArrayList<Player>();
        // Prefer free hands and keep existing work whenever a different pilot can leave.
        for (int pass = 0; pass < 3 && pilots.size() > wanted; pass++) {
            for (int i = pilots.size()-1; i >= 0 && pilots.size() > wanted; i--) {
                var p = pilots.get(i);
                if ((pass < 2 && p.unit().stack.amount > 0) || (pass == 0 && swarm.busy(p))) continue;
                retiring.add(pilots.remove(i));
            }
        }
        returning.addAll(retiring);
        swarm.resize(List.copyOf(pilots));
        for (var p : retiring) if (p.unit().stack.amount == 0) {
            OfflineCrew.release(p);
            returning.remove(p);
        }
    }

    public void before() {
        if (owner == null) return;
        if (!valid()) { reset(); return; }
        if (!returning.isEmpty()) recall();
        if (swarm != null && !pilots.isEmpty()) {
            pending = true;
            swarm.tick(floors);
        }
    }

    public void after() {
        if (!pending) return;
        pending = false;
        if (valid()) swarm.settle();
        else reset();
    }

    public void stop() {
        if (swarm != null) swarm.stop();
        swarm = null;
        pending = automatic = false;
        requested = 0;
        completed = 0;
        lastFinish = -1;
        for (var p : pilots) {
            if (OfflineCrew.owns(p) && p.unit().stack.amount > 0) returning.add(p);
            else OfflineCrew.release(p);
        }
        pilots.clear();
        if (returning.isEmpty()) reset();
    }

    // Do not credit carried stock, teleport or burn at a full receiver on an ordinary stop.
    private void recall() {
        for (var it = returning.iterator(); it.hasNext();) {
            var p = it.next();
            var u = p.unit();
            var c = u.closestCore();
            if (u.stack.amount > 0) {
                if (c == null || !Flight.approach(u, c, itemTransferRange * .8f)
                        || !canReturnHere(p) || state.tick < nextDeposit.getOrDefault(p, 0d)) continue;
                nextDeposit.put(p, state.tick + Math.max(1f, 60f * state.rules.itemDepositCooldown));
                try { Call.transferInventory(p, c); }
                catch (ValidateException refused) { continue; }
                if (u.stack.amount > 0) continue;
            }
            nextDeposit.remove(p);
            OfflineCrew.release(p);
            it.remove();
        }
        if (returning.isEmpty() && !automatic && requested == 0) reset();
    }

    /** A world change, lost commissioning player or broken roster never auto-restarts. */
    public void reset() {
        if (swarm != null) swarm.stop();
        swarm = null;
        for (var p : pilots) OfflineCrew.release(p);
        for (var p : returning) OfflineCrew.release(p);
        pilots.clear();
        returning.clear();
        owner = null;
        team = null;
        pending = automatic = false;
        requested = serial = 0;
        completed = 0;
        lastFinish = -1;
        nextDeposit.clear();
        result = "工业助手已停止。";
    }
}
