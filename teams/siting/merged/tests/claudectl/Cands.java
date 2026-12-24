package claudectl;
import arc.struct.*;
import mindustry.game.*;
import java.io.*;
/** Cands file side…: what the reader makes of a blueprint for cores of these sizes */
public class Cands{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        Schematic s = Schematics.read(new FileInputStream(a[0]));
        for(int i = 1; i < a.length; i++){
            Print.side = Integer.parseInt(a[i]);
            System.out.println("core " + a[i] + ": " + Print.of(s, 0).text());
        }
        System.exit(0);
    }
}
