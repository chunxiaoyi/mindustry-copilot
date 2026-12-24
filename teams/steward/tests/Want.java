package claudectl;
import arc.*;
import arc.files.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import static mindustry.Vars.*;

/** One wish on one map: map= core= stage=1|2|3 ask= mins= edge=ask|free  shelf=dir  log=1 */
public class Want{
    static final Seq<String> said = new Seq<>();
    public static void main(String[] a) throws Exception{ Rig.main(a, Want::one); }

    static void shelf(String dir){
        Fi d = new Fi(dir);
        ObjectMap<String, Schematic> l = new ObjectMap<>();
        for(Fi f : d.list("msch")) try{ Schematic q = Schematics.read(f); l.put(f.nameWithoutExtension(), q); l.put(q.name(), q); }catch(Throwable t){ }
        Shelf.load(d.child("blueprints.json"), l::get);
    }

    static void stock(int stage, Item not){
        var core = player.team().core();
        core.items.clear();
        for(Item i : content.items()){
            float f = i == Items.copper || i == Items.lead ? 0.6f : i == Items.graphite ? 0.25f : i == Items.silicon || i == Items.titanium ? 0.12f : 0;
            if(stage >= 2) f = i == Items.copper || i == Items.lead ? 0.8f : i == Items.graphite || i == Items.titanium ? 0.5f : i == Items.silicon ? 0.45f : i == Items.metaglass ? 0.2f : i == Items.thorium ? 0.2f : 0;
            if(stage >= 3) f = i == Items.sand || i == Items.coal || i == Items.scrap || i == Items.sporePod ? 0 : 0.7f;
            if(i == not) f = 0;
            core.items.set(i, (int)(core.storageCapacity * f));
        }
    }

    static void one(ObjectMap<String, String> o) throws Throwable{
        if(o.containsKey("prof") && Prof.hits.isEmpty()) Prof.on("claude-control searching");
        Rig.open(o);
        if(Shelf.prints.isEmpty()) shelf(o.get("shelf", System.getProperty("mc.shelf", "data/blueprints/library")));
        String ask = o.get("ask", "缺玻璃了");
        Item item = Ask.parse(ask) == null ? null : Ask.parse(ask).item;
        stock(Rig.i(o, "stage", 1), item);
        said.clear();
        double t0 = state.tick;
        Steward.mouth = s -> said.add("[" + (int)((state.tick - t0) / 60) + "s] " + s);
        Steward.edgeFree = o.get("edge", "ask").equals("free");
        Steward st = new Steward();
        Auto.add(new Crew());
        Auto.add(st);
        st.on = true;
        Rig.run(3);
        var core = player.team().core();
        ItemSeq was = new ItemSeq(); was.add(core.items);
        st.hear("xy", ask, true);
        int mins = Rig.i(o, "mins", 12), first = -1, seen = 0;
        long worst = 0, spent = 0; int runs = 0;
        for(int k = 0; k < mins * 60; k++){
            for(int i = 0; i < 60; i++){ long n = System.nanoTime(); Rig.step(); long d = System.nanoTime() - n; worst = Math.max(worst, d); spent += d; }
            while(seen < said.size){ String s = said.get(seen++); if(s.contains("行吗")) st.hear("xy", "行", true); }
            if(first < 0 && item != null && core.items.get(item) > 0 && k > 1) first = k;
            if(st.jobs.isEmpty() && k > 5 && !o.containsKey("full")) { Rig.run(5); break; }
        }
        Flow f = new Flow(null, null);
        int jams = f.jams().count(j -> j.at.build != null && (Flow.present(j.at.build) & j.stuck) != 0);
        int rate = item == null ? 0 : Ctl.digest.perMinute(item);
        boolean ok = rate > 0 && jams == 0;
        StringBuilder s = new StringBuilder();
        s.append(ok ? "OK   " : "FAIL ").append(new Fi(o.get("map")).nameWithoutExtension()).append(" ").append(ask).append(" stage ").append(o.get("stage", "1")).append(": first after ").append(first).append(" s, ").append(rate).append("/min, done at ").append((int)((state.tick - t0) / 60)).append(" s, jams ").append(jams).append(", worst step ").append(worst / 1000000).append(" ms, search ").append(Lane.spent / 1000000).append(" ms, longest bite ").append(Strings.autoFixed(Lane.worst / 1e6f, 1));
        s.append(Lane.at == null ? "" : " at " + Lane.at);
        Lane.spent = Lane.worst = 0; Lane.at = null;
        System.out.println(s);
        if(o.containsKey("prof")) Prof.show();
        if(o.get("log", "0").equals("1") || !ok && !o.get("log", "0").equals("2")){ for(String l : said) System.out.println("    " + l); System.out.print(Auto.diary(200).replaceAll("(?m)^", "    ")); System.out.println("    board: " + Auto.board.text(5).trim()); }
    }
}
