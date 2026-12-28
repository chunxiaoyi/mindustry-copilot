import arc.func.Cons;
import mindustry.net.*;
import mindustry.gen.*;
import mindustry.core.NetServer;
import static mindustry.Vars.*;
import java.util.*;
/** Isolated lifecycle check. No sockets. */
final class MemoryTransport implements Net.NetProvider {
    final List<NetConnection> peers=new ArrayList<>();
    MenuCallPacket menu;
    public void hostServer(int port){}
    public void closeServer(){}
    public Iterable<? extends NetConnection> getConnections(){ return peers; }
    public void connectClient(String h,int p,Runnable done){throw new UnsupportedOperationException();}
    public void sendClient(Object v,boolean r){ throw new UnsupportedOperationException(); }
    public void disconnectClient(){}
    public void discoverServers(Cons<Host> c, Runnable d){}
    public void pingHost(String h,int p,Cons<Host> c, Cons<Exception> f){}
    void leave(){
        var c=peers.remove(0);
        c.close();
        arc.Events.fire(new mindustry.game.EventType.PlayerLeave(c.player));
        c.player.remove();
    }
    void join(){
        var p=Player.create(); p.name="probe"; p.team(state.rules.defaultTeam);
        p.con=new NetConnection("127.0.0.1"){
            public void send(Object obj,boolean reliable){
                if(obj instanceof MenuCallPacket packet)menu=packet;
            }
            public void close(){hasDisconnected=true;}
            public boolean isConnected(){return !hasDisconnected;}
        };
        p.con.uuid=UUID.randomUUID().toString();
        p.con.usid=UUID.randomUUID().toString(); p.con.player=p;
        peers.add(p.con);
        NetServer.connectConfirm(p);
    }
}
