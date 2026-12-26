package claudectl;

import arc.Core;
import arc.func.Cons;
import arc.mock.MockApplication;
import arc.struct.Seq;
import arc.util.serialization.JsonReader;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Packets.ConnectPacket;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** A real server's connection lifecycle against in-process observers. Never listens on a port. */
public final class SeatYieldCheck{
    private static final Seq<NetConnection> links = new Seq<>();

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

    private static Player enter(int id, int remaining){
        var link = new NetConnection("192.0.2." + id){
            public void send(Object o, boolean reliable){}
            public void close(){}
        };
        links.add(link);
        var p = new ConnectPacket();
        p.name = "Watcher " + id;
        p.uuid = "watcher-id-" + id;
        p.usid = "watcher-link-" + id;
        p.locale = "en";
        p.versionType = Version.type;
        p.version = Version.build;
        p.mods = new Seq<>();
        net.handleServerReceived(link, p);
        expect(!link.kicked && link.player != null && !link.player.isAdded(), "client admitted, still loading");
        expect(Swarm.count() == remaining, "did not yield immediately on admission");
        return link.player;
    }

    private static void disconnect(Player p){
        var old = Core.app;
        var pending = new Seq<Runnable>();
        try{
            Core.app = new MockApplication(){
                @Override public void post(Runnable r){ pending.add(r); }
            };
            NetServer.onDisconnect(p,"test");
            links.remove(p.con, true);
        }finally{
            Core.app = old;
        }
        pending.each(Runnable::run);
        expect(!p.isAdded() && !p.con.kicked, "observer left voluntarily");
    }

    private static void checkNow(int n){
        int actual = Groups.player.count(People::ours);
        expect(Swarm.count() == n && actual == n, "expected " + n + " seats, got " + actual + "/" + Swarm.count());
        expect(People.crew.size == Math.max(0,n-1), "orphaned helper registration");
        expect(n <= SeatCapacity.available(), "exceeded room including pending connections");
        for(var c : links){
            expect(!c.kicked, "disconnected observer");
            if(c.hasConnected) expect(c.player.isAdded(), "removed observer");
        }
        expect(SeatAudit.invalid(true) == 0, "normal yielding counted as unexpected loss");
    }

    private static void settle(int n){
        // Ordinary limits should fill quickly even on the first cold JVM. Allow sliced growth.
        for(int i=0; i<n+3; i++){
            state.tick++;
            Seat.tick();
            expect(Swarm.count() <= SeatCapacity.available(), "transient overbooking");
        }
        checkNow(n);
    }

    private static Unit loadedHelper(boolean denyDeposit){
        Player helper = People.crew.peek();
        var core = us.core();
        Unit u = UnitTypes.gamma.spawn(us,core.x,core.y);
        u.spawnedByCore = true;
        helper.unit(u);
        helper.set(core.x,core.y);
        u.addItem(Items.copper,5);
        if(denyDeposit) helper.itemDepositRate = new arc.util.Ratekeeper(){
            @Override public boolean allow(long spacing, int amount){ return false; }
        };
        return u;
    }

    static void host(){
        yard();
        net = new Net(new Offline());
        netServer = new NetServer(){
            @Override public void sendWorldAndAssets(Player p){}
        };
        try{ net.host(0); }
        catch(java.io.IOException e){ throw new AssertionError(e); }
        netServer.admins.setPlayerLimit(30);
        Swarm.init();
        Seat.wanted = Auto.on = true;
        Seat.sit();
    }

