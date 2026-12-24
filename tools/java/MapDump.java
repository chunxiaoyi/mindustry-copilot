import arc.*;
import arc.backend.headless.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.maps.Map;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.world.*;

import java.io.*;

import java.nio.file.Files;
import java.nio.file.Path;

import static mindustry.Vars.*;

/** Loads .msav files with the official server jar and writes what stands there as JSON, for planners that don't run inside the game. See docs/planner-interface.md. */
public class MapDump{
    static final StringBuilder s = new StringBuilder();

    public static void main(String[] a) throws Exception{
        Path out = Path.of(a[0]);
        Files.createDirectories(out);
        boot();
        for(int i = 1; i < a.length; i++){
            s.setLength(0);
            dump(a[i]);
            Path f = out.resolve(Path.of(a[i]).getFileName().toString().replaceAll("\\.msav$", "") + ".json");
            Files.writeString(f, s);
            System.out.println(f + " " + Files.size(f));
        }
        Runtime.getRuntime().halt(0);
    }

    static void dump(String file){
        logic.reset();
        Map m;
        try{
            m = mindustry.io.MapIO.createMap(Core.files.absolute(new File(file).getAbsolutePath()), true);
        }catch(IOException e){
            throw new UncheckedIOException(e);
        }
        Rules r = m.applyRules(Gamemode.survival);
        world.loadMap(m, r);
        int w = world.width(), h = world.height();
        s.append("{\"version\":1,\"game\":\"160.9\",\"map\":{\"file\":").append(q(new File(file).getName())).append(",\"name\":").append(q(Strings.stripColors(m.name()))).append(",\"width\":").append(w).append(",\"height\":").append(h)
            .append(",\"planet\":").append(q(r.planet == null ? "" : r.planet.name)).append("},\n");
        s.append("\"rules\":{\"defaultTeam\":").append(q(r.defaultTeam.name)).append(",\"waveTeam\":").append(q(r.waveTeam.name)).append(",\"waves\":").append(r.waves).append(",\"waveSpacing\":").append(r.waveSpacing).append(",\"winWave\":").append(r.winWave)
            .append(",\"attackMode\":").append(r.attackMode).append(",\"buildCostMultiplier\":").append(r.buildCostMultiplier).append(",\"deconstructRefundMultiplier\":").append(r.deconstructRefundMultiplier).append(",\"infiniteResources\":").append(r.infiniteResources)
            .append(",\"enemyCoreBuildRadius\":").append(r.enemyCoreBuildRadius).append(",\"polygonCoreProtection\":").append(r.polygonCoreProtection).append(",\"unitCap\":").append(r.unitCap).append(",\"bannedBlocks\":").append(names(r.bannedBlocks.toSeq())).append("},\n");
        //three layers, each a palette and rows from y = 0 up, run length coded: [index, how many, …]
        layer("floor", w, h, t -> t.floor().name);
        layer("overlay", w, h, t -> t.overlay().name);
        layer("wall", w, h, t -> t.build == null ? t.block().name : "air");
        ObjectIntMap<String> dig = new ObjectIntMap<>(), wall = new ObjectIntMap<>();
        for(Tile t : world.tiles){
            if(t.block() == mindustry.content.Blocks.air || t.build != null){
                if(t.drop() != null) dig.increment(t.drop().name);
            }else if(t.wallDrop() != null) wall.increment(t.wallDrop().name);
        }
        s.append("\"drops\":{\"floor\":").append(counts(dig)).append(",\"wall\":").append(counts(wall)).append("},\n\"spawns\":[");
        int n = 0;
        for(Tile t : spawner.getSpawns()) s.append(n++ == 0 ? "" : ",").append("[").append(t.x).append(",").append(t.y).append("]");
        s.append("],\n\"cores\":[");
        n = 0;
        for(Team t : Team.all) for(var c : t.data().cores) s.append(n++ == 0 ? "" : ",").append("{\"team\":").append(q(t.name)).append(",\"block\":").append(q(c.block.name)).append(",\"x\":").append(c.tile.x).append(",\"y\":").append(c.tile.y).append(",\"capacity\":").append(c.storageCapacity).append("}");
        s.append("],\n\"buildings\":[");
        n = 0;
        for(Building b : Groups.build){
            s.append(n++ == 0 ? "\n" : ",\n").append("{\"block\":").append(q(b.block.name)).append(",\"x\":").append(b.tile.x).append(",\"y\":").append(b.tile.y).append(",\"rot\":").append(b.rotation).append(",\"team\":").append(q(b.team.name));
            Object c = b.config();
            if(c instanceof mindustry.ctype.UnlockableContent u) s.append(",\"config\":").append(q(u.name));
            else if(c instanceof Point2 p) s.append(",\"link\":[[").append(b.tile.x + p.x).append(",").append(b.tile.y + p.y).append("]]");
            else if(c instanceof Point2[] l){
                s.append(",\"link\":[");
                for(int i = 0; i < l.length; i++) s.append(i == 0 ? "" : ",").append("[").append(b.tile.x + l[i].x).append(",").append(b.tile.y + l[i].y).append("]");
                s.append("]");
            }
            s.append("}");
        }
        s.append("],\n\"waves\":[");
        n = 0;
        for(int wave = 0; wave < 60; wave++){
            StringBuilder u = new StringBuilder();
            for(SpawnGroup g : r.spawns){
                int k = g.getSpawned(wave);
                if(k > 0) u.append(u.length() == 0 ? "" : ",").append("{\"unit\":").append(q(g.type.name)).append(",\"count\":").append(k).append(",\"shield\":").append((int)g.getShield(wave)).append(",\"boss\":").append(g.effect == mindustry.content.StatusEffects.boss).append("}");
            }
            if(u.length() > 0) s.append(n++ == 0 ? "" : ",\n").append("{\"wave\":").append(wave + 1).append(",\"units\":[").append(u).append("]}");
        }
        s.append("]}\n");
    }

