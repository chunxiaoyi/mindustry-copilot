package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.type.*;
import java.io.*;
import static mindustry.Vars.*;
/** Walks file x y item: where an item gets from a place of the blueprint */
public class Walks{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        Print p = Print.of(Schematics.read(new FileInputStream(a[0])), 0);
        var f = (Print.Trace)p.trace();
        var n = f.at(Integer.parseInt(a[1]) + 2, Integer.parseInt(a[2]) + 2);
        Item i = content.item(a[3]);
        var w = f.walk(n, null, Flow.bit(i));
        System.out.println(n + "\nmachines " + w.machines + "\nbelts " + w.belts.toString(" ", b -> b + "[" + Flow.names(b.items) + "]") + "\nexits " + w.exits + "\njams " + w.jams);
        System.exit(0);
    }
}
