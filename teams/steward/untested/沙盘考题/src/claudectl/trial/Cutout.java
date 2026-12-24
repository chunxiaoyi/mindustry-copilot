package claudectl.trial;

import arc.math.*;
import arc.util.io.*;
import claudectl.trial.Scenario.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import java.io.*;
import java.util.*;

import static mindustry.Vars.*;

/**
 * Turns a region of the running world into a Scenario. Reads only `world`, `state` and the unit list, which on a multiplayer client hold what the server told it.
 * What a client doesn't know exactly:
 * - contents and progress of buildings without `sync` in the source (belts, bridges, drills, nodes, unloaders…): the client plays them on its own and is a little off;
 *   synced ones (crafters, turrets, storages, generators, construction sites, payload blocks, mass drivers) are corrected every few seconds, so up to that old;
 * - items of every team's core come with the state snapshot several times a second and are exact;
 * - units under fog and buildings under fog of other teams are missing;
 * - orders of units (CommandAI targets), what units of other players are about to build, and a processor's running state are not known: units start idle, processors from their first line's variables;
 * - what happens at the region's edge: belts that come in from outside carry nothing, unless the caller adds "pour" events for them.
 */
public class Cutout{
    /** Inclusive corners. The hands are the unit that acts for us, null when there is none. */
    public static Scenario of(int x0, int y0, int x1, int y1, Team team, Unit hands){
        x0 = Mathf.clamp(x0, 0, world.width() - 1); x1 = Mathf.clamp(x1, x0, world.width() - 1);
        y0 = Mathf.clamp(y0, 0, world.height() - 1); y1 = Mathf.clamp(y1, y0, world.height() - 1);
        Scenario s = new Scenario();
        s.fromX = x0; s.fromY = y0;
        s.width = x1 - x0 + 1; s.height = y1 - y0 + 1;
        s.team = team.name;
        s.foes = state.rules.waveTeam.name;
        s.rules = JsonIO.write(state.rules);
        s.wave = state.wave; s.waveTime = state.wavetime;
        int n = s.width * s.height;
        s.floor = new short[n]; s.overlay = new short[n]; s.wall = new short[n];
        Map<Block, Short> names = new LinkedHashMap<>();
        for(int y = y0; y <= y1; y++) for(int x = x0; x <= x1; x++){
            Tile t = world.rawTile(x, y);
            int i = (x - x0) + (y - y0) * s.width;
            s.floor[i] = name(names, t.floor());
            s.overlay[i] = t.overlay() == Blocks.air ? -1 : name(names, t.overlay());
            s.wall[i] = t.build != null || t.block() == Blocks.air || t.block().size > 1 ? -1 : name(names, t.block());
            Building b = t.build;
            if(b == null || b.tile != t || !inside(b, x0, y0, x1, y1)) continue;
            s.builds.add(put(b, x0, y0));
        }
        s.palette = names.keySet().stream().map(b -> b.name).toArray(String[]::new);
        for(Unit u : Groups.unit){
            float x = u.x - x0 * 8f, y = u.y - y0 * 8f;
            if(u != hands && (x < 0 || y < 0 || x > s.width * 8 || y > s.height * 8)) continue;
            s.crew.add(new Crew(u.type.name, u.team.name, x, y, u.health, u.stack.amount > 0 ? u.item().name : null, u.stack.amount, u == hands ? "hands" : "ai"));
        }
        return s;
    }

    private static short name(Map<Block, Short> names, Block b){
        return names.computeIfAbsent(b, k -> (short)names.size());
    }

    private static boolean inside(Building b, int x0, int y0, int x1, int y1){
        int o = (b.block.size - 1) / 2, l = b.tile.x - o, d = b.tile.y - o;
        return l >= x0 && d >= y0 && l + b.block.size - 1 <= x1 && d + b.block.size - 1 <= y1;
    }

    static Put put(Building b, int x0, int y0){
        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        b.writeAll(new Writes(new DataOutputStream(out)));
        Map<String, Integer> items = null;
        if(b instanceof CoreBuild){ //the game empties cores when it starts to play
            items = new HashMap<>();
            for(Item i : content.items()) if(b.items.get(i) > 0) items.put(i.name, b.items.get(i));
        }
        return new Put(b.block.name, b.tile.x - x0, b.tile.y - y0, b.rotation, b.team.name, items, out.toByteArray(), b.version(), null);
    }

    /** A configuration the way Put and Act carry it: an item, a block, relative Point2s, a processor's compressed code… */
    public static byte[] pack(Object config){
        if(config == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream(32);
        TypeIO.writeObject(new Writes(new DataOutputStream(out)), config);
        return out.toByteArray();
    }
}
