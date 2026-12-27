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
            if(Boolean.getBoolean("lab.planned")){
                for(String line:java.nio.file.Files.readAllLines(java.nio.file.Path.of("maps.txt")))
                    maps.add(line.trim().split("\\s*\\|\\s*"));
                new App(new Planned());
            }else new App(new WatchAcceptance());
        }catch(Exception e){ throw new AssertionError(e); }
    }

    /** Two entries for the same file, different goals, plus a restart. No real connections. */
    static class Planned extends WatchServer{
        int step;
        long wait;
        @Override public void update(){
            super.update();
            if(!Vars.state.isGame() || Vars.state.tick<6 || here<0) return;
            var pilot=mindustry.gen.Groups.player.find(p->p.name.equals("mindustry_copilot"));
            if(pilot==null) return;
            if(step==0 || step==2 || step==4){
                int wanted=step==0 ? 0 : 1;
                if(here!=wanted || !maps.get(here)[5].equals(System.getProperty("watch.task"))) return;
                if(step==4 && Vars.state.tick>90) return;
                expect(Vars.state.rules.winWave==(wanted==0 ? 30 : 50),"wrong target");
                Vars.netServer.clientCommands.handleMessage("/bug fixture"+step,pilot);
                step++;
                wait=System.nanoTime()+2_000_000_000L;
            }else if(System.nanoTime()>wait){
                String cmd=step==1?"/next":"/again";
                Vars.netServer.clientCommands.handleMessage(cmd,pilot);
                if(step==5){
                    System.out.println("Planned watch passed");
                    System.exit(0);
                }
                step++;
            }
        }
    }

    @Override public void update(){
        super.update();
        if(stage >= 9) System.exit(0);
    }
}
