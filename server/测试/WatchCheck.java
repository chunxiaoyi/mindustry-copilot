import arc.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.server.*;

/** Run with the real spectator launcher and its chat filter chain in an isolated match. */
public class WatchCheck extends WatchServer{
    int stage;

    public static void main(String[] args){
        try{
            var f = ServerLauncher.class.getDeclaredField("args");
            f.setAccessible(true);
            f.set(null, new String[0]);
        }catch(ReflectiveOperationException e){
            throw new AssertionError(e);
        }
        Vars.platform = new Platform(){};
        Vars.net = new Net(Vars.platform.getNet());
        new App(new WatchCheck());
    }

    static void expect(boolean ok, String why){
        if(!ok) throw new AssertionError(why);
    }

    static String send(Player p, String text){
        return Vars.netServer.admins.filterMessage(p, text);
    }

    @Override public void update(){
        super.update();
        if(!Vars.state.isGame() || Vars.state.tick < 5) return;
        Player p = Groups.player.find(o -> o.name.equals("mindustry_copilot"));
        if(p == null) return;
        switch(stage++){
            case 0 -> {
                expect(Administration.Config.antiSpam.bool() && !p.admin && !p.isLocal(), "real spam filter required");
                expect("hello".equals(send(p, "hello")), "ordinary chat");
                expect(send(p, "hello") == null, "ordinary spam rejected");
                gear(8);
                expect(send(p, "+") == null && send(p, "+") == null, "both keystrokes consumed");
            }
            case 1 -> {
                expect(speed == 12, "8 to 12 via consecutive single pluses, got " + speed);
                send(p, "--");
            }
            case 2 -> {
                expect(speed == 8, "two steps down");
                send(p, "++");
            }
            case 3 -> {
                expect(speed == 12, "two steps up");
                send(p, "+++");
            }
            case 4 -> {
                expect(speed == 64, "speed limit");
                send(p, "---");
            }
            case 5 -> {
                expect(speed == 12, "three steps down");
                send(p, "-----------");
            }
            case 6 -> {
                expect(speed == 0, "pause");
                send(p, "+");
                send(p, "+");
            }
            case 7 -> {
                expect(speed == 2, "unpause");
                for(int v : new int[]{3,6,10,12}){
                    Vars.netServer.clientCommands.handleMessage("/speed "+v,p);
                    expect(speed == v,"numeric gear "+v);
                }
                expect(shift(2,"+++") == 6 && shift(6,"---") == 2, "skip three from a middle gear");
                expect(shift(5,"+") == 6 && shift(5,"-") == 4, "nearest gear for custom speed");
                gear(2);
                expect("hello".equals(p.getInfo().lastSentMessage), "controls leave ordinary chat history alone");
                expect(!shifts("C++") && !shifts("+-") && !shifts("+1"), "keep text intact");
                System.setProperty("watch.annotating", "true");
                send(p, "++");
                System.clearProperty("watch.annotating");
            }
            case 8 -> {
                expect(speed == 2, "annotation has priority");
                Vars.netServer.clientCommands.handleMessage("/swarm 4", p);
                expect(Groups.player.size() == 4, "swarm in spectator mode");
                System.out.println("Watch controls passed");
            }
        }
    }
}
