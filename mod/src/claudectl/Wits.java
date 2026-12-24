//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.logic.*;
import mindustry.type.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

import static mindustry.Vars.*;

/** What a processor's program has a hand in, as far as the items of a base go: which unloaders it sets and to what, and which units it looks for. */
public class Wits{
    /** name of a link and where it leads, seen from the processor */
    final OrderedMap<String, Point2> links = new OrderedMap<>();
    /** the names its program sets, or a variable when it goes through its links one by one */
    private final ObjectSet<String> who = new ObjectSet<>();
    /** items it may set, as Flow.bit; 0 when it sets nothing, all when it can't be told */
    long items;
    final Seq<UnitType> units = new Seq<>();

    private static final Map<Object, Wits> known = new WeakHashMap<>();
    private static final IdentityHashMap<byte[], Wits> plans = new IdentityHashMap<>();
    private static final Wits none = new Wits();

    /** From the config of a plan. */
    static Wits of(byte[] config){
        Wits w = plans.get(config);
        if(w != null) return w;
        if(plans.size() > 500) plans.clear();
        w = none;
        try(DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(config)))){
            in.read();
            byte[] code = new byte[Math.min(in.readInt(), 1 << 20)];
            in.readFully(code);
            w = new Wits();
            for(int i = in.readInt(); i > 0; i--){
                String n = in.readUTF();
                w.links.put(n, new Point2(in.readShort(), in.readShort()));
            }
            w.read(new String(code, StandardCharsets.UTF_8));
        }catch(IOException | RuntimeException e){
            Log.err("[claude-control] a processor's program can't be read", e);
        }
        plans.put(config, w);
        return w;
    }

    /** From one that stands. The program is kept as long as its text is the same. */
    static Wits of(LogicBuild b){
        Wits w = known.get(b);
        if(w == null || w.text != b.code || w.count != b.links.size){
            w = new Wits();
            w.text = b.code;
            w.count = b.links.size;
            for(LogicLink l : b.links) w.links.put(l.name, new Point2(l.x - b.tile.x, l.y - b.tile.y));
            w.read(b.code);
            known.put(b, w);
        }
        return w;
    }

    private String text;
    private int count;

    private void read(String code){
        //which unloader's item a variable holds, how much of it there is, and whether that is enough
        ObjectMap<String, String> item = new ObjectMap<>(), much = new ObjectMap<>(), enough = new ObjectMap<>();
        for(String line : code.split("\n")){
            String[] w = line.trim().split("\\s+");
            boolean control = w.length > 3 && w[0].equals("control") && w[1].startsWith("config");
            if(control) who.add(w[2]);
            if(control || w.length > 2 && w[0].equals("set")){
                String v = w[control ? 3 : 2];
                Item i = v.startsWith("@") ? content.item(v.substring(1)) : null;
                if(i != null) items |= Flow.bit(i);
                else if(control && v.equals("null")) items = -1L;
            }
            if(w.length > 3 && w[0].equals("sensor")){
                if(w[3].equals("@config")) item.put(w[1], w[2]);
                else if(item.containsKey(w[3])) much.put(w[1], item.get(w[3]));
            }else if(w.length > 4 && w[0].equals("op") && w[1].startsWith("greaterThan") && much.containsKey(w[3])) enough.put(w[2], much.get(w[3]));
            else if(w.length > 3 && w[0].equals("control") && w[1].equals("enabled") && w[2].equals(enough.get(w[3]))) locks.add(w[2]);
            if(w.length > 1 && w[0].equals("ubind") && w[1].startsWith("@") && content.unit(w[1].substring(1)) != null) units.addUnique(content.unit(w[1].substring(1)));
        }
        if(who.isEmpty()) items = 0;
        else if(items == 0) items = -1L;
    }

    /** Whether its program sets what hangs on this link. */
    boolean sets(String link){
        return items != 0 && means(who, link);
    }

    /**
     * Whether its program keeps an unloader on this link shut that has no item set. Many programs open an unloader only
     * while the core has enough of its item; "how much of nothing" was left as it was in older versions of the game.
     */
    boolean shuts(String link){
        return forgets() && means(locks, link);
    }

    private final ObjectSet<String> locks = new ObjectSet<>();
    private static int forgets;

    private static boolean forgets(){
        if(forgets == 0) try{
            LVar to = new LVar("to"), from = new LVar("from"), type = new LVar("type");
            to.setnum(1);
            from.setobj(mindustry.content.Items.copper);
            type.setobj(null);
            new LExecutor.SenseI(from, to, type).run(null);
            forgets = to.isobj ? 1 : 2;
        }catch(Throwable e){
            forgets = 2;
        }
        return forgets == 1;
    }

    private boolean means(ObjectSet<String> l, String link){
        if(l.contains(link)) return true;
        for(String n : l) if(!links.containsKey(n)) return true;
        return false;
    }
}
