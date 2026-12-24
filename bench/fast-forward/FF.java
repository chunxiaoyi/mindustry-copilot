import arc.*; import arc.backend.headless.*; import arc.files.*; import arc.mock.*; import arc.util.*;
import mindustry.*; import mindustry.core.*; import mindustry.game.*; import mindustry.gen.*; import mindustry.io.*; import mindustry.mod.*; import mindustry.net.*; import mindustry.net.Net; import mindustry.ui.*;
import static mindustry.Vars.*;
public class FF{
    public static void main(String[] a){
        Log.level = Log.LogLevel.err; Vars.platform = new Platform(){}; Vars.net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            @Override public void init(){
                Core.settings.setDataDirectory(new Fi("/tmp/ff/data" + ProcessHandle.current().pid())); loadLocales = false; headless = true;
                Vars.loadSettings(); Vars.init(); UI.loadColors(); Fonts.loadContentIconsHeadless();
                content.createBaseContent(); mods.loadScripts(); content.createModContent(); content.init(); mods.loadModPatches(); bases.load();
                logic = new Logic(); netServer = new NetServer(); Time.setDeltaProvider(() -> 1f);
                Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
                try{
                    Fi f = new Fi(a[0]);
                    for(int k = 0; k < 2; k++){
                        long t = System.nanoTime(); logic.reset(); SaveIO.load(f); logic.play(); state.rules.canGameOver = false; long l = System.nanoTime();
                        int n = Integer.parseInt(a[1]);
                        for(int i = 0; i < n; i++){ asyncCore.begin(); logic.update(); asyncCore.end(); }
                        long e = System.nanoTime(); Fi o = new Fi("/tmp/ff/o" + ProcessHandle.current().pid() + ".msav"); SaveIO.save(o); long s = System.nanoTime();
                        System.out.printf("%s builds=%d units=%d load=%dms run %ds game in %dms save=%dms %n", f.name(), Groups.build.size(), Groups.unit.size(), (l - t) / 1000000, n / 60, (e - l) / 1000000, (s - e) / 1000000);
                    }
                }catch(Throwable x){ x.printStackTrace(); }
                System.out.flush(); Runtime.getRuntime().halt(0);
            }
        }, 0f, t -> { t.printStackTrace(); Runtime.getRuntime().halt(1); });
    }
}
