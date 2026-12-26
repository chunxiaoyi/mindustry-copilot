import arc.*;
import arc.backend.headless.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.server.*;
import java.util.*;

/** Standalone smoke test on the assembled jar in an isolated headless server.
 * Run a single solo benchmark with no real clients. Also test with -Dclaudectl.booth=true. */
public class SwarmCheck extends ServerLauncher{
    static int stage;
    static Player lead;
    static final String base = "mindustry_copilot";
    static final boolean booth = Boolean.getBoolean("claudectl.booth");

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
        new HeadlessApplication(new SwarmCheck(), 0f, t -> {
            t.printStackTrace();
            System.exit(1);
        });
    }

    static void expect(boolean ok, String msg){
        if(!ok) throw new AssertionError(msg);
    }

    static void check(int n, boolean spawned){
        var names = new HashSet<String>();
        var ids = new HashSet<String>();
        var units = new HashSet<Integer>();
        for(Player p : Groups.player){
            expect(p.team() == lead.team(), "wrong team");
            expect(p.name.length() <= Vars.maxNameLength, "overlong name");
            names.add(p.name);
            ids.add(p.uuid());
            if(!p.dead()) units.add(p.unit().id);
        }
        expect(Groups.player.size() == n && ids.size() == n, "expected " + n + " unique seats, got " + names);
        for(int i = 1; i <= n; i++) expect(names.contains(base + (i == 1 ? "" : "_" + i)), "wrong name " + names);
        if(spawned){
            expect(units.size() == n, "not all pilots spawned " + units);
            expect(Groups.unit.count(u -> u.spawnedByCore) == n, "orphaned units");
        }
    }

    static void chat(String s, int n){
        Vars.netServer.clientCommands.handleMessage("/swarm" + s, lead);
        check(n, false);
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
        if(!Vars.state.isPlaying()) return;
        double t = Vars.state.tick;
        if(stage == 0 && t >= 200){
            lead = Groups.player.find(p -> p.name.equals(base));
            expect(lead != null, "lead name");
            check(1, true);
            if(!booth){
                chat(" 4", 1);
                lead.admin = true;
            }
            Vars.netServer.clientCommands.handleMessage("/swarm it", lead);
            int room = Vars.netServer.admins.getPlayerLimit() - 1;
            expect(Groups.player.size() >= 1 && (room < 0 || Groups.player.size() <= room), "adaptive size");
            chat(" 4", 4);
            chat("", 4);
            chat(" 4", 4);
            for(String bad : new String[]{" 0", " -1", " 2.5", " 2147483648", " 999999999999", " test"}) chat(bad, 4);
            stage++;
        }else if(stage == 1 && t >= 1000){
            check(4, true);
            chat(" 2", 2);
            stage++;
        }else if(stage == 2 && t >= 1300){
            check(2, true);
            chat(" 8", 8);
            stage++;
        }else if(stage == 3 && t >= 2000){
            check(8, true);
            chat(" 1", 1);
            stage++;
        }else if(stage == 4 && t >= 2500){
            check(1, true);
            System.out.println("Swarm commands passed, booth=" + booth);
            stage++;
        }
    }
}
