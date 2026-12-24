package claudectl;
import arc.struct.*;
import arc.math.geom.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.type.*;
import java.io.*;
import static mindustry.Vars.*;
/** Pic file.msch…: the blueprint as text with a key, and what is set on each piece */
public class Pic{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        for(String f : a){
            Schematic s = Schematics.read(new FileInputStream(f));
            Print p = Print.of(s, 0);
            char[][] m = new char[p.height][p.width];
            for(char[] r : m) java.util.Arrays.fill(r, '.');
            OrderedMap<String, Character> key = new OrderedMap<>();
            String pool = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
            StringBuilder cfg = new StringBuilder();
            for(BuildPlan b : p.plans){
                String n = b.block.name;
                char c;
                if(n.contains("conveyor") && b.block.rotate) c = (n.startsWith("plast") ? "→↑←↓" : ">^<v").charAt(b.rotation);
                else if(n.contains("conduit") && b.block.rotate) c = "}∧{∨".charAt(b.rotation);
                else { if(!key.containsKey(n)) key.put(n, pool.charAt(key.size)); c = key.get(n); }
                for(int x = Plan.lo(b.block, b.x); x <= Plan.hi(b.block, b.x); x++) for(int y = Plan.lo(b.block, b.y); y <= Plan.hi(b.block, b.y); y++) m[y - 2][x - 2] = c;
                if(b.config != null && !(b.config instanceof Point2[]) && !(b.config instanceof byte[])) cfg.append(n.replace("conveyor", "conv")).append('@').append(b.x - 2).append(',').append(b.y - 2).append('=').append(b.config instanceof Point2 q ? "+" + q.x + "," + q.y : b.config.toString()).append("  ");
            }
            System.out.println("=== " + s.name());
            for(int y = p.height - 1; y >= 0; y--) System.out.println(String.format("%3d ", y) + new String(m[y]));
            System.out.print("    "); for(int x = 0; x < p.width; x++) System.out.print(x % 10); System.out.println();
            for(var e : key) System.out.print(e.value + "=" + e.key + " "); System.out.println();
            System.out.println(cfg);
        }
        System.exit(0);
    }
}