    interface Name{ String of(Tile t); }

    static void layer(String name, int w, int h, Name of){
        Seq<String> all = new Seq<>();
        ObjectIntMap<String> at = new ObjectIntMap<>();
        StringBuilder rows = new StringBuilder();
        for(int y = 0; y < h; y++){
            rows.append(y == 0 ? "" : ",").append("[");
            int last = -1, many = 0;
            boolean first = true;
            for(int x = 0; x <= w; x++){
                int k = -2;
                if(x < w){
                    String b = of.of(world.tile(x, y));
                    k = at.get(b, -1);
                    if(k < 0){
                        at.put(b, k = all.size);
                        all.add(b);
                    }
                }
                if(k == last) many++;
                else{
                    if(last >= 0){
                        rows.append(first ? "" : ",").append(last).append(",").append(many);
                        first = false;
                    }
                    last = k;
                    many = 1;
                }
            }
            rows.append("]");
        }
        s.append(q(name)).append(":{\"palette\":[").append(all.toString(",", MapDump::q)).append("],\"rows\":[").append(rows).append("]},\n");
    }

    static String names(Seq<Block> l){
        return "[" + l.map(b -> q(b.name)).toString(",") + "]";
    }

    static String counts(ObjectIntMap<String> m){
        StringBuilder b = new StringBuilder("{");
        for(var e : m) b.append(b.length() == 1 ? "" : ",").append(q(e.key)).append(":").append(e.value);
        return b.append("}").toString();
    }

    static String q(String t){
        StringBuilder b = new StringBuilder("\"");
        for(char c : t.toCharArray()) if(c == '"' || c == '\\') b.append('\\').append(c); else if(c < 32) b.append(' '); else b.append(c);
        return b.append('"').toString();
    }

    static void boot() throws Exception{
        Throwable[] err = {null};
        boolean[] ready = {false};
        Path data = Files.createTempDirectory("mapdump");
        Log.level = Log.LogLevel.err;
        new HeadlessApplication(new ApplicationCore(){
            @Override
            public void setup(){
                Core.settings.setDataDirectory(Core.files.absolute(data.toString()));
                headless = true;
                Vars.loadLocales = false;
                net = new Net(null);
                tree = new FileTree();
                Vars.init();
                world = new World();
                content.createBaseContent();
                content.init();
                add(logic = new Logic());
                add(netServer = new NetServer());
            }

            @Override
            public void init(){
                super.init();
                ready[0] = true;
                //the loop ends here, main goes on by itself
                Thread.currentThread().interrupt();
            }
        }, t -> err[0] = t);
        while(!ready[0]){
            if(err[0] != null) throw new RuntimeException(err[0]);
            Thread.sleep(5);
        }
        Thread.sleep(50);
    }
}
