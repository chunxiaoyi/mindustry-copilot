package claudectl;
import arc.math.*;
import arc.struct.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import java.io.*;
import static mindustry.Vars.*;
/** Case <number> [folder]: one run of Batch again, drawn. */
public class Case{
    public static void main(String[] a) throws Exception{
        Kit.lab = !Boolean.getBoolean("real");
        long s = Long.parseLong(a[0]);
        Batch.rand = new Rand(s);
        for(int k = 0; k < 5; k++) Batch.rand.nextInt();
        Lab.boot();
        String map = Batch.mapNames[Batch.rand.nextInt(Batch.mapNames.length)];
        Lab.load(map);
        Seq<Schematic> prints = Prints.all();
        if(a.length > 1) for(File f : new File(a[1]).listFiles()) if(f.getName().endsWith(".msch")) prints.add(Schematics.read(new FileInputStream(f)));
        Schematic print = prints.get(Batch.rand.nextInt(prints.size));
        String opts = Batch.scene();
        if(!Kit.lab) opts = (opts + " " + Batch.supplies(print)).trim();
        System.out.println(map + " " + print.name() + " " + opts);
        Plant p = Plant.plan(print, Plant.parse(opts));
        System.out.println(p.turns.first().text() + p.preview());
        if(p.offers.isEmpty()) System.exit(0);
        var o = p.offers.first();
        int x0 = 10000, y0 = 10000, x1 = 0, y1 = 0;
        for(BuildPlan b : o.plans){ x0 = Math.min(x0, b.x); y0 = Math.min(y0, b.y); x1 = Math.max(x1, b.x); y1 = Math.max(y1, b.y); }
        if(System.getProperty("quiet") == null) System.out.println(Lab.draw(x0 - 3, y0 - 3, x1 + 3, y1 + 3, o.plans));
        System.out.println("check: " + Batch.check(o, opts) + " " + Batch.noise);
        if(System.getProperty("quiet") == null) System.out.println(Lab.draw(x0 - 3, y0 - 3, x1 + 3, y1 + 3, null));
        for(BuildPlan b : o.plans){
            var c = world.build(b.x, b.y);
            if(c != null && (Watch.works(c) || c.block.hasLiquids || c.block.hasPower) && System.getProperty("more") != null) System.out.println(c.block.name + "@" + b.x + "," + b.y + " eff " + c.efficiency + " " + Kit.idle(c) + " items " + (c.items == null ? "" : View.items(c.items)) + " liq " + (c.liquids == null ? "" : c.liquids.current() + " " + c.liquids.currentAmount()) + " power " + (c.power == null ? "" : c.power.status + " links " + c.power.links));
        }
        System.exit(0);
    }
}
