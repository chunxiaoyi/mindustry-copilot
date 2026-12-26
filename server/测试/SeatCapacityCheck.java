package claudectl;

import arc.Core;
import arc.Events;
import arc.func.Cons;
import arc.mock.MockApplication;
import arc.struct.Seq;
import mindustry.core.*;
import mindustry.game.EventType.*;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Packets.ConnectPacket;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Exercise the v160.9 admission, confirmation and leave handlers without a socket or client. */
public final class SeatCapacityCheck{
    private static final Seq<NetConnection> links = new Seq<>();
    private static final Seq<Runnable> posted = new Seq<>();
    private static int last = -1;

    private static final class Offline implements Net.NetProvider{
        public void connectClient(String s, int port, Runnable r){ throw new UnsupportedOperationException(); }
        public void sendClient(Object packet, boolean reliable){ throw new UnsupportedOperationException(); }
        public void disconnectClient(){}
        public void discoverServers(Cons<Host> found, Runnable done){ done.run(); }
        public void pingHost(String s, int port, Cons<Host> ok, Cons<Exception> fail){ throw new UnsupportedOperationException(); }
        public void hostServer(int port){}
        public Iterable<? extends NetConnection> getConnections(){ return links; }
        public void closeServer(){}
    }

    private static Player enter(int id){
        NetConnection c = new NetConnection("192.0.2." + id){
            public void send(Object object, boolean reliable){}
            public void close(){}
        };
        links.add(c);
        int before = SeatCapacity.available();
        ConnectPacket p = new ConnectPacket();
        p.name = "Observer " + id;
        p.locale = "en";
        p.uuid = "test-seat-" + id;
        p.usid = "link-" + id;
        p.version = Version.build;
        p.versionType = Version.type;
        p.mods = new Seq<>();
        net.handleServerReceived(c, p);
        expect(!c.kicked && c.player != null && !c.player.isAdded(), "loading player not accepted");
        expect(last == before - 1, "reserve before connectConfirm");
        return c.player;
    }

    private static void seats(int expected){
        int actual = SeatCapacity.available();
        expect(actual == expected, "capacity " + actual + " expected " + expected);
    }

    private static void check(){
        yard();
        net = new Net(new Offline());
        netServer = new NetServer(){
            @Override public void sendWorldAndAssets(Player p){} // hold the client in the loading phase
        };
        try{ net.host(0); }
        catch(java.io.IOException e){ throw new AssertionError(e); }
        SeatCapacity.init(() -> last = SeatCapacity.available());
        Seat.player.add();
        Player helper = Seat.create(2);
        People.crew.add(helper);
        helper.add();
        netServer.admins.setPlayerLimit(30);
        seats(29);
        Player a = enter(1);
        Player b = enter(2);
        seats(27);
        Events.fire(new PlayerConnect(a));
        NetServer.connectConfirm(b);
        NetServer.connectConfirm(a);
        NetServer.connectConfirm(a);
        expect(last == 27 && Groups.player.size() == 4, "duplicate admission or confirmation");
        b.team(Team.crux);
        b.name = helper.name;
        seats(27);
        Player spectator = Player.create();
        spectator.team(Team.derelict);
        spectator.add();
        seats(26);
        spectator.remove();
        helper.remove();
        seats(27);

        // During a world transition confirmed clients are temporarily out of Groups.
        a.remove();
        b.remove();
        seats(27);
        NetServer.connectConfirm(a);
        NetServer.connectConfirm(b);
        expect(last == 27, "counted a map reload as a new connection");
        netServer.admins.setPlayerLimit(72);
        seats(69);
        netServer.admins.setPlayerLimit(3);
        seats(0);
        netServer.admins.setPlayerLimit(1);
        seats(0);
        expect(a.isAdded() && b.isAdded() && !a.con.kicked && !b.con.kicked, "removed human player");
        netServer.admins.setPlayerLimit(0);
        seats(8);
        expect(SeatCapacity.capacity(-1, 100) == 8, "unbounded fallback");
        netServer.admins.setPlayerLimit(30);

        var original = Core.app;
        try{
            Core.app = new MockApplication(){
                @Override public void post(Runnable r){ posted.add(r); }
            };
            NetServer.onDisconnect(a, "leaving");
        }finally{
            Core.app = original;
        }
        expect(posted.any(), "missing after-leave notification");
        posted.each(Runnable::run);
        expect(last == 28 && !a.isAdded(), "replenish only after removal");
        links.remove(a.con, true);
        Player back = enter(1);
        NetServer.connectConfirm(back);
        seats(27);
        Player cancelled = enter(3);
        seats(26);
        NetServer.onDisconnect(cancelled, "cancel during loading");
        seats(27);
        Player rejected = enter(4);
        rejected.con.kicked = true;
        seats(27);
        expect(netServer.admins.getPlayerLimit() == 30, "host rule changed");
    }

    public static void main(String[] args){
        start(SeatCapacityCheck::check);
    }
}
