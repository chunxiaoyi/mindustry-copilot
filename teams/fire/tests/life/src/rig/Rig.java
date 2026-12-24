package rig;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** The real 160.9 game logic without a window, stepped one tick at a time as fast as the machine allows. */
public class Rig{
    static volatile boolean ready;
    static volatile Throwable failed;

    public static void boot(String dir) throws Exception{
        Log.level = Log.LogLevel.err;
        Fi data = new Fi(dir);
        ApplicationCore core = new ApplicationCore(){
            @Override public void setup(){
                data.deleteDirectory();
                Core.settings.setDataDirectory(data);
                headless = true;
                net = new Net(null);
                tree = new FileTree();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                add(logic = new Logic());
                add(netServer = new NetServer());
                content.init();
            }
            @Override public void init(){
                super.init();
                ready = true;
                Thread.currentThread().interrupt();
            }
        };
        new HeadlessApplication(core, t -> failed = t);
        while(!ready){
            if(failed != null) throw new RuntimeException(failed);
            Thread.sleep(10);
        }
        Time.setDeltaProvider(() -> 1f);
    }

    public static Tiles blank(int w, int h, Block floor, long seed){
        logic.reset();
        Mathf.rand.setSeed(seed);
        state.rules = new Rules();
        state.rules.waves = false;
        state.rules.canGameOver = false;
        state.rules.fire = true;
        state.rules.attributes.set(mindustry.world.meta.Attribute.spores, 0f);
        state.rules.env = mindustry.world.meta.Env.terrestrial | mindustry.world.meta.Env.spores | mindustry.world.meta.Env.oxygen | mindustry.world.meta.Env.groundWater | mindustry.world.meta.Env.groundOil;
        world.beginMapLoad();
        Tiles t = world.resize(w, h);
        for(int x = 0; x < w; x++) for(int y = 0; y < h; y++) t.set(x, y, new Tile(x, y, floor, Blocks.air, Blocks.air));
        world.endMapLoad();
        return t;
    }

    public static void play(){
        state.set(GameState.State.playing);
    }

    public static Building put(Block b, int x, int y, int rot){
        Tile t = world.tile(x, y);
        t.setBlock(b, Team.sharded, rot);
        return t.build;
    }

    public static void tick(){
        Vars.asyncCore.begin();
        logic.update();
        //the game takes this from the frame time, which stands still without a window
        if(!state.isPaused()) state.tick += 1;
        Vars.asyncCore.end();
    }
}
