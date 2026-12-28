package industry;

import arc.util.Log;
import java.util.IdentityHashMap;
import java.util.UUID;
import mindustry.ai.UnitStance;
import mindustry.ai.types.CommandAI;
import mindustry.content.UnitTypes;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Payloadc;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.net.NetConnection;
import mindustry.net.ValidateException;
import mindustry.world.blocks.storage.CoreBlock;

import static mindustry.Vars.*;

/** In-process core pilots, created only by the authority. Never control a network client. */
public final class OfflineCrew {
    private OfflineCrew() {}

    // NetServer.sync disconnects a remote player without a connection. This is not a network
    // peer. It never joins the provider, receives no snapshots and retains vanilla rate limits.
    private static final class LocalConnection extends NetConnection {
        LocalConnection(Player pilot) {
            super("industry-" + pilot.id);
            player = pilot;
            uuid = "industry-" + UUID.randomUUID();
            usid = UUID.randomUUID().toString();
        }

        @Override public void send(Object packet, boolean reliable) {}
        @Override public void close() { hasDisconnected = true; }
        // The command owner explicitly withdraws this seat and notifies snapshot recipients.
        // NetServer.onDisconnect would silently remove a transport-less, unconfirmed peer.
        boolean available() { return !hasDisconnected && !kicked; }
    }

    private static final class Pilot extends Player {
        int bindings;

        @Override public void unit(Unit next) {
            // Player.clearUnit would reset even a stale unit's new controller.
            if (unit != null && unit.controller() != this) unit = null;
            if (next != null && next != unit) bindings++;
            super.unit(next);
        }

        @Override public void update() {
            // Player.update otherwise copies our team to a unit another player took.
            if (unit == null || unit.controller() == this) super.update();
        }
    }

    private record Seat(int pilotId, LocalConnection connection, Team team, Unit body, int id, boolean borrowed, int binding) {}
    private static final IdentityHashMap<Player, Seat> seats = new IdentityHashMap<>();

    /** An offline owner, the desktop host, or a confirmed server administrator. */
    public static boolean mayCommand(Player owner) {
        if (owner == null || net.client() || !state.isGame() || !owner.isAdded() || seats.containsKey(owner))
            return false;
        if (owner == player) return owner.con == null && (!net.active() || !headless);
        var c = owner.con;
        if (!net.server() || !owner.admin || c == null || c.player != owner || !c.hasConnected ||
                c.hasDisconnected || c.kicked || !c.isConnected() || c.uuid == null || c.uuid.isBlank() ||
                c.usid == null || c.usid.isBlank())
            return false;
        for (var peer : net.getConnections()) {
            if (peer == c) return netServer.admins.getInfoOptional(c.uuid) != null &&
                    netServer.admins.isAdmin(c.uuid, c.usid);
        }
        return false;
    }

    public static Player spawn(Player owner, int number) {
        if (!mayCommand(owner) || number < 1 || owner.team().core() == null)
            throw new IllegalArgumentException("authorized owner and core required");
        var core = owner.team().core();
        var pilot = new Pilot();
        pilot.name = "mindustry_copilot" + (number == 1 ? "" : "_" + number);
        if (Groups.player.contains(p -> p.name.equals(pilot.name))) pilot.name += "_" + pilot.id;
        pilot.color.set(owner.team().color);
        pilot.team(owner.team());
        var connection = new LocalConnection(pilot);
        pilot.con = connection;
        pilot.add();
        try {
            Call.playerSpawn(core.tile, pilot);
            Unit u = pilot.unit();
            if (u == null) throw new IllegalStateException("missing core unit");
            var seat = new Seat(pilot.id, connection, owner.team(), u, u.id, false, 1);
            seats.put(pilot, seat);
            if (!controls(pilot, seat) || pilot.dead() || u.team != owner.team() ||
                    u.core() == null || u.core().items != core.items)
                throw new IllegalStateException("core pilot unavailable");
            // Clear only our own spawn snapshot, once. No remote peer sends this unit positions.
            u.lastUpdated(0L);
            return pilot;
        } catch (RuntimeException failure) {
            if (seats.containsKey(pilot)) release(pilot);
            else if (pilot.isAdded()) pilot.remove();
            throw failure;
        }
    }

    public static boolean owns(Player pilot) {
        Seat seat = seats.get(pilot);
        return !net.client() && seat != null && controls(pilot, seat) && seat.connection.available()
                && !pilot.dead() && seat.body.lastUpdated() == 0L;
    }

    private static boolean controls(Player pilot, Seat seat) {
        return pilot instanceof Pilot p && p.bindings == seat.binding && pilot != player &&
                pilot.id == seat.pilotId && pilot.isAdded() &&
                pilot.con == seat.connection && seat.connection.player == pilot &&
                pilot.unit() == seat.body && seat.body.id == seat.id && seat.body.isAdded() &&
                seat.body.spawnedByCore != seat.borrowed && (!seat.borrowed || seat.body.type == UnitTypes.mega) &&
                seat.body.controller() == pilot && seat.body.team == seat.team && pilot.team() == seat.team;
    }

    public static boolean mounted(Player pilot) {
        return owns(pilot) && seats.get(pilot).borrowed;
    }

    private static boolean empty(Unit u) {
        return u.stack.amount == 0 && (!(u instanceof Payloadc carrier) || !carrier.hasPayload());
    }

