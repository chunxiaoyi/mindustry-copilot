package exam;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.mock.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.net.Net;
import mindustry.ui.*;

import java.util.*;

import static mindustry.Vars.*;

/** java -cp server.jar{:|;}build exam.Main scene=exam.scenes.Wave75 answer=exam.answers.Wait seeds=5 name=value… prints one line of JSON per run */
public class Main{
    static final Map<String, String> v = new LinkedHashMap<>();
    static int seed, last;
    static Exam e;
    static Scene scene;
    static Answer answer;

    public static void main(String[] a){
        for(String s : a){ String[] kv = s.split("=", 2); v.put(kv[0], kv.length > 1 ? kv[1] : ""); }
        seed = Integer.parseInt(v.getOrDefault("seed", "1"));
        last = seed + Integer.parseInt(v.getOrDefault("seeds", "1"));
        Log.level = Log.LogLevel.err;
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){ loop(); }
        }, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    static void boot(){
        Fi dir = new Fi(System.getProperty("java.io.tmpdir")).child("exam-data-" + ProcessHandle.current().pid());
        Core.settings.setDataDirectory(dir);
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init();
        UI.loadColors(); Fonts.loadContentIconsHeadless();
        content.createBaseContent(); mods.loadScripts(); content.createModContent(); content.init(); mods.loadModPatches();
        bases.load();
        logic = new Logic(); netServer = new NetServer();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        Runtime.getRuntime().addShutdownHook(new Thread(() -> dir.deleteDirectory()));
    }

    static void loop(){
        try{
            if(e == null){
                if(seed >= last){ Separate.closeWorker(); System.out.flush(); System.exit(0); }
                Mathf.rand.setSeed(seed * 7919L + 17);
                e = new Exam(v, seed);
                scene = (Scene)Class.forName(v.get("scene")).getDeclaredConstructor().newInstance();
                answer = scene instanceof Paper ? new Separate(v.get("answer")) :
                    (Answer)Class.forName(v.get("answer")).getDeclaredConstructor().newInstance();
                scene.setup(e);
                if(scene instanceof Paper p) p.start(e, answer);
                else answer.begin(e);
            }
            for(int i = 0; i < 600; i++){
                asyncCore.begin();
                scene.tick(e);
                if(scene instanceof Paper p) p.play(e, answer);
                else answer.tick();
                logic.update();
                asyncCore.end();
                e.tick++;
                Exam.Mark m = scene.mark(e);
                if(m != null){
                    StringBuilder b = new StringBuilder("{\"scene\":\"" + v.get("scene") + "\",\"answer\":\"" + v.get("answer") + "\",\"seed\":" + seed + ",\"pass\":" + m.pass() + ",\"why\":\"" + m.why() + "\"");
                    m.numbers().forEach((k, x) -> b.append(",\"" + k + "\":" + (x instanceof Number || x instanceof Boolean ? x : "\"" + x + "\"")));
                    System.out.println(b.append("}"));
                    e = null; seed++;
                    return;
                }
            }
        }catch(Throwable t){ t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); }
    }
}
