package industry;

import arc.util.Log;
import java.util.IdentityHashMap;
import java.util.UUID;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.net.NetConnection;
import mindustry.net.ValidateException;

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
        void retire() {
            // Player.remove calls clearUnit, which resets even a stale unit's new controller.
            if (unit != null && unit.controller() != this) unit = null;
            remove();
        }
    }

    private record Seat(int pilotId, LocalConnection connection, Unit body, int id) {}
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
            var seat = new Seat(pilot.id, connection, u, u.id);
            seats.put(pilot, seat);
            if (!controls(pilot, seat) || pilot.dead() || u.team != owner.team() ||
                    u.core() == null || u.core().items != core.items)
                throw new IllegalStateException("core pilot unavailable");
            // Clear only our own spawn snapshot, once. No remote peer sends this unit positions.
            u.lastUpdated(0L);
            return pilot;
        } catch (RuntimeException failure) {
            if (seats.containsKey(pilot)) release(pilot);
            else if (pilot.isAdded()) pilot.retire();
            throw failure;
        }
    }

    public static boolean owns(Player pilot) {
        Seat seat = seats.get(pilot);
        return !net.client() && seat != null && controls(pilot, seat) && seat.connection.available()
                && !pilot.dead() && seat.body.lastUpdated() == 0L;
    }

    private static boolean controls(Player pilot, Seat seat) {
        return pilot != player && pilot.id == seat.pilotId && pilot.isAdded() &&
                pilot.con == seat.connection && seat.connection.player == pilot &&
                pilot.unit() == seat.body && seat.body.id == seat.id && seat.body.isAdded() &&
                seat.body.spawnedByCore && seat.body.controller() == pilot && seat.body.team == pilot.team();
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
            p.retire();
            if (controlled && seat.body.isAdded()) Call.unitDespawn(seat.body);
            Call.playerDisconnect(seat.pilotId);
        }
        seat.connection.close();
    }
}