    // The caller selects an entrusted unit and releases any mining assignment.
    // Check again immediately before control. The current pilot's own build queue
    // may still be active at the preview, but must be parked before the switch.
    public static boolean canMount(Player pilot, Unit target) {
        if (!owns(pilot) || seats.get(pilot).borrowed || !empty(pilot.unit()) ||
                !state.isGame() || !state.rules.possessionAllowed || target == null ||
                target.type != UnitTypes.mega || target.team != pilot.team() || target.spawnedByCore ||
                !target.isValid() || !target.isAdded() || Groups.unit.getByID(target.id) != target ||
                !target.isAI() || !target.playerControllable() ||
                target.core() == null || pilot.unit().core() == null || target.core().items != pilot.unit().core().items ||
                target.mineTile != null || target.plans.size != 0 || !empty(target) ||
                target.flag != 0 || target.lastCommanded != null ||
                !(target.controller() instanceof CommandAI ai) || ai.getClass() != CommandAI.class ||
                ai.unit() != target || ai.command != target.type.defaultCommand ||
                ai.targetPos != null || ai.targetBuild != null || ai.attackTarget != null ||
                ai.group != null || ai.commandQueue.any()) return false;
        // Only the default automatic stance may remain after a mining handoff.
        int stance = ai.stances.nextSetBit(0);
        if (stance >= 0 && (stance != UnitStance.mineAuto.id || ai.stances.nextSetBit(stance + 1) >= 0))
            return false;
        for (Seat s : seats.values()) if (s.body == target) return false;
        for (Player p : Groups.player) if (p.unit() == target) return false;
        return true;
    }

    public static boolean mount(Player pilot, Unit target) {
        if (!canMount(pilot, target) || pilot.unit().plans.size != 0 || pilot.unit().mineTile != null)
            return false;
        var before = seats.get(pilot);
        int id = target.id;
        try {
            Call.unitControl(pilot, target);
        } catch (ValidateException denied) {
            return false;
        }
        return bind(pilot, before, target, id, true);
    }

    /** Vanilla releases the borrowed unit, then docks or spawns a new core unit. */
    public static boolean returnToCore(Player pilot) {
        if (!mounted(pilot) || !state.isGame()) return false;
        var before = seats.get(pilot);
        var u = before.body;
        var core = pilot.bestCore();
        if (!empty(u) || u.plans.size != 0 || u.mineTile != null || core == null ||
                !core.isValid() || core.team != before.team || u.core() == null || u.core().items != core.items ||
                !(core.block instanceof CoreBlock base) || !base.allowSpawn || !base.unitType.supportsEnv(state.rules.env))
            return false;
        try {
            Call.unitClear(pilot);
        } catch (ValidateException denied) {
            return false;
        }
        var next = pilot.unit();
        return next != null && next != u && bind(pilot, before, next, next.id, false);
    }

    // Both native calls fire synchronous events. Never adopt a substitute or
    // overwrite a seat retired by an event, and never touch a new controller.
    private static boolean bind(Player pilot, Seat before, Unit body, int id, boolean borrowed) {
        var next = new Seat(before.pilotId, before.connection, before.team, body, id, borrowed, before.binding + 1);
        if (seats.get(pilot) != before || !controls(pilot, next) || !before.connection.available() ||
                pilot.dead() || body.core() == null) return false;
        body.lastUpdated(0L);
        seats.put(pilot, next);
        return true;
    }

    // Regular stops fly home before release. Forced departures may only return carried
    // items in range, to a same-team core with actual room. Never credit a distant pool.
    private static void returnCargo(Player pilot, Unit body) {
        if (body.stack.amount == 0) return;
        var core = body.closestCore();
        if (!pilot.dead() && core != null && core.team == pilot.team() &&
                body.within(core, itemTransferRange) && pilot.within(core, itemTransferRange) &&
                core.storageCapacity - core.items.get(body.stack.item) >= body.stack.amount) {
            try {
                Call.transferInventory(pilot, core);
            } catch (ValidateException denied) {
                Log.warn("[industry] Deposit denied during release of @", pilot.name);
            }
        }
        if (body.stack.amount > 0)
            Log.warn("[industry] @ leaving with @ unreturned @", pilot.name, body.stack.amount, body.stack.item);
    }

    /** Release our original seat only. Losing its unit does not authorize removal of the replacement. */
    public static void release(Player pilot) {
        Seat seat = seats.remove(pilot);
        if (seat == null || !(pilot instanceof Pilot p) || net.client() || p == player ||
                p.id != seat.pilotId || p.con != seat.connection || seat.connection.player != p) return;
        boolean controlled = controls(p, seat);
        if (controlled) {
            seat.body.plans.clear();
            seat.body.mineTile = null;
            if (seat.connection.available()) returnCargo(p, seat.body);
            else if (seat.body.stack.amount > 0)
                Log.warn("[industry] Disconnected @ has @ unreturned @", p.name, seat.body.stack.amount, seat.body.stack.item);
            // A deposit event can synchronously change control.
            controlled = controls(p, seat);
        }
        if (p.isAdded()) {
            p.remove();
            if (controlled && !seat.borrowed && seat.body.isAdded() && seat.body.id == seat.id &&
                    seat.body.spawnedByCore && !seat.body.isPlayer()) Call.unitDespawn(seat.body);
            Call.playerDisconnect(seat.pilotId);
        }
        seat.connection.close();
    }
}
