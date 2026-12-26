import arc.*;
import arc.backend.headless.HeadlessApplication;
import arc.func.Cons;
import arc.util.Time;
import mindustry.Vars;
import mindustry.core.Platform;
import mindustry.game.EventType.GameOverEvent;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.server.ServerLauncher;
import java.util.List;

/** Isolated benchmark. The engine still hosts, but no game socket can accept a player. */
public final class OfflineServer extends ServerLauncher{
    static final boolean fast = Boolean.getBoolean("lab.fast");
    static final String fault = System.getProperty("lab.inject", "");
    static final long parent = Long.getLong("lab.parent", -1L);
    static final Offline transport = new Offline();
    boolean started, injected;
    long last;

    static final class Offline implements Net.NetProvider{
        public void connectClient(String s, int i, Runnable r){ throw new UnsupportedOperationException(); }
        public void sendClient(Object o, boolean b){ throw new UnsupportedOperationException(); }
        public void disconnectClient(){}
        public void discoverServers(Cons<Host> c, Runnable done){ done.run(); }
        public void pingHost(String h, int p, Cons<Host> c, Cons<Exception> error){ throw new UnsupportedOperationException(); }
        public void hostServer(int port){ System.out.println("LAB_OFFLINE " + System.getProperty("lab.token")); }
        public Iterable<? extends NetConnection> getConnections(){ return List.of(); }
        public void closeServer(){}
    }

    public static void main(String[] args){
        System.out.println("LAB_PID " + ProcessHandle.current().pid());
        try{
            var field = ServerLauncher.class.getDeclaredField("args");
            field.setAccessible(true);
            field.set(null, new String[0]);
        }catch(ReflectiveOperationException e){ throw new IllegalStateException(e); }
        Vars.platform = new Platform(){
            @Override public Net.NetProvider getNet(){ return transport; }
        };
        Vars.net = new Net(transport);
        new HeadlessApplication(new OfflineServer(), fast ? 0f : 1f / 60f, t -> {
            t.printStackTrace();
            Runtime.getRuntime().halt(1);
        });
    }

    @Override public void init(){
        super.init();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new arc.mock.MockGraphics(){
            @Override public float getDeltaTime(){ return 1f / 60f; }
            @Override public int getFramesPerSecond(){ return 60; }
        };
    }

    @Override public void update(){
        super.update();
        if(parent > 0 && System.nanoTime() - last > 1_000_000_000L &&
            !ProcessHandle.of(parent).map(ProcessHandle::isAlive).orElse(false)) Runtime.getRuntime().halt(92);
        if(!Vars.state.isGame() || !Vars.net.server()) return;
        if(!started){
            System.out.println("LAB_READY " + System.getProperty("lab.token") + " " + Vars.state.map.plainName());
            started = true;
        }
        long clock = System.nanoTime();
        if(clock - last > 1_000_000_000L){
            System.out.println("LAB_CLOCK " + (long)Vars.state.tick + " " + Vars.state.wave + " " + Vars.state.isPaused());
            last = clock;
        }
        if(!fault.isEmpty() && !injected && Vars.state.tick >= 300){
            injected = true;
            Player p = Groups.player.find(q -> q.name.equals(fault.startsWith("lead") ?
                "mindustry_copilot" : "mindustry_copilot_2"));
            if(p == null) throw new IllegalStateException("missing injection target");
            System.out.println("LAB_INJECT " + fault);
            if(fault.contains("kick")) p.con.kicked = true;
            else if(fault.contains("team")) p.team(Team.crux);
            else if(fault.contains("shrink")){
                Player lead = Groups.player.find(q -> q.name.equals("mindustry_copilot"));
                lead.admin = true;
                Vars.netServer.clientCommands.handleMessage("/swarm 1", lead);
            }
            else if(fault.contains("death")) p.unit().kill();
            else if(fault.contains("crash")) Runtime.getRuntime().halt(91);
            else p.remove();
            if(fault.contains("finish")) Events.fire(new GameOverEvent(Team.sharded));
        }
    }
}
