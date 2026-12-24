package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import java.io.*;
import static mindustry.Vars.*;
/** Look file map core options: plans one blueprint and draws the first place with its lines */
public class Look{
    public static void main(String[] a) throws Exception{
        Kit.lab = !Boolean.getBoolean("real");
        String opts = "";
        for(int i = 3; i < a.length; i++) opts += a[i] + " ";
        Lab.load(a[1]);
        Schematic s = Schematics.read(new FileInputStream(a[0]));
        Run12.core(content.block("core-" + a[2]));
        Lab.fill();
        Lab.run(1);
        Site.clocks = new StringBuilder();
        Plant p = null;
        for(int i = 0; i < Integer.getInteger("times", 1); i++) p = Plant.plan(s, Plant.parse(opts));
        System.out.println(p.preview());
        if(p.offers.isEmpty()) System.exit(0);
        Plant.Offer o = p.offers.get(Integer.getInteger("pick", 1) - 1);
        int x0 = 10000, y0 = 10000, x1 = 0, y1 = 0;
        for(BuildPlan b : o.plans){ x0 = Math.min(x0, b.x); y0 = Math.min(y0, b.y); x1 = Math.max(x1, b.x); y1 = Math.max(y1, b.y); }
        System.out.println("x from " + (x0 - 6) + "\n" + Lab.draw(x0 - 6, y0 - 6, x1 + 6, y1 + 6, o.plans));
        System.exit(0);
    }
}
