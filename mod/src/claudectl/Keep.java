//选址走线
package claudectl;

import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Notes down which plants are being built, so that they are looked after again when a save is loaded or a server is joined once more. */
class Keep{
    private static final int most = 12;

    private static Fi file(){
        return dataDirectory.child("claude-control").child("plants.txt");
    }

    private static String match(){
        return (state.map.name() + " " + world.width() + "x" + world.height() + " " + (net.client() ? NetCtl.address : "here")).replaceAll("[\\t\\n]", " ");
    }

    private static String pack(Seq<BuildPlan> l){
        Schematic s = new Schematic(l.map(p -> new Schematic.Stile(p.block, p.x, p.y, p.config, (byte)p.rotation)), new StringMap(), 1, 1);
        return schematics.writeBase64(s);
    }

    private static Seq<BuildPlan> unpack(String s){
        return Schematics.readBase64(s).tiles.map(t -> new BuildPlan(t.x, t.y, t.rotation, t.block, t.config));
    }

    private static Seq<String> lines(){
        return file().exists() ? new Seq<>(file().readString("UTF-8").split("\n")).removeAll(l -> l.split("\t").length < 9) : new Seq<>();
    }

    /** @param open whether it still has to be looked after */
    static void note(Plant.Job j, boolean open){
        if(Kit.lab || headless) return;
        try{
            Seq<String> l = lines();
            String here = match(), name = j.check.name.replaceAll("[\\t\\n]", " ");
            l.removeAll(x -> x.startsWith(here + "\t") && x.split("\t")[2].equals(name));
            l.add(here + "\t" + j.from + "\t" + name + "\t" + (open ? -1 : (long)state.tick) + "\t" + j.share + "\t" + (j.limit == null ? "" : j.limit.replaceAll("[\\t\\n]", " ")) + "\t" + pack(j.plans) + "\t" + (j.beside == null || j.beside.isEmpty() ? "-" : pack(j.beside)) + "\t.");
            while(l.size > most) l.remove(0);
            file().writeString(l.toString("\n"), false, "UTF-8");
        }catch(Throwable t){
            Log.err("[claude-control] noting a plant", t);
        }
    }

    /** What was being built when this game was saved or left. */
    static Seq<Plant.Job> recall(){
        Seq<Plant.Job> out = new Seq<>();
        if(Kit.lab || headless) return out;
        try{
            String here = match();
            for(String x : lines()){
                String[] f = x.split("\t");
                long from = Long.parseLong(f[1]), to = Long.parseLong(f[3]);
                if(!f[0].equals(here) || state.tick < from || to >= 0 && state.tick >= to) continue;
                Seq<BuildPlan> plans = unpack(f[6]), beside = f[7].equals("-") ? null : unpack(f[7]);
                //another match on the same map
                if(!plans.contains(Check::known)) continue;
                Plant.Job j = new Plant.Job(f[2], plans, beside);
                j.from = from;
                j.share = Float.parseFloat(f[4]);
                j.limit = f[5];
                out.add(j);
            }
        }catch(Throwable t){
            Log.err("[claude-control] reading the noted plants", t);
        }
        return out;
    }
}
