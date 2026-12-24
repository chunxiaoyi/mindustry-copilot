package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.entities.units.*;
import java.io.*;
import static mindustry.Vars.*;
/** Show file…: a blueprint as letters and as a list. */
public class Show{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        for(String f : a){
            Schematic s = Schematics.read(new FileInputStream(f));
            Print p = Print.of(s, 0);
            StringBuilder b = new StringBuilder(s.name() + "\n");
            for(int y = p.height + 1; y >= 0; y--){
                b.append(String.format("%3d ", y));
                for(int x = 0; x < p.width + 4; x++){
                    char c = '.';
                    for(BuildPlan q : p.plans) if(x >= Plan.lo(q.block, q.x) && x <= Plan.hi(q.block, q.x) && y >= Plan.lo(q.block, q.y) && y <= Plan.hi(q.block, q.y)) c = Lab.glyph(q.block, q.rotation);
                    b.append(c);
                }
                b.append('\n');
            }
            for(BuildPlan q : p.plans) if(q.config != null || Watch.class == null) b.append(q.block.name + "@" + q.x + "," + q.y + "=" + (q.config instanceof Point2[] l ? l.length + " links" : q.config) + "; ");
            System.out.println(b);
        }
        System.exit(0);
    }
}
