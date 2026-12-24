package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;
/** One <blueprint number> [options…]: plan, show, build, run, look. */
public class One{
    public static void main(String[] a) throws Exception{
        Kit.lab = true;
        Lab.load("serpulo/littoralShipyard");
        Lab.build(Seq.with(new BuildPlan(446, 307, 0, Blocks.vault), new BuildPlan(442, 303, 0, Blocks.vault)));
        Lab.fill();
        //a number of Prints.all(), airN of Prints.air(), or a file
        mindustry.game.Schematic what = a[0].endsWith(".msch") ? mindustry.game.Schematics.read(new java.io.FileInputStream(a[0])) : a[0].startsWith("air") ? Prints.air().get(Integer.parseInt(a[0].substring(3))) : Prints.all().get(Integer.parseInt(a[0]));
        StringBuilder t = new StringBuilder();
        for(int i = 1; i < a.length; i++) t.append(a[i]).append(' ');
        for(int k = 0; k < 3; k++){ if(k < 2) Plant.plan(what, Plant.parse(t.toString())); }
        Plant p = Plant.plan(what, Plant.parse(t.toString()));
        System.out.println(p.turns.first().text());
        System.out.println(p.preview());
        if(p.offers.isEmpty()) System.exit(1);
        var o = p.offers.first();
        int x0 = 10000, y0 = 10000, x1 = 0, y1 = 0;
        for(BuildPlan b : o.plans){ x0 = Math.min(x0, b.x); y0 = Math.min(y0, b.y); x1 = Math.max(x1, b.x); y1 = Math.max(y1, b.y); }
        Lab.build(o.plans.select(b -> !Plant.helper(b.block))).each(s -> System.out.println("refused " + s));
        Lab.put(o.plans.select(b -> Plant.helper(b.block)));
        Lab.run(60);
        System.out.println(Lab.draw(x0 - 2, y0 - 2, x1 + 2, y1 + 2, null));
        for(BuildPlan b : o.plans){ var c = world.build(b.x, b.y); if(c != null && Watch.works(c)) System.out.println(c.block.name + "@" + b.x + "," + b.y + " eff " + c.efficiency + " " + View.why(c)); }
        System.exit(0);
    }
}
