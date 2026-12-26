package claudectl;

import arc.Core;
import arc.Events;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.net.NetConnection;

import static mindustry.Vars.*;

/** Main-thread seat budget for the whole host, including our lead. Never changes host settings. */
final class SeatCapacity{
    // Without a finite server limit retain the former deployment size.
    private static final int unboundedDefault = 8;
    private static boolean notifying;

    static int capacity(int limit, int others){
        return limit <= 0 ? unboundedDefault : Math.max(0, limit - 1 - Math.max(0, others));
    }

    /** Also queried every Seat.tick, including while paused. No reservation survives a lost connection. */
    static int available(){
        int limit = netServer.admins.getPlayerLimit();
        if(limit <= 0) return unboundedDefault;
        int others = Groups.player.size();
        if(Seat.player != null && Seat.player.isAdded()) others--;
        for(int i = 0; i < People.crew.size; i++) if(People.crew.get(i).isAdded()) others--;

        // v160.9 accepts the connection and sets con.player before PlayerConnect. The player
        // enters Groups only at connectConfirm, and may leave it temporarily during a map load.
        // Use the live connection list so failed loads need no timeout or UUID bookkeeping.
        if(net.server()) for(NetConnection c : net.getConnections()){
            Player p = c.player;
            if(p != null && p.con == c && !p.isAdded() && !c.hasDisconnected && !c.kicked &&
                c.isConnected() && !People.ours(p)) others++;
        }
        return capacity(limit, others);
    }

    static void init(Runnable reconcile){
        Runnable changed = () -> {
            if(notifying || !net.server()) return;
            notifying = true;
            try{ reconcile.run(); }
            finally{ notifying = false; }
        };
        Events.on(PlayerConnect.class, e -> changed.run());
        Events.on(PlayerConnectionConfirmed.class, e -> changed.run());
        // NetServer.onDisconnect fires PlayerLeave *before* p.remove() and hasDisconnected.
        Events.on(PlayerLeave.class, e -> Core.app.post(changed));
    }
}
