import mindustry.Vars;
import mindustry.core.Platform;
import mindustry.net.Net;
import mindustry.server.ServerLauncher;
import java.net.*;

/** Run existing WatchCheck without opening an actual game server or requiring a desktop. */
public class WatchAcceptance extends WatchCheck{
    public static void main(String[] args){
        try{
            try(ServerSocket s = new ServerSocket(0,1,InetAddress.getLoopbackAddress())){
                int n = Watch.available(s.getLocalPort());
                expect(n > s.getLocalPort() && !s.isClosed(), "TCP collision");
            }
            try(DatagramSocket s = new DatagramSocket(0,InetAddress.getLoopbackAddress())){
                int n = Watch.available(s.getLocalPort());
                expect(n > s.getLocalPort() && !s.isClosed(), "UDP collision");
            }
            System.out.println("Watch TCP and UDP collisions passed");
            var f = ServerLauncher.class.getDeclaredField("args");
            f.setAccessible(true);
            f.set(null,new String[0]);
            Vars.platform = new Platform(){
                @Override public Net.NetProvider getNet(){ return OfflineServer.transport; }
            };
            Vars.net = new Net(OfflineServer.transport);
            new App(new WatchAcceptance());
        }catch(Exception e){ throw new AssertionError(e); }
    }

    @Override public void update(){
        super.update();
        if(stage >= 9) System.exit(0);
    }
}
