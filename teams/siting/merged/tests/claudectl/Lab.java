package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.maps.Map;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Runs the real game rules without a window, as fast as the machine can: load a map, build at once, let time pass, measure. */
public class Lab{
    static boolean up;

    static void boot(){
        if(up) return;
        up = true;
        Throwable[] err = {null};
        boolean[] ready = {false};
        Log.useColors = false;
        Log.level = Log.LogLevel.err;
        ApplicationCore core = new ApplicationCore(){
            @Override
            public void setup(){
                Core.settings.setDataDirectory(Core.files.absolute(System.getProperty("lab.data", "/tmp/lab-" + ProcessHandle.current().pid())));
                headless = true;
                net = new Net(null);
                tree = new FileTree();
                Vars.init();
                world = new World();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                add(logic = new Logic());
                add(netServer = new NetServer());
                content.init();
                schematics = new Schematics();
            }

            @Override
            public void init(){
                super.init();
                ready[0] = true;
                //the loop of the application ends here, the test drives the game by itself
                Thread.currentThread().interrupt();
            }
        };
        new HeadlessApplication(core, t -> err[0] = t);
        while(!ready[0]){
            if(err[0] != null) throw new RuntimeException(err[0]);
            Threads.sleep(5);
        }
        Threads.sleep(50);
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new arc.mock.MockGraphics(){
            @Override
            public float getDeltaTime(){
                return 1f / 60f;
            }
        };
    }

    /** @param name like serpulo/littoralShipyard or default/fork */
    static void load(String name){
        boot();
        logic.reset();
        Map m = maps.loadInternalMap(name);
        world.loadMap(m, m.applyRules(Gamemode.survival));
        state.rules.waves = false;
        state.rules.waveTimer = false;
        state.rules.canGameOver = false;
        state.rules.fog = false;
        state.rules.staticFog = false;
        state.rules.attackMode = false;
        state.rules.bannedBlocks.clear();
        state.rules.infiniteResources = false;
        for(Team t : Team.all) if(t != state.rules.defaultTeam){
            t.rules().buildAi = t.rules().rtsAi = t.rules().prebuildAi = false;
            for(Building b : t.data().buildings.copy()) if(t != Team.derelict) b.tile.remove();
        }
        state.set(State.playing);
        player = Player.create();
        player.team(state.rules.defaultTeam);
        logic.play();
        Pilot.reset();
        fill();
    }

    /** An empty stone field with a core in the corner. */
    static void blank(int w, int h){
        boot();
        logic.reset();
        world.loadGenerator(w, h, tiles -> {
            for(int x = 0; x < w; x++) for(int y = 0; y < h; y++) tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            tiles.get(6, 6).setBlock(Blocks.coreNucleus, Team.sharded, 0);
        });
        state.rules = new Rules();
        state.rules.waves = false;
        state.rules.canGameOver = false;
        state.rules.fog = false;
        state.set(State.playing);
        player = Player.create();
        player.team(Team.sharded);
        logic.play();
        Pilot.reset();
        fill();
    }

    static void fill(){
        CoreBuild c = player.team().core();
        if(c != null) for(Item i : content.items()) if(i.isOnPlanet(state.getPlanet()) || state.getPlanet() == null) c.items.set(i, c.storageCapacity);
    }

    /** Puts plans down the way a builder finishes them, one after the other. @return the ones the game refused, with the reason */
    static Seq<String> build(Seq<BuildPlan> plans){
        Seq<String> no = new Seq<>();
        Team t = player.team();
        for(BuildPlan p : plans){
            Tile tile = world.tile(p.x, p.y);
            if(p.breaking){
                if(tile != null && tile.build != null) ConstructBlock.deconstructFinish(tile, tile.block(), null);
                continue;
            }
            if(!Build.validPlace(p.block, t, p.x, p.y, p.rotation)){
                no.add(p.block.name + "@" + p.x + "," + p.y + ": " + Plan.whyNot(p.block, p.x, p.y, p.rotation, null));
                continue;
            }
            ConstructBlock.constructed(tile, p.block, null, (byte)p.rotation, t, p.config);
        }
        return no;
    }

    /** Puts test helpers down that no player can build, like endless sources. */
    static void put(Seq<BuildPlan> plans){
        for(BuildPlan p : plans) ConstructBlock.constructed(world.tile(p.x, p.y), p.block, null, (byte)p.rotation, player.team(), p.config);
    }

    static void run(float seconds){
        //the game takes a local player for a client with sound and input
        Player keep = player;
        player = null;
        try{
            for(int i = 0; i < seconds * 60; i++) logic.update();
        }finally{
            player = keep;
        }
    }

    static Seq<BuildPlan> plans(Schematic s, int x, int y){
        return schematics.toPlans(s, x, y);
    }

    /** ascii: rows of the area, top first */
    static String draw(int x0, int y0, int x1, int y1, @Nullable Seq<BuildPlan> extra){
        StringBuilder s = new StringBuilder();
        IntMap<Character> over = new IntMap<>();
        if(extra != null) for(BuildPlan p : extra) if(!p.breaking) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) over.put(Point2.pack(x, y), glyph(p.block, p.rotation));
        for(int y = y1; y >= y0; y--){
            s.append(String.format("%4d ", y));
            for(int x = x0; x <= x1; x++){
                Tile t = world.tile(x, y);
                Character o = over.get(Point2.pack(x, y));
                if(o != null) s.append(o);
                else if(t == null) s.append(' ');
                else if(t.build != null) s.append(glyph(t.block(), t.build.rotation));
                else if(t.block() != Blocks.air) s.append(t.block().alwaysReplace ? ',' : '#');
                else if(t.floor().isDeep()) s.append('≈');
                else if(t.floor().isLiquid) s.append('~');
                else if(t.overlay().itemDrop != null) s.append('o');
                else s.append('.');
            }
            s.append('\n');
        }
        return s.toString();
    }

    static char glyph(Block b, int r){
        String n = b.name;
        if(n.equals("plastanium-conveyor")) return "→↑←↓".charAt(r);
        if(n.contains("conveyor") && !n.contains("bridge") && !n.contains("phase")) return ">^<v".charAt(r);
        if(n.contains("conduit") && !n.contains("bridge") && !n.contains("phase")) return "}∧{∨".charAt(r);
        if(n.contains("bridge") || n.startsWith("phase-con")) return n.contains("conduit") ? 'b' : 'B';
        if(n.equals("unloader")) return 'U';
        if(n.equals("junction")) return '+';
        if(n.equals("router")) return 'R';
        if(n.contains("flow-gate")) return 'G';
        if(n.equals("duo")) return 'd';
        if(n.equals("spectre")) return 'Q';
        if(n.equals("liquid-router")) return 'r';
        if(n.contains("node") || n.contains("tower")) return 'n';
        if(n.contains("drill")) return 'D';
        if(n.contains("pump")) return 'P';
        if(n.contains("core")) return 'C';
        if(n.contains("vault") || n.contains("container")) return 'V';
        if(n.equals("mass-driver")) return 'M';
        return Character.toUpperCase(n.charAt(0)) == 'P' ? 'X' : Character.toUpperCase(n.charAt(0));
    }
}