    private static void check(){
        host();
        SeatAudit.start();
        Swarm.begin(Swarm.adaptive);
        Swarm.sync();
        settle(29);
        int before = us.core().items.get(Items.copper);
        Unit returning = loadedHelper(false);
        Player first = enter(1,28);
        expect(!returning.isAdded() && us.core().items.get(Items.copper) == before+5,
            "failed to return reachable cargo");
        int refused = Call.refused;
        Unit blocked = loadedHelper(true);
        Player second = enter(2,27);
        expect(!blocked.isAdded() && us.core().items.get(Items.copper) == before+5 && Call.refused == refused+1,
            "ignored deposit refusal or left an orphaned unit");
        NetServer.connectConfirm(second);
        NetServer.connectConfirm(first);
        second.team(Team.crux);
        checkNow(27);
        disconnect(second);
        checkNow(28);
        second = enter(2,27);
        NetServer.connectConfirm(second);
        checkNow(27);
        Swarm.command("4");
        checkNow(4);
        Swarm.command("128");
        settle(27);
        netServer.admins.setPlayerLimit(6);
        Seat.tick();
        checkNow(3);
        netServer.admins.setPlayerLimit(72);
        settle(69);
        expect(!Swarm.automatic, "lost manual setting");

        // Preserve an authorized lead plan across the forced loss of the last pilot.
        var home = us.core();
        var body = UnitTypes.gamma.spawn(us,home.x,home.y);
        body.spawnedByCore = true;
        Seat.player.unit(body);
        var order = new BuildPlan(50,40,0,Blocks.duo);
        Plan.own(order,"solo");
        body.addBuild(order);
        netServer.admins.setPlayerLimit(3);
        Seat.tick();
        checkNow(0);
        expect(Seat.yielded && Seat.wanted && !Seat.seated(), "zero seats lost the automatic return state");
        expect(!body.isAdded() && Pilot.waiting.contains(order,true), "lead or its job left behind");
        Swarm.command("3");
        settle(0);
        netServer.admins.setPlayerLimit(1);
        settle(0);
        netServer.admins.setPlayerLimit(30);
        settle(3);
        expect(!Seat.yielded && Seat.seated() && Pilot.waiting.contains(order,true), "restored blocked pilot incorrectly");
        Swarm.command("it");
        settle(27);
        var history = new JsonReader().parse(SeatAudit.end());
        int leadRetired = 0, ended = 0, maxSeat = 0;
        for(var row : history){
            String why = row.getString("exit");
            int index = row.getInt("seat");
            maxSeat = Math.max(maxSeat,index);
            expect(row.getInt("end") >= row.getInt("start"), "reversed seat interval");
            if(why.equals("end")) ended++;
            else if(why.equals("capacity") && index == 1) leadRetired++;
            else expect(why.equals("shrink") || why.equals("capacity"), "unexpected exit " + why);
        }
        expect(leadRetired == 1 && ended == 27 && maxSeat == 69, "incomplete seat history " + history.size);
        System.out.println("Seat history: " + history.size + " intervals, peak " + maxSeat + ", yielded lead " + leadRetired);

        // Real world reload. Clients retain their original NetConnections until re-confirmation.
        netServer.admins.setPlayerLimit(3);
        var lead = Seat.player;
        yard();
        Seat.player = lead;
        Auto.on = true;
        Seat.sit();
        SeatAudit.start();
        expect(Seat.yielded && !Seat.seated() && Swarm.count() == 0, "rejoined too early on map load");
        NetServer.connectConfirm(first);
        NetServer.connectConfirm(second);
        settle(0);
        netServer.admins.setPlayerLimit(30);
        settle(27);
        expect(Swarm.automatic, "lost automatic mode on reload");
        netServer.admins.setPlayerLimit(4);
        Seat.tick();
        checkNow(1);
        Player last = enter(3,0);
        expect(Seat.yielded && !Seat.seated(), "failed to give up final seat during connection");
        NetServer.connectConfirm(last);
        checkNow(0);
        disconnect(last);
        checkNow(1);
        SeatAudit.end();

        Seat.player.con.kicked = true;
        Seat.tick();
        expect(!Seat.wanted && !Seat.seated(), "ignored administrator");
        disconnect(second);
        Swarm.command("it");
        settle(0);
        expect(first.isAdded() && !first.con.kicked && !Seat.wanted, "overrode administrative stop");
    }

    public static void main(String[] args){
        start(SeatYieldCheck::check);
    }
}
