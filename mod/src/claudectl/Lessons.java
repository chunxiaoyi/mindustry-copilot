package claudectl;

import arc.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;

import java.text.*;
import java.util.*;

import static mindustry.Vars.*;

/** What people changed about things we had just built. Whoever tears something down shows what was wrong with it. Stays on this computer. */
public class Lessons{
    /** ticks after which a change says nothing about us any more */
    static final int fresh = 10 * 3600;

    private static class Made{
        Block block;
        int x, y;
        double at;
        String why;
    }

    private static final IntMap<Made> made = new IntMap<>();
    /** torn down a moment ago: what comes there instead is the better answer */
    private static final IntMap<Object[]> gone = new IntMap<>();
    private static Fi file;

    static void reset(){
        made.clear();
        gone.clear();
    }

    static void init(){
        Events.on(BlockBuildEndEvent.class, e -> {
            if(e.tile == null || e.team != player.team()) return;
            Player by = e.unit == null ? null : e.unit.getPlayer();
            Block now = e.tile.block();
            if(!e.breaking && by == player && e.tile.build != null){
                Made m = new Made();
                m.block = now;
                m.x = e.tile.build.tile.x;
                m.y = e.tile.build.tile.y;
                m.at = state.tick;
                m.why = Deed.made(e.tile.build);
                made.put(e.tile.build.tile.pos(), m);
                return;
            }
            if(by == null || by == player) return;
            if(!e.breaking){
                //something new where ours was taken away
                Object[] g = e.tile.build == null ? null : gone.remove(e.tile.build.tile.pos());
                if(g != null && state.tick - (double)g[1] < 3600) write((Made)g[0], NetCtl.name(by), "put " + now.name + " there instead");
                else if(e.tile.build != null) changed(e.tile.build.tile, by, "replaced it with " + now.name);
            }
        });
        Events.on(BlockBuildBeginEvent.class, e -> {
            Player by = e.unit == null ? null : e.unit.getPlayer();
            if(!e.breaking || by == null || by == player || e.tile == null) return;
            Made m = mine(e.tile);
            if(m == null) return;
            gone.put(e.tile.pos(), new Object[]{m, state.tick});
            changed(e.tile, by, "removed it");
        });
        Events.on(ConfigEvent.class, e -> {
            if(e.player != null && e.player != player) changed(e.tile.tile, e.player, "set it to " + (e.value instanceof mindustry.ctype.MappableContent c ? c.name : e.value == null ? "nothing" : e.value.getClass().getSimpleName()));
        });
        Events.on(BuildRotateEvent.class, e -> {
            Player by = e.unit == null ? null : e.unit.getPlayer();
            if(by != null && by != player) changed(e.build.tile, by, "turned it from " + e.previous + " to " + e.build.rotation);
        });
    }

    private static @Nullable Made mine(Tile t){
        Made m = made.get(t.build == null ? t.pos() : t.build.tile.pos());
        return m != null && state.tick - m.at < fresh && state.tick >= m.at ? m : null;
    }

    private static void changed(Tile t, Player by, String how){
        Made m = mine(t);
        if(m == null) return;
        if(!how.startsWith("set")) made.remove(spot(t));
        write(m, NetCtl.name(by), how);
    }

    private static int spot(Tile t){
        return t.build == null ? t.pos() : t.build.tile.pos();
    }

    private static void write(Made m, String who, String how){
        String l = m.block.name + "\t" + how + "\t" + m.x + "," + m.y + "\tbuilt for: " + m.why + "\t" + who + ", " + (int)((state.tick - m.at) / 60) + " s later\t" + state.map.plainName() + " wave " + state.wave;
        Auto.log("lesson", "we built " + m.block.name + "@" + m.x + "," + m.y + " for " + m.why, who + " " + how);
        try{
            if(file == null) file = Core.settings.getDataDirectory().child("claude-control").child("lessons.tsv");
            file.writeString(new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()) + "\t" + l + "\n", true);
        }catch(Throwable t){
            Log.err("[claude-control] lessons", t);
        }
    }

    /** What is changed most often, over all matches. */
    static String text(int max){
        Fi f = Core.settings.getDataDirectory().child("claude-control").child("lessons.tsv");
        if(!f.exists()) return "nobody has changed anything we built yet";
        ObjectMap<String, Seq<String[]>> by = new OrderedMap<>();
        for(String l : f.readString().split("\n")){
            String[] w = l.split("\t");
            if(w.length >= 7) by.get(w[1] + ": " + w[2].replaceAll("from \\d to \\d", ""), Seq::new).add(w);
        }
        Seq<String> k = by.keys().toSeq().sort(x -> -by.get(x).size);
        StringBuilder s = new StringBuilder("what people changed about our buildings within ten minutes, most often first:\n");
        for(int i = 0; i < Math.min(max, k.size); i++){
            String[] w = by.get(k.get(i)).peek();
            s.append("  ").append(by.get(k.get(i)).size).append("× ").append(k.get(i)).append(", last: ").append(w[4]).append(", ").append(w[5]).append(", ").append(w[6]).append('\n');
        }
        return s.toString();
    }
}
