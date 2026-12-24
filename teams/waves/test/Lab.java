package claudectl;
import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.mock.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.mod.*;
import mindustry.net.Net;
import mindustry.ui.*;
import mindustry.game.*;
import mindustry.content.*;
import mindustry.world.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;

/** Single process, private save directory. No client init, ports or external maps. */
public class Lab {
    public static void main(String[] args){
        Log.level=Log.LogLevel.err;
        platform=new Platform(){};
        net=new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Fi dir=new Fi(System.getProperty("java.io.tmpdir")).child("isolated");
                Core.settings.setDataDirectory(dir);
                headless=true;loadLocales=false;
                Vars.loadSettings();Vars.init();UI.loadColors();Fonts.loadContentIconsHeadless();
                content.createBaseContent();mods.loadScripts();content.createModContent();content.init();mods.loadModPatches();
                bases.load();logic=new Logic();netServer=new NetServer();
                Time.setDeltaProvider(()->1f);
                Core.graphics=new MockGraphics(){public float getDeltaTime(){return 1f/60f;}};
            }
            public void update(){
                try{ Mathf.rand.setSeed(90371); run(args); System.out.flush();System.exit(0); }
                catch(Throwable e){e.printStackTrace();System.err.flush();Runtime.getRuntime().halt(2);}
            }
        },0f,t->{t.printStackTrace();System.err.flush();Runtime.getRuntime().halt(3);});
    }
    static void run(String[] args) throws Exception{ Bench.run(args); }
    static final Team us=Team.sharded;
    static Building put(Block b,int x,int y,int r){
        world.tile(x,y).setBlock(b,us,r);
        return world.build(x,y);
    }
    static void ticks(int n){
        Player saved=player;player=null;
        try{ for(int i=0;i<n;i++){asyncCore.begin();logic.update();asyncCore.end();} }
        finally{ player=saved; }
    }
}
