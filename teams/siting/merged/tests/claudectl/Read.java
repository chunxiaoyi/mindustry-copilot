package claudectl;
import mindustry.game.*;
import java.io.*;
import static mindustry.Vars.*;
/** Read [file.msch…]: what the blueprint reader makes of each */
public class Read{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        arc.struct.Seq<Schematic> l = new arc.struct.Seq<>();
        for(String f : a) if(f.equals("air")) l.addAll(Prints.air()); else l.add(Schematics.read(new FileInputStream(f)));
        if(a.length == 0) l = Prints.all();
        for(Schematic s : l){
            long t = System.nanoTime();
            try{
                Print p = Print.of(s, 0);
                System.out.println(p.text() + "  read in " + (System.nanoTime() - t) / 1000000 + " ms\n");
            }catch(Throwable e){ System.out.println(s.name() + ": " + e); e.printStackTrace(System.out); }
        }
        System.exit(0);
    }
}
